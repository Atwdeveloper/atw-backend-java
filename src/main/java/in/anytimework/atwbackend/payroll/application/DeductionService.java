package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.company.application.lookup.CompanyLookupService;
import in.anytimework.atwbackend.payroll.deduction.application.DeductionTypeNames;
import in.anytimework.atwbackend.payroll.deduction.application.DeductionTypeService;
import in.anytimework.atwbackend.payroll.deduction.application.UsableDeductionType;
import in.anytimework.atwbackend.payroll.domain.DeductionApprovalStatus;
import in.anytimework.atwbackend.payroll.domain.WorkerDeduction;
import in.anytimework.atwbackend.payroll.domain.WorkerDeductionRepository;
import in.anytimework.atwbackend.shared.api.BulkActionFailure;
import in.anytimework.atwbackend.shared.api.BulkActionResult;
import in.anytimework.atwbackend.shared.api.PageResponse;
import in.anytimework.atwbackend.shared.exception.ApplicationException;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import in.anytimework.atwbackend.shared.persistence.SortValidation;
import in.anytimework.atwbackend.shared.persistence.Specifications;
import in.anytimework.atwbackend.worker.application.lookup.WorkerLookupService;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Company-side worker deductions (governing spec Sec 5.6) - creation (single + bulk), the maker-checker decision for
 * deductions whose type needed approval when they were made, and the admin monthly listing. Authorization ({@code deduction.create/.approve/
 * .view}) is left entirely to the admin controller, this codebase's standing "service layer has zero
 * permission checks" convention.
 *
 * <p><strong>Deliberately has NO dependency on the vacancy module.</strong> The spec's "whole vacancy" bulk-
 * selection convenience (company selects every currently-assigned worker on one vacancy posting at once) is
 * NOT resolved inside this service by calling {@code
 * in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentLookupService} - doing so would
 * create a forbidden Spring Modulith CYCLE: {@code vacancy.application.VacancyService} already depends on
 * THIS module ({@code PayComponentLookupService}/{@code PayrollRateLookupService}), so a reverse
 * payroll -&gt; vacancy edge here would form a module cycle {@code ModularityTests} disallows. Instead,
 * {@link #createBulk} takes an already-resolved list of {@link CreateDeductionCommand} - one per worker,
 * each carrying its OWN {@code workerId}/{@code vacancyApplicationId} - and the CALLER (the admin frontend,
 * which already has its own "list workers assigned to this vacancy" screen via the vacancy module's own
 * API, or in principle a future thin cross-module action added to the vacancy module itself, which IS
 * already allowed to depend on payroll) resolves "whole vacancy" into that list before calling this. A
 * consequence of this boundary: this service does NOT validate that a caller-supplied {@code
 * vacancyApplicationId} genuinely belongs to the given worker/company - it is stored as a trusted,
 * display-only audit pointer (backed only by the DB-level foreign key, not a live application-level
 * ownership check) exactly per the spec's own "for audit/display only, never read by the payroll engine's
 * own per-credit logic" description of that column.</p>
 */
@Service
public class DeductionService {

    private static final Set<String> ALLOWED_SORT = Set.of("amount", "recurring", "approvalStatus", "createdAt");

    private final WorkerDeductionRepository deductions;
    private final DeductionTypeService typeService;
    private final DeductionTypeNames typeNames;
    private final CompanyLookupService companyLookup;
    private final WorkerLookupService workerLookup;
    private final Clock clock;
    private final TransactionTemplate requiresNewTransaction;

    public DeductionService(WorkerDeductionRepository deductions, DeductionTypeService typeService,
                            DeductionTypeNames typeNames, CompanyLookupService companyLookup,
                            WorkerLookupService workerLookup, Clock clock, PlatformTransactionManager transactionManager) {
        this.deductions = deductions;
        this.typeService = typeService;
        this.typeNames = typeNames;
        this.companyLookup = companyLookup;
        this.workerLookup = workerLookup;
        this.clock = clock;
        this.requiresNewTransaction = new TransactionTemplate(transactionManager);
        this.requiresNewTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /**
     * Creates one deduction for one worker. The type must exist (404) and be Active (422); its "needs approval" is
     * fixed on the deduction now. See this class's own Javadoc for why {@code vacancyApplicationId} is never
     * ownership-validated.
     */
    @Transactional
    public DeductionView create(CreateDeductionCommand command) {
        validate(command);
        UsableDeductionType type = typeService.requireUsable(command.deductionTypeId());
        return toView(createOne(command, type), type.name());
    }

    /**
     * The bulk sibling of {@link #create} - "one row created per worker" convenience for BOTH "select
     * several workers" and "select a whole vacancy" (see this class's own Javadoc for how/why the vacancy
     * case is resolved by the caller, not this method). Partial success is the expected outcome, not an
     * all-or-nothing failure - each item's {@link #createOne} attempt therefore runs in its OWN {@code
     * REQUIRES_NEW} transaction, not inside one shared transaction spanning the whole loop. This method is
     * deliberately NOT itself {@code @Transactional}: {@code createOne} calls {@code
     * companyLookup.exists(...)}/{@code workerLookup.exists(...)}, themselves separately-proxied {@code
     * @Transactional(readOnly = true)} beans in OTHER modules - when one throws for an unknown id, Spring
     * marks the CURRENT physical transaction rollback-only the moment the exception crosses that bean's own
     * proxy boundary, regardless of whether an outer caller goes on to catch it. A single shared transaction
     * across the whole loop would therefore silently fail EVERY item (not just the bad one) with an opaque
     * {@code UnexpectedRollbackException} at the very end, contradicting this method's own partial-success
     * contract - the EXACT same trap {@code ManualAttendanceService.recordManualAttendanceBulk} documents
     * and fixes the identical way.
     */
    public BulkActionResult createBulk(List<CreateDeductionCommand> commands) {
        // The type is a request-level choice: read each distinct one once, before the loop. Unknown (404) or
        // Inactive (422) fails the whole request, not each worker.
        Map<UUID, UsableDeductionType> types = new HashMap<>();
        for (CreateDeductionCommand command : commands) {
            if (command.deductionTypeId() == null) {
                throw new ValidationException("deductionTypeId is required.");
            }
            types.computeIfAbsent(command.deductionTypeId(), typeService::requireUsable);
        }
        int successCount = 0;
        List<BulkActionFailure> failures = new ArrayList<>();
        for (CreateDeductionCommand command : commands) {
            try {
                requiresNewTransaction.executeWithoutResult(status -> {
                    validate(command);
                    createOne(command, types.get(command.deductionTypeId()));
                });
                successCount++;
            } catch (ApplicationException e) {
                failures.add(new BulkActionFailure(command.workerId(), e.getMessage()));
            }
        }
        return new BulkActionResult(successCount, failures);
    }

    private WorkerDeduction createOne(CreateDeductionCommand command, UsableDeductionType type) {
        if (!companyLookup.exists(command.companyId())) {
            throw new ResourceNotFoundException("Company not found");
        }
        if (!workerLookup.exists(command.workerId())) {
            throw new ResourceNotFoundException("Worker not found");
        }
        WorkerDeduction deduction = new WorkerDeduction(command.companyId(), command.workerId(), command.vacancyApplicationId(),
                type.id(), type.needsApproval(), command.amount(), command.recurring(), command.requestedByAdminId(),
                command.reason());
        return deductions.save(deduction);
    }

    private void validate(CreateDeductionCommand command) {
        if (command.companyId() == null) {
            throw new ValidationException("companyId is required.");
        }
        if (command.workerId() == null) {
            throw new ValidationException("workerId is required.");
        }
        if (command.deductionTypeId() == null) {
            throw new ValidationException("deductionTypeId is required.");
        }
        if (command.requestedByAdminId() == null) {
            throw new ValidationException("requestedByAdminId is required.");
        }
        if (command.amount() == null || command.amount().signum() <= 0) {
            throw new ValidationException("amount must be a positive value.");
        }
    }

    /**
     * Approves or rejects a {@code PENDING_APPROVAL} deduction (the spec's own maker-checker requirement). Only the
     * deduction's own approval status counts, never its type's current "needs approval" (step 1c decision U1): a
     * deduction made while its type needed no approval is {@code NOT_REQUIRED} and never reaches a decision.
     * Rejected (422) if it is not currently {@code PENDING_APPROVAL}, or if {@code decidingAdminId} is the SAME admin
     * who requested it - mirrors {@code ManualAttendanceService.approveAttendance}'s identical "different admin must
     * approve" rule.
     */
    @Transactional
    public DeductionView decide(UUID deductionId, boolean approved, UUID decidingAdminId) {
        WorkerDeduction deduction = deductions.findByIdForUpdate(deductionId)
                .orElseThrow(() -> new ResourceNotFoundException("Worker deduction not found"));
        if (deduction.getApprovalStatus() == DeductionApprovalStatus.NOT_REQUIRED) {
            throw new BusinessRuleException("This deduction needs no approval: its type needed none when it was made.");
        }
        if (deduction.getApprovalStatus() != DeductionApprovalStatus.PENDING_APPROVAL) {
            throw new BusinessRuleException("This deduction is not pending approval (current status: "
                    + deduction.getApprovalStatus() + ").");
        }
        if (Objects.equals(deduction.getRequestedByAdminId(), decidingAdminId)) {
            throw new BusinessRuleException("The admin who requested this deduction cannot also decide it; a different admin must approve or reject.");
        }
        Instant now = clock.instant();
        if (approved) {
            deduction.approve(decidingAdminId, now);
        } else {
            deduction.reject(decidingAdminId, now);
        }
        deduction = deductions.save(deduction);
        return toView(deduction);
    }

    @Transactional(readOnly = true)
    public DeductionView get(UUID id) {
        return toView(deductions.findById(id).orElseThrow(() -> new ResourceNotFoundException("Worker deduction not found")));
    }

    private DeductionView toView(WorkerDeduction d) {
        return toView(d, typeNames.of(List.of(d.getDeductionTypeId())).get(d.getDeductionTypeId()));
    }

    /** The "monthly list for admin" screen the spec requires for deductions that need approval - in practice usable for every type. Paginated: this table grows without bound over time. */
    @Transactional(readOnly = true)
    public PageResponse<DeductionView> list(DeductionSearchCriteria criteria, Pageable pageable) {
        SortValidation.assertSortable(pageable, ALLOWED_SORT);
        List<Specification<WorkerDeduction>> predicates = new ArrayList<>();
        if (criteria.companyId() != null) {
            predicates.add(DeductionSpecifications.hasCompanyId(criteria.companyId()));
        }
        if (criteria.workerId() != null) {
            predicates.add(DeductionSpecifications.hasWorkerId(criteria.workerId()));
        }
        if (criteria.deductionTypeIds() != null && !criteria.deductionTypeIds().isEmpty()) {
            predicates.add(DeductionSpecifications.hasTypeIds(criteria.deductionTypeIds()));
        }
        if (criteria.approvalStatuses() != null && !criteria.approvalStatuses().isEmpty()) {
            predicates.add(DeductionSpecifications.hasApprovalStatuses(criteria.approvalStatuses()));
        }
        if (criteria.createdFrom() != null || criteria.createdTo() != null) {
            ZoneId zone = clock.getZone();
            LocalDate from = criteria.createdFrom() != null ? criteria.createdFrom() : LocalDate.of(1970, 1, 1);
            LocalDate to = criteria.createdTo() != null ? criteria.createdTo() : LocalDate.now(clock);
            predicates.add(DeductionSpecifications.createdBetween(
                    from.atStartOfDay(zone).toInstant(), to.plusDays(1).atStartOfDay(zone).toInstant().minusNanos(1)));
        }
        Page<WorkerDeduction> page = deductions.findAll(Specifications.allOf(predicates), pageable);
        // One query for the page's type names, never one per row.
        Map<UUID, String> names = typeNames.of(page.getContent().stream().map(WorkerDeduction::getDeductionTypeId).toList());
        return PageResponse.from(page.map(d -> toView(d, names.get(d.getDeductionTypeId()))));
    }

    private static DeductionView toView(WorkerDeduction d, String typeName) {
        return new DeductionView(d.getId(), d.getCompanyId(), d.getWorkerId(), d.getVacancyApplicationId(),
                d.getDeductionTypeId(), typeName,
                d.getAmount(), d.isRecurring(), d.getApprovalStatus(), d.getRequestedByAdminId(), d.getDecidedByAdminId(),
                d.getDecidedAt(), d.getAppliedAt(), d.getReason(), d.getCreatedAt());
    }
}
