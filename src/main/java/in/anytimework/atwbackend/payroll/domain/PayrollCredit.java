package in.anytimework.atwbackend.payroll.domain;

import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * One payroll credit: ONE (vacancy application, calendar day, {@link CreditType}) earning event, computed
 * by {@code payroll.application.PayrollCreditService} per governing spec Sec 9.1's per-credit order of
 * operations. {@code workerId}/{@code companyId} are denormalized from the owning assignment at creation
 * time (resolved once via {@code vacancy.application.lookup.VacancyAssignmentLookupService}) - "denormalize
 * what a report needs, do not join across modules at read time", the same convention
 * {@code attendance.application.AttendanceReportService} already follows. {@code attendanceId} is the
 * source attendance fact this credit was derived from (audit/traceability only, nullable - a future
 * {@link CreditType#CORRECTION}/{@link CreditType#FESTIVAL} credit may not map to exactly one row).
 *
 * <p><strong>Money columns are DELIBERATELY NOT rounded/scaled to 2dp</strong> - a real, spec-mandated
 * departure from this codebase's usual money-column convention (e.g. {@code Vacancy.payRate},
 * {@code WorkerDeduction.amount}, both {@code NUMERIC(10,2)}). Sec 9.1's own words: "Daily figures are kept
 * to the paisa and rounded once at month end, per worker, upward." Every amount here is therefore
 * {@code NUMERIC(14,6)} - generous intermediate precision, never collapsed to 2dp per credit - and ONLY
 * {@code payroll.application.PayrollReportService}'s month-end output step rounds (CEILING, not
 * HALF_UP - see that class's own Javadoc on why). Do not "fix" this column precision to match the rest of the codebase - that would
 * silently reintroduce the per-credit rounding drift Sec 9.1 explicitly forbids.</p>
 *
 * <p>{@link #basic}/{@link #hra}/{@link #conveyance}/{@link #bonus}/{@link #el} and every statutory column
 * are null for an {@link CreditType#OVERTIME} credit - Sec 2.5's explicit, confirmed rule: overtime pay is
 * a single lump gross amount, {@code net == gross}, no component split and no PF/ESIC/employer cost at all
 * (not merely zero - genuinely not applicable, hence {@code null} rather than {@code BigDecimal.ZERO}, so
 * a report can tell "zero because the designation disabled this head" apart from "not applicable to this
 * credit type" at a glance).</p>
 */
@Getter
@Entity
@Table(name = "payroll_credit")
public class PayrollCredit extends BaseEntity {

    @Column(name = "vacancy_application_id", nullable = false)
    private UUID vacancyApplicationId;

    @Column(name = "worker_id", nullable = false)
    private UUID workerId;

    @Column(name = "company_id", nullable = false)
    private UUID companyId;

    @Column(name = "attendance_id")
    private UUID attendanceId;

    @Column(name = "credit_date", nullable = false)
    private LocalDate creditDate;

    @Enumerated(EnumType.STRING)
    @Column(name = "credit_type", nullable = false, length = 20)
    private CreditType creditType;

    /** This credit's full earning before any split/deduction - see {@code PayrollCreditService}'s own Javadoc on how this is derived per vacancy type. */
    @Column(name = "gross_earning", nullable = false, precision = 14, scale = 6)
    private BigDecimal grossEarning;

    @Column(name = "basic", precision = 14, scale = 6)
    private BigDecimal basic;

    @Column(name = "hra", precision = 14, scale = 6)
    private BigDecimal hra;

    @Column(name = "conveyance", precision = 14, scale = 6)
    private BigDecimal conveyance;

    /** The rupee bonus amount actually accrued THIS credit (not the raw percent) - see Sec 2.1/2.3/3.5. */
    @Column(name = "bonus", precision = 14, scale = 6)
    private BigDecimal bonus;

    /** The rupee EL amount actually accrued THIS credit - see Sec 2.1/2.3. Never confused with the attendance module's "earned-leave balance in days" concept of the same short name - this is purely a pay component. */
    @Column(name = "el", precision = 14, scale = 6)
    private BigDecimal el;

    @Column(name = "employee_pf", precision = 14, scale = 6)
    private BigDecimal employeePf;

    @Column(name = "employee_esic", precision = 14, scale = 6)
    private BigDecimal employeeEsic;

    /** Combined EPF+EPS+EDLI+admin-charges employer cost (Sec 3.2's four sub-rates) - one column, not four, since nothing in this codebase reads them individually once summed (mirrors {@code VacancyCostCalculator.employerPf}'s own already-combined precedent). */
    @Column(name = "employer_pf_total", precision = 14, scale = 6)
    private BigDecimal employerPfTotal;

    @Column(name = "employer_esic", precision = 14, scale = 6)
    private BigDecimal employerEsic;

    @Column(name = "gratuity", precision = 14, scale = 6)
    private BigDecimal gratuity;

    /** The aggregate deduction actually applied THIS credit, after the minimum-wage/50%-of-wages walls (Sec 9.1 step 3) - zero (never null) for every credit type, including OVERTIME (which simply has nothing to deduct from, since deductions are never looked up for it at all). */
    @Column(name = "total_deductions_applied", nullable = false, precision = 14, scale = 6)
    private BigDecimal totalDeductionsApplied;

    @Column(name = "net_amount", nullable = false, precision = 14, scale = 6)
    private BigDecimal netAmount;

    /** Copied verbatim from the source {@code Attendance} row for an {@link CreditType#OVERTIME} credit - its RUPEE value is this credit's own job, never its duration (see {@code Attendance#overtimeMinutes}'s own Javadoc). Null for every other credit type. */
    @Column(name = "overtime_minutes")
    private Integer overtimeMinutes;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private PayrollCreditStatus status;

    @Column(name = "payroll_month_close_id")
    private UUID payrollMonthCloseId;

    protected PayrollCredit() {
        // required by JPA
    }

    public PayrollCredit(UUID vacancyApplicationId, UUID workerId, UUID companyId, UUID attendanceId, LocalDate creditDate,
                         CreditType creditType, BigDecimal grossEarning, BigDecimal basic, BigDecimal hra, BigDecimal conveyance,
                         BigDecimal bonus, BigDecimal el, BigDecimal employeePf, BigDecimal employeeEsic,
                         BigDecimal employerPfTotal, BigDecimal employerEsic, BigDecimal gratuity,
                         BigDecimal totalDeductionsApplied, BigDecimal netAmount, Integer overtimeMinutes) {
        this.vacancyApplicationId = vacancyApplicationId;
        this.workerId = workerId;
        this.companyId = companyId;
        this.attendanceId = attendanceId;
        this.creditDate = creditDate;
        this.creditType = creditType;
        this.grossEarning = grossEarning;
        this.basic = basic;
        this.hra = hra;
        this.conveyance = conveyance;
        this.bonus = bonus;
        this.el = el;
        this.employeePf = employeePf;
        this.employeeEsic = employeeEsic;
        this.employerPfTotal = employerPfTotal;
        this.employerEsic = employerEsic;
        this.gratuity = gratuity;
        this.totalDeductionsApplied = totalDeductionsApplied;
        this.netAmount = netAmount;
        this.overtimeMinutes = overtimeMinutes;
        this.status = PayrollCreditStatus.OPEN;
    }

    /** Marks this just-computed credit HELD instead of OPEN - called right after construction, before the first save, when this credit belongs to an unpaid trial window whose outcome is not yet known (see {@link PayrollCreditStatus#HELD}'s own Javadoc). Reversed by {@link #release} or {@link #forfeit}. */
    public void hold() {
        this.status = PayrollCreditStatus.HELD;
    }

    /** HELD -&gt; OPEN: the trial this credit was held against has now passed. */
    public void release() {
        this.status = PayrollCreditStatus.OPEN;
    }

    /** HELD -&gt; FORFEITED: the trial this credit was held against failed (the assignment ended first without passing). */
    public void forfeit() {
        this.status = PayrollCreditStatus.FORFEITED;
    }

    /** Sec 9.2 stage 1 - see {@link PayrollCreditStatus#EARNINGS_CLOSED}'s own Javadoc. A dumb setter: {@code PayrollMonthCloseService} owns the "only an OPEN credit for this exact company+month" rule. */
    public void markEarningsClosed(UUID payrollMonthCloseId) {
        this.status = PayrollCreditStatus.EARNINGS_CLOSED;
        this.payrollMonthCloseId = payrollMonthCloseId;
    }

    /** Sec 9.2 stage 2 - see {@link PayrollCreditStatus#PENDING_WALLET_CREDIT}'s own Javadoc. */
    public void markFullyClosed(UUID payrollMonthCloseId) {
        this.status = PayrollCreditStatus.PENDING_WALLET_CREDIT;
        this.payrollMonthCloseId = payrollMonthCloseId;
    }
}
