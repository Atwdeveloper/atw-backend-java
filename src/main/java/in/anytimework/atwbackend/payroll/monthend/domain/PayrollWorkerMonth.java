package in.anytimework.atwbackend.payroll.monthend.domain;

import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Objects;
import java.util.UUID;

/**
 * One worker's month at one company, frozen when the company's month is fully closed (step 2c, plan §18 AZ-12): the
 * rounded figures, the exact net of the month's credits and the ROUNDING credit that makes them add up. Written once,
 * never changed; its rows are {@link PayrollWorkerMonthLine}s. The database holds the sums (net before rounding =
 * gross − worker statutory − funds − deductions; net = net before rounding + round off; rounding = net − exact net) and
 * one row per worker, company and month.
 */
@Getter
@Entity
@Table(name = "payroll_worker_month")
public class PayrollWorkerMonth extends BaseEntity {

    @Column(name = "payroll_month_close_id", nullable = false, updatable = false)
    private UUID payrollMonthCloseId;

    @Column(name = "worker_id", nullable = false, updatable = false)
    private UUID workerId;

    @Column(name = "company_id", nullable = false, updatable = false)
    private UUID companyId;

    /** The month's first day. */
    @Column(name = "payroll_month", nullable = false, updatable = false)
    private LocalDate payrollMonth;

    @Enumerated(EnumType.STRING)
    @Column(name = "net_rounding", nullable = false, updatable = false, length = 20)
    private NetRounding netRounding;

    @Column(name = "gross", nullable = false, updatable = false, precision = 14, scale = 2)
    private BigDecimal gross;

    @Column(name = "worker_statutory", nullable = false, updatable = false, precision = 14, scale = 2)
    private BigDecimal workerStatutory;

    @Column(name = "company_statutory", nullable = false, updatable = false, precision = 14, scale = 2)
    private BigDecimal companyStatutory;

    @Column(name = "fund_total", nullable = false, updatable = false, precision = 14, scale = 2)
    private BigDecimal fundTotal;

    @Column(name = "deductions", nullable = false, updatable = false, precision = 14, scale = 2)
    private BigDecimal deductions;

    @Column(name = "net_before_rounding", nullable = false, updatable = false, precision = 14, scale = 2)
    private BigDecimal netBeforeRounding;

    @Column(name = "round_off", nullable = false, updatable = false, precision = 14, scale = 2)
    private BigDecimal roundOff;

    @Column(name = "net", nullable = false, updatable = false, precision = 14, scale = 2)
    private BigDecimal net;

    @Column(name = "exact_net", nullable = false, updatable = false, precision = 18, scale = 6)
    private BigDecimal exactNet;

    @Column(name = "rounding_amount", nullable = false, updatable = false, precision = 18, scale = 6)
    private BigDecimal roundingAmount;

    /** The ROUNDING credit posted for this month; {@code null} when the rounding was zero. */
    @Column(name = "rounding_credit_id", updatable = false)
    private UUID roundingCreditId;

    protected PayrollWorkerMonth() {
        // required by JPA
    }

    /**
     * A frozen month.
     *
     * @param roundingCreditId the ROUNDING credit posted, or {@code null} when the rounding amount is zero
     */
    public PayrollWorkerMonth(UUID payrollMonthCloseId, UUID workerId, UUID companyId, YearMonth payrollMonth,
                              NetRounding netRounding, BigDecimal gross, BigDecimal workerStatutory,
                              BigDecimal companyStatutory, BigDecimal fundTotal, BigDecimal deductions,
                              BigDecimal netBeforeRounding, BigDecimal roundOff, BigDecimal net, BigDecimal exactNet,
                              BigDecimal roundingAmount, UUID roundingCreditId) {
        this.payrollMonthCloseId = Objects.requireNonNull(payrollMonthCloseId, "payrollMonthCloseId");
        this.workerId = Objects.requireNonNull(workerId, "workerId");
        this.companyId = Objects.requireNonNull(companyId, "companyId");
        this.payrollMonth = Objects.requireNonNull(payrollMonth, "payrollMonth").atDay(1);
        this.netRounding = Objects.requireNonNull(netRounding, "netRounding");
        this.gross = Objects.requireNonNull(gross, "gross");
        this.workerStatutory = Objects.requireNonNull(workerStatutory, "workerStatutory");
        this.companyStatutory = Objects.requireNonNull(companyStatutory, "companyStatutory");
        this.fundTotal = Objects.requireNonNull(fundTotal, "fundTotal");
        this.deductions = Objects.requireNonNull(deductions, "deductions");
        this.netBeforeRounding = Objects.requireNonNull(netBeforeRounding, "netBeforeRounding");
        this.roundOff = Objects.requireNonNull(roundOff, "roundOff");
        this.net = Objects.requireNonNull(net, "net");
        this.exactNet = Objects.requireNonNull(exactNet, "exactNet");
        this.roundingAmount = Objects.requireNonNull(roundingAmount, "roundingAmount");
        if ((roundingCreditId != null) != (roundingAmount.signum() != 0)) {
            throw new IllegalArgumentException("A frozen month has a ROUNDING credit exactly when its rounding isn't "
                    + "zero");
        }
        this.roundingCreditId = roundingCreditId;
    }

    public YearMonth getPayrollYearMonth() {
        return YearMonth.from(payrollMonth);
    }
}
