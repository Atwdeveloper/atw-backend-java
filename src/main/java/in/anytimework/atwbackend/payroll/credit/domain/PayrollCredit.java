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
 * One payroll credit (plan §5, §9.5): one (assignment, day, {@link CreditType}) earning worked out by the engine. The
 * pay itself is in the lines ({@link PayrollCreditEarning}, {@link PayrollCreditStatutory}, and the deduction lines);
 * this row keeps who, when, the totals, the money state, and the versions it used so it can always be explained later
 * (spec §0.2): the vacancy's lock period (which leads to the company's values), the Pay Structure version, the minimum
 * wage rate, and a JSON snapshot of the settings and facts.
 *
 * <p>{@code workerId}/{@code companyId} are copied from the assignment when the credit is made, so reports never join
 * across modules. Amounts keep 6 decimals: spec §9.1 says daily figures are kept to the paisa and rounded once at month
 * end, per worker, upward (the reports do that).</p>
 *
 * <p><b>Two dates</b> (plan §18 AJ-17, AL-9). {@code creditDate} is the day worked: it decides the rates, minimum wage,
 * settings and terms, and is part of the "one credit per assignment, day and type" key. {@code payrollMonth} is the
 * month the credit is paid in: the work month, or the first later month that isn't fully closed when the work month
 * already was when the credit was made (or released from HELD). The pay slip, salary sheet, ECR/ESIC file, month
 * release and the monthly running totals go by the payroll month. It is never before the work month.</p>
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
     * an unworked {@code WEEK_OFF} row keeps that row's id, plan §18 AP-3).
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

    /** The day earned less than the minimum wage before the top-up (the engine's "low day"). */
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

    /** The credit a {@link CreditType#CORRECTION} fixes (Phase 2). */
    @Column(name = "corrects_credit_id", updatable = false)
    private UUID correctsCreditId;

    protected PayrollCredit() {
        // required by JPA
    }

    /**
     * A new credit. A held draft starts {@link PayrollCreditStatus#HELD} (its month and exit flags don't matter yet:
     * they are worked out again when it is released); any other starts by {@link #releaseKindFor}: RELEASED at
     * {@link Draft#at()} with that kind, or PENDING.
     *
     * @throws NullPointerException     when a required value is missing (its name is the message)
     * @throws IllegalArgumentException when the payroll month is before the month the day was worked
     */
    public PayrollCredit(Draft d) {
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
     * Nothing changes when a check fails.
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
}
