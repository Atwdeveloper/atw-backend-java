package in.anytimework.atwbackend.payroll.credit.domain;

import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

/**
 * One payroll credit (plan §5, §9.5): one (assignment, day, {@link CreditType}) earning worked out by the engine. The
 * pay itself is in the lines ({@link PayrollCreditEarning}, {@link PayrollCreditStatutory}, and the deduction lines);
 * this row keeps who, when, the totals, the status, and the versions it used so it can always be explained later
 * (spec §0.2): the vacancy's lock period (which leads to the company's values), the Pay Structure version, the minimum
 * wage rate, and a JSON snapshot of the settings and facts.
 *
 * <p>{@code workerId}/{@code companyId} are copied from the assignment when the credit is made, so reports never join
 * across modules. Amounts keep 6 decimals: spec §9.1 says daily figures are kept to the paisa and rounded once at month
 * end, per worker, upward (the reports do that).</p>
 *
 * <p>Written once; afterwards only the status (and the month close it belongs to) changes.</p>
 */
@Getter
@Entity
@Table(name = "payroll_credit")
public class PayrollCredit extends BaseEntity {

    @Column(name = "vacancy_application_id", nullable = false, updatable = false)
    private UUID vacancyApplicationId;

    @Column(name = "worker_id", nullable = false, updatable = false)
    private UUID workerId;

    @Column(name = "company_id", nullable = false, updatable = false)
    private UUID companyId;

    /** The attendance row the credit came from; empty for a Salary week-off (no attendance that day). */
    @Column(name = "attendance_id", updatable = false)
    private UUID attendanceId;

    @Column(name = "credit_date", nullable = false, updatable = false)
    private LocalDate creditDate;

    @Enumerated(EnumType.STRING)
    @Column(name = "credit_type", nullable = false, updatable = false, length = 20)
    private CreditType creditType;

    /** Whether the day falls in the vacancy's trial window (a label; whether it is paid is the status, HELD or not). */
    @Column(name = "trial", nullable = false, updatable = false)
    private boolean trial;

    @Column(name = "vacancy_pay_structure_id", nullable = false, updatable = false)
    private UUID vacancyPayStructureId;

    @Column(name = "pay_structure_version_id", nullable = false, updatable = false)
    private UUID payStructureVersionId;

    @Column(name = "minimum_wage_rate_id", nullable = false, updatable = false)
    private UUID minimumWageRateId;

    /** The settings and facts the engine used (JSON), see {@code CreditSnapshot}. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "settings_snapshot", nullable = false, updatable = false, columnDefinition = "jsonb")
    private String settingsSnapshot;

    /** Every earning line added up. Every total on the credit is the sum of its lines, so the net adds up exactly. */
    @Column(name = "gross_amount", nullable = false, updatable = false, precision = 14, scale = 6)
    private BigDecimal grossAmount;

    @Column(name = "worker_statutory_total", nullable = false, updatable = false, precision = 14, scale = 6)
    private BigDecimal workerStatutoryTotal;

    @Column(name = "company_statutory_total", nullable = false, updatable = false, precision = 14, scale = 6)
    private BigDecimal companyStatutoryTotal;

    /** The part of the gross paid into the funds (Benefits sent to a fund, e.g. Salary Bonus and EL), not the wallet. */
    @Column(name = "fund_total", nullable = false, updatable = false, precision = 14, scale = 6)
    private BigDecimal fundTotal;

    /** What the deduction walls let through (spec §9.1 step 3); 0 when nothing was deducted. */
    @Column(name = "total_deductions_applied", nullable = false, updatable = false, precision = 14, scale = 6)
    private BigDecimal totalDeductionsApplied;

    /** To the wallet: gross − worker statutory − fund total − deductions applied (a CHECK holds it). */
    @Column(name = "net_amount", nullable = false, updatable = false, precision = 14, scale = 6)
    private BigDecimal netAmount;

    /** How much the engine added to reach the minimum wage (already inside the lines; kept for billing, Phase 2). */
    @Column(name = "min_wage_top_up", nullable = false, updatable = false, precision = 14, scale = 6)
    private BigDecimal minWageTopUp;

    /** The day earned less than the minimum wage before the top-up (the engine's "low day"). */
    @Column(name = "below_minimum_wage", nullable = false, updatable = false)
    private boolean belowMinimumWage;

