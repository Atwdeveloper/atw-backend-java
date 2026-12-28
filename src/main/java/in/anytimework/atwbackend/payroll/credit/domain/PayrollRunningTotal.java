package in.anytimework.atwbackend.payroll.credit.domain;

import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

/**
 * What a worker has already paid in one month on one statutory row that has a monthly wage ceiling (plan §9.5;
 * spec §3.3: "caps are applied at worker level across all companies"). Today only Employee PF has a ceiling. The
 * engine caps a credit's amount at {@code ceiling × rate ÷ 100 − amountUsed}; the credit then adds its own amount.
 * {@code baseUsed} is kept for information (the wages the row was worked out on).
 *
 * <p>Rows are created on first use ({@link PayrollRunningTotalRepository#insertIfMissing}) and locked
 * ({@code SELECT ... FOR UPDATE}) by every credit that reads them, so two credits of the same worker and month (two
 * assignments, two sweeps) wait for each other instead of both using the same headroom.</p>
 *
 * <p>A new credit only ever adds ({@link #add}). A correction credit (plan §18 AS) may lower the month too
 * ({@link #applyCorrection}), but never below zero: both values stay at zero or more (a CHECK holds it).</p>
 */
@Getter
@Entity
@Table(name = "payroll_running_total")
public class PayrollRunningTotal extends BaseEntity {

    @Column(name = "worker_id", nullable = false, updatable = false)
    private UUID workerId;

    /** Always the 1st of the month. */
    @Column(name = "period_month", nullable = false, updatable = false)
    private LocalDate periodMonth;

    @Column(name = "statutory_component_id", nullable = false, updatable = false)
    private UUID statutoryComponentId;

    @Column(name = "base_used", nullable = false, precision = 14, scale = 6)
    private BigDecimal baseUsed;

    @Column(name = "amount_used", nullable = false, precision = 14, scale = 6)
    private BigDecimal amountUsed;

    protected PayrollRunningTotal() {
        // required by JPA
    }

    /** Adds one credit's line to the month (both values are never negative). */
    public void add(BigDecimal base, BigDecimal amount) {
        Objects.requireNonNull(base, "base");
        Objects.requireNonNull(amount, "amount");
        if (base.signum() < 0 || amount.signum() < 0) {
            throw new IllegalArgumentException("A running total only grows");
        }
        this.baseUsed = baseUsed.add(base);
        this.amountUsed = amountUsed.add(amount);
    }

    /**
     * Applies one correction line to the month (plan §18 AS): adds its base change and its amount change, either sign.
     * An increase is added in full (the correction engine has already cut it to the month's headroom). A decrease is
     * taken off, but a total never goes below zero: it stops at zero, and the part that could not be taken off is
     * returned so the caller can record it. That part can only appear when the month holds less than the correction
     * takes back, for example a refund for a day that was counted in another month's total.
     *
     * <p>Call it only on a row locked for this transaction ({@code RunningTotals.lock}), like {@link #add}.</p>
     *
     * @param baseDelta   the change in wages the row is worked out on
     * @param amountDelta the change in the amount the row took
     * @return what could not be taken off: zero for both when everything fit
     * @throws NullPointerException when a change is missing (its name is the message)
     */
    public Shortfall applyCorrection(BigDecimal baseDelta, BigDecimal amountDelta) {
        Objects.requireNonNull(baseDelta, "baseDelta");
        Objects.requireNonNull(amountDelta, "amountDelta");
        BigDecimal base = baseUsed.add(baseDelta);
        BigDecimal amount = amountUsed.add(amountDelta);
        BigDecimal baseShort = base.signum() < 0 ? base.negate() : BigDecimal.ZERO;
        BigDecimal amountShort = amount.signum() < 0 ? amount.negate() : BigDecimal.ZERO;
        // Adding the shortfall back stops a negative result at exactly zero and keeps the value's scale.
        this.baseUsed = base.add(baseShort);
        this.amountUsed = amount.add(amountShort);
        return new Shortfall(baseShort, amountShort);
    }

    /**
     * What a correction could not take off a running total ({@link #applyCorrection}) because the total would have gone
     * below zero: the base and the amount, each zero or more. Both zero means everything fit.
     */
    public record Shortfall(BigDecimal base, BigDecimal amount) {

        /**
         * @throws NullPointerException     when a value is missing
         * @throws IllegalArgumentException when a value is negative (a shortfall is what was left over, never owed)
         */
        public Shortfall {
            Objects.requireNonNull(base, "base");
            Objects.requireNonNull(amount, "amount");
            if (base.signum() < 0 || amount.signum() < 0) {
                throw new IllegalArgumentException("A shortfall is never negative: base " + base + ", amount "
                        + amount);
            }
        }
    }
}
