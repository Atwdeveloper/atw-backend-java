package in.anytimework.atwbackend.payroll.credit;

import in.anytimework.atwbackend.attendance.jobs.application.PayrollCreditSweepService;
import in.anytimework.atwbackend.attendance.jobs.application.SweepOutcome;
import in.anytimework.atwbackend.payroll.application.PayrollMonthCloseService;
import in.anytimework.atwbackend.payroll.application.PayrollMonthCloseView;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCreditIngestionService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.Assignment;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.Company;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.CreditRow;
import in.anytimework.atwbackend.payroll.domain.PayrollMonthCloseState;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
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
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.LUNCH_MINUTES;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.OCT_1;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.OCT_31;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.SHIFT_END;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.SHIFT_START;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.instant;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.money;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Concurrency tests of the payroll credit writer (payroll redesign steps 1f and 1h-3) against the real database (the
 * local {@code atw_test} Postgres): two threads start payroll work at the same moment, and the result must be what the
 * two would have produced one after the other.
 *
 * <ul>
 *   <li>The same assignment swept twice at once, or the same day ingested twice at once, makes exactly one set of
 *       credits: the credit writer takes a per-assignment database lock and re-checks which credits already exist
 *       before making any. Since step 1h-3 a day also reaches payroll from its day-final event (plan §18 AP-4), so a
 *       day with a set of three credits (the day, its Week-off Work, its overtime) is raced too, and so is a day sent
 *       without its waiting overtime against the same day sent with the approved minutes.</li>
 *   <li>One worker on two assignments (two companies) in the same month, both swept at once, never pays more Employee
 *       PF than the monthly ceiling allows: the worker's month running total is locked while each credit reads and
 *       adds to it (spec Example 5, plan §9.5).</li>
 *   <li>A company's month release, or its full close, racing the Salary credit of a day of that month (steps 1h-3 and
 *       1i, plan §18 AP-2, AP-7, AR-3): the release or close holds the month's lock exclusively and every credit holds
 *       it shared, so a credit is either released with the month, or starts RELEASED in it, or (once the month is fully
 *       closed) counts PENDING in the next month that isn't: never left PENDING in a released month.</li>
 *   <li>The release at the worker's exit racing the Salary credit of a day it covers (step 1i, AJ-21): both hold the
 *       assignment's lock, and the credit reads the exit marker under it, so the credit is either released by the exit
 *       or starts RELEASED: never left PENDING after the exit.</li>
 * </ul>
 *
 * <p>Like {@link PayrollCreditSweepIntegrationTest}, the data comes from {@link CreditTestFixture} (October 2026), the
 * tests commit (they are not {@code @Transactional}: two threads can't share one test transaction) and every row a
 * test made is deleted after it, its companies' month closes included. Attendance rows are inserted with SQL and
 * payroll is called directly (the walk never publishes), so no day-final event is published and there is no
 * background crediting to wait for. The attendance side's own races (AttendanceDayCreditor against a manual entry or an
 * approval: the credited-day lock, AP-6) are in attendance's CreditedDayLockConcurrencyIntegrationTest.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PayrollCreditConcurrencyIntegrationTest {

    /** A Saturday: Thursday 1 Oct to Saturday 10 Oct is 10 calendar days, 9 working days (Sunday 4 Oct is off). */
    private static final LocalDate OCT_10 = LocalDate.of(2026, 10, 10);
    private static final LocalDate OCT_2 = LocalDate.of(2026, 10, 2);
    /** A Sunday: every test vacancy's week-off. */
    private static final LocalDate OCT_4 = LocalDate.of(2026, 10, 4);
    private static final LocalDate NOV_1 = LocalDate.of(2026, 11, 1);
    private static final YearMonth OCTOBER = YearMonth.of(2026, 10);
    /** A monthly salary well above the test minimum wage: 20,000 / 31 = 645.16 a day. */
    private static final BigDecimal MONTHLY_SALARY = new BigDecimal("20000.00");
    /** A check-out two hours after the 18:00 shift end: 120 overtime minutes. */
    private static final LocalTime EIGHT_PM = LocalTime.of(20, 0);

    @Autowired
    private ApplicationContext context;
    @Autowired
    private PayrollCreditSweepService sweep;
    @Autowired
    private PayrollCreditIngestionService ingestion;
    @Autowired
    private PayrollMonthCloseService monthCloses;
    @Autowired
    private JdbcTemplate jdbc;

    private CreditTestFixture fx;

    @BeforeAll
    void createMasterData() {
        fx = new CreditTestFixture(context);
        fx.createMasterData();
    }

    @AfterEach
    void deleteTheTestsOwnRows() {
        fx.cleanUp();
    }

    @AfterAll
    void deleteMasterData() {
        if (fx != null) {
            fx.deleteMasterData();
        }
    }

    /** Scenario 10a: two sweeps of the same assignment at once make each day's credit once, and both finish cleanly. */
    @Test
    void twoSweepsOfTheSameAssignmentAtOnceMakeOneSetOfCredits() throws Exception {
        UUID worker = fx.newWorker();
        Assignment a = fx.assign(worker, fx.company(), VacancyType.DAILY, new BigDecimal("1000.00"), OCT_1, OCT_10,
                false, null, null, false);
        fx.presentEveryWorkingDay(a, OCT_1, OCT_10);

        List<Attempt<SweepOutcome>> attempts = race(() -> sweep.sweepOne(a.applicationId()),
                () -> sweep.sweepOne(a.applicationId()));

        assertThat(attempts).allSatisfy(attempt -> assertThat(attempt.failure()).as("no thread failed").isNull());
        assertThat(attempts.stream().mapToInt(attempt -> attempt.result().creditsCreated()).sum())
                .as("credits made by the two threads together").isEqualTo(9);
        List<CreditRow> credits = fx.credits(a.applicationId());
        assertThat(credits).hasSize(9);
        assertThat(credits).extracting(CreditRow::date).doesNotHaveDuplicates();
        assertThat(credits).extracting(CreditRow::type).containsOnly("DAY");
        assertThat(fx.payrollSettledAt(a.applicationId())).isNotNull();
    }

    /** Scenario 10b: the same worked day handed to payroll twice at once makes one credit; the second call makes none. */
    @Test
    void twoThreadsIngestingTheSameDayAtOnceMakeOneCredit() throws Exception {
        UUID worker = fx.newWorker();
        Assignment a = fx.assign(worker, fx.company(), VacancyType.DAILY, new BigDecimal("1000.00"), OCT_1, OCT_31,
                false, null, null, false);
        UUID attendanceId = fx.present(a, OCT_1, SHIFT_START, SHIFT_END, null);
        PayrollIngestionRequest request = fx.workedDay(a, OCT_1, attendanceId, SHIFT_START, SHIFT_END);

        List<Attempt<Integer>> attempts = race(() -> ingestion.ingestDay(request), () -> ingestion.ingestDay(request));

        assertThat(attempts).allSatisfy(attempt -> assertThat(attempt.failure()).as("no thread failed").isNull());
        assertThat(attempts).extracting(Attempt::result).as("credits each call made").containsExactlyInAnyOrder(1, 0);
        List<CreditRow> credits = fx.credits(a.applicationId());
        assertThat(credits).hasSize(1);
        assertThat(credits.get(0).date()).isEqualTo(OCT_1);
        assertThat(credits.get(0).type()).isEqualTo("DAY");
        assertThat(credits.get(0).attendanceId()).isEqualTo(attendanceId);
    }

    /**
     * Step 1h-3 (plan §18 AP-4): a day now reaches payroll from its day-final event as well as from the payroll walk's
     * "retry now" (and two app instances can each run either), so the same day can be ingested twice at the same
     * moment. A worked Sunday with approved overtime has a set of three credits - the day, its Week-off Work and its
     * overtime - and the two calls make that set once: one makes all three, the other none. (AttendanceDayCreditor,
     * the attendance routine that sends a day, is package-private to attendance; its races are in attendance's
     * CreditedDayLockConcurrencyIntegrationTest.)
     */
    @Test
    void twoThreadsIngestingTheSameDayAtOnceMakeItsWholeCreditSetOnce() throws Exception {
        Assignment a = fx.assign(fx.newWorker(), fx.company(), VacancyType.DAILY, new BigDecimal("1000.00"), OCT_1,
                OCT_31, true, null, null, false);
        UUID attendanceId = fx.present(a, OCT_4, SHIFT_START, EIGHT_PM, 120);
        PayrollIngestionRequest request = dayWithExtras(a, OCT_4, attendanceId, true, 120);

        List<Attempt<Integer>> attempts = race(() -> ingestion.ingestDay(request), () -> ingestion.ingestDay(request));

        assertThat(attempts).allSatisfy(attempt -> assertThat(attempt.failure()).as("no thread failed").isNull());
        assertThat(attempts).extracting(Attempt::result).as("credits each call made").containsExactlyInAnyOrder(3, 0);
        List<CreditRow> credits = fx.credits(a.applicationId());
        assertThat(credits).extracting(CreditRow::type)
                .containsExactlyInAnyOrder("DAY", "OVERTIME", "WEEK_OFF_WORK");
        assertThat(credits).extracting(CreditRow::date).containsOnly(OCT_4);
        assertThat(credits).extracting(CreditRow::attendanceId).containsOnly(attendanceId);
        assertThat(credits).filteredOn(c -> c.type().equals("OVERTIME")).extracting(CreditRow::overtimeMinutes)
                .containsExactly(120);
    }

    /**
     * Step 1h-3 (plan §18 AP-4, AJ-16): a waiting overtime decision holds only its own extra pay, so the check-out's
     * event sends the day without the overtime and the approval's event sends it again with the approved minutes - and
     * the two can meet. Sent at the same moment, the day still gets one DAY credit and one OVERTIME credit with the
     * approved 60 minutes: whichever call runs first makes what it can, the other only what is still missing.
     */
    @Test
    void aDaySentWithoutAndWithItsApprovedOvertimeAtOnceGetsTheDayAndTheOvertimeOnce() throws Exception {
        Assignment a = fx.assign(fx.newWorker(), fx.company(), VacancyType.DAILY, new BigDecimal("1000.00"), OCT_1,
                OCT_31, true, null, null, false);
        UUID attendanceId = fx.present(a, OCT_2, SHIFT_START, EIGHT_PM, 120);
        PayrollIngestionRequest waiting = dayWithExtras(a, OCT_2, attendanceId, false, null);
        PayrollIngestionRequest approved = dayWithExtras(a, OCT_2, attendanceId, false, 60);

        List<Attempt<Integer>> attempts = race(() -> ingestion.ingestDay(waiting),
                () -> ingestion.ingestDay(approved));

        assertThat(attempts).allSatisfy(attempt -> assertThat(attempt.failure()).as("no thread failed").isNull());
        assertThat(attempts.stream().map(Attempt::result).toList())
                .as("credits made without the overtime and with it: the day and then the overtime, or both at once")
                .isIn(List.of(1, 1), List.of(0, 2));
        List<CreditRow> credits = fx.credits(a.applicationId());
        assertThat(credits).extracting(CreditRow::type).containsExactlyInAnyOrder("DAY", "OVERTIME");
        assertThat(credits).extracting(CreditRow::attendanceId).containsOnly(attendanceId);
        assertThat(credits).filteredOn(c -> c.type().equals("OVERTIME")).extracting(CreditRow::overtimeMinutes)
                .as("the approved minutes").containsExactly(60);
    }

    /**
     * Scenario 10c (spec Example 5 under load): two 60,000 Salary assignments of one worker at two companies over the
     * same ten October days, swept at the same moment. Uncapped, their Basic alone (about 19,350) would pay well over
     * the Employee PF ceiling (15,000 x 12% = 1,800 a month); the month's running total must stop exactly at the
     * ceiling, match the Employee PF lines the credits saved, and note the lines it cut.
     */
    @Test
    void twoAssignmentsOfOneWorkerInOneMonthNeverTakeMoreThanTheEmployeePfCeiling() throws Exception {
        UUID worker = fx.newWorker();
        Assignment first = fx.assign(worker, fx.company(), VacancyType.SALARY, new BigDecimal("60000.00"), OCT_1,
                OCT_10, false, null, null, false);
        Assignment second = fx.assign(worker, fx.newCompany(), VacancyType.SALARY, new BigDecimal("60000.00"), OCT_1,
                OCT_10, false, null, null, false);
        fx.presentEveryWorkingDay(first, OCT_1, OCT_10);
        fx.presentEveryWorkingDay(second, OCT_1, OCT_10);

        List<Attempt<SweepOutcome>> attempts = race(() -> sweep.sweepOne(first.applicationId()),
                () -> sweep.sweepOne(second.applicationId()));

        assertThat(attempts).allSatisfy(attempt -> assertThat(attempt.failure()).as("no thread failed").isNull());
        assertThat(fx.credits(first.applicationId())).as("10 Salary days at the first company").hasSize(10);
        assertThat(fx.credits(second.applicationId())).as("10 Salary days at the second company").hasSize(10);

        List<BigDecimal> ceilings = fx.monthlyCeilingAmounts(worker);
        assertThat(ceilings).as("one capped statutory row (Employee PF), one rate").hasSize(1);
        BigDecimal ceiling = money(ceilings.get(0));
        BigDecimal taken = money(fx.runningTotalAmount(worker, OCT_1));
        assertThat(taken).as("never more than the monthly ceiling").isLessThanOrEqualTo(ceiling);
        assertThat(taken).as("the running total is exactly the capped lines saved")
                .isEqualByComparingTo(money(fx.cappedStatutoryTotal(worker, OCT_1, OCT_31)));
        assertThat(taken).as("the two salaries reach the ceiling").isEqualByComparingTo(ceiling);
        assertThat(fx.cappedLineCount(worker)).as("the lines the ceiling cut say so").isPositive();
    }

    /**
     * Step 1i (plan §18 AR-3, AR-4; the month lock of AJ-17): a company's release of October ("Release last month", its
     * earnings close) racing the credit of one of its October days on a Salary assignment, 1 Oct being PENDING already.
     * The release takes the month's lock exclusively and each credit takes it shared, so the two never overlap. Either
     * the credit commits first - PENDING - and the release's one UPDATE, run once it has the lock, releases it with 1
     * Oct; or the release commits first and the credit, finding October released, starts RELEASED in it. Either way
     * both credits end RELEASED with their month and nothing is left PENDING in released October. Three rounds, each
     * with a company of its own (a month is released once), so both orders are likely to be met.
     */
    @Test
    void aMonthsReleaseRacingTheCreditOfADayOfItsMonthLeavesNoPendingCreditInTheReleasedMonth() throws Exception {
        for (int round = 1; round <= 3; round++) {
            String at = "round " + round;
            Company company = fx.newCompany();
            Assignment a = fx.assign(fx.newWorker(), company, VacancyType.SALARY, MONTHLY_SALARY, OCT_1, OCT_31,
                    false, null, null, false);
            UUID oct1 = fx.present(a, OCT_1, SHIFT_START, SHIFT_END, null);
            assertThat(ingestion.ingestDay(fx.workedDay(a, OCT_1, oct1, SHIFT_START, SHIFT_END))).as(at)
                    .isEqualTo(1);
            assertThat(creditOn(a, OCT_1).status()).as(at).isEqualTo("PENDING");
            UUID oct2 = fx.present(a, OCT_2, SHIFT_START, SHIFT_END, null);
            PayrollIngestionRequest lateDay = fx.workedDay(a, OCT_2, oct2, SHIFT_START, SHIFT_END);
            Supplier<Object> release = () -> monthCloses.closeEarnings(company.id(), OCTOBER, null);
            Supplier<Object> credit = () -> ingestion.ingestDay(lateDay);

            List<Attempt<Object>> attempts = race(release, credit);

            assertThat(attempts).as(at)
                    .allSatisfy(attempt -> assertThat(attempt.failure()).as("no thread failed").isNull());
            PayrollMonthCloseView released = (PayrollMonthCloseView) attempts.get(0).result();
            assertThat(released.state()).as(at).isEqualTo(PayrollMonthCloseState.EARNINGS_CLOSED);
            assertThat(attempts.get(1).result()).as("%s: the late day's credit", at).isEqualTo(1);
            assertThat(released.creditsReleased()).as("%s: 1 Oct, and 2 Oct if it committed first", at)
                    .isBetween(1, 2);
            assertThat(fx.credits(a.applicationId())).as(at).hasSize(2).allSatisfy(c -> {
                assertThat(c.payrollMonth()).as("%s: a released month still takes credits", at).isEqualTo(OCT_1);
                assertThat(c.status()).as(at).isEqualTo("RELEASED");
                assertThat(c.releaseKind()).as(at).isEqualTo("MONTH_RELEASE");
            });
            assertThat(pendingIn(company.id(), OCT_1)).as("%s: PENDING credits left in released October", at)
                    .isZero();
        }
    }

    /**
     * Step 1h-3 (plan §18 AP-2, AP-7; the month lock of AJ-17) with the money states of step 1i: a company's full close
     * of October racing the Salary credit of one of its October days, October being released already. Either the credit
     * commits first - in October, RELEASED with it (released month), and the full close changes nothing - or the close
     * commits first and the credit, finding October fully closed, counts in November, PENDING until November's release.
     * Either way nothing is PENDING in fully closed October. Three rounds, each with a company of its own.
     */
    @Test
    void aFullCloseRacingTheCreditOfADayOfItsMonthLeavesNoPendingCreditInTheClosedMonth() throws Exception {
        for (int round = 1; round <= 3; round++) {
            String at = "round " + round;
            Company company = fx.newCompany();
            Assignment a = fx.assign(fx.newWorker(), company, VacancyType.SALARY, MONTHLY_SALARY, OCT_1, OCT_31,
                    false, null, null, false);
            UUID oct1 = fx.present(a, OCT_1, SHIFT_START, SHIFT_END, null);
            assertThat(ingestion.ingestDay(fx.workedDay(a, OCT_1, oct1, SHIFT_START, SHIFT_END))).as(at)
                    .isEqualTo(1);
            UUID closeId = monthCloses.closeEarnings(company.id(), OCTOBER, null).id();
            UUID oct2 = fx.present(a, OCT_2, SHIFT_START, SHIFT_END, null);
            PayrollIngestionRequest lateDay = fx.workedDay(a, OCT_2, oct2, SHIFT_START, SHIFT_END);
            Supplier<Object> fullClose = () -> monthCloses.closeFully(company.id(), OCTOBER, null);
            Supplier<Object> credit = () -> ingestion.ingestDay(lateDay);

            List<Attempt<Object>> attempts = race(fullClose, credit);

            assertThat(attempts).as(at)
                    .allSatisfy(attempt -> assertThat(attempt.failure()).as("no thread failed").isNull());
            PayrollMonthCloseView closed = (PayrollMonthCloseView) attempts.get(0).result();
            assertThat(closed.id()).as(at).isEqualTo(closeId);
            assertThat(closed.state()).as(at).isEqualTo(PayrollMonthCloseState.FULLY_CLOSED);
            assertThat(attempts.get(1).result()).as("%s: the late day's credit", at).isEqualTo(1);

            CreditRow first = creditOn(a, OCT_1);
            assertThat(first.status()).as("%s: released with October", at).isEqualTo("RELEASED");
            assertThat(first.releaseKind()).as(at).isEqualTo("MONTH_RELEASE");
            CreditRow late = creditOn(a, OCT_2);
            if (late.payrollMonth().equals(OCT_1)) {
                // The credit committed first: October was released, so it started RELEASED with it.
                assertThat(late.status()).as(at).isEqualTo("RELEASED");
                assertThat(late.releaseKind()).as(at).isEqualTo("MONTH_RELEASE");
            } else {
                // The close committed first: the credit counts in the next month that isn't fully closed.
                assertThat(late.payrollMonth()).as(at).isEqualTo(NOV_1);
                assertThat(late.status()).as("%s: November isn't released", at).isEqualTo("PENDING");
                assertThat(late.releaseKind()).as(at).isNull();
            }
            assertThat(pendingIn(company.id(), OCT_1)).as("%s: PENDING credits left in fully closed October", at)
                    .isZero();
        }
    }

    /**
     * Step 1i (plan §18 AJ-21): the release at the worker's exit racing the credit of a day it covers, on a Salary
     * assignment with 1 Oct PENDING already. Both take the assignment's lock first, and the credit reads the exit marker
     * under it, so the two never miss each other: either the credit commits first - PENDING - and the exit releases it
     * with 1 Oct, or the exit commits first and the credit, finding the marker, starts RELEASED. Either way both credits
     * end RELEASED at the exit, and the marker says the assignment ended. Three rounds, each with an assignment of its
     * own.
     */
    @Test
    void anExitReleaseRacingTheCreditOfADayItCoversLeavesNothingPending() throws Exception {
        for (int round = 1; round <= 3; round++) {
            String at = "round " + round;
            Assignment a = fx.assign(fx.newWorker(), fx.company(), VacancyType.SALARY, MONTHLY_SALARY, OCT_1, OCT_31,
                    false, null, null, false);
            UUID oct1 = fx.present(a, OCT_1, SHIFT_START, SHIFT_END, null);
            assertThat(ingestion.ingestDay(fx.workedDay(a, OCT_1, oct1, SHIFT_START, SHIFT_END))).as(at)
                    .isEqualTo(1);
            UUID oct2 = fx.present(a, OCT_2, SHIFT_START, SHIFT_END, null);
            PayrollIngestionRequest lateDay = fx.workedDay(a, OCT_2, oct2, SHIFT_START, SHIFT_END);
            Supplier<Object> exit = () -> ingestion.releaseAtExit(a.applicationId(), null);
            Supplier<Object> credit = () -> ingestion.ingestDay(lateDay);

            List<Attempt<Object>> attempts = race(exit, credit);

            assertThat(attempts).as(at)
                    .allSatisfy(attempt -> assertThat(attempt.failure()).as("no thread failed").isNull());
            assertThat((Integer) attempts.get(0).result()).as("%s: 1 Oct, and 2 Oct if it committed first", at)
                    .isBetween(1, 2);
            assertThat(attempts.get(1).result()).as("%s: the late day's credit", at).isEqualTo(1);
            assertThat(fx.credits(a.applicationId())).as(at).hasSize(2).allSatisfy(c -> {
                assertThat(c.status()).as(at).isEqualTo("RELEASED");
                assertThat(c.releaseKind()).as(at).isEqualTo("EXIT");
                assertThat(c.payrollMonth()).as("%s: released where it is paid", at).isEqualTo(OCT_1);
            });
            assertThat(fx.exitMarker(a.applicationId())).as(at)
                    .contains(new CreditTestFixture.ExitMarker("ENDED", null));
        }
    }

    // ============================================================================================ the race

    /** What one thread got: its answer, or the exception it ended with. */
    private record Attempt<T>(T result, Throwable failure) {
    }

    /**
     * Runs both actions at the same moment, each in its own thread (both wait on one latch, then start together), and
     * returns what each got, in the order given.
     */
    private static <T> List<Attempt<T>> race(Supplier<T> first, Supplier<T> second) throws Exception {
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<T>> futures = new ArrayList<>();
            for (Supplier<T> action : List.of(first, second)) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    return action.get();
                }));
            }
            assertThat(ready.await(30, TimeUnit.SECONDS)).as("both threads ready").isTrue();
            go.countDown();
            List<Attempt<T>> attempts = new ArrayList<>();
            for (Future<T> future : futures) {
                try {
                    attempts.add(new Attempt<>(future.get(180, TimeUnit.SECONDS), null));
                } catch (ExecutionException e) {
                    attempts.add(new Attempt<>(null, e.getCause()));
                }
            }
            return attempts;
        } finally {
            pool.shutdownNow();
        }
    }

    // ============================================================================================= helpers

    /**
     * A day worked from 09:00 to 20:00 on a vacancy that allows overtime, as attendance hands it to payroll: the whole
     * shift inside it, the overtime minutes approved so far ({@code null} while the overtime decision waits) and, on a
     * week-off, its Week-off Work payable (approved, or the company's week-off mode is Auto). The fixture's
     * {@code workedDay} has neither extra.
     */
    private static PayrollIngestionRequest dayWithExtras(Assignment a, LocalDate date, UUID attendanceId,
                                                         boolean weekOff, Integer overtimeMinutes) {
        int minutesInShift = (int) Duration.between(SHIFT_START, SHIFT_END).toMinutes();
        return new PayrollIngestionRequest(a.applicationId(), a.vacancyId(), a.workerId(), a.companyId(),
                a.designationId(), a.companyAddressId(), a.payType(), a.payRate(),
                new PayrollIngestionRequest.Shift(SHIFT_START, SHIFT_END, LUNCH_MINUTES, false), true,
                PayrollIngestionRequest.Trial.NONE,
                new PayrollIngestionRequest.Day(date, PayrollIngestionRequest.DayKind.WORKED, weekOff, attendanceId,
                        instant(date, SHIFT_START), instant(date, EIGHT_PM), overtimeMinutes, null, minutesInShift,
                        weekOff));
    }

    /** The assignment's one credit on {@code date}, read back from the database. */
    private CreditRow creditOn(Assignment a, LocalDate date) {
        List<CreditRow> found = fx.credits(a.applicationId()).stream().filter(c -> c.date().equals(date)).toList();
        assertThat(found).as("one credit on %s", date).hasSize(1);
        return found.get(0);
    }

    /** How many of the company's credits paid in {@code payrollMonth} are still PENDING. */
    private int pendingIn(UUID companyId, LocalDate payrollMonth) {
        Integer count = jdbc.queryForObject("SELECT count(*) FROM payroll_credit WHERE company_id = ? "
                + "AND payroll_month = ? AND status = 'PENDING'", Integer.class, companyId, payrollMonth);
        return count == null ? 0 : count;
    }
}
