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
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

/**
 * A company-side worker deduction (governing spec Sec 5.6) of one deduction type (Food, Accommodation, Travel,
 * Custom… the {@code deduction_type} list since V71), taken from the pay of ONE vacancy assignment (since V96, plan
 * §18 AX): payroll reads it only when it credits that assignment, never the worker's other assignments.
 * {@code companyId}/{@code workerId} are the assignment's company and worker, copied when the deduction is made and
 * kept for filtering; like every cross-module reference here they are plain UUIDs, no JPA relationship.
 *
 * <ul>
 *   <li><b>One-time</b> ({@code recurring = false}): {@link #amount} comes out of the assignment's first credits dated
 *       on or after {@link #deductFrom}. When the walls (at most 50% of the day's wages, never below the minimum wage)
 *       let only part of it through, the rest comes out of the next credits: it is carried forward until the lines it
 *       has on the worker's credits (FORFEITED ones not counted) add up to the amount, and then
 *       {@link #fullyRecoveredAt} is set.</li>
 *   <li><b>Recurring</b>: {@link #amount} comes out of each worked day credited from {@link #deductFrom} to
 *       {@link #deductUntil} (empty: until the worker leaves the vacancy). A day the walls cut is not made up later, and
 *       a day not worked is not charged.</li>
 * </ul>
 *
 * <p>Nothing is ever taken while the deduction is {@code PENDING_APPROVAL} or {@code REJECTED}, nor after it is
 * stopped ({@link #stop}). What has been taken so far is never stored here: it is the sum of the deduction's
 * {@code payroll_credit_deduction} lines, so it can't drift from the credits.</p>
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
     * The vacancy assignment whose pay this deduction comes out of (since V96). Never null for a deduction made since
     * then; null only on a legacy row the V96 upgrade could not link, which it stopped
     * ({@code chk_worker_deduction_assignment_or_stopped}).
     */
    @Column(name = "vacancy_application_id")
    private UUID vacancyApplicationId;

    /** The {@code deduction_type} row (same module; a plain id like every other reference in this entity). */
    @Column(name = "deduction_type_id", nullable = false)
    private UUID deductionTypeId;

    /** One-time: the whole amount to recover. Recurring: the amount charged on each worked day. */
    @Column(name = "amount", nullable = false, precision = 10, scale = 2)
    private BigDecimal amount;

    @Column(name = "recurring", nullable = false)
    private boolean recurring;

    /** One-time: the first credit date it may come out of. Recurring: the first day charged. */
    @Column(name = "deduct_from", nullable = false)
    private LocalDate deductFrom;

    /** Recurring only: the last day charged; {@code null} = until the worker leaves the vacancy. */
    @Column(name = "deduct_until")
    private LocalDate deductUntil;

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
     * One-time only: when the lines on the worker's credits reached {@link #amount}. Set (and, after a forfeit, cleared)
     * only by {@link WorkerDeductionRepository}'s updates, under the assignment's credit lock; this entity has no setter
     * for it. Always {@code null} for a recurring deduction ({@code chk_worker_deduction_recovered_only_one_time}).
     */
    @Column(name = "fully_recovered_at")
    private Instant fullyRecoveredAt;

    @Column(name = "stopped_at")
    private Instant stoppedAt;

    @Column(name = "stopped_by_admin_id")
    private UUID stoppedByAdminId;

    @Column(name = "stop_reason", length = 500)
    private String stopReason;

    @Column(name = "reason", length = 500)
    private String reason;

    protected WorkerDeduction() {
        // required by JPA
    }

    /**
     * A new deduction. The service checks the dates against the assignment and today; this constructor only refuses
     * what can never be right whatever the context.
     *
     * @param needsApproval the type's "needs approval" at this moment. It is fixed here as the approval status and
     *                      never re-read (step 1c decision U1): changing the type later never strands a pending
     *                      deduction or unlocks one that skipped approval.
     */
    public WorkerDeduction(UUID companyId, UUID workerId, UUID vacancyApplicationId, UUID deductionTypeId,
                           boolean needsApproval, BigDecimal amount, boolean recurring, LocalDate deductFrom,
                           LocalDate deductUntil, UUID requestedByAdminId, String reason) {
        this.companyId = Objects.requireNonNull(companyId, "companyId");
        this.workerId = Objects.requireNonNull(workerId, "workerId");
        this.vacancyApplicationId = Objects.requireNonNull(vacancyApplicationId, "vacancyApplicationId");
        this.deductionTypeId = Objects.requireNonNull(deductionTypeId, "deductionTypeId");
        this.amount = Objects.requireNonNull(amount, "amount");
        this.recurring = recurring;
        this.deductFrom = Objects.requireNonNull(deductFrom, "deductFrom");
        if (deductUntil != null && (!recurring || deductUntil.isBefore(deductFrom))) {
            throw new IllegalArgumentException("An end date belongs to a recurring deduction only, on or after its start");
        }
        this.deductUntil = deductUntil;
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

    /** Stops the deduction: no credit takes it any more; what it already took stays. The service checks it may stop. */
    public void stop(UUID stoppedByAdminId, Instant stoppedAt, String stopReason) {
        if (this.stoppedAt != null) {
            throw new IllegalStateException("Deduction " + getId() + " is already stopped");
        }
        this.stoppedAt = Objects.requireNonNull(stoppedAt, "stoppedAt");
        this.stoppedByAdminId = stoppedByAdminId;
        this.stopReason = Objects.requireNonNull(stopReason, "stopReason");
    }

    /** Whether this deduction was stopped (by an admin, or by the V96 upgrade). */
    public boolean isStopped() {
        return stoppedAt != null;
    }
}
