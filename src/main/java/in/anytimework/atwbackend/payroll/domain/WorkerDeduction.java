package in.anytimework.atwbackend.payroll.domain;

import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * A company-side worker deduction (governing spec Sec 5.6) of one deduction type (Food, Accommodation, Travel,
 * Custom… the {@code deduction_type} list since V71), applied against one worker's pay at one company, either as a single
 * ONE-TIME occurrence or RECURRING (applied again every day the worker has an attendance-driven payroll
 * credit, until it stops mattering - see below). {@code companyId}/{@code workerId} are plain UUIDs, no
 * JPA relationship - this codebase's standing cross-module-reference convention (company/worker are
 * different modules); {@code vacancyApplicationId} is the same, but additionally nullable and read by
 * NOTHING in this module's own business logic (see its own field Javadoc).
 *
 * <p><strong>Deliberately NO "is this recurring deduction still active" lifecycle/state machine.</strong> A
 * recurring deduction naturally stops mattering the moment {@code
 * in.anytimework.atwbackend.payroll.application.lookup.DeductionLookupService} has no more attendance-driven
 * payroll credits to apply it against: the worker's assignment ending (removal/auto-exit/vacancy-ended -
 * see {@code VacancyApplication}'s own class Javadoc) means no more credits are ever generated for that
 * worker+company pair, which means no more occasions this row is ever read for again. Tracking a separate
 * "stopped" flag here would duplicate a fact the vacancy module's own assignment lifecycle already owns, for
 * no behavioral benefit - a deliberate simplification, not a missing feature. Do not "fix" this by adding
 * one.</p>
 */
@Getter
@Entity
@Table(name = "worker_deduction")
public class WorkerDeduction extends BaseEntity {

    @Column(name = "company_id", nullable = false)
    private UUID companyId;

    @Column(name = "worker_id", nullable = false)
    private UUID workerId;

    /**
     * Set only when this row was created via the "whole vacancy" bulk-selection convenience (one deduction
     * row per currently-assigned worker). For audit/display ONLY - never read by {@code
     * DeductionLookupService}'s own per-credit logic, which only ever cares about {@link #workerId} +
     * {@link #companyId} (see this class's own Javadoc on why no "stops on exit" state machine exists).
     */
    @Column(name = "vacancy_application_id")
    private UUID vacancyApplicationId;

    /** The {@code deduction_type} row (same module; a plain id like every other reference in this entity). */
    @Column(name = "deduction_type_id", nullable = false)
    private UUID deductionTypeId;

    /** The per-OCCURRENCE rupee amount - charged once (ONE_TIME) or once per eligible attended day (RECURRING). */
    @Column(name = "amount", nullable = false, precision = 10, scale = 2)
    private BigDecimal amount;

    @Column(name = "recurring", nullable = false)
    private boolean recurring;

    @Enumerated(EnumType.STRING)
    @Column(name = "approval_status", nullable = false, length = 20)
    private DeductionApprovalStatus approvalStatus;

    @Column(name = "requested_by_admin_id", nullable = false)
    private UUID requestedByAdminId;

    @Column(name = "decided_by_admin_id")
    private UUID decidedByAdminId;

    @Column(name = "decided_at")
    private Instant decidedAt;

    /**
     * Only ever meaningful for a ONE-TIME ({@link #recurring} {@code == false}) deduction - set the moment
     * the payroll engine's sweep consumes it against one specific day's credit, so it is never applied a
     * second time. Always {@code null} for a RECURRING deduction (it has no "already used" concept - see
     * {@code chk_worker_deduction_applied_at_only_one_time}, V55).
     */
    @Column(name = "applied_at")
    private Instant appliedAt;

    @Column(name = "reason", length = 500)
    private String reason;

    protected WorkerDeduction() {
        // required by JPA
    }

    /**
     * @param needsApproval the type's "needs approval" at this moment. It is fixed here as the approval status and
     *                      never re-read (step 1c decision U1): changing the type later never strands a pending
     *                      deduction or unlocks one that skipped approval.
     */
    public WorkerDeduction(UUID companyId, UUID workerId, UUID vacancyApplicationId, UUID deductionTypeId,
                           boolean needsApproval, BigDecimal amount, boolean recurring, UUID requestedByAdminId,
                           String reason) {
        this.companyId = companyId;
        this.workerId = workerId;
        this.vacancyApplicationId = vacancyApplicationId;
        this.deductionTypeId = deductionTypeId;
        this.amount = amount;
        this.recurring = recurring;
        this.requestedByAdminId = requestedByAdminId;
        this.reason = reason;
        // Maker-checker only for types that need approval (seeded: Custom). Food/Accommodation/Travel are usable
        // immediately, per the spec's own "No worker consent step" and silence on approval for these three.
        this.approvalStatus = needsApproval
                ? DeductionApprovalStatus.PENDING_APPROVAL
                : DeductionApprovalStatus.NOT_REQUIRED;
    }

    /** A dumb setter: the service ({@code DeductionService}) is responsible for every validation (pending-only, different-admin). */
    public void approve(UUID decidedByAdminId, Instant decidedAt) {
        this.approvalStatus = DeductionApprovalStatus.APPROVED;
        this.decidedByAdminId = decidedByAdminId;
        this.decidedAt = decidedAt;
    }

    /** A dumb setter - see {@link #approve}'s own Javadoc. */
    public void reject(UUID decidedByAdminId, Instant decidedAt) {
        this.approvalStatus = DeductionApprovalStatus.REJECTED;
        this.decidedByAdminId = decidedByAdminId;
        this.decidedAt = decidedAt;
    }

    /** Marks a ONE-TIME deduction as consumed by one specific payroll credit - see {@link #appliedAt}'s own Javadoc. Never called for a RECURRING row. */
    public void markApplied(Instant appliedAt) {
        this.appliedAt = appliedAt;
    }
}
