package in.anytimework.atwbackend.payroll.credit;

import in.anytimework.atwbackend.attendance.jobs.application.PayrollCreditSweepService;
import in.anytimework.atwbackend.attendance.jobs.application.PayrollSweepResult.WaitingReason;
import in.anytimework.atwbackend.attendance.jobs.application.SweepOutcome;
import in.anytimework.atwbackend.payroll.application.lookup.MonthEndAdjustmentTrigger;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCreditIngestionService;
import in.anytimework.atwbackend.payroll.application.lookup.MonthEndAdjustmentResult;
import in.anytimework.atwbackend.payroll.application.lookup.SalaryMonthFacts;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.Assignment;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.CreditRow;
import in.anytimework.atwbackend.payroll.credit.MonthEndWalkFixture.Refusal;
import in.anytimework.atwbackend.payroll.credit.application.MonthEndAdjustmentSnapshot;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.OCT_1;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.OCT_31;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.money;
import static in.anytimework.atwbackend.payroll.credit.MonthEndWalkFixture.EXCUSED;
import static in.anytimework.atwbackend.payroll.credit.MonthEndWalkFixture.MONTH_END_ADJUSTMENT;
import static in.anytimework.atwbackend.payroll.credit.MonthEndWalkFixture.SALARY_DAY;
import static in.anytimework.atwbackend.payroll.credit.MonthEndWalkFixture.UNEXCUSED;
import static in.anytimework.atwbackend.payroll.credit.MonthEndWalkFixture.only;
import static in.anytimework.atwbackend.payroll.credit.MonthEndWalkFixture.serverError;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The Fixed-mode month-end adjustment on the payroll walk (payroll redesign step 2b, plan §18 AU; rules R3-R9, R12),
 * end to end on the real database: attendance rows in, {@link PayrollCreditSweepService#sweepOne} walks them, payroll
 * posts the month's adjustment right after the month's last employed day (R7a), in a transaction of its own.
 *
 * <p><b>The facts</b> are Example 4 (plan §5 "Salary month"): a ₹20,000 Salary, October 2026 (31 days), two unpaid
 * absences (13 Oct unexcused, 14 Oct excused), every other working day worked 09:00-18:00, Sundays the week-off. In
 * Calendar mode the 29 Salary day credits (645.161290 each) make the month, 18,709.68. With Fixed 26 Month days in force
 * the month's adjustment is 20,000 × 2 × (1/31 − 1/26) = −248.138958 (the month 18,461.54); a third unpaid absence
 * makes the target −372.208437, so the difference posted then is −124.069479; November (30 days) with one unpaid
 * absence gives 20,000 × (1/30 − 1/26) = −102.564103. Every amount was worked out separately (Python, Decimal) before it
 * was written here; none reaches the "never take back more than was paid" floor.</p>
 *
 * <p><b>Fixed 26 for a past month.</b> The months walked must be over, so they are October and November 2026, as in
 * {@link CreditTestFixture}; the Payroll Settings service only schedules future dates, so
 * {@link MonthEndWalkFixture#fixedMonthDays} writes the setting's rows with SQL before the walk (a Salary day credit
 * saves the Month days in force on its date) and they are deleted after each test.</p>
 *
 * <p><b>Two kinds of assignment.</b> One whose vacancy ended on the month's last day (31 Oct or 30 Nov, in the past) is
 * walked to its end in one sweep and settled; its pay is released at the exit (the walk records it first), so its
 * adjustment is RELEASED with kind EXIT. One still running (its vacancy ends {@link #STILL_RUNNING}) has no exit: its
 * adjustment stays PENDING for its month's release, and the walk goes on to yesterday, every later working day waiting
 * for attendance.</p>
 *
 * <p><b>Failures</b> are made with a CHECK added for a moment ({@link MonthEndWalkFixture#whileRefusing}), as
 * {@code LateNoticeArrearsIntegrationTest} does: it refuses some of one assignment's credits, standing in for any
 * database failure. Each test creates its own worker and assignment and deletes them, and its Month days rows, after.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class MonthEndAdjustmentWalkIntegrationTest {

    private static final YearMonth OCTOBER = YearMonth.of(2026, 10);
    private static final YearMonth NOVEMBER = YearMonth.of(2026, 11);
    private static final LocalDate OCT_13 = LocalDate.of(2026, 10, 13);
    private static final LocalDate OCT_14 = LocalDate.of(2026, 10, 14);
    private static final LocalDate OCT_20 = LocalDate.of(2026, 10, 20);
    private static final LocalDate OCT_21 = LocalDate.of(2026, 10, 21);
    private static final LocalDate OCT_30 = LocalDate.of(2026, 10, 30);
    private static final LocalDate NOV_1 = LocalDate.of(2026, 11, 1);
    private static final LocalDate NOV_2 = LocalDate.of(2026, 11, 2);
    private static final LocalDate NOV_17 = LocalDate.of(2026, 11, 17);
    private static final LocalDate NOV_30 = LocalDate.of(2026, 11, 30);
    /**
     * A vacancy end date ahead of whatever day the suite runs: the assignment still runs, so its worker hasn't left and
     * nothing is released at an exit.
     */
    private static final LocalDate STILL_RUNNING = LocalDate.now(CreditTestFixture.IST).plusDays(60);

    private static final BigDecimal SALARY = new BigDecimal("20000.00");
    /** Example 4: 20,000 × 2 × (1/31 − 1/26). */
    private static final BigDecimal EXAMPLE_4 = new BigDecimal("-248.138958");
    /** Three unpaid absences in October: 20,000 × 3 × (1/31 − 1/26). */
    private static final BigDecimal THREE_ABSENCES = new BigDecimal("-372.208437");
    /** What the third absence adds to what is posted: −372.208437 − (−248.138958). */
    private static final BigDecimal THIRD_ABSENCE = new BigDecimal("-124.069479");
    /** November (30 days), one unpaid absence: 20,000 × (1/30 − 1/26). */
    private static final BigDecimal NOVEMBER_ONE_ABSENCE = new BigDecimal("-102.564103");
    /** Example 4's two unpaid absences. */
    private static final Map<LocalDate, String> EXAMPLE_4_ABSENCES = Map.of(OCT_13, UNEXCUSED, OCT_14, EXCUSED);

    @Autowired
    private ApplicationContext context;
    @Autowired
    private PayrollCreditSweepService sweep;
    @Autowired
    private PayrollCreditIngestionService ingestion;
    @Autowired
    private PlatformTransactionManager transactionManager;

    private CreditTestFixture fx;
    private MonthEndWalkFixture walk;

    @BeforeAll
    void createMasterData() {
        fx = new CreditTestFixture(context);
        fx.createMasterData();
        walk = new MonthEndWalkFixture(fx, context);
    }

    @AfterEach
    void deleteTheTestsOwnRows() {
        try {
            walk.deleteMonthDays();
        } finally {
            fx.cleanUp();
        }
    }

    @AfterAll
    void deleteMasterData() {
        if (fx != null) {
            fx.deleteMasterData();
        }
    }

    // ========================================================================================= the month's end

    /**
     * Example 4 with Fixed 26, on an assignment whose vacancy ended on 31 Oct: one sweep credits the month's 29 Salary
     * days, posts the month's adjustment once, right after 31 Oct, and settles the assignment. The adjustment is a
     * Salary month line (no attendance row, no statutory, fund or deduction, one wallet line in the Pay Rate Breakup),
     * dated on the month's last day, paid in October, numbered 1, released at the exit like the month's days; its
     * snapshot holds the facts it was worked out from. A second sweep checks the month again before settling and
     * posts nothing.
     */
    @Test
    void theWalk_postsExample4OnceAtTheMonthsEnd_andASecondWalkPostsNothing() {
        walk.fixedMonthDays(26, OCTOBER, OCTOBER);
        Assignment a = salary(OCT_1, OCT_31);
        walk.attendance(a, OCT_1, OCT_31, EXAMPLE_4_ABSENCES, Set.of());

        SweepOutcome first = sweep.sweepOne(a.applicationId());

        assertThat(first.creditsCreated()).as("31 Salary days less the 2 unpaid absences").isEqualTo(29);
        assertThat(first.waiting()).isNull();
        assertThat(first.settled()).isTrue();
        List<CreditRow> adjustments = walk.adjustments(a);
        assertThat(adjustments).hasSize(1);
        CreditRow adjustment = adjustments.get(0);
        assertThat(adjustment.type()).isEqualTo(MONTH_END_ADJUSTMENT);
        assertThat(adjustment.date()).as("the month's last employed day").isEqualTo(OCT_31);
        assertThat(adjustment.gross()).isEqualByComparingTo(EXAMPLE_4);
        assertThat(adjustment.net()).as("nothing else on it").isEqualByComparingTo(EXAMPLE_4);
        assertThat(adjustment.workerStatutory()).isEqualByComparingTo("0");
        assertThat(adjustment.companyStatutory()).isEqualByComparingTo("0");
        assertThat(adjustment.fund()).isEqualByComparingTo("0");
        assertThat(adjustment.deductions()).isEqualByComparingTo("0");
        assertThat(adjustment.minWageTopUp()).isEqualByComparingTo("0");
        assertThat(adjustment.attendanceId()).isNull();
        assertThat(adjustment.overtimeMinutes()).isNull();
        assertThat(adjustment.vacancyType()).isEqualTo("SALARY");
        assertThat(adjustment.trial()).isFalse();
        assertThat(adjustment.payrollMonth()).isEqualTo(OCT_1);
        assertThat(adjustment.status()).as("released at the exit, like the month's days").isEqualTo("RELEASED");
        assertThat(adjustment.releaseKind()).isEqualTo("EXIT");
        assertThat(adjustment.releasedAt()).isNotNull();
        assertThat(walk.adjustmentSeq(adjustment.id())).isEqualTo(1);
        assertThat(fx.earningLines(adjustment.id())).singleElement().satisfies(line -> {
            assertThat(line.componentId()).isNull();
            assertThat(line.lineKind()).isEqualTo(MONTH_END_ADJUSTMENT);
            assertThat(line.section()).isEqualTo("PAY_RATE_BREAKUP");
            assertThat(line.insidePayRate()).isTrue();
            assertThat(line.extraPayPart()).isFalse();
            assertThat(line.goesTo()).isEqualTo("WALLET");
            assertThat(line.amount()).isEqualByComparingTo(EXAMPLE_4);
        });

        CreditRow lastSalaryDay = only(fx.credits(a.applicationId()), OCT_31, SALARY_DAY);
        assertThat(fx.snapshotValue(lastSalaryDay.id(), "monthDays", "mode")).as("the Month days it saved")
                .contains("FIXED");
        assertThat(fx.snapshotValue(lastSalaryDay.id(), "monthDays", "days")).contains("26");
        MonthEndAdjustmentSnapshot snapshot = walk.snapshot(adjustment.id());
        assertThat(snapshot.kind()).isEqualTo(MonthEndAdjustmentSnapshot.KIND);
        assertThat(snapshot.workMonth()).isEqualTo(OCTOBER);
        assertThat(snapshot.trigger()).isEqualTo(MonthEndAdjustmentTrigger.WALK.name());
        assertThat(snapshot.salary()).isEqualByComparingTo(SALARY);
        assertThat(snapshot.salarySource()).isEqualTo(MonthEndAdjustmentSnapshot.LATEST_SALARY_DAY);
        assertThat(snapshot.salaryCreditId()).isEqualTo(lastSalaryDay.id());
        assertThat(snapshot.daysInMonth()).isEqualTo(31);
        assertThat(snapshot.fixedDays()).isEqualTo(26);
        assertThat(snapshot.absenceDivisor()).isEqualTo(26);
        assertThat(snapshot.firstDay()).isEqualTo(OCT_1);
        assertThat(snapshot.lastDay()).isEqualTo(OCT_31);
        assertThat(snapshot.employedDays()).isEqualTo(31);
        assertThat(snapshot.unpaidAbsenceDates()).containsExactly(OCT_13, OCT_14);
        assertThat(snapshot.paidLeaveDates()).isEmpty();
        assertThat(snapshot.waitingDates()).isEmpty();
        assertThat(snapshot.paidSalary()).as("what the Salary days paid to the wallet in the Pay Rate Breakup")
                .isEqualByComparingTo(walk.salaryPaidToWallet(a, OCTOBER));
        assertThat(snapshot.formulaAdjustment()).isEqualByComparingTo(EXAMPLE_4);
        assertThat(snapshot.floorApplied()).isFalse();
        assertThat(snapshot.target()).isEqualByComparingTo(EXAMPLE_4);
        assertThat(snapshot.postedBefore()).isEqualByComparingTo("0");
        assertThat(snapshot.difference()).isEqualByComparingTo(EXAMPLE_4);

        assertThat(money(walk.insidePayRateOfType(a, SALARY_DAY))).as("the Salary days: Calendar's month")
                .isEqualByComparingTo("18709.68");
        assertThat(money(fx.insidePayRateTotal(a.applicationId()))).as("Example 4's Fixed 26 month")
                .isEqualByComparingTo("18461.54");
        assertThat(walk.settledThrough(a)).isEqualTo(OCT_31);

        SweepOutcome second = sweep.sweepOne(a.applicationId());

        assertThat(second.creditsCreated()).isZero();
        assertThat(second.waiting()).isNull();
        assertThat(second.settled()).isTrue();
        assertThat(walk.adjustments(a)).as("the check before settling found nothing to change")
                .extracting(CreditRow::id).containsExactly(adjustment.id());
        assertThat(fx.credits(a.applicationId())).as("29 Salary days and the adjustment").hasSize(30);
    }

    /** The same month in Calendar mode (the setting's starting value): the Salary days make the month, nothing more. */
    @Test
    void inCalendarMode_theWalkPostsNoAdjustment() {
        assertThat(walk.monthDaysModeOn(OCT_31)).as("precondition: Calendar Month days in force in October")
                .isEqualTo("CALENDAR");
        Assignment a = salary(OCT_1, OCT_31);
        walk.attendance(a, OCT_1, OCT_31, EXAMPLE_4_ABSENCES, Set.of());

        SweepOutcome outcome = sweep.sweepOne(a.applicationId());

        assertThat(outcome.creditsCreated()).isEqualTo(29);
        assertThat(outcome.settled()).isTrue();
        assertThat(walk.adjustments(a)).isEmpty();
        CreditRow lastSalaryDay = only(fx.credits(a.applicationId()), OCT_31, SALARY_DAY);
        assertThat(fx.snapshotValue(lastSalaryDay.id(), "monthDays", "mode")).contains("CALENDAR");
        assertThat(money(fx.insidePayRateTotal(a.applicationId()))).isEqualByComparingTo("18709.68");
    }

    /**
     * A day still waiting at the month's end doesn't hold the month back (R7a): on a running assignment 31 Oct has no
     * attendance yet, so the walk checks October right after it all the same and posts Example 4, the waiting day
     * named in the snapshot; the settled mark stops before it. Once 31 Oct turns out an unpaid absence, the next walk
     * resumes on it and posts only the difference, a second row of the month numbered 2 and dated 31 Oct too, worked
     * out with the salary the first row pinned. The first row is never changed.
     */
    @Test
    void aDayStillWaitingAtTheMonthsEnd_isPostedAsWaiting_andTheDifferenceFollowsWhenItTurnsIntoAnAbsence() {
        walk.fixedMonthDays(26, OCTOBER, OCTOBER);
        Assignment a = salary(OCT_1, STILL_RUNNING);
        walk.attendance(a, OCT_1, OCT_31, EXAMPLE_4_ABSENCES, Set.of(OCT_31));

        SweepOutcome first = sweep.sweepOne(a.applicationId());

        assertThat(first.creditsCreated()).as("1-30 Oct less the 2 unpaid absences").isEqualTo(28);
        assertThat(first.settled()).isFalse();
        assertThat(first.waiting().date()).isEqualTo(OCT_31);
        assertThat(first.waiting().reason()).isEqualTo(WaitingReason.ATTENDANCE_MISSING);
        List<CreditRow> posted = walk.adjustments(a);
        assertThat(posted).hasSize(1);
        CreditRow firstRow = posted.get(0);
        assertThat(firstRow.date()).isEqualTo(OCT_31);
        assertThat(firstRow.gross()).isEqualByComparingTo(EXAMPLE_4);
        assertThat(firstRow.status()).as("still running: Salary pay waits for its month's release")
                .isEqualTo("PENDING");
        assertThat(firstRow.releaseKind()).isNull();
        assertThat(firstRow.payrollMonth()).isEqualTo(OCT_1);
        assertThat(walk.adjustmentSeq(firstRow.id())).isEqualTo(1);
        MonthEndAdjustmentSnapshot firstSnapshot = walk.snapshot(firstRow.id());
        assertThat(firstSnapshot.trigger()).isEqualTo(MonthEndAdjustmentTrigger.WALK.name());
        assertThat(firstSnapshot.employedDays()).isEqualTo(31);
        assertThat(firstSnapshot.unpaidAbsenceDates()).containsExactly(OCT_13, OCT_14);
        assertThat(firstSnapshot.waitingDates()).containsExactly(OCT_31);
        assertThat(walk.settledThrough(a)).as("the run of settled days stops before the waiting day")
                .isEqualTo(OCT_30);
        assertThat(walk.creditsOfType(a, SALARY_DAY)).extracting(CreditRow::date)
                .as("31 Oct waits, and Sunday 1 Nov after it").doesNotContain(OCT_31, NOV_1);

        fx.absent(a, OCT_31, UNEXCUSED);
        SweepOutcome second = sweep.sweepOne(a.applicationId());

        assertThat(second.creditsCreated()).as("Sunday 1 Nov, a paid day off, no longer waits").isEqualTo(1);
        assertThat(second.waiting().date()).isEqualTo(NOV_2);
        List<CreditRow> adjustments = walk.adjustments(a);
        assertThat(adjustments).hasSize(2);
        assertThat(adjustments.get(0)).as("the first row is never changed").isEqualTo(firstRow);
        CreditRow difference = adjustments.get(1);
        assertThat(difference.date()).isEqualTo(OCT_31);
        assertThat(difference.gross()).isEqualByComparingTo(THIRD_ABSENCE);
        assertThat(difference.net()).isEqualByComparingTo(THIRD_ABSENCE);
        assertThat(difference.status()).isEqualTo("PENDING");
        assertThat(difference.payrollMonth()).isEqualTo(OCT_1);
        assertThat(walk.adjustmentSeq(difference.id())).isEqualTo(2);
        assertThat(adjustments.get(0).gross().add(difference.gross())).as("the month's adjustments add up to the target")
                .isEqualByComparingTo(THREE_ABSENCES);
        MonthEndAdjustmentSnapshot snapshot = walk.snapshot(difference.id());
        assertThat(snapshot.trigger()).isEqualTo(MonthEndAdjustmentTrigger.WALK.name());
        assertThat(snapshot.unpaidAbsenceDates()).containsExactly(OCT_13, OCT_14, OCT_31);
        assertThat(snapshot.waitingDates()).isEmpty();
        assertThat(snapshot.salarySource()).isEqualTo(MonthEndAdjustmentSnapshot.FIRST_ADJUSTMENT);
        assertThat(snapshot.salaryCreditId()).isEqualTo(firstRow.id());
        assertThat(snapshot.salary()).isEqualByComparingTo(SALARY);
        assertThat(snapshot.postedBefore()).isEqualByComparingTo(EXAMPLE_4);
        assertThat(snapshot.target()).isEqualByComparingTo(THREE_ABSENCES);
        assertThat(snapshot.difference()).isEqualByComparingTo(THIRD_ABSENCE);
        assertThat(only(fx.credits(a.applicationId()), NOV_1, SALARY_DAY).payrollMonth()).isEqualTo(NOV_1);
        assertThat(walk.settledThrough(a)).isEqualTo(NOV_1);
    }

    /**
     * Two months walked in one sweep (a vacancy of October and November, both over): each month's adjustment is posted
     * right after its own last day, October's first, each numbered 1 within its month and paid in its own month, both
     * released at the exit.
     */
    @Test
    void twoMonthsCaughtUpInOneWalk_arePostedOldestFirst() {
        walk.fixedMonthDays(26, OCTOBER, NOVEMBER);
        Assignment a = salary(OCT_1, NOV_30);
        walk.attendance(a, OCT_1, NOV_30, Map.of(OCT_13, UNEXCUSED, OCT_14, EXCUSED, NOV_17, UNEXCUSED), Set.of());

        SweepOutcome outcome = sweep.sweepOne(a.applicationId());

        assertThat(outcome.creditsCreated()).as("29 Salary days in October and 29 in November").isEqualTo(58);
        assertThat(outcome.settled()).isTrue();
        List<CreditRow> adjustments = walk.adjustments(a);
        assertThat(adjustments).extracting(CreditRow::date).containsExactly(OCT_31, NOV_30);
        assertThat(walk.adjustmentDatesAsWritten(a)).as("October's was written first").containsExactly(OCT_31, NOV_30);
        CreditRow october = adjustments.get(0);
        CreditRow november = adjustments.get(1);
        assertThat(october.gross()).isEqualByComparingTo(EXAMPLE_4);
        assertThat(november.gross()).isEqualByComparingTo(NOVEMBER_ONE_ABSENCE);
        assertThat(october.payrollMonth()).isEqualTo(OCT_1);
        assertThat(november.payrollMonth()).isEqualTo(NOV_1);
        assertThat(walk.adjustmentSeq(october.id())).as("numbered within its own month").isEqualTo(1);
        assertThat(walk.adjustmentSeq(november.id())).isEqualTo(1);
        assertThat(adjustments).allSatisfy(c -> {
            assertThat(c.status()).isEqualTo("RELEASED");
            assertThat(c.releaseKind()).isEqualTo("EXIT");
        });
        assertThat(walk.snapshot(october.id()).unpaidAbsenceDates()).containsExactly(OCT_13, OCT_14);
        MonthEndAdjustmentSnapshot snapshot = walk.snapshot(november.id());
        assertThat(snapshot.workMonth()).isEqualTo(NOVEMBER);
        assertThat(snapshot.daysInMonth()).isEqualTo(30);
        assertThat(snapshot.fixedDays()).isEqualTo(26);
        assertThat(snapshot.firstDay()).isEqualTo(NOV_1);
        assertThat(snapshot.lastDay()).isEqualTo(NOV_30);
        assertThat(snapshot.employedDays()).isEqualTo(30);
        assertThat(snapshot.unpaidAbsenceDates()).containsExactly(NOV_17);
        assertThat(snapshot.postedBefore()).as("October's row belongs to another month").isEqualByComparingTo("0");
        assertThat(snapshot.difference()).isEqualByComparingTo(NOVEMBER_ONE_ABSENCE);
    }

    // ============================================================================================== failures

    /**
     * Critique finding 1: a later day failing in the same walk doesn't lose the month before it. October is posted in
     * its own transaction right after 31 Oct, so when Sunday 1 Nov can't be saved the October row stays, and the mark
     * covers October. The next walk resumes on 1 Nov and doesn't post October again.
     */
    @Test
    void aLaterDayFailingInTheSameWalk_leavesTheEarlierMonthPosted() {
        walk.fixedMonthDays(26, OCTOBER, OCTOBER);
        Assignment a = salary(OCT_1, STILL_RUNNING);
        walk.attendance(a, OCT_1, OCT_31, EXAMPLE_4_ABSENCES, Set.of());

        Refusal refusal = walk.whileRefusing(a, "tmp_month_end_it_nov", "credit_date < DATE '2026-11-01'",
                () -> sweep.sweepOne(a.applicationId()));

        assertThat(refusal.thrown()).as("Sunday 1 Nov can't be saved").isNotNull();
        assertThat(serverError(refusal.thrown()).getConstraint()).isEqualTo(refusal.constraint());
        List<CreditRow> adjustments = walk.adjustments(a);
        assertThat(adjustments).as("October was posted at its end, before 1 Nov failed").hasSize(1);
        CreditRow october = adjustments.get(0);
        assertThat(october.date()).isEqualTo(OCT_31);
        assertThat(october.gross()).isEqualByComparingTo(EXAMPLE_4);
        assertThat(october.status()).isEqualTo("PENDING");
        assertThat(walk.settledThrough(a)).as("the mark covers October, its month checked").isEqualTo(OCT_31);
        assertThat(walk.creditsOfType(a, SALARY_DAY)).hasSize(29);
        assertThat(fx.credits(a.applicationId())).extracting(CreditRow::date).as("nothing saved for November")
                .allMatch(d -> d.isBefore(NOV_1));

        SweepOutcome next = sweep.sweepOne(a.applicationId());

        assertThat(next.creditsCreated()).as("Sunday 1 Nov").isEqualTo(1);
        only(fx.credits(a.applicationId()), NOV_1, SALARY_DAY);
        assertThat(walk.adjustments(a)).as("October isn't posted again").extracting(CreditRow::id)
                .containsExactly(october.id());
        assertThat(walk.settledThrough(a)).isEqualTo(NOV_1);
    }

    /**
     * A month-end posting that fails leaves the settled mark before the month's last day, so nothing skips the month:
     * 31 Oct itself was credited before the check (its own transaction), but the mark stays on 30 Oct and the
     * assignment isn't settled. The next walk resumes on 31 Oct, posts the month from its main pass, and settles.
     */
    @Test
    void aMonthEndPostingThatFails_leavesTheMarkBeforeTheMonthsLastDay_andTheNextWalkPostsIt() {
        walk.fixedMonthDays(26, OCTOBER, OCTOBER);
        Assignment a = salary(OCT_1, OCT_31);
        walk.attendance(a, OCT_1, OCT_31, EXAMPLE_4_ABSENCES, Set.of());

        Refusal refusal = walk.whileRefusing(a, "tmp_month_end_it_adj", "credit_type <> 'MONTH_END_ADJUSTMENT'",
                () -> sweep.sweepOne(a.applicationId()));

        assertThat(refusal.thrown()).as("the adjustment can't be saved").isNotNull();
        assertThat(serverError(refusal.thrown()).getConstraint()).isEqualTo(refusal.constraint());
        assertThat(walk.adjustments(a)).isEmpty();
        assertThat(walk.creditsOfType(a, SALARY_DAY)).as("31 Oct was credited before its month's check").hasSize(29)
                .extracting(CreditRow::date).contains(OCT_31);
        assertThat(walk.settledThrough(a)).as("before the month's last day: the next walk checks the month again")
                .isEqualTo(OCT_30);
        assertThat(fx.payrollSettledAt(a.applicationId())).isNull();

        SweepOutcome next = sweep.sweepOne(a.applicationId());

        assertThat(next.creditsCreated()).isZero();
        assertThat(next.settled()).isTrue();
        List<CreditRow> adjustments = walk.adjustments(a);
        assertThat(adjustments).hasSize(1);
        CreditRow adjustment = adjustments.get(0);
        assertThat(adjustment.date()).isEqualTo(OCT_31);
        assertThat(adjustment.gross()).isEqualByComparingTo(EXAMPLE_4);
        assertThat(adjustment.status()).isEqualTo("RELEASED");
        assertThat(adjustment.releaseKind()).isEqualTo("EXIT");
        assertThat(walk.adjustmentSeq(adjustment.id())).isEqualTo(1);
        assertThat(walk.snapshot(adjustment.id()).trigger()).as("posted by the main pass, which resumed on 31 Oct")
                .isEqualTo(MonthEndAdjustmentTrigger.WALK.name());
        assertThat(walk.settledThrough(a)).isEqualTo(OCT_31);
    }

    // =================================================================================== the safety check (R12)

    /**
     * The safety check (R12): two credited days turned into unpaid absences behind payroll's back (no correction), so
     * their Salary days still pay. The check before settling reaches 31 Oct and payroll refuses to post, naming the
     * dates; nothing is saved, and the mark moves back before the month's last day.
     */
    @Test
    void theSafetyCheck_refusesAMonthWhoseUnpaidAbsencesPayrollStillPays_namingTheDates() {
        walk.fixedMonthDays(26, OCTOBER, OCTOBER);
        Assignment a = salary(OCT_1, OCT_31);
        walk.attendance(a, OCT_1, OCT_31, EXAMPLE_4_ABSENCES, Set.of());
        assertThat(sweep.sweepOne(a.applicationId()).settled()).isTrue();
        assertThat(walk.adjustments(a)).hasSize(1);
        List<CreditRow> before = fx.credits(a.applicationId());

        walk.markAbsentWithoutCorrection(a, OCT_20);
        walk.markAbsentWithoutCorrection(a, OCT_21);

        assertThatThrownBy(() -> sweep.sweepOne(a.applicationId()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("The month-end adjustment for October 2026 can't be worked out: attendance says "
                        + "20 Oct 2026, 21 Oct 2026 were unpaid absences, but payroll still pays a Salary day for them. "
                        + "Correct the day first.");

        assertThat(fx.credits(a.applicationId())).as("nothing saved").isEqualTo(before);
        assertThat(walk.settledThrough(a)).as("the check moved the mark back before the month's last day")
                .isEqualTo(OCT_30);
    }

    /**
     * The same check called by itself, with facts that count one still-paid day as an unpaid absence (13 and 14 Oct are
     * unpaid and pay nothing): the message names that one date, and nothing is saved.
     */
    @Test
    void theSafetyCheck_namesTheOneDateStillPaid_andSavesNothing() {
        walk.fixedMonthDays(26, OCTOBER, OCTOBER);
        Assignment a = salary(OCT_1, OCT_31);
        walk.attendance(a, OCT_1, OCT_31, EXAMPLE_4_ABSENCES, Set.of());
        assertThat(sweep.sweepOne(a.applicationId()).settled()).isTrue();
        List<CreditRow> before = fx.credits(a.applicationId());
        SalaryMonthFacts facts = new SalaryMonthFacts(OCT_1, OCT_31, List.of(OCT_13, OCT_14, OCT_20), List.of(),
                List.of());

        assertThatThrownBy(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status ->
                ingestion.postMonthEndAdjustment(a.applicationId(), OCTOBER, MonthEndAdjustmentTrigger.CHECK,
                        () -> facts)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("The month-end adjustment for October 2026 can't be worked out: attendance says "
                        + "20 Oct 2026 was an unpaid absence, but payroll still pays a Salary day for it. "
                        + "Correct the day first.");

        assertThat(fx.credits(a.applicationId())).as("nothing saved").isEqualTo(before);
    }

    /**
     * Calendar mode is inert: with nothing posted for the month the figure is always 0, so payroll answers NO_CHANGE
     * without reading the facts at all. Facts that would trip the safety check (a still-paid day counted as unpaid)
     * refuse nothing, so a walk on Calendar Month days (production) can never be blocked by the adjustment.
     */
    @Test
    void inCalendarMode_nothingPosted_theFactsAreNeverRead_soTheSafetyCheckCanNeverRefuse() {
        assertThat(walk.monthDaysModeOn(OCT_31)).as("precondition: Calendar Month days in force in October")
                .isEqualTo("CALENDAR");
        Assignment a = salary(OCT_1, OCT_31);
        walk.attendance(a, OCT_1, OCT_31, EXAMPLE_4_ABSENCES, Set.of());
        assertThat(sweep.sweepOne(a.applicationId()).settled()).isTrue();
        List<CreditRow> before = fx.credits(a.applicationId());
        int[] reads = {0};
        SalaryMonthFacts stillPaidCountedUnpaid = new SalaryMonthFacts(OCT_1, OCT_31, List.of(OCT_20), List.of(),
                List.of());

        MonthEndAdjustmentResult result = new TransactionTemplate(transactionManager).execute(status ->
                ingestion.postMonthEndAdjustment(a.applicationId(), OCTOBER, MonthEndAdjustmentTrigger.CHECK, () -> {
                    reads[0]++;
                    return stillPaidCountedUnpaid;
                }));

        assertThat(result.outcome()).isEqualTo(MonthEndAdjustmentResult.Outcome.NO_CHANGE);
        assertThat(reads[0]).as("the facts are never read in Calendar mode").isZero();
        assertThat(fx.credits(a.applicationId())).as("nothing saved").isEqualTo(before);
    }

    // ============================================================================================== helpers

    /** A ₹20,000 Salary assignment of a new worker from {@code start} to {@code end}, with no trial. */
    private Assignment salary(LocalDate start, LocalDate end) {
        return fx.assign(fx.newWorker(), fx.company(), VacancyType.SALARY, SALARY, start, end, false, null, null,
                false);
    }
}
