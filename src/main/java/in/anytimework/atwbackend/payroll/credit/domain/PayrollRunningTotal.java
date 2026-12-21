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
}
