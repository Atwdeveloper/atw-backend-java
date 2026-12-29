package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.payroll.application.lookup.DeductionAssignmentLookup;
import in.anytimework.atwbackend.payroll.application.lookup.DeductionAssignmentLookup.DeductionAssignment;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCreditIngestionService;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditDeductionRepository;
import in.anytimework.atwbackend.payroll.deduction.application.DeductionTypeNames;
import in.anytimework.atwbackend.payroll.deduction.application.DeductionTypeService;
import in.anytimework.atwbackend.payroll.deduction.application.UsableDeductionType;
import in.anytimework.atwbackend.payroll.domain.DeductionApprovalStatus;
import in.anytimework.atwbackend.payroll.domain.DeductionStatus;
import in.anytimework.atwbackend.payroll.domain.WorkerDeduction;
import in.anytimework.atwbackend.payroll.domain.WorkerDeductionRepository;
import in.anytimework.atwbackend.payroll.engine.PayText;
import in.anytimework.atwbackend.shared.api.ApiError;
import in.anytimework.atwbackend.shared.api.BulkActionFailure;
import in.anytimework.atwbackend.shared.api.BulkActionResult;
import in.anytimework.atwbackend.shared.api.PageResponse;
import in.anytimework.atwbackend.shared.exception.ApplicationException;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import in.anytimework.atwbackend.shared.persistence.SortValidation;
import in.anytimework.atwbackend.shared.persistence.Specifications;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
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
 * Company-side worker deductions (governing spec Sec 5.6; reworked by the deduction fix, plan §18 AX): creation (one
 * assignment, or several at once), the preview the dialog shows before saving, stopping, the maker-checker decision
 * for deductions whose type needed approval when they were made, and the admin list. Authorization
 * ({@code deduction.create/.approve/.view}) is left to the admin controller, this codebase's standing "service layer
 * has zero permission checks" convention.
 *
 * <p>A deduction belongs to one vacancy assignment: the worker and the company are taken from it, never from the
 * request. The assignment is read through {@link DeductionAssignmentLookup}, which the vacancy module implements
 * (payroll may not depend on vacancy, which depends on payroll). Dates are India dates (the service's clock):</p>
 * <ul>
 *   <li>{@code deductFrom} is today or later (a day already credited can't be charged; a correction changes a credited
 *       day), on or after the vacancy's first day and on or before its last. Left out, it is today, or the vacancy's
 *       first day when that is later.</li>
 *   <li>{@code deductUntil} belongs to a recurring deduction only, on or after {@code deductFrom} and on or before the
 *       vacancy's last day.</li>
 *   <li>The assignment must still be active: an ended one has no pay left to deduct from.</li>
 * </ul>
 */
@Service
public class DeductionService {

    private static final Set<String> ALLOWED_SORT = Set.of("amount", "recurring", "approvalStatus", "deductFrom",
            "createdAt");

    private final WorkerDeductionRepository deductions;
    private final PayrollCreditDeductionRepository lines;
    private final DeductionTypeService typeService;
    private final DeductionTypeNames typeNames;
    private final DeductionAssignmentLookup assignments;
    private final PayrollCreditIngestionService credits;
    private final Clock clock;
    private final TransactionTemplate requiresNewTransaction;

    public DeductionService(WorkerDeductionRepository deductions, PayrollCreditDeductionRepository lines,
                            DeductionTypeService typeService, DeductionTypeNames typeNames,
                            DeductionAssignmentLookup assignments, PayrollCreditIngestionService credits, Clock clock,
                            PlatformTransactionManager transactionManager) {
        this.deductions = deductions;
        this.lines = lines;
        this.typeService = typeService;
        this.typeNames = typeNames;
        this.assignments = assignments;
        this.credits = credits;
        this.clock = clock;
        this.requiresNewTransaction = new TransactionTemplate(transactionManager);
        this.requiresNewTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    // ======================================================================================================= create

    /**
     * Creates one deduction for one assignment. The type must exist (404) and be Active (422); its "needs approval" is
     * fixed on the deduction now. The assignment must exist (404) and be active (422), and the dates must fit (422,
     * one {@code fieldErrors} entry per problem); see the class Javadoc.
     */
    @Transactional
    public DeductionView create(CreateDeductionCommand command) {
        requireFields(command);
        UsableDeductionType type = typeService.requireUsable(command.deductionTypeId());
        Checked checked = check(command);
        WorkerDeduction saved = deductions.save(newDeduction(command, type, checked));
        return toView(saved, type.name(), checked.assignment(), BigDecimal.ZERO);
    }

    /**
     * The same deduction for several assignments at once (several workers, or a whole vacancy: the caller lists its
     * active assignments). Partial success is the expected outcome: each item runs in its own {@code REQUIRES_NEW}
     * transaction, and a failure names the item's {@code vacancyApplicationId}. An unknown (404) or Inactive (422) type
     * fails the whole request. Deliberately not {@code @Transactional} itself: one shared transaction would let one bad
     * item mark it rollback-only and silently fail every item (the trap {@code ManualAttendanceService
     * .recordManualAttendanceBulk} documents).
     */
    public BulkActionResult createBulk(List<CreateDeductionCommand> commands) {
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
                    requireFields(command);
                    deductions.save(newDeduction(command, types.get(command.deductionTypeId()), check(command)));
                });
                successCount++;
            } catch (ApplicationException e) {
                failures.add(new BulkActionFailure(command.vacancyApplicationId(), messageOf(e)));
            }
        }
        return new BulkActionResult(successCount, failures);
    }

    /**
     * What {@link #create} would do, without saving: the same checks (and the same errors), then the dates it would
     * get and sentences for the dialog - most importantly whether the start day is already credited, in which case
     * that day can't be charged.
     */
    @Transactional(readOnly = true)
    public DeductionPreviewView preview(CreateDeductionCommand command) {
        requireFields(command);
        UsableDeductionType type = typeService.requireUsable(command.deductionTypeId());
        Checked checked = check(command);
        DeductionAssignment a = checked.assignment();
        boolean fromCredited = credits.hasCreditOn(a.vacancyApplicationId(), checked.from());
        List<String> notes = new ArrayList<>();
        String until = checked.until() != null ? " until " + PayText.date(checked.until())
                : " until the worker leaves this vacancy";
        if (command.recurring()) {
            notes.add(PayText.inr(command.amount()) + " comes out of each worked day's pay on " + a.vacancyCode()
                    + " from " + PayText.date(checked.from()) + until + ". Days not worked are not charged, and a day "
                    + "the deduction limits cut short is not made up later.");
        } else {
            notes.add(PayText.inr(command.amount()) + " comes out of the worker's pay on " + a.vacancyCode()
                    + ", starting with the first worked day on or after " + PayText.date(checked.from())
                    + ". If the deduction limits let only part of it through on a day, the rest comes out of the next "
                    + "worked days.");
        }
        if (fromCredited) {
            notes.add("Pay for " + PayText.date(checked.from()) + " is already credited, so "
                    + (command.recurring() ? "that day isn't charged: charging starts with the next worked day."
                    : "this comes out of the next worked day's pay."));
        }
        if (type.needsApproval()) {
            notes.add(type.name() + " needs approval by a different admin. Nothing is taken until it is approved"
                    + (command.recurring() ? ", and days credited before the approval are not charged." : "."));
        }
        return new DeductionPreviewView(a.vacancyApplicationId(), a.vacancyCode(), checked.from(), checked.until(),
                type.needsApproval(), fromCredited, notes);
    }

    private WorkerDeduction newDeduction(CreateDeductionCommand command, UsableDeductionType type, Checked checked) {
        DeductionAssignment a = checked.assignment();
        return new WorkerDeduction(a.companyId(), a.workerId(), a.vacancyApplicationId(), type.id(),
                type.needsApproval(), command.amount(), command.recurring(), checked.from(), checked.until(),
                command.requestedByAdminId(), command.reason());
    }

    private static void requireFields(CreateDeductionCommand command) {
        if (command.vacancyApplicationId() == null) {
            throw new ValidationException("vacancyApplicationId is required.");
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

    /** The assignment (404 unknown, 422 ended) and the dates (422 with one field error per problem). */
    private Checked check(CreateDeductionCommand command) {
        DeductionAssignment a = assignments.find(List.of(command.vacancyApplicationId()))
                .get(command.vacancyApplicationId());
        if (a == null) {
            throw new ResourceNotFoundException("Vacancy assignment not found");
        }
        if (!a.active()) {
            throw new BusinessRuleException("This worker's assignment to " + a.vacancyCode()
                    + " has ended, so there is no pay left to deduct from.");
        }
        LocalDate today = LocalDate.now(clock);
        LocalDate from = command.deductFrom() != null ? command.deductFrom()
                : (a.vacancyStartDate().isAfter(today) ? a.vacancyStartDate() : today);
        LocalDate until = command.deductUntil();
        List<ApiError.FieldError> problems = new ArrayList<>();
        if (from.isBefore(today)) {
            problems.add(new ApiError.FieldError("deductFrom", "Pick today (" + PayText.date(today) + ") or later: "
                    + "pay for an earlier day may already be credited. To recover money for an earlier day, start "
                    + "today and name that day in the reason."));
        }
        if (from.isBefore(a.vacancyStartDate())) {
            problems.add(new ApiError.FieldError("deductFrom", a.vacancyCode() + " starts on "
                    + PayText.date(a.vacancyStartDate()) + ". Pick that day or later."));
        }
        if (from.isAfter(a.vacancyEndDate())) {
            problems.add(new ApiError.FieldError("deductFrom", a.vacancyCode() + " ends on "
                    + PayText.date(a.vacancyEndDate()) + ". Pick that day or earlier."));
        }
        if (until != null) {
            if (!command.recurring()) {
                problems.add(new ApiError.FieldError("deductUntil", "Only a recurring deduction has an end date. "
                        + "A one-time deduction is taken until it is fully recovered."));
            } else if (until.isBefore(from)) {
                problems.add(new ApiError.FieldError("deductUntil", "The end date can't be before the start date ("
                        + PayText.date(from) + ")."));
            } else if (until.isAfter(a.vacancyEndDate())) {
                problems.add(new ApiError.FieldError("deductUntil", a.vacancyCode() + " ends on "
                        + PayText.date(a.vacancyEndDate()) + ". Pick that day or earlier, or leave the end date "
                        + "empty to charge until the worker leaves."));
            }
        }
        if (!problems.isEmpty()) {
            throw new BusinessRuleException("The deduction's dates don't fit.", problems);
        }
        return new Checked(a, from, until);
    }

    /** A bulk failure's text: the message, then each field problem. */
    private static String messageOf(ApplicationException e) {
        if (e.getFieldErrors() == null || e.getFieldErrors().isEmpty()) {
            return e.getMessage();
        }
        StringBuilder text = new StringBuilder(e.getMessage());
        e.getFieldErrors().forEach(p -> text.append(' ').append(p.message()));
        return text.toString();
    }

    /** A checked request: its assignment and the dates the deduction gets. */
    private record Checked(DeductionAssignment assignment, LocalDate from, LocalDate until) {
    }

    // ========================================================================================================= stop

    /**
     * Stops a deduction: no credit takes it again; what it already took stays (a one-time deduction's rest is not
     * collected). Allowed while it is pending approval (the request is withdrawn), scheduled or being taken; refused
     * (422) when it is already stopped, rejected, fully recovered, or recurring and past its end date. A reason is
     * required. Waits for a credit that is taking it right now (the row lock).
     */
    @Transactional
    public DeductionView stop(UUID deductionId, UUID stoppingAdminId, String reason) {
        if (reason == null || reason.isBlank()) {
            throw new ValidationException("reason is required.");
        }
        WorkerDeduction deduction = deductions.findByIdForUpdate(deductionId)
                .orElseThrow(() -> new ResourceNotFoundException("Worker deduction not found"));
        if (deduction.isStopped()) {
            throw new BusinessRuleException("This deduction was already stopped on " + date(deduction.getStoppedAt())
                    + ".");
        }
        if (deduction.getApprovalStatus() == DeductionApprovalStatus.REJECTED) {
            throw new BusinessRuleException("A rejected deduction is never taken, so there is nothing to stop.");
        }
        if (deduction.getFullyRecoveredAt() != null) {
            throw new BusinessRuleException("This one-time deduction was fully recovered on "
                    + date(deduction.getFullyRecoveredAt()) + ", so there is nothing left to stop.");
        }
        LocalDate today = LocalDate.now(clock);
        if (deduction.getDeductUntil() != null && deduction.getDeductUntil().isBefore(today)) {
            throw new BusinessRuleException("This recurring deduction already ended on "
                    + PayText.date(deduction.getDeductUntil()) + ".");
        }
        deduction.stop(stoppingAdminId, clock.instant(), reason.strip());
        return toView(deductions.save(deduction));
    }

    // ======================================================================================================= decide

    /**
     * Approves or rejects a {@code PENDING_APPROVAL} deduction (the spec's own maker-checker requirement). Only the
     * deduction's own approval status counts, never its type's current "needs approval" (step 1c decision U1). Refused
     * (422) when it was stopped, is not pending, or {@code decidingAdminId} is the admin who requested it.
     */
    @Transactional
    public DeductionView decide(UUID deductionId, boolean approved, UUID decidingAdminId) {
        WorkerDeduction deduction = deductions.findByIdForUpdate(deductionId)
                .orElseThrow(() -> new ResourceNotFoundException("Worker deduction not found"));
        if (deduction.isStopped()) {
            throw new BusinessRuleException("This deduction was stopped on " + date(deduction.getStoppedAt())
                    + ", so it can't be approved or rejected.");
        }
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
        return toView(deductions.save(deduction));
    }

    // ========================================================================================================= read

    @Transactional(readOnly = true)
    public DeductionView get(UUID id) {
        return toView(deductions.findById(id).orElseThrow(() -> new ResourceNotFoundException("Worker deduction not found")));
    }

    /**
     * The admin list (the spec's "monthly list for admin", usable for every type). Paginated: this table grows without
     * bound. The page's type names, assignments and totals are read in one query each, never one per row.
     */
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
        if (criteria.vacancyApplicationId() != null) {
            predicates.add(DeductionSpecifications.hasAssignmentIdIn(List.of(criteria.vacancyApplicationId())));
        }
        if (criteria.vacancyId() != null) {
            predicates.add(DeductionSpecifications.hasAssignmentIdIn(
                    assignments.assignmentIdsOfVacancy(criteria.vacancyId())));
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
        List<WorkerDeduction> rows = page.getContent();
        Map<UUID, String> names = typeNames.of(rows.stream().map(WorkerDeduction::getDeductionTypeId).toList());
        Map<UUID, DeductionAssignment> assignmentsById = assignments.find(rows.stream()
                .map(WorkerDeduction::getVacancyApplicationId).filter(Objects::nonNull).toList());
        Map<UUID, BigDecimal> taken = takenSoFar(rows.stream().map(WorkerDeduction::getId).toList());
        return PageResponse.from(page.map(d -> toView(d, names.get(d.getDeductionTypeId()),
                assignmentsById.get(d.getVacancyApplicationId()), taken.getOrDefault(d.getId(), BigDecimal.ZERO))));
    }

    private DeductionView toView(WorkerDeduction d) {
        DeductionAssignment a = d.getVacancyApplicationId() == null ? null
                : assignments.find(List.of(d.getVacancyApplicationId())).get(d.getVacancyApplicationId());
        return toView(d, typeNames.of(List.of(d.getDeductionTypeId())).get(d.getDeductionTypeId()), a,
                takenSoFar(List.of(d.getId())).getOrDefault(d.getId(), BigDecimal.ZERO));
    }

    private Map<UUID, BigDecimal> takenSoFar(List<UUID> deductionIds) {
        if (deductionIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, BigDecimal> taken = new HashMap<>();
        for (PayrollCreditDeductionRepository.DeductionTaken row : lines.sumTakenByDeduction(deductionIds)) {
            taken.put(row.getDeductionId(), row.getTaken());
        }
        return taken;
    }

    private DeductionView toView(WorkerDeduction d, String typeName, DeductionAssignment a, BigDecimal taken) {
        BigDecimal remaining = d.isRecurring() ? null : d.getAmount().subtract(taken).max(BigDecimal.ZERO);
        return new DeductionView(d.getId(), d.getCompanyId(), d.getWorkerId(), d.getVacancyApplicationId(),
                a == null ? null : a.vacancyId(), a == null ? null : a.vacancyCode(), d.getDeductionTypeId(), typeName,
                d.getAmount(), d.isRecurring(), d.getDeductFrom(), d.getDeductUntil(),
                statusOf(d, a, LocalDate.now(clock)), taken, remaining, d.getApprovalStatus(),
                d.getRequestedByAdminId(), d.getDecidedByAdminId(), d.getDecidedAt(), d.getFullyRecoveredAt(),
                d.getStoppedAt(), d.getStoppedByAdminId(), d.getStopReason(), d.getReason(), d.getCreatedAt());
    }

    /**
     * Where a deduction stands on {@code today} ({@link DeductionStatus}). Rejected, stopped and pending come first;
     * then a one-time deduction is recovered, not recovered (its assignment ended first), scheduled or active, and a
     * recurring one is ended (past its end date, or its assignment ended), scheduled or active. A missing assignment
     * counts as ended.
     */
    static DeductionStatus statusOf(WorkerDeduction d, DeductionAssignment a, LocalDate today) {
        if (d.getApprovalStatus() == DeductionApprovalStatus.REJECTED) {
            return DeductionStatus.REJECTED;
        }
        if (d.isStopped()) {
            return DeductionStatus.STOPPED;
        }
        if (d.getApprovalStatus() == DeductionApprovalStatus.PENDING_APPROVAL) {
            return DeductionStatus.PENDING_APPROVAL;
        }
        boolean assignmentActive = a != null && a.active();
        if (!d.isRecurring()) {
            if (d.getFullyRecoveredAt() != null) {
                return DeductionStatus.RECOVERED;
            }
            if (!assignmentActive) {
                return DeductionStatus.NOT_RECOVERED;
            }
        } else if (!assignmentActive || (d.getDeductUntil() != null && d.getDeductUntil().isBefore(today))) {
            return DeductionStatus.ENDED;
        }
        return today.isBefore(d.getDeductFrom()) ? DeductionStatus.SCHEDULED : DeductionStatus.ACTIVE;
    }

    private String date(Instant instant) {
        return PayText.date(instant.atZone(clock.getZone()).toLocalDate());
    }
}