    /** The approved overtime minutes of an {@link CreditType#OVERTIME} credit; empty for every other type. */
    @Column(name = "overtime_minutes", updatable = false)
    private Integer overtimeMinutes;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 30)
    private PayrollCreditStatus status;

    @Column(name = "payroll_month_close_id")
    private UUID payrollMonthCloseId;

    /** The credit a {@link CreditType#CORRECTION} fixes (Phase 2). */
    @Column(name = "corrects_credit_id", updatable = false)
    private UUID correctsCreditId;

    protected PayrollCredit() {
        // required by JPA
    }

    public PayrollCredit(Draft d) {
        Objects.requireNonNull(d, "draft");
        this.vacancyApplicationId = Objects.requireNonNull(d.vacancyApplicationId(), "vacancyApplicationId");
        this.workerId = Objects.requireNonNull(d.workerId(), "workerId");
        this.companyId = Objects.requireNonNull(d.companyId(), "companyId");
        this.attendanceId = d.attendanceId();
        this.creditDate = Objects.requireNonNull(d.creditDate(), "creditDate");
        this.creditType = Objects.requireNonNull(d.creditType(), "creditType");
        this.trial = d.trial();
        this.vacancyPayStructureId = Objects.requireNonNull(d.vacancyPayStructureId(), "vacancyPayStructureId");
        this.payStructureVersionId = Objects.requireNonNull(d.payStructureVersionId(), "payStructureVersionId");
        this.minimumWageRateId = Objects.requireNonNull(d.minimumWageRateId(), "minimumWageRateId");
        this.settingsSnapshot = Objects.requireNonNull(d.settingsSnapshot(), "settingsSnapshot");
        this.grossAmount = money(d.grossAmount(), "grossAmount");
        this.workerStatutoryTotal = money(d.workerStatutoryTotal(), "workerStatutoryTotal");
        this.companyStatutoryTotal = money(d.companyStatutoryTotal(), "companyStatutoryTotal");
        this.fundTotal = money(d.fundTotal(), "fundTotal");
        this.totalDeductionsApplied = money(d.totalDeductionsApplied(), "totalDeductionsApplied");
        this.netAmount = grossAmount.subtract(workerStatutoryTotal).subtract(fundTotal).subtract(totalDeductionsApplied);
        this.minWageTopUp = money(d.minWageTopUp(), "minWageTopUp");
        this.belowMinimumWage = d.belowMinimumWage();
        this.overtimeMinutes = d.overtimeMinutes();
        this.status = d.held() ? PayrollCreditStatus.HELD : PayrollCreditStatus.OPEN;
    }

    /** Money is kept to 6 decimals (the column scale), so the net worked out here is exactly what the CHECK sees. */
    private static BigDecimal money(BigDecimal amount, String name) {
        return Objects.requireNonNull(amount, name).setScale(6, RoundingMode.HALF_UP);
    }

    /** HELD → OPEN: the unpaid trial this credit waited on has passed. */
    public void release() {
        requireStatus(PayrollCreditStatus.HELD);
        this.status = PayrollCreditStatus.OPEN;
    }

    /** HELD → FORFEITED: the unpaid trial failed (the assignment ended before it passed). */
    public void forfeit() {
        requireStatus(PayrollCreditStatus.HELD);
        this.status = PayrollCreditStatus.FORFEITED;
    }

    /** Spec §9.2 stage 1. {@code PayrollMonthCloseService} picks only OPEN credits of the company and month. */
    public void markEarningsClosed(UUID payrollMonthCloseId) {
        this.status = PayrollCreditStatus.EARNINGS_CLOSED;
        this.payrollMonthCloseId = payrollMonthCloseId;
    }

    /** Spec §9.2 stage 2 (billing close). */
    public void markFullyClosed(UUID payrollMonthCloseId) {
        this.status = PayrollCreditStatus.PENDING_WALLET_CREDIT;
        this.payrollMonthCloseId = payrollMonthCloseId;
    }

    private void requireStatus(PayrollCreditStatus expected) {
        if (status != expected) {
            throw new IllegalStateException("Credit " + getId() + " is " + status + ", not " + expected);
        }
    }

    /**
     * Everything a new credit is made from. The net is worked out from the totals.
     *
     * @param held whether to save it HELD (an unpaid trial whose outcome isn't known yet) instead of OPEN
     */
    public record Draft(UUID vacancyApplicationId, UUID workerId, UUID companyId, UUID attendanceId,
                        LocalDate creditDate, CreditType creditType, boolean trial, UUID vacancyPayStructureId,
                        UUID payStructureVersionId, UUID minimumWageRateId, String settingsSnapshot,
                        BigDecimal grossAmount, BigDecimal workerStatutoryTotal, BigDecimal companyStatutoryTotal,
                        BigDecimal fundTotal, BigDecimal totalDeductionsApplied, BigDecimal minWageTopUp,
                        boolean belowMinimumWage, Integer overtimeMinutes, boolean held) {
    }
}
