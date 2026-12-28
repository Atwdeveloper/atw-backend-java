package in.anytimework.atwbackend.partner.application;

import in.anytimework.atwbackend.identity.application.lookup.AdminActorLookupService;
import in.anytimework.atwbackend.partner.domain.Partner;
import in.anytimework.atwbackend.partner.domain.PartnerCommissionRule;
import in.anytimework.atwbackend.partner.domain.PartnerCommissionRuleRepository;
import in.anytimework.atwbackend.partner.domain.PartnerRepository;
import in.anytimework.atwbackend.partner.domain.PartnerRuleAssignment;
import in.anytimework.atwbackend.partner.domain.PartnerRuleAssignmentRepository;
import in.anytimework.atwbackend.partner.domain.PartnerRuleCount;
import in.anytimework.atwbackend.partner.domain.PartnerStatus;
import in.anytimework.atwbackend.shared.api.BulkActionFailure;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ConflictException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import in.anytimework.atwbackend.shared.kernel.ActorRefs;
import in.anytimework.atwbackend.shared.security.jwt.CurrentAdmin;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * Which commission rule each partner is on, and when that changes (spec 12.7 "change a partner's rule").
 *
 * <p><strong>How "the rule on a date" works:</strong> every assignment has an {@code effectiveFrom} date. The
 * partner's rule on day D is the ACTIVE assignment with the latest {@code effectiveFrom} that is still on or
 * before D. Example - assignments "Standard from 1 Jan" and "Gold from 1 Mar": on 15 Feb the partner is on
 * Standard, on 1 Mar and after on Gold. Nothing has to run at midnight; the dates alone decide.</p>
 *
 * <p>Rules for changes (all Super-Admin-only at the controller, because they change how much money a partner
 * earns):</p>
 * <ul>
 *   <li>Changes are always for a FUTURE date (tomorrow or later): days that already started are never
 *       re-priced, so commission already earned stays explainable.</li>
 *   <li>Only an ACTIVE rule can be assigned.</li>
 *   <li>One change per partner per date; a change that has not started yet can be cancelled.</li>
 *   <li>A reason is always required - it is the audit trail for a money decision.</li>
 * </ul>
 *
 * <p>"Apply to all existing partners" ({@link #applyToPartners}) is the "old partners" scope of spec 12.7; the
 * "new partners" scope is simply making the rule the default ({@code PartnerCommissionRuleService.makeDefault}).
 * {@link #previewImpact} shows the effect first, without writing anything.</p>
 */
@Service
public class PartnerRuleAssignmentService {

    private static final String TERMINATED = PartnerStatus.TERMINATED.name();

    private final PartnerRepository partners;
    private final PartnerRuleAssignmentRepository assignments;
    private final PartnerCommissionRuleRepository rules;
    private final CurrentAdmin currentAdmin;
    private final AdminActorLookupService adminActorLookup;
    private final Clock clock;
    private final TransactionTemplate requiresNewTransaction;

    PartnerRuleAssignmentService(PartnerRepository partners, PartnerRuleAssignmentRepository assignments,
                                 PartnerCommissionRuleRepository rules, CurrentAdmin currentAdmin,
                                 AdminActorLookupService adminActorLookup, Clock clock,
                                 PlatformTransactionManager transactionManager) {
        this.partners = partners;
        this.assignments = assignments;
        this.rules = rules;
        this.currentAdmin = currentAdmin;
        this.adminActorLookup = adminActorLookup;
        this.clock = clock;
        this.requiresNewTransaction = new TransactionTemplate(transactionManager);
        this.requiresNewTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** The partner's whole rule timeline, newest start date first, each entry with its state as of today. */
    @Transactional(readOnly = true)
    public List<PartnerRuleAssignmentView> list(UUID partnerId) {
        PartnerChecks.requireExists(partners, partnerId);
        return toViews(assignments.findByPartnerIdOrderByEffectiveFromDescCreatedAtDesc(partnerId));
    }

    /**
     * Schedules a rule change for one partner.
     *
     * @throws ValidationException   (400) date not in the future, or unknown rule
     * @throws BusinessRuleException (422) rule INACTIVE, partner TERMINATED, or already on this rule on that date
     * @throws ConflictException     (409) the partner already has a change starting on that date
     */
    @Transactional
    public PartnerRuleAssignmentView assign(UUID partnerId, AssignPartnerRuleCommand command) {
        PartnerChecks.lockEditable(partners, partnerId);
        LocalDate effectiveFrom = command.effectiveFrom();
        requireFutureDate(effectiveFrom);
        PartnerCommissionRule rule = requireAssignableRule(command.commissionRuleId(),
                () -> new ValidationException("Unknown commission rule."));
        if (assignments.findByPartnerIdAndStatusAndEffectiveFrom(partnerId, ActiveStatus.ACTIVE, effectiveFrom).isPresent()) {
            throw new ConflictException("This partner already has a commission rule change starting on "
                    + effectiveFrom + ". Cancel that change first.");
        }
        if (rule.getId().equals(ruleOn(partnerId, effectiveFrom))) {
            throw new BusinessRuleException("The partner is already on this commission rule on " + effectiveFrom + ".");
        }
        PartnerRuleAssignment saved = assignments.saveAndFlush(new PartnerRuleAssignment(partnerId, rule.getId(),
                effectiveFrom, command.reason().strip(), currentAdmin.id().orElse(null)));
        return toViews(List.of(saved)).getFirst();
    }

    /**
     * Cancels a change that has not started yet. Changes that already started cannot be cancelled - schedule a
     * new change instead. The registration assignment always started on the registration day, so a partner can
     * never be left without a rule.
     */
    @Transactional
    public PartnerRuleAssignmentView cancel(UUID partnerId, UUID assignmentId, String reason) {
        PartnerChecks.lockEditable(partners, partnerId);
        PartnerRuleAssignment assignment = assignments.findByIdAndPartnerId(assignmentId, partnerId)
                .orElseThrow(() -> new ResourceNotFoundException("Commission rule assignment not found"));
        if (assignment.getStatus() != ActiveStatus.ACTIVE) {
            throw new BusinessRuleException("This commission rule change is already cancelled.");
        }
        if (!assignment.getEffectiveFrom().isAfter(today())) {
            throw new BusinessRuleException("Only a change that has not started yet can be cancelled.");
        }
        assignment.cancel(reason.strip(), currentAdmin.id().orElse(null), clock.instant());
        return toViews(List.of(assignments.saveAndFlush(assignment))).getFirst();
    }

    /**
     * Dry run of {@link #applyToPartners}: how many partners would move, how many are already on the rule, and
     * how many would be skipped - computed with two aggregate queries inside PostgreSQL. Nothing is written.
     */
    @Transactional(readOnly = true)
    public PartnerRuleImpactView previewImpact(UUID ruleId, LocalDate effectiveFrom) {
        requireFutureDate(effectiveFrom);
        requireAssignableRule(ruleId, () -> new ResourceNotFoundException("Commission rule not found"));
        long eligible = partners.countByStatusNot(PartnerStatus.TERMINATED);
        List<PartnerRuleCount> counts = assignments.countPartnersByRuleOn(effectiveFrom, TERMINATED);
        long alreadyOnRule = counts.stream().filter(c -> c.getRuleId().equals(ruleId))
                .mapToLong(PartnerRuleCount::getPartnerCount).sum();
        long sameDateConflicts = assignments.countSameDateConflicts(effectiveFrom, ruleId, TERMINATED);
        Map<UUID, String> ruleNames = ruleNames(counts.stream().map(PartnerRuleCount::getRuleId).collect(Collectors.toSet()));
        List<PartnerRuleImpactView.CurrentRuleCount> breakdown = counts.stream()
                .map(c -> new PartnerRuleImpactView.CurrentRuleCount(c.getRuleId(), ruleNames.get(c.getRuleId()),
                        c.getPartnerCount()))
                .sorted(Comparator.comparingLong(PartnerRuleImpactView.CurrentRuleCount::partnerCount).reversed())
                .toList();
        return new PartnerRuleImpactView(ruleId, effectiveFrom, eligible,
                Math.max(0, eligible - alreadyOnRule - sameDateConflicts), alreadyOnRule, sameDateConflicts, breakdown);
    }

    /**
     * Schedules this rule from {@code effectiveFrom} for every partner that is not TERMINATED.
     *
     * <p>Each partner is handled in its OWN small transaction (lock, re-check, insert), so one problem never
     * undoes the others and no lock is held for the whole run. Partners already on the rule, or with a different
     * change on exactly that date, are skipped and counted. Running it again is safe: everyone already done is
     * simply counted as "already on rule".</p>
     *
     * <p>Deliberately NOT {@code @Transactional} - the per-partner transactions are opened explicitly. The rule's
     * status is checked once at the start. Known limit: this runs inside the HTTP request, which is fine for
     * hundreds of partners; with many thousands it should become a background job.</p>
     */
    public PartnerRuleApplyResult applyToPartners(UUID ruleId, LocalDate effectiveFrom, String reason) {
        requireFutureDate(effectiveFrom);
        requireAssignableRule(ruleId, () -> new ResourceNotFoundException("Commission rule not found"));
        UUID adminId = currentAdmin.id().orElse(null);
        String cleanReason = reason.strip();
        List<UUID> partnerIds = partners.findIdsByStatusNot(PartnerStatus.TERMINATED);

        int assigned = 0;
        int alreadyOnRule = 0;
        int sameDateConflicts = 0;
        int terminated = 0;
        List<BulkActionFailure> failures = new ArrayList<>();
        for (UUID partnerId : partnerIds) {
            try {
                ApplyOutcome outcome = requiresNewTransaction.execute(status ->
                        applyToOne(partnerId, ruleId, effectiveFrom, cleanReason, adminId));
                switch (outcome) {
                    case ASSIGNED -> assigned++;
                    case ALREADY_ON_RULE -> alreadyOnRule++;
                    case SAME_DATE_CONFLICT -> sameDateConflicts++;
                    case TERMINATED -> terminated++;
                    case null -> failures.add(new BulkActionFailure(partnerId, "No result"));
                }
            } catch (ResourceNotFoundException e) {
                failures.add(new BulkActionFailure(partnerId, "Not found"));
            } catch (DataIntegrityViolationException | ObjectOptimisticLockingFailureException e) {
                failures.add(new BulkActionFailure(partnerId,
                        "Another change for this partner was saved at the same moment - run again to include this partner."));
            }
        }
        return new PartnerRuleApplyResult(ruleId, effectiveFrom, partnerIds.size(), assigned, alreadyOnRule,
                sameDateConflicts, terminated, failures);
    }

    private ApplyOutcome applyToOne(UUID partnerId, UUID ruleId, LocalDate effectiveFrom, String reason, UUID adminId) {
        Partner partner = PartnerChecks.lock(partners, partnerId);
        if (partner.getStatus() == PartnerStatus.TERMINATED) {
            return ApplyOutcome.TERMINATED;
        }
        Optional<PartnerRuleAssignment> sameDate =
                assignments.findByPartnerIdAndStatusAndEffectiveFrom(partnerId, ActiveStatus.ACTIVE, effectiveFrom);
        if (sameDate.isPresent()) {
            return sameDate.get().getCommissionRuleId().equals(ruleId)
                    ? ApplyOutcome.ALREADY_ON_RULE : ApplyOutcome.SAME_DATE_CONFLICT;
        }
        if (ruleId.equals(ruleOn(partnerId, effectiveFrom))) {
            return ApplyOutcome.ALREADY_ON_RULE;
        }
        assignments.saveAndFlush(new PartnerRuleAssignment(partnerId, ruleId, effectiveFrom, reason, adminId));
        return ApplyOutcome.ASSIGNED;
    }

    /** The rule the partner is on at {@code date}, or null if none. */
    private UUID ruleOn(UUID partnerId, LocalDate date) {
        return assignments.findFirstByPartnerIdAndStatusAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
                        partnerId, ActiveStatus.ACTIVE, date)
                .map(PartnerRuleAssignment::getCommissionRuleId)
                .orElse(null);
    }

    private void requireFutureDate(LocalDate effectiveFrom) {
        if (!effectiveFrom.isAfter(today())) {
            throw new ValidationException("effectiveFrom must be a future date (tomorrow or later) - a rule change "
                    + "never applies to days that have already started.");
        }
    }

    private PartnerCommissionRule requireAssignableRule(UUID ruleId, Supplier<RuntimeException> notFound) {
        PartnerCommissionRule rule = rules.findById(ruleId).orElseThrow(notFound);
        if (rule.getStatus() != ActiveStatus.ACTIVE) {
            throw new BusinessRuleException("Only an ACTIVE commission rule can be assigned to partners.");
        }
        return rule;
    }

    private LocalDate today() {
        return LocalDate.now(clock);
    }

    /**
     * Views with their state as of today. {@code rows} must be all of ONE partner's assignments for CURRENT/PAST
     * to be exact; for a single just-created or just-cancelled row the state is UPCOMING or CANCELLED anyway.
     */
    private List<PartnerRuleAssignmentView> toViews(List<PartnerRuleAssignment> rows) {
        LocalDate today = today();
        UUID currentId = rows.stream()
                .filter(a -> a.getStatus() == ActiveStatus.ACTIVE && !a.getEffectiveFrom().isAfter(today))
                .max(Comparator.comparing(PartnerRuleAssignment::getEffectiveFrom))
                .map(PartnerRuleAssignment::getId)
                .orElse(null);
        Map<UUID, String> ruleNames = ruleNames(rows.stream().map(PartnerRuleAssignment::getCommissionRuleId)
                .collect(Collectors.toSet()));
        Set<UUID> adminIds = new HashSet<>();
        for (PartnerRuleAssignment row : rows) {
            if (row.getAssignedByAdminId() != null) {
                adminIds.add(row.getAssignedByAdminId());
            }
            if (row.getCancelledByAdminId() != null) {
                adminIds.add(row.getCancelledByAdminId());
            }
        }
        Map<UUID, String> adminNames = adminActorLookup.findNames(adminIds);
        return rows.stream().map(a -> new PartnerRuleAssignmentView(a.getId(), a.getCommissionRuleId(),
                ruleNames.get(a.getCommissionRuleId()), a.getEffectiveFrom(), stateOf(a, today, currentId),
                a.getReason(), ActorRefs.fromAdminId(a.getAssignedByAdminId(), adminNames), a.getCreatedAt(),
                a.getCancelledAt(),
                a.getCancelledAt() == null ? null : ActorRefs.fromAdminId(a.getCancelledByAdminId(), adminNames),
                a.getCancelReason())).toList();
    }

    private static PartnerRuleAssignmentState stateOf(PartnerRuleAssignment assignment, LocalDate today, UUID currentId) {
        if (assignment.getStatus() != ActiveStatus.ACTIVE) {
            return PartnerRuleAssignmentState.CANCELLED;
        }
        if (assignment.getEffectiveFrom().isAfter(today)) {
            return PartnerRuleAssignmentState.UPCOMING;
        }
        return assignment.getId().equals(currentId) ? PartnerRuleAssignmentState.CURRENT : PartnerRuleAssignmentState.PAST;
    }

    private Map<UUID, String> ruleNames(Set<UUID> ruleIds) {
        if (ruleIds.isEmpty()) {
            return Map.of();
        }
        return rules.findAllById(ruleIds).stream()
                .collect(Collectors.toMap(PartnerCommissionRule::getId, PartnerCommissionRule::getName));
    }

    private enum ApplyOutcome {
        ASSIGNED,
        ALREADY_ON_RULE,
        SAME_DATE_CONFLICT,
        TERMINATED
    }
}
