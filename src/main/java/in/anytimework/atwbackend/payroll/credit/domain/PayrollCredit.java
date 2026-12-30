package in.anytimework.atwbackend.payroll.credit.domain;

import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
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
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * One payroll credit (plan §5, §9.5): one (assignment, day, {@link CreditType}) earning worked out by the engine, or a
 * correction of one (see below). The pay itself is in the lines ({@link PayrollCreditEarning},
 * {@link PayrollCreditStatutory}, and the deduction lines); this row keeps who, when, the totals, the money state, and
 * the versions it used so it can always be explained later (spec §0.2): the vacancy's lock period (which leads to the
 * company's values), the Pay Structure version, the minimum wage rate, and a JSON snapshot of the settings and facts.
 *
 * <p>{@code workerId}/{@code companyId} are copied from the assignment when the credit is made, so reports never join
 * across modules. Amounts keep 6 decimals: spec §9.1 says daily figures are kept to the paisa and rounded once at month
 * end, per worker, upward (the reports do that).</p>
 *
 * <p><b>Two dates</b> (plan §18 AJ-17, AL-9). {@code creditDate} is the day worked: it decides the rates, minimum wage,
 * settings and terms, and is part of the "one credit per assignment, day and type" key (which leaves corrections out: a
 * day may be corrected more than once, plan §18 AS; and month-end adjustments, which are numbered per month instead).
 * {@code payrollMonth} is the month the credit is paid in: the
 * work month, or the first later month that isn't fully closed when the work month already was when the credit was
 * made (or released from HELD). The pay slip, salary sheet, ECR/ESIC file, month release and the monthly running
 * totals go by the payroll month. It is never before the work month.</p>
 *
 * <p><b>Money state</b> (plan §18 AJ-19 to AJ-21, AR-1 to AR-3). The status is the credit's money state
 * ({@link PayrollCreditStatus}); a month's own stage lives only on {@code payroll_month_close}. A new credit, and a
 * HELD credit when it is released, start by one rule ({@link #releaseKindFor}): Daily, Hourly and Piece Rate pay is
 * RELEASED at once; Salary pay is RELEASED with its payroll month when that month is already released, else at the exit
 * when the assignment's exit marker already covers the day, else PENDING. The credit writer works the two Salary facts
 * out under the locks it holds (the assignment lock for the exit marker, the payroll month's shared lock for the
 * month's state), so a PENDING credit only ever sits in a month that hasn't been released. A PENDING credit is
 * released later by a bulk UPDATE ({@code PayrollCreditRepository#releasePendingOfMonth},
 * {@code #releasePendingOfAssignment}), which also moves the row's version on.</p>
 *
 * <p><b>Corrections</b> (plan §18 AS; TRD TR-PAY-01, spec §0.4, §9.5). A saved credit and its lines are never updated
 * or worked out again. When a credited day's facts change, each of the day's credits whose amounts change gets a new
 * {@link CreditType#CORRECTION} credit ({@link #correction}): it copies the original's assignment, day, trial label and
 * versions, points at the original ({@code correctsCreditId}) and at its {@link PayrollCorrection} header
 * ({@code payrollCorrectionId}), and carries the change: what the day should pay minus what is already posted for that
 * original, so its amounts may be negative. It takes no deductions. It starts by the same rule as any credit: HELD when
 * the original is (an unpaid trial not decided yet), else RELEASED at once for Daily, Hourly and Piece Rate, and for
 * Salary RELEASED at the exit when the exit marker covers the day, else PENDING. A forfeited credit is never
 * corrected.</p>
 *
 * <p><b>Month-end adjustment</b> (step 2b, plan §18 AU). In Fixed Month days mode a Salary assignment's work month
 * gets a {@link CreditType#MONTH_END_ADJUSTMENT} credit ({@link #monthEndAdjustment}): what Fixed changes in the cut
 * for the month's unpaid absences, either sign, with one earning line. It is a month line, not a day: dated on the
 * month's last employed day, with no attendance row, left out of every day-level read. It is never corrected or
 * edited: a later change of the month posts a new adjustment for the difference, numbered on
 * ({@link #getAdjustmentSeq()}). For now it carries no statutory, fund, deduction or minimum-wage top-up, so its net is
 * its gross.</p>
 *
 * <p><b>Rounding</b> (step 2c, plan §18 AZ). When a company's month is fully closed, each worker with payable credits in
 * it gets one {@link CreditType#ROUNDING} credit ({@link #rounding}) when the month's rounded net differs from the
 * exact net of its credits: the difference, either sign, so the month's credits add up to the pay slip's net. A month
 * line dated on the payroll month's last day, with no lines; its net is its gross; it starts RELEASED and is never
 * corrected.</p>
 *
 * <p>Written once; afterwards only the status, its release time and kind, and (on release from HELD) the payroll month
 * change. The vacancy type it was paid under never changes.</p>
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

    /**
     * The attendance row the credit came from; empty for a Salary week-off with no attendance row (the paid day off of
     * an unworked {@code WEEK_OFF} row keeps that row's id, plan §18 AP-3), and for a month-end adjustment (a month
     * line, a CHECK holds it).
     */
    @Column(name = "attendance_id", updatable = false)
    private UUID attendanceId;

    @Column(name = "credit_date", nullable = false, updatable = false)
    private LocalDate creditDate;

    /**
     * The month the credit is paid in, as its 1st day (plan §18 AJ-17): the work month, or a later one when the work
     * month was already fully closed. Only a release from HELD moves it. See {@link #getPayrollYearMonth()}.
     */
    @Column(name = "payroll_month", nullable = false)
    private LocalDate payrollMonth;

    @Enumerated(EnumType.STRING)
    @Column(name = "credit_type", nullable = false, updatable = false, length = 20)
    private CreditType creditType;

    /**
     * The type of the vacancy the credit was paid under (plan §18 AJ-19, AR-2): the key of the start rule, since only
     * Salary pay waits for a release. Copied from what attendance sends ({@code PayrollIngestionRequest.vacancyType}),
     * which is fixed from publish on; every credit of a Salary assignment (its Salary days, Week-off Work and Overtime)
     * carries SALARY.
     */
    @Enumerated(EnumType.STRING)
    @Column(name = "vacancy_type", nullable = false, updatable = false, length = 20)
    private PayStructureType vacancyType;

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

    /**
     * To the wallet: gross − worker statutory − fund total − deductions applied (a CHECK holds it). What Pending and
     * Released add up (plan §18 AR-12).
     */
    @Column(name = "net_amount", nullable = false, updatable = false, precision = 14, scale = 6)
    private BigDecimal netAmount;

    /** How much the engine added to reach the minimum wage (already inside the lines; kept for billing, Phase 2). */
    @Column(name = "min_wage_top_up", nullable = false, updatable = false, precision = 14, scale = 6)
    private BigDecimal minWageTopUp;

    /** A Piece Rate day below the minimum wage that got no top-up, the switch being Off (the engine's "low day"). */
    @Column(name = "below_minimum_wage", nullable = false, updatable = false)
    private boolean belowMinimumWage;

    /** The approved overtime minutes of an {@link CreditType#OVERTIME} credit; empty for every other type. */
    @Column(name = "overtime_minutes", updatable = false)
    private Integer overtimeMinutes;

    /** The money state (see the class Javadoc). */
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 30)
    private PayrollCreditStatus status;

    /** When the credit was released; set exactly when it is {@link PayrollCreditStatus#RELEASED} (a CHECK holds it). */
    @Column(name = "released_at")
    private Instant releasedAt;

    /** Why the credit was released; set exactly when it is {@link PayrollCreditStatus#RELEASED} (a CHECK holds it). */
    @Enumerated(EnumType.STRING)
    @Column(name = "release_kind", length = 20)
    private ReleaseKind releaseKind;

    /**
     * The original credit a {@link CreditType#CORRECTION} credit corrects (never another correction); empty on every
     * other credit (a CHECK holds it).
     */
    @Column(name = "corrects_credit_id", updatable = false)
    private UUID correctsCreditId;

    /**
     * The {@link PayrollCorrection} header a {@link CreditType#CORRECTION} credit was posted under; empty on every
     * other credit (a CHECK holds it).
     */
    @Column(name = "payroll_correction_id", updatable = false)
    private UUID payrollCorrectionId;

    /**
     * A {@link CreditType#MONTH_END_ADJUSTMENT} credit's number within its assignment and work month, from 1 (step 2b):
     * the month's first adjustment is 1, each difference row after it the next number. Unique per (assignment, work
     * month, number) ({@code uq_payroll_credit_adjustment_seq}), the database's stop against posting the same
     * difference twice. Empty on every other credit (a CHECK holds it).
     */
    @Column(name = "adjustment_seq", updatable = false)
    private Integer adjustmentSeq;

    protected PayrollCredit() {
        // required by JPA
    }

    /**
     * A new original credit. A held draft starts {@link PayrollCreditStatus#HELD} (its month and exit flags don't
     * matter yet: they are worked out again when it is released); any other starts by {@link #releaseKindFor}: RELEASED
     * at {@link Draft#at()} with that kind, or PENDING. A correction credit is made by {@link #correction} instead,
     * which also sets its two links, and a month-end adjustment by {@link #monthEndAdjustment}, which numbers it.
     *
     * @throws NullPointerException     when a required value is missing (its name is the message)
     * @throws IllegalArgumentException when the draft is a {@link CreditType#CORRECTION} or a
     *                                  {@link CreditType#MONTH_END_ADJUSTMENT}, or the payroll month is before the
     *                                  month the day was worked
     */
    public PayrollCredit(Draft d) {
        this(requireOriginal(d), null, null, null);
    }

    /**
     * Every credit is built here: the original's two links are empty, a correction's are both set; only a month-end
     * adjustment has a number.
     */
    private PayrollCredit(Draft d, UUID correctsCreditId, UUID payrollCorrectionId, Integer adjustmentSeq) {
        Objects.requireNonNull(d, "draft");
        this.vacancyApplicationId = Objects.requireNonNull(d.vacancyApplicationId(), "vacancyApplicationId");
        this.workerId = Objects.requireNonNull(d.workerId(), "workerId");
        this.companyId = Objects.requireNonNull(d.companyId(), "companyId");
        this.attendanceId = d.attendanceId();
        this.creditDate = Objects.requireNonNull(d.creditDate(), "creditDate");
        YearMonth month = Objects.requireNonNull(d.payrollMonth(), "payrollMonth");
        requireNotBeforeWorkMonth(creditDate, month);
        this.payrollMonth = month.atDay(1);
        this.creditType = Objects.requireNonNull(d.creditType(), "creditType");
        this.vacancyType = Objects.requireNonNull(d.vacancyType(), "vacancyType");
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
        if (d.held()) {
            this.status = PayrollCreditStatus.HELD;
        } else {
            Optional<ReleaseKind> kind = releaseKindFor(vacancyType, d.monthEarningsClosed(), d.exitReleased());
            payIn(kind, releaseTime(kind, d.at()));
        }
        this.correctsCreditId = correctsCreditId;
        this.payrollCorrectionId = payrollCorrectionId;
        this.adjustmentSeq = adjustmentSeq;
    }

    /**
     * A correction of a saved original credit (plan §18 AS): the change the corrected day makes to it. It copies the
     * original's assignment, worker, company, attendance row, work date, trial label, vacancy type and versions (the
     * lock period, the Pay Structure version and the minimum wage rate: a correction is worked out with exactly the
     * inputs the original used), and links to the original and to the header it is posted under.
     *
     * <ul>
     *   <li><b>Amounts</b> are the changes, each either sign, kept to 6 decimals. The net is worked out the same way as
     *       on every credit: gross − worker statutory − funds. A correction takes no deductions (0), and has no
     *       overtime minutes (an overtime correction's minutes are in its snapshot).</li>
     *   <li><b>Money state</b>, by the start rule: HELD when {@code held} (the original is HELD: an unpaid trial not
     *       decided yet; the correction is released or forfeited with the trial); else RELEASED at once for Daily,
     *       Hourly and Piece Rate; for Salary RELEASED at the exit when {@code exitReleased}, else PENDING. Never
     *       RELEASED with its month: a correction is only ever paid in a month that isn't released yet.</li>
     * </ul>
     *
     * @param original            the saved credit being corrected: not a correction, not forfeited
     * @param payrollCorrectionId the header the correction is posted under
     * @param payrollMonth        the month it is paid in: the original's payroll month while that isn't released, else
     *                            the first later month that isn't (never before the work month)
     * @param amounts             the changes
     * @param settingsSnapshot    the correction's snapshot (JSON): the corrected facts and what the change was worked
     *                            out from
     * @param held                whether to save it HELD; must be exactly whether the original is HELD
     * @param exitReleased        whether the assignment's exit marker covers the day (only Salary pay waits for it)
     * @param at                  when the correction is written: a correction that starts RELEASED is released at it
     * @throws NullPointerException     when a required value is missing (its name is the message)
     * @throws IllegalArgumentException when the original isn't saved yet, is itself a correction, is forfeited, or
     *                                  {@code held} doesn't match it; or when the payroll month is before the month the
     *                                  day was worked
     */
    public static PayrollCredit correction(PayrollCredit original, UUID payrollCorrectionId, YearMonth payrollMonth,
                                           CorrectionAmounts amounts, String settingsSnapshot, boolean held,
                                           boolean exitReleased, Instant at) {
        Objects.requireNonNull(original, "original");
        Objects.requireNonNull(payrollCorrectionId, "payrollCorrectionId");
        Objects.requireNonNull(amounts, "amounts");
        if (original.getId() == null) {
            throw new IllegalArgumentException("Only a saved credit can be corrected: the original has no id yet");
        }
        if (original.isCorrection()) {
            throw new IllegalArgumentException("A correction corrects an original credit, never another correction: "
                    + "credit " + original.getId() + " is a correction");
        }
        if (original.getStatus() == PayrollCreditStatus.FORFEITED) {
            throw new IllegalArgumentException("A forfeited credit is never corrected: credit " + original.getId()
                    + " belongs to a failed unpaid trial");
        }
        if (held != (original.getStatus() == PayrollCreditStatus.HELD)) {
            throw new IllegalArgumentException("A correction is HELD exactly when the credit it corrects is: credit "
                    + original.getId() + " is " + original.getStatus());
        }
        // Read through the getters, never the fields: a lazily loaded original is a proxy whose fields stay empty.
        Draft draft = new Draft(original.getVacancyApplicationId(), original.getWorkerId(), original.getCompanyId(),
                original.getAttendanceId(), original.getCreditDate(), payrollMonth, CreditType.CORRECTION,
                original.isTrial(), original.getVacancyPayStructureId(), original.getPayStructureVersionId(),
                original.getMinimumWageRateId(), settingsSnapshot, amounts.grossAmount(),
                amounts.workerStatutoryTotal(), amounts.companyStatutoryTotal(), amounts.fundTotal(), BigDecimal.ZERO,
                amounts.minWageTopUp(), amounts.belowMinimumWage(), null, original.getVacancyType(), held, false,
                exitReleased, at);
        return new PayrollCredit(draft, original.getId(), payrollCorrectionId, null);
    }

    /**
     * A month-end adjustment of a Salary assignment's work month (step 2b, plan §18 AU): what Fixed Month days still
     * changes in the month, as one new credit. It copies the assignment, worker, company, vacancy type and versions
     * (the lock period, the Pay Structure version and the minimum wage rate) from the month's latest Salary day credit,
     * the credit its salary and Month days were read from; it has no attendance row (a month line, not a day).
     *
     * <ul>
     *   <li><b>Amounts</b>: the gross is the adjustment, either sign, kept to 6 decimals; every statutory, fund,
     *       deduction and top-up amount is 0 (interim, until the CA confirms how statutory treats it), so the net is the
     *       gross. Never below the minimum wage, no overtime minutes.</li>
     *   <li><b>Money state</b>: HELD when {@code held} (one of the month's Salary day credits is HELD: an unpaid trial
     *       not decided yet; the adjustment is released or forfeited with them), and the trial label follows it; else
     *       RELEASED at the exit when {@code exitReleased}, else PENDING. Never RELEASED with its month: the month it is
     *       paid in is never a released one.</li>
     * </ul>
     *
     * @param latestSalaryDay  the month's latest Salary day credit (saved, not forfeited)
     * @param creditDate       the adjustment's date: the last employed day of the month, in the month of
     *                         {@code latestSalaryDay}
     * @param payrollMonth     the month it is paid in: the work month while that isn't released, else the first later
     *                         month that isn't (never before the work month)
     * @param amount           the adjustment: the month's new figure minus what is already posted for it
     * @param settingsSnapshot the adjustment's snapshot (JSON): what the figure was worked out from
     * @param held             whether to save it HELD
     * @param exitReleased     whether the assignment's exit marker covers {@code creditDate}
     * @param at               when the adjustment is written: one that starts RELEASED is released at it
     * @param adjustmentSeq    its number within the assignment and work month, from 1
     * @throws NullPointerException     when a required value is missing (its name is the message)
     * @throws IllegalArgumentException when the amount is zero at 6 decimals; when {@code latestSalaryDay} isn't a
     *                                  saved Salary day credit of a Salary vacancy, or is forfeited; when
     *                                  {@code creditDate} is in another month than it; when {@code adjustmentSeq} is
     *                                  below 1; or when the payroll month is before the work month
     */
    public static PayrollCredit monthEndAdjustment(PayrollCredit latestSalaryDay, LocalDate creditDate,
                                                   YearMonth payrollMonth, BigDecimal amount, String settingsSnapshot,
                                                   boolean held, boolean exitReleased, Instant at,
                                                   int adjustmentSeq) {
        Objects.requireNonNull(latestSalaryDay, "latestSalaryDay");
        Objects.requireNonNull(creditDate, "creditDate");
        BigDecimal change = money(amount, "amount");
        if (change.signum() == 0) {
            throw new IllegalArgumentException("A month-end adjustment carries a change, so it can't be zero");
        }
        if (latestSalaryDay.getId() == null) {
            throw new IllegalArgumentException("A month-end adjustment is read from a saved Salary day credit: the"
                    + " credit has no id yet");
        }
        // Read through the getters, never the fields: a lazily loaded credit is a proxy whose fields stay empty.
        if (latestSalaryDay.getCreditType() != CreditType.SALARY_DAY) {
            throw new IllegalArgumentException("A month-end adjustment is read from a Salary day credit: credit "
                    + latestSalaryDay.getId() + " is " + latestSalaryDay.getCreditType());
        }
        if (latestSalaryDay.getStatus() == PayrollCreditStatus.FORFEITED) {
            throw new IllegalArgumentException("A month-end adjustment is never read from a forfeited credit: credit "
                    + latestSalaryDay.getId() + " belongs to a failed unpaid trial");
        }
        if (latestSalaryDay.getVacancyType() != PayStructureType.SALARY) {
            throw new IllegalArgumentException("Only a Salary vacancy has a month-end adjustment: credit "
                    + latestSalaryDay.getId() + " was paid under " + latestSalaryDay.getVacancyType());
        }
        if (!YearMonth.from(creditDate).equals(YearMonth.from(latestSalaryDay.getCreditDate()))) {
            throw new IllegalArgumentException("A month-end adjustment is dated in the month it adjusts: " + creditDate
                    + " is not in the month of the Salary day credit of " + latestSalaryDay.getCreditDate());
        }
        if (adjustmentSeq < 1) {
            throw new IllegalArgumentException("A month-end adjustment is numbered from 1, not " + adjustmentSeq);
        }
        Draft draft = new Draft(latestSalaryDay.getVacancyApplicationId(), latestSalaryDay.getWorkerId(),
                latestSalaryDay.getCompanyId(), null, creditDate, payrollMonth, CreditType.MONTH_END_ADJUSTMENT, held,
                latestSalaryDay.getVacancyPayStructureId(), latestSalaryDay.getPayStructureVersionId(),
                latestSalaryDay.getMinimumWageRateId(), settingsSnapshot, change, BigDecimal.ZERO, BigDecimal.ZERO,
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, false, null, latestSalaryDay.getVacancyType(), held,
                false, exitReleased, at);
        return new PayrollCredit(draft, null, null, adjustmentSeq);
    }

    /**
     * The month-end rounding of one worker's month at one company (step 2c, plan §18 AZ-11): the pay slip's net minus
     * the exact net of the month's payable credits, posted when the company's month is fully closed. It copies the
     * assignment, worker, company, vacancy type and versions (the lock period, the Pay Structure version and the
     * minimum wage rate) from {@code source}, the worker's latest payable credit in that company and month, so it
     * always points at real terms; it has no attendance row and no lines (a month line, not a day).
     *
     * <ul>
     *   <li><b>Amounts</b>: the gross is the rounding, either sign, kept to 6 decimals; every statutory, fund,
     *       deduction and top-up amount is 0, so the net is the gross.</li>
     *   <li><b>Money state</b>: RELEASED at {@code at} (the month is released before it can be fully closed), by the
     *       start rule for a released month: {@link ReleaseKind#MONTH_RELEASE} under Salary, {@link ReleaseKind#AT_ONCE}
     *       under Daily, Hourly and Piece Rate. Never HELD, never a trial.</li>
     * </ul>
     *
     * @param source           the worker's latest payable credit (PENDING or RELEASED) paid in {@code payrollMonth} at
     *                         the company; never a rounding itself
     * @param payrollMonth     the month being fully closed: the credit is paid in it and dated on its last day
     * @param amount           the rounding: the month's rounded net minus the exact net of its credits
     * @param settingsSnapshot the rounding's snapshot (JSON): the month's figures it was worked out from
     * @param at               when the month is fully closed
     * @throws NullPointerException     when a required value is missing (its name is the message)
     * @throws IllegalArgumentException when the amount is zero at 6 decimals; when {@code source} isn't saved, is a
     *                                  rounding, isn't payable, or isn't paid in {@code payrollMonth}
     */
    public static PayrollCredit rounding(PayrollCredit source, YearMonth payrollMonth, BigDecimal amount,
                                         String settingsSnapshot, Instant at) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(payrollMonth, "payrollMonth");
        Objects.requireNonNull(at, "at");
        BigDecimal change = money(amount, "amount");
        if (change.signum() == 0) {
            throw new IllegalArgumentException("A rounding credit carries a difference, so it can't be zero");
        }
        if (source.getId() == null) {
            throw new IllegalArgumentException("A rounding credit is read from a saved credit: the credit has no id yet");
        }
        // Read through the getters, never the fields: a lazily loaded credit is a proxy whose fields stay empty.
        if (source.getCreditType() == CreditType.ROUNDING) {
            throw new IllegalArgumentException("A rounding credit is never read from another rounding credit: credit "
                    + source.getId());
        }
        if (source.getStatus() != PayrollCreditStatus.PENDING && source.getStatus() != PayrollCreditStatus.RELEASED) {
            throw new IllegalArgumentException("A rounding credit is read from a payable credit: credit "
                    + source.getId() + " is " + source.getStatus());
        }
        if (!payrollMonth.equals(source.getPayrollYearMonth())) {
            throw new IllegalArgumentException("A rounding credit is read from a credit paid in its month: credit "
                    + source.getId() + " is paid in " + source.getPayrollYearMonth() + ", not " + payrollMonth);
        }
        Draft draft = new Draft(source.getVacancyApplicationId(), source.getWorkerId(), source.getCompanyId(), null,
                payrollMonth.atEndOfMonth(), payrollMonth, CreditType.ROUNDING, false,
                source.getVacancyPayStructureId(), source.getPayStructureVersionId(), source.getMinimumWageRateId(),
                settingsSnapshot, change, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                BigDecimal.ZERO, false, null, source.getVacancyType(), false, true, false, at);
        // The month's earnings are closed (monthEarningsClosed = true), so the start rule always releases it.
        return new PayrollCredit(draft, null, null, null);
    }

    /** Whether this is a {@link CreditType#ROUNDING} credit: a worker's month-end rounding at one company. */
    public boolean isRounding() {
        return getCreditType() == CreditType.ROUNDING;
    }

    /** Whether this is a {@link CreditType#CORRECTION} credit, linked to the credit it corrects and to its header. */
    public boolean isCorrection() {
        return getCreditType() == CreditType.CORRECTION;
    }

    /** Whether this is a {@link CreditType#MONTH_END_ADJUSTMENT} credit: a Salary month's line, never a day's. */
    public boolean isMonthEndAdjustment() {
        return getCreditType() == CreditType.MONTH_END_ADJUSTMENT;
    }

    /**
     * A draft for the public constructor, which makes original credits only: a correction needs its two links, and a
     * month-end adjustment its number.
     */
    private static Draft requireOriginal(Draft d) {
        Objects.requireNonNull(d, "draft");
        if (d.creditType() == CreditType.CORRECTION) {
            throw new IllegalArgumentException("A correction credit is made with PayrollCredit.correction, which links "
                    + "it to the credit it corrects and to its correction header");
        }
        if (d.creditType() == CreditType.MONTH_END_ADJUSTMENT) {
            throw new IllegalArgumentException("A month-end adjustment credit is made with "
                    + "PayrollCredit.monthEndAdjustment, which numbers it within its assignment and work month");
        }
        if (d.creditType() == CreditType.ROUNDING) {
            throw new IllegalArgumentException("A rounding credit is made with PayrollCredit.rounding, when its month is "
                    + "fully closed");
        }
        return d;
    }

    /**
     * The start rule (plan §18 AJ-19 to AJ-21, AR-3): how a payable credit starts, from the vacancy type it is paid
     * under and two facts the credit writer reads under its locks.
     *
     * <ul>
     *   <li>Daily, Hourly or Piece Rate: {@link ReleaseKind#AT_ONCE} (only Salary pay waits).</li>
     *   <li>Salary whose payroll month is already released (its earnings are closed):
     *       {@link ReleaseKind#MONTH_RELEASE}. This wins when the exit covers the day too.</li>
     *   <li>Else Salary whose assignment's exit marker covers the day: {@link ReleaseKind#EXIT}.</li>
     *   <li>Else empty: the credit is PENDING.</li>
     * </ul>
     *
     * @param monthEarningsClosed whether the credit's payroll month is released (EARNINGS_CLOSED; a fully closed month
     *                            never takes a credit)
     * @param exitReleased        whether the assignment's exit marker covers the credit's day
     * @return the kind the credit is released with now, or empty when it waits (PENDING)
     */
    public static Optional<ReleaseKind> releaseKindFor(PayStructureType vacancyType, boolean monthEarningsClosed,
                                                       boolean exitReleased) {
        Objects.requireNonNull(vacancyType, "vacancyType");
        if (vacancyType != PayStructureType.SALARY) {
            return Optional.of(ReleaseKind.AT_ONCE);
        }
        if (monthEarningsClosed) {
            return Optional.of(ReleaseKind.MONTH_RELEASE);
        }
        if (exitReleased) {
            return Optional.of(ReleaseKind.EXIT);
        }
        return Optional.empty();
    }

    /** Money is kept to 6 decimals (the column scale), so the net worked out here is exactly what the CHECK sees. */
    private static BigDecimal money(BigDecimal amount, String name) {
        return Objects.requireNonNull(amount, name).setScale(6, RoundingMode.HALF_UP);
    }

    /** A credit is never paid in a month before the one its day was worked in (the database CHECKs it too). */
    private static void requireNotBeforeWorkMonth(LocalDate creditDate, YearMonth payrollMonth) {
        if (payrollMonth.isBefore(YearMonth.from(creditDate))) {
            throw new IllegalArgumentException("A credit can't count in a month before the day was worked: credit date "
                    + creditDate + ", payroll month " + payrollMonth);
        }
    }

    /** The release time: required when the credit is released now, unused (empty) while it waits. */
    private static Instant releaseTime(Optional<ReleaseKind> kind, Instant at) {
        return kind.isPresent() ? Objects.requireNonNull(at, "at") : null;
    }

    /** RELEASED with this kind at this time, or PENDING (no kind, no time) when there is no kind. */
    private void payIn(Optional<ReleaseKind> kind, Instant at) {
        if (kind.isPresent()) {
            this.status = PayrollCreditStatus.RELEASED;
            this.releaseKind = kind.get();
            this.releasedAt = at;
        } else {
            this.status = PayrollCreditStatus.PENDING;
            this.releaseKind = null;
            this.releasedAt = null;
        }
    }

    /** The month the credit is paid in. */
    public YearMonth getPayrollYearMonth() {
        return YearMonth.from(payrollMonth);
    }

    /**
     * HELD → payable: the unpaid trial this credit waited on has passed. It moves into {@code payrollMonth}, the first
     * month from its own payroll month on that isn't fully closed (the credit writer picks it under the month lock),
     * and then starts by the same rule as a new credit ({@link #releaseKindFor}): RELEASED at {@code at}, or PENDING.
     * Nothing changes when a check fails. A HELD correction is released this same way, with its trial's other HELD
     * credits (plan §18 AS).
     *
     * @param monthEarningsClosed whether {@code payrollMonth} is already released (its earnings are closed)
     * @param exitReleased        whether the assignment's exit marker covers this credit's day
     * @param at                  the release time when the credit is released now (required then)
     * @throws IllegalStateException    when the credit isn't HELD
     * @throws IllegalArgumentException when {@code payrollMonth} is before the month the day was worked
     */
    public void release(YearMonth payrollMonth, boolean monthEarningsClosed, boolean exitReleased, Instant at) {
        requireStatus(PayrollCreditStatus.HELD);
        Objects.requireNonNull(payrollMonth, "payrollMonth");
        requireNotBeforeWorkMonth(creditDate, payrollMonth);
        Optional<ReleaseKind> kind = releaseKindFor(vacancyType, monthEarningsClosed, exitReleased);
        Instant releaseTime = releaseTime(kind, at);
        this.payrollMonth = payrollMonth.atDay(1);
        payIn(kind, releaseTime);
    }

    /** HELD → FORFEITED: the unpaid trial failed (the assignment ended before it passed). */
    public void forfeit() {
        requireStatus(PayrollCreditStatus.HELD);
        this.status = PayrollCreditStatus.FORFEITED;
    }

    private void requireStatus(PayrollCreditStatus expected) {
        if (status != expected) {
            throw new IllegalStateException("Credit " + getId() + " is " + status + ", not " + expected);
        }
    }

    /**
     * Everything a new credit is made from. The net is worked out from the totals; the money state from the last five
     * components (see {@link PayrollCredit#PayrollCredit(Draft)}).
     *
     * @param creditDate          the day worked
     * @param payrollMonth        the month the credit is paid in: the work month or a later one (never earlier)
     * @param creditType          the kind of credit; never {@link CreditType#CORRECTION} or
     *                            {@link CreditType#MONTH_END_ADJUSTMENT} for the public constructor (they are made with
     *                            {@link PayrollCredit#correction} and {@link PayrollCredit#monthEndAdjustment})
     * @param vacancyType         the vacancy type the credit is paid under (the request's): only Salary pay waits
     * @param held                whether to save it HELD (an unpaid trial whose outcome isn't known yet) instead of
     *                            payable; the next three components are then ignored
     * @param monthEarningsClosed whether the payroll month is already released (its earnings are closed): a Salary
     *                            credit then starts RELEASED with its month
     * @param exitReleased        whether the assignment's exit marker covers the day: a Salary credit of a month not
     *                            released yet then starts RELEASED at the exit
     * @param at                  when the credit is written: a credit that starts RELEASED is released at it
     */
    public record Draft(UUID vacancyApplicationId, UUID workerId, UUID companyId, UUID attendanceId,
                        LocalDate creditDate, YearMonth payrollMonth, CreditType creditType, boolean trial,
                        UUID vacancyPayStructureId, UUID payStructureVersionId, UUID minimumWageRateId,
                        String settingsSnapshot, BigDecimal grossAmount, BigDecimal workerStatutoryTotal,
                        BigDecimal companyStatutoryTotal, BigDecimal fundTotal, BigDecimal totalDeductionsApplied,
                        BigDecimal minWageTopUp, boolean belowMinimumWage, Integer overtimeMinutes,
                        PayStructureType vacancyType, boolean held, boolean monthEarningsClosed, boolean exitReleased,
                        Instant at) {
    }

    /**
     * The money a correction credit carries ({@link #correction}): each value is the change against what is already
     * posted for the original credit, so any of them may be negative. Every total is the sum of the correction's own
     * lines (its arrears earning lines and correction statutory lines), as on every credit.
     *
     * @param grossAmount           the change in gross: every arrears earning line added up
     * @param workerStatutoryTotal  the change in the worker's statutory (the correction lines the worker pays)
     * @param companyStatutoryTotal the change in the company's statutory (the lines the company pays)
     * @param fundTotal             the change in the part paid into funds (the arrears lines sent to a fund)
     * @param minWageTopUp          the change in the minimum-wage top-up
     * @param belowMinimumWage      whether the corrected day earns less than the minimum wage before any top-up (the
     *                              engine's "low day" for the corrected facts)
     */
    public record CorrectionAmounts(BigDecimal grossAmount, BigDecimal workerStatutoryTotal,
                                    BigDecimal companyStatutoryTotal, BigDecimal fundTotal, BigDecimal minWageTopUp,
                                    boolean belowMinimumWage) {
    }
}
