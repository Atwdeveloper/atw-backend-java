package in.anytimework.atwbackend.payroll.monthend.domain;

import in.anytimework.atwbackend.payroll.credit.domain.EarningLineKind;
import in.anytimework.atwbackend.payroll.engine.PayDestination;
import in.anytimework.atwbackend.payroll.paystructure.domain.PaySection;
import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryRounding;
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
 * One row of a frozen month ({@link PayrollWorkerMonth}; step 2c, plan §18 AZ-12): an earnings row, a statutory row of
 * either payer, or a worker deduction, with its exact amount (6 decimals, from the credits) and its rounded one (the
 * money). Written once, never changed.
 */
@Getter
@Entity
@Table(name = "payroll_worker_month_line")
public class PayrollWorkerMonthLine extends BaseEntity {

    @Column(name = "payroll_worker_month_id", nullable = false, updatable = false)
    private UUID payrollWorkerMonthId;

    @Enumerated(EnumType.STRING)
    @Column(name = "line_type", nullable = false, updatable = false, length = 20)
    private WorkerMonthLineType lineType;

    @Column(name = "display_order", nullable = false, updatable = false)
    private int displayOrder;

    @Column(name = "pay_component_id", updatable = false)
    private UUID payComponentId;

    /** COMPONENT, or MONTH_END_ADJUSTMENT for step 2b's adjustment row; empty on other rows. */
    @Enumerated(EnumType.STRING)
    @Column(name = "earning_line_kind", updatable = false, length = 30)
    private EarningLineKind earningLineKind;

    /** The month an adjustment row adjusts (its first day). */
    @Column(name = "work_month", updatable = false)
    private LocalDate workMonth;

    @Enumerated(EnumType.STRING)
    @Column(name = "section", updatable = false, length = 30)
    private PaySection section;

    @Enumerated(EnumType.STRING)
    @Column(name = "goes_to", updatable = false, length = 20)
    private PayDestination goesTo;

    @Column(name = "takes_leftover", nullable = false, updatable = false)
    private boolean takesLeftover;

    @Column(name = "statutory_component_id", updatable = false)
    private UUID statutoryComponentId;

    @Column(name = "statutory_component_rate_id", updatable = false)
    private UUID statutoryComponentRateId;

    @Enumerated(EnumType.STRING)
    @Column(name = "paid_by", updatable = false, length = 20)
    private PaidBy paidBy;

    @Enumerated(EnumType.STRING)
    @Column(name = "rounding", updatable = false, length = 20)
    private StatutoryRounding rounding;

    @Column(name = "worker_deduction_id", updatable = false)
    private UUID workerDeductionId;

    @Column(name = "exact_amount", nullable = false, updatable = false, precision = 18, scale = 6)
    private BigDecimal exactAmount;

    @Column(name = "amount", nullable = false, updatable = false, precision = 14, scale = 2)
    private BigDecimal amount;

    protected PayrollWorkerMonthLine() {
        // required by JPA
    }

    private PayrollWorkerMonthLine(UUID payrollWorkerMonthId, WorkerMonthLineType lineType, int displayOrder,
                                   BigDecimal exactAmount, BigDecimal amount) {
        this.payrollWorkerMonthId = Objects.requireNonNull(payrollWorkerMonthId, "payrollWorkerMonthId");
        this.lineType = lineType;
        this.displayOrder = displayOrder;
        this.exactAmount = Objects.requireNonNull(exactAmount, "exactAmount");
        this.amount = Objects.requireNonNull(amount, "amount");
    }

    /**
     * An earnings row.
     *
     * @param payComponentId the component; {@code null} for step 2b's month-end adjustment, which needs
     *                       {@code workMonth}
     */
    public static PayrollWorkerMonthLine earning(UUID payrollWorkerMonthId, int displayOrder, UUID payComponentId,
                                                 YearMonth workMonth, PaySection section, PayDestination goesTo,
                                                 boolean takesLeftover, BigDecimal exactAmount, BigDecimal amount) {
        PayrollWorkerMonthLine line = new PayrollWorkerMonthLine(payrollWorkerMonthId, WorkerMonthLineType.EARNING,
                displayOrder, exactAmount, amount);
        line.payComponentId = payComponentId;
        line.earningLineKind = payComponentId == null ? EarningLineKind.MONTH_END_ADJUSTMENT : EarningLineKind.COMPONENT;
        if (payComponentId == null) {
            line.workMonth = Objects.requireNonNull(workMonth, "workMonth").atDay(1);
        }
        line.section = Objects.requireNonNull(section, "section");
        line.goesTo = Objects.requireNonNull(goesTo, "goesTo");
        line.takesLeftover = takesLeftover;
        return line;
    }

    /** A statutory row, with the rate row whose rule applied. */
    public static PayrollWorkerMonthLine statutory(UUID payrollWorkerMonthId, int displayOrder,
                                                   UUID statutoryComponentId, PaidBy paidBy, UUID rateId,
                                                   StatutoryRounding rounding, BigDecimal exactAmount,
                                                   BigDecimal amount) {
        PayrollWorkerMonthLine line = new PayrollWorkerMonthLine(payrollWorkerMonthId, WorkerMonthLineType.STATUTORY,
                displayOrder, exactAmount, amount);
        line.statutoryComponentId = Objects.requireNonNull(statutoryComponentId, "statutoryComponentId");
        line.paidBy = Objects.requireNonNull(paidBy, "paidBy");
        line.statutoryComponentRateId = Objects.requireNonNull(rateId, "rateId");
        line.rounding = Objects.requireNonNull(rounding, "rounding");
        return line;
    }

    /** A worker deduction's month total. */
    public static PayrollWorkerMonthLine deduction(UUID payrollWorkerMonthId, int displayOrder, UUID workerDeductionId,
                                                   BigDecimal exactAmount, BigDecimal amount) {
        PayrollWorkerMonthLine line = new PayrollWorkerMonthLine(payrollWorkerMonthId, WorkerMonthLineType.DEDUCTION,
                displayOrder, exactAmount, amount);
        line.workerDeductionId = Objects.requireNonNull(workerDeductionId, "workerDeductionId");
        return line;
    }

    /** The month an adjustment row adjusts; {@code null} on other rows. */
    public YearMonth getWorkYearMonth() {
        return workMonth == null ? null : YearMonth.from(workMonth);
    }
}
