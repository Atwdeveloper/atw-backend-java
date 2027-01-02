package in.anytimework.atwbackend.payroll.credit;

import in.anytimework.atwbackend.attendance.jobs.application.PayrollCreditSweepService;
import in.anytimework.atwbackend.attendance.jobs.application.SweepOutcome;
import in.anytimework.atwbackend.payroll.application.PayrollMonthCloseService;
import in.anytimework.atwbackend.payroll.application.PayrollMonthCloseView;
import in.anytimework.atwbackend.payroll.application.PayrollReportService;
import in.anytimework.atwbackend.payroll.application.PayslipView;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.Assignment;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.Company;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.CreditRow;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.ExitMarker;
import in.anytimework.atwbackend.payroll.credit.application.MonthEndAdjustmentSnapshot;
import in.anytimework.atwbackend.payroll.credit.application.PayrollCreditView;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditRepository;
import in.anytimework.atwbackend.payroll.domain.PayrollMonthCloseState;
import in.anytimework.atwbackend.vacancy.application.VacancyApplicationService;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import in.anytimework.atwbackend.vacancy.domain.WorkerRemovalReason;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.OCT_1;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.OCT_31;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.SHIFT_END;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.SHIFT_START;
import static in.anytimework.atwbackend.payroll.credit.MonthEndWalkFixture.EXCUSED;
import static in.anytimework.atwbackend.payroll.credit.MonthEndWalkFixture.SALARY_DAY;
import static in.anytimework.atwbackend.payroll.credit.MonthEndWalkFixture.UNEXCUSED;
import static in.anytimework.atwbackend.payroll.credit.MonthEndWalkFixture.only;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The money states of a month-end adjustment (payroll redesign step 2b, plan §18 AU; rules R9 and R14), on the real
 * database through the payroll walk ({@link PayrollCreditSweepService#sweepOne}): an adjustment follows its month's
 * Salary days. It is PENDING while the assignment runs and RELEASED (kind MONTH_RELEASE) with its month; RELEASED at
 * once (kind EXIT) when the worker has left, and then, being below zero, money to recover from the worker; HELD while an
 * unpaid trial is undecided, released when the trial is passed and forfeited when it is not.
 *
 * <p>Every test runs with Fixed 26 Month days in October 2026, written with SQL before it and deleted after it
 * ({@link MonthEndWalkFixture#fixedMonthDays}: the test month must be over, and the Payroll Settings service only
 * schedules future dates). The amounts, each worked out separately (Python, Decimal) before it was written here: a
 * ₹20,000 Salary with two unpaid absences gives 20,000 × 2 × (1/31 − 1/26) = −248.138958 (Example 4), for the whole
 * month (E = 31) and for a trial's window of 5 or 4 employed days alike (the formula's figure stays above 0 and the
 * "never take back more than was paid" floor isn't reached); a ₹30,000 leaver employed 1-10 Oct with one unpaid absence
 * gives 30,000 × 10/31 − 30,000/26 − 30,000 × 9/31 = −186.104218, whose pay slip shows 186.10 to recover.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class MonthEndAdjustmentMoneyStateIntegrationTest {

    private static final YearMonth OCTOBER = YearMonth.of(2026, 10);
    private static final LocalDate OCT_7 = LocalDate.of(2026, 10, 7);
    private static final LocalDate OCT_10 = LocalDate.of(2026, 10, 10);
    private static final LocalDate OCT_13 = LocalDate.of(2026, 10, 13);
    private static final LocalDate OCT_14 = LocalDate.of(2026, 10, 14);
    private static final LocalDate OCT_27 = LocalDate.of(2026, 10, 27);
    private static final LocalDate OCT_28 = LocalDate.of(2026, 10, 28);
    private static final LocalDate OCT_29 = LocalDate.of(2026, 10, 29);
    private static final LocalDate OCT_30 = LocalDate.of(2026, 10, 30);
    private static final LocalDate NOV_1 = LocalDate.of(2026, 11, 1);
    /**
     * A vacancy end date ahead of whatever day the suite runs: the assignment still runs, so its worker hasn't left and
     * nothing is released at an exit.
     */
    private static final LocalDate STILL_RUNNING = LocalDate.now(CreditTestFixture.IST).plusDays(60);

    private static final BigDecimal SALARY = new BigDecimal("20000.00");
    /** Example 4: 20,000 × 2 × (1/31 − 1/26). */
    private static final BigDecimal EXAMPLE_4 = new BigDecimal("-248.138958");
    private static final BigDecimal LEAVER_SALARY = new BigDecimal("30000.00");
    /** 1-10 Oct employed, 7 Oct unpaid: 30,000 × 10/31 − 30,000/26 − 30,000 × 9/31. */
    private static final BigDecimal LEAVER_ADJUSTMENT = new BigDecimal("-186.104218");
    /** Example 4's two unpaid absences. */
    private static final Map<LocalDate, String> EXAMPLE_4_ABSENCES = Map.of(OCT_13, UNEXCUSED, OCT_14, EXCUSED);
    /** The unpaid trial: 2 days, the most a Salary vacancy may have; passed only by more than 2 full days' work. */
    private static final int TRIAL_DAYS = 2;

    @Autowired
    private ApplicationContext context;
    @Autowired
    private PayrollCreditSweepService sweep;
    @Autowired
    private PayrollMonthCloseService monthCloses;
    @Autowired
    private PayrollReportService reports;
    @Autowired
    private VacancyApplicationService vacancyApplications;
    @Autowired
    private PayrollCreditRepository credits;
    @Autowired
    private JdbcTemplate jdbc;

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

    /**
     * A running assignment's adjustment waits with its month's Salary days (PENDING, paid in October), and the admin's
     * "Release last month" releases it with them: RELEASED, kind MONTH_RELEASE. The company is the test's own, so its
     * October holds only this assignment's 29 Salary days and the adjustment; November's first day stays PENDING.
     */
    @Test
    void aRunningAssignmentsAdjustment_isPending_andIsReleasedWithItsMonth() {
        walk.fixedMonthDays(26, OCTOBER, OCTOBER);
        Company company = fx.newCompany();
        Assignment a = fx.assign(fx.newWorker(), company, VacancyType.SALARY, SALARY, OCT_1, STILL_RUNNING, false,
                null, null, false);
        walk.attendance(a, OCT_1, OCT_31, EXAMPLE_4_ABSENCES, Set.of());
        sweep.sweepOne(a.applicationId());
        List<CreditRow> adjustments = walk.adjustments(a);
        assertThat(adjustments).hasSize(1);
        CreditRow pending = adjustments.get(0);
        assertThat(pending.gross()).isEqualByComparingTo(EXAMPLE_4);
        assertThat(pending.status()).as("Salary pay waits for its month's release").isEqualTo("PENDING");
        assertThat(pending.releaseKind()).isNull();
        assertThat(pending.releasedAt()).isNull();
        assertThat(pending.payrollMonth()).isEqualTo(OCT_1);
        assertThat(pendingCreditsPaidIn(company, OCTOBER)).as("October's 29 Salary days and the adjustment")
                .isEqualTo(30);

        PayrollMonthCloseView released = monthCloses.closeEarnings(company.id(), OCTOBER, fx.adminId());

        assertThat(released.changed()).isTrue();
        assertThat(released.state()).isEqualTo(PayrollMonthCloseState.EARNINGS_CLOSED);
        assertThat(released.creditsReleased()).isEqualTo(30);
        CreditRow adjustment = fx.credit(pending.id());
        assertThat(adjustment.status()).isEqualTo("RELEASED");
        assertThat(adjustment.releaseKind()).isEqualTo("MONTH_RELEASE");
        assertThat(adjustment.releasedAt()).isNotNull();
        assertThat(adjustment.payrollMonth()).as("released where it is paid").isEqualTo(OCT_1);
        assertThat(adjustment.gross()).isEqualByComparingTo(EXAMPLE_4);
        assertThat(only(fx.credits(a.applicationId()), NOV_1, SALARY_DAY).status())
                .as("November's pay waits for November's release").isEqualTo("PENDING");
    }

    /**
     * A leaver (removed by the company; last employed day 10 Oct, worked): the walk checks October right after the
     * leaving day, the window 1-10 Oct, and the adjustment is dated on it and RELEASED at once with kind EXIT, like the
     * leaver's days. Below zero and released after those days were, it is money to recover (R14):
     * {@link PayrollCreditView#isToRecover} says so, and the pay slip shows the amount.
     */
    @Test
    void aLeaversAdjustment_isReleasedAtTheExit_andIsMoneyToRecover() {
        walk.fixedMonthDays(26, OCTOBER, OCTOBER);
        UUID worker = fx.newWorker();
        Assignment a = fx.assign(worker, fx.company(), VacancyType.SALARY, LEAVER_SALARY, OCT_1, OCT_31, false, null,
                null, false);
        walk.attendance(a, OCT_1, OCT_10, Map.of(OCT_7, UNEXCUSED), Set.of());
        // A COMPANY_REMOVAL through the real removal (it records the reason and rating the database requires), moved
        // to the evening of 10 Oct, a day they worked: their last employed day is 10 Oct.
        vacancyApplications.removeWorker(a.vacancyId(), worker, WorkerRemovalReason.PERFORMANCE, 2, false,
                fx.adminId());
        fx.backdateAssignmentEnd(a.applicationId(), OCT_10, LocalTime.of(19, 0));

        SweepOutcome outcome = sweep.sweepOne(a.applicationId());

        assertThat(outcome.creditsCreated()).as("1-10 Oct less the unpaid 7 Oct").isEqualTo(9);
        assertThat(outcome.settled()).isTrue();
        List<CreditRow> adjustments = walk.adjustments(a);
        assertThat(adjustments).hasSize(1);
        CreditRow adjustment = adjustments.get(0);
        assertThat(adjustment.date()).as("the leaving day, the last of the month's window").isEqualTo(OCT_10);
        assertThat(adjustment.gross()).isEqualByComparingTo(LEAVER_ADJUSTMENT);
        assertThat(adjustment.net()).isEqualByComparingTo(LEAVER_ADJUSTMENT);
        assertThat(adjustment.status()).isEqualTo("RELEASED");
        assertThat(adjustment.releaseKind()).isEqualTo("EXIT");
        assertThat(adjustment.releasedAt()).isNotNull();
        assertThat(adjustment.payrollMonth()).isEqualTo(OCT_1);
        assertThat(fx.exitMarker(a.applicationId())).contains(new ExitMarker("ENDED", null));
        MonthEndAdjustmentSnapshot snapshot = walk.snapshot(adjustment.id());
        assertThat(snapshot.firstDay()).isEqualTo(OCT_1);
        assertThat(snapshot.lastDay()).isEqualTo(OCT_10);
        assertThat(snapshot.employedDays()).isEqualTo(10);
        assertThat(snapshot.unpaidAbsenceDates()).containsExactly(OCT_7);
        assertThat(snapshot.salary()).isEqualByComparingTo(LEAVER_SALARY);
        assertThat(snapshot.floorApplied()).isFalse();

        Instant firstSalaryRelease = credits.findFirstSalaryDayRelease(a.applicationId(), OCT_1, OCT_31);
        assertThat(firstSalaryRelease).as("the leaver's first day, released at the exit before the adjustment")
                .isBefore(adjustment.releasedAt().toInstant());
        assertThat(PayrollCreditView.isToRecover(credits.findById(adjustment.id()).orElseThrow(),
                () -> firstSalaryRelease)).as("released and below zero, after the month's days").isTrue();
        PayslipView payslip = reports.payslip(worker, OCTOBER);
        assertThat(payslip.toRecover()).as("186.104218, rounded like the negative net it is")
                .isEqualByComparingTo("186.10");
    }

    /**
     * An unpaid trial not decided yet holds the month's Salary days, so the adjustment posted with them is HELD too,
     * marked as trial pay (the trial's 2 full days are not more than its 2 days; 31 Oct has no attendance yet and
     * waits). A third full day passes the trial: the next walk releases the held credits first, the adjustment with
     * them (PENDING, still marked trial pay), and the month's figure doesn't change, so nothing more is posted.
     */
    @Test
    void anUnpaidTrialsHeldAdjustment_isReleasedWhenTheTrialIsPassed() {
        walk.fixedMonthDays(26, OCTOBER, OCTOBER);
        Assignment a = fx.assign(fx.newWorker(), fx.company(), VacancyType.SALARY, SALARY, OCT_27, STILL_RUNNING,
                false, TRIAL_DAYS, null, false);
        walk.attendance(a, OCT_27, OCT_31, Map.of(OCT_29, UNEXCUSED, OCT_30, EXCUSED), Set.of(OCT_31));

        SweepOutcome first = sweep.sweepOne(a.applicationId());

        assertThat(first.creditsCreated()).as("27 and 28 Oct").isEqualTo(2);
        assertThat(walk.creditsOfType(a, SALARY_DAY)).extracting(CreditRow::status).containsExactly("HELD", "HELD");
        List<CreditRow> adjustments = walk.adjustments(a);
        assertThat(adjustments).hasSize(1);
        CreditRow held = adjustments.get(0);
        assertThat(held.date()).isEqualTo(OCT_31);
        assertThat(held.gross()).isEqualByComparingTo(EXAMPLE_4);
        assertThat(held.status()).isEqualTo("HELD");
        assertThat(held.trial()).isTrue();
        assertThat(held.releaseKind()).isNull();
        assertThat(held.payrollMonth()).isEqualTo(OCT_1);
        MonthEndAdjustmentSnapshot snapshot = walk.snapshot(held.id());
        assertThat(snapshot.firstDay()).isEqualTo(OCT_27);
        assertThat(snapshot.employedDays()).isEqualTo(5);
        assertThat(snapshot.unpaidAbsenceDates()).containsExactly(OCT_29, OCT_30);
        assertThat(snapshot.waitingDates()).containsExactly(OCT_31);

        fx.present(a, OCT_31, SHIFT_START, SHIFT_END, null);
        SweepOutcome second = sweep.sweepOne(a.applicationId());

        assertThat(second.creditsCreated()).as("31 Oct and Sunday 1 Nov").isEqualTo(2);
        CreditRow released = fx.credit(held.id());
        assertThat(released.status()).as("released with the trial's other credits").isEqualTo("PENDING");
        assertThat(released.trial()).as("still marked as trial pay").isTrue();
        assertThat(released.releaseKind()).isNull();
        assertThat(released.gross()).isEqualByComparingTo(EXAMPLE_4);
        assertThat(walk.creditsOfType(a, SALARY_DAY)).extracting(CreditRow::status).containsOnly("PENDING");
        assertThat(walk.adjustments(a)).as("31 Oct worked: the month's figure is unchanged").extracting(CreditRow::id)
                .containsExactly(held.id());
    }

    /**
     * An unpaid trial that ends undecided (the vacancy ended on 30 Oct after 2 full days, not more than the trial's 2):
     * the adjustment is posted HELD with the month's Salary days and forfeited with them when the walk settles the
     * assignment. Walked again, the month has no Salary day left to adjust, so nothing more is posted.
     */
    @Test
    void anUnpaidTrialsHeldAdjustment_isForfeitedWhenTheTrialFails() {
        walk.fixedMonthDays(26, OCTOBER, OCTOBER);
        Assignment a = fx.assign(fx.newWorker(), fx.company(), VacancyType.SALARY, SALARY, OCT_27, OCT_30, false,
                TRIAL_DAYS, null, false);
        walk.attendance(a, OCT_27, OCT_30, Map.of(OCT_29, UNEXCUSED, OCT_30, EXCUSED), Set.of());

        SweepOutcome outcome = sweep.sweepOne(a.applicationId());

        assertThat(outcome.creditsCreated()).as("27 and 28 Oct").isEqualTo(2);
        assertThat(outcome.settled()).isTrue();
        List<CreditRow> adjustments = walk.adjustments(a);
        assertThat(adjustments).hasSize(1);
        CreditRow adjustment = adjustments.get(0);
        assertThat(adjustment.date()).as("the vacancy's last day").isEqualTo(OCT_30);
        assertThat(adjustment.gross()).isEqualByComparingTo(EXAMPLE_4);
        assertThat(adjustment.status()).isEqualTo("FORFEITED");
        assertThat(adjustment.trial()).isTrue();
        assertThat(adjustment.releaseKind()).isNull();
        assertThat(adjustment.releasedAt()).isNull();
        MonthEndAdjustmentSnapshot snapshot = walk.snapshot(adjustment.id());
        assertThat(snapshot.firstDay()).isEqualTo(OCT_27);
        assertThat(snapshot.lastDay()).isEqualTo(OCT_30);
        assertThat(snapshot.employedDays()).isEqualTo(4);
        assertThat(snapshot.unpaidAbsenceDates()).containsExactly(OCT_29, OCT_30);
        assertThat(walk.creditsOfType(a, SALARY_DAY)).extracting(CreditRow::status)
                .containsExactly("FORFEITED", "FORFEITED");
        assertThat(walk.creditsOfType(a, SALARY_DAY)).extracting(CreditRow::date).containsExactly(OCT_27, OCT_28);

        SweepOutcome again = sweep.sweepOne(a.applicationId());

        assertThat(again.creditsCreated()).isZero();
        assertThat(again.settled()).isTrue();
        assertThat(walk.adjustments(a)).singleElement().satisfies(c -> {
            assertThat(c.id()).isEqualTo(adjustment.id());
            assertThat(c.status()).isEqualTo("FORFEITED");
        });
    }

    // ============================================================================================== helpers

    /** How many of the company's credits paid in {@code month} are PENDING. */
    private int pendingCreditsPaidIn(Company company, YearMonth month) {
        Integer count = jdbc.queryForObject("SELECT count(*) FROM payroll_credit WHERE company_id = ? "
                + "AND payroll_month = ? AND status = 'PENDING'", Integer.class, company.id(), month.atDay(1));
        return count == null ? 0 : count;
    }
}
