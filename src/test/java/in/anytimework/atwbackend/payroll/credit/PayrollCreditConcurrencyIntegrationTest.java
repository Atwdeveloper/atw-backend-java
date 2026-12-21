package in.anytimework.atwbackend.payroll.credit;

import in.anytimework.atwbackend.attendance.application.PayrollCreditSweepService;
import in.anytimework.atwbackend.attendance.application.SweepOutcome;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCreditIngestionService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.Assignment;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.CreditRow;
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

import java.math.BigDecimal;
import java.time.LocalDate;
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

import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.OCT_1;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.OCT_31;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.SHIFT_END;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.SHIFT_START;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.money;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Concurrency tests of payroll redesign step 1f against the real database (the local {@code atw_test} Postgres):
 * two threads start the same payroll work at the same moment, and the result must be what one thread alone would
 * have produced.
 *
 * <ul>
 *   <li>The same assignment swept twice at once, or the same day ingested twice at once, makes exactly one set of
 *       credits: the credit writer takes a per-assignment database lock and re-checks which credits already exist
 *       before making any.</li>
 *   <li>One worker on two assignments (two companies) in the same month, both swept at once, never pays more Employee
 *       PF than the monthly ceiling allows: the worker's month running total is locked while each credit reads and
 *       adds to it (spec Example 5, plan §9.5).</li>
 * </ul>
 *
 * <p>Like {@link PayrollCreditSweepIntegrationTest}, the data comes from {@link CreditTestFixture} (October 2026), the
 * tests commit (they are not {@code @Transactional}: two threads can't share one test transaction) and every row a
 * test made is deleted after it.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PayrollCreditConcurrencyIntegrationTest {

    /** A Saturday: Thursday 1 Oct to Saturday 10 Oct is 10 calendar days, 9 working days (Sunday 4 Oct is off). */
    private static final LocalDate OCT_10 = LocalDate.of(2026, 10, 10);

    @Autowired
    private ApplicationContext context;
    @Autowired
    private PayrollCreditSweepService sweep;
    @Autowired
    private PayrollCreditIngestionService ingestion;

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
}
