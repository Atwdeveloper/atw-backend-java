package in.anytimework.atwbackend.attendance.leave.domain;

import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * One worker's Earned-Leave day balance AT ONE COMPANY - EL days live at the company (not portable; a
 * worker starting at a new company starts a fresh balance there), while EL MONEY (once earned) travels
 * with the worker and is paid out when they eventually leave that company with EL days still unused,
 * valued at that company's pay rate at the time - a payroll-engine concern, not modeled on this entity.
 *
 * <p>This module is NOT responsible for the accrual RATE/schedule (how EL days accumulate over time) -
 * that is a later, payroll-engine-adjacent phase. This entity only tracks the balance itself:
 * {@link #availableDays} (read) and {@link #consume} (write, drawn down by an approved/silently-approved
 * leave day - see {@code LeaveApplicationService}), plus {@link #setAccruedDays}, an interim admin-facing
 * stand-in for the real accrual engine (see {@code WorkerElBalanceService}'s own Javadoc).</p>
 *
 * <p>{@code workerId}/{@code companyId} are plain UUIDs into the {@code worker}/{@code company} modules -
 * never a JPA relationship, this codebase's standing cross-module-reference convention (mirrors {@code
 * vacancy.domain.VacancyApplication}'s identical choice for the same two modules).</p>
 */
@Getter
@Entity
@Table(name = "worker_el_balance")
public class WorkerElBalance extends BaseEntity {

    @Column(name = "worker_id", nullable = false)
    private UUID workerId;

    @Column(name = "company_id", nullable = false)
    private UUID companyId;

    @Column(name = "el_days_accrued", nullable = false, precision = 6, scale = 2)
    private BigDecimal elDaysAccrued;

    @Column(name = "el_days_used", nullable = false, precision = 6, scale = 2)
    private BigDecimal elDaysUsed;

    protected WorkerElBalance() {
        // required by JPA
    }

    /** A fresh balance - always starts zero/zero; {@link #setAccruedDays}/{@link #consume} are the only mutators. */
    public WorkerElBalance(UUID workerId, UUID companyId) {
        this.workerId = workerId;
        this.companyId = companyId;
        this.elDaysAccrued = BigDecimal.ZERO;
        this.elDaysUsed = BigDecimal.ZERO;
    }

    /** Accrued minus used - what remains available to cover a future leave day. */
    public BigDecimal availableDays() {
        return elDaysAccrued.subtract(elDaysUsed);
    }

    /**
     * Draws down {@code days} of balance - self-validates ("never use more than accrued") the same way
     * {@code vacancy.domain.Vacancy#incrementHeadcountFilled} does, for the identical reason: this bound
     * is a self-contained invariant of this entity's own two fields, not dependent on external context.
     * {@code LeaveApplicationService} is expected to have already verified {@link #availableDays()} covers
     * {@code days} under a pessimistic row lock before calling this - this check is a defense-in-depth
     * backstop (also mirrored by the DB CHECK {@code chk_worker_el_balance_used_not_above_accrued}), not
     * the primary guard.
     */
    public void consume(BigDecimal days) {
        BigDecimal newUsed = this.elDaysUsed.add(days);
        if (newUsed.compareTo(this.elDaysAccrued) > 0) {
            throw new IllegalStateException("Cannot consume " + days + " EL day(s) for worker " + workerId
                    + " at company " + companyId + ": only " + availableDays() + " available.");
        }
        this.elDaysUsed = newUsed;
    }

    /**
     * Gives back {@code days} drawn before (payroll redesign step 2f, plan §18 AY-6: a leave day that became a festival is
     * paid as the festival, so its Earned Leave returns to the balance). Never below zero used.
     */
    public void giveBack(BigDecimal days) {
        BigDecimal newUsed = this.elDaysUsed.subtract(days);
        if (newUsed.signum() < 0) {
            throw new IllegalStateException("Cannot give back " + days + " EL day(s) for worker " + workerId
                    + " at company " + companyId + ": only " + elDaysUsed + " used.");
        }
        this.elDaysUsed = newUsed;
    }

    /**
     * Sets the accrued balance DIRECTLY - an interim admin-facing stand-in for the real accrual engine
     * (not yet built; see this class's own Javadoc). Never goes below {@link #elDaysUsed} - self-validated
     * for the same "self-contained invariant" reason as {@link #consume}, backstopped by the same DB CHECK.
     */
    public void setAccruedDays(BigDecimal elDaysAccrued) {
        if (elDaysAccrued.compareTo(this.elDaysUsed) < 0) {
            throw new IllegalStateException("Cannot set accrued EL days (" + elDaysAccrued + ") below already-used days ("
                    + this.elDaysUsed + ") for worker " + workerId + " at company " + companyId + ".");
        }
        this.elDaysAccrued = elDaysAccrued;
    }
}
