package in.anytimework.atwbackend.payroll.credit;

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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.OCT_1;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.OCT_31;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.SHIFT_END;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.SHIFT_START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * Step 1i's locking on the real database (the local {@code atw_test} Postgres; plan §18 AJ-17, AJ-20, AJ-21, AR-3,
 * AR-4): a month's release takes the (company, month) lock exclusively, every credit written into the month and every
 * exit release holds it shared, so no credit is ever left PENDING in a released month and none is released twice.
 *
 * <ul>
 *   <li>Step by step, not by chance: a credit written but not committed makes the release wait for it (the release
 *       then releases it); a release done but not committed makes the credit wait for it (the credit then starts
 *       RELEASED). The wait is seen in {@code pg_locks} (an advisory lock not granted) before the holder commits.
 *       {@code PayrollCreditConcurrencyIntegrationTest} races the same two at random.</li>
 *   <li>The worker's exit release (October and November) racing October's release: neither waits for the other in a
 *       circle, and each credit is released exactly once (its version moved on once), October's two by one kind.</li>
 *   <li>Two releases of the same month at once (an admin and the System): one releases it, the other finds it released
 *       and changes nothing; the month gets one close row.</li>
 * </ul>
 *
 * <p>The data comes from {@link CreditTestFixture} (October 2026, a company per round, so each month is released once);
 * attendance is inserted with SQL and payroll called directly. The tests commit (several threads can't share a test
 * transaction) and {@link CreditTestFixture#cleanUp()} deletes their rows. Every wait has a timeout, and a holder is
 * always let go, so a broken lock fails the test instead of hanging it.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SalaryReleaseConcurrencyIntegrationTest {

    private static final YearMonth OCTOBER = YearMonth.of(2026, 10);
    private static final LocalDate OCT_2 = LocalDate.of(2026, 10, 2);
    private static final LocalDate NOV_1 = LocalDate.of(2026, 11, 1);
    /** A Monday (1 Nov 2026 is a Sunday, the test vacancies' week-off). */
    private static final LocalDate NOV_2 = LocalDate.of(2026, 11, 2);
    private static final LocalDate NOV_30 = LocalDate.of(2026, 11, 30);
    private static final BigDecimal MONTHLY_SALARY = new BigDecimal("20000.00");
    private static final long TIMEOUT_SECONDS = 60;

    @Autowired
    private ApplicationContext context;
    @Autowired
    private PayrollCreditIngestionService ingestion;
    @Autowired
    private PayrollMonthCloseService monthCloses;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private JdbcTemplate jdbc;

    private CreditTestFixture fx;
    private TransactionTemplate tx;

    @BeforeAll
    void createMasterData() {
        fx = new CreditTestFixture(context);
        fx.createMasterData();
        tx = new TransactionTemplate(transactionManager);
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

    /**
     * A Salary credit of 2 Oct is written and not committed yet (its transaction holds October's lock shared): the
     * admin's release waits for it, and once it commits releases it together with 1 Oct.
     */
    @Test
    void aReleaseWaitsForACreditBeingWrittenIntoItsMonth_andThenReleasesIt() throws Exception {
        Company company = fx.newCompany();
        Assignment a = salaryAssignment(company, OCT_31);
        creditWorkedDay(a, OCT_1);
        PayrollIngestionRequest lateDay = workedDay(a, OCT_2);
        CountDownLatch written = new CountDownLatch(1);
        CountDownLatch commit = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Integer> writer = pool.submit(() -> tx.execute(status -> {
                int made = ingestion.ingestDay(lateDay);
                written.countDown();
                awaitLatch(commit);
                return made;
            }));
            assertThat(written.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)).as("the credit is written").isTrue();

            Future<PayrollMonthCloseView> release = pool.submit(
                    () -> monthCloses.closeEarnings(company.id(), OCTOBER, fx.adminId()));
            awaitAnAdvisoryLockWait();
            assertThat(release.isDone()).as("the release waits for the credit's transaction").isFalse();

            commit.countDown();
            assertThat(writer.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isEqualTo(1);
            PayrollMonthCloseView released = release.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            assertThat(released.changed()).isTrue();
            assertThat(released.creditsReleased()).as("1 Oct, and 2 Oct committed while it waited").isEqualTo(2);
        } finally {
            commit.countDown();
            pool.shutdownNow();
        }
        assertThat(fx.credits(a.applicationId())).hasSize(2).allSatisfy(c -> {
            assertThat(c.status()).isEqualTo("RELEASED");
            assertThat(c.releaseKind()).isEqualTo("MONTH_RELEASE");
            assertThat(c.payrollMonth()).isEqualTo(OCT_1);
        });
    }

    /**
     * The admin's release of October is done and not committed yet (its transaction holds October's lock
     * exclusively): the credit of 2 Oct waits for it, and once it commits finds October released and starts RELEASED.
     */
    @Test
    void aCreditWaitsForItsMonthsReleaseBeingMade_andThenStartsReleased() throws Exception {
        Company company = fx.newCompany();
        Assignment a = salaryAssignment(company, OCT_31);
        creditWorkedDay(a, OCT_1);
        PayrollIngestionRequest lateDay = workedDay(a, OCT_2);
        CountDownLatch releasedLatch = new CountDownLatch(1);
        CountDownLatch commit = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<PayrollMonthCloseView> release = pool.submit(() -> tx.execute(status -> {
                PayrollMonthCloseView view = monthCloses.closeEarnings(company.id(), OCTOBER, fx.adminId());
                releasedLatch.countDown();
                awaitLatch(commit);
                return view;
            }));
            assertThat(releasedLatch.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)).as("the release is done").isTrue();

            Future<Integer> writer = pool.submit(() -> ingestion.ingestDay(lateDay));
            awaitAnAdvisoryLockWait();
            assertThat(writer.isDone()).as("the credit waits for the release's transaction").isFalse();

            commit.countDown();
            assertThat(release.get(TIMEOUT_SECONDS, TimeUnit.SECONDS).creditsReleased()).as("1 Oct").isEqualTo(1);
            assertThat(writer.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isEqualTo(1);
        } finally {
            commit.countDown();
            pool.shutdownNow();
        }
        CreditRow late = creditOn(a, OCT_2);
        assertThat(late.status()).as("October was released when it could look").isEqualTo("RELEASED");
        assertThat(late.releaseKind()).isEqualTo("MONTH_RELEASE");
        assertThat(late.payrollMonth()).isEqualTo(OCT_1);
        assertThat(pendingIn(company.id(), OCT_1)).isZero();
    }

    /**
     * The worker's exit release (Pending credits in October and November) racing October's release. The exit takes
     * October's and November's locks shared, oldest first; the release takes October's exclusively: one waits for the
     * other, never in a circle. Either the release goes first (October's two days MONTH_RELEASE, the exit releases
     * November's) or the exit does (all three EXIT, the release finds nothing Pending). Either way each credit is
     * released exactly once. Three rounds, a company each.
     */
    @Test
    void anExitReleaseRacingTheMonthsRelease_neitherDeadlocksNorReleasesACreditTwice() throws Exception {
        for (int round = 1; round <= 3; round++) {
            String at = "round " + round;
            Company company = fx.newCompany();
            Assignment a = salaryAssignment(company, NOV_30);
            creditWorkedDay(a, OCT_1);
            creditWorkedDay(a, OCT_2);
            assertThat(creditWorkedDay(a, NOV_2).payrollMonth()).as(at).isEqualTo(NOV_1);
            Map<UUID, Long> before = versions(a.applicationId());

            List<Attempt<Integer>> attempts = race(
                    () -> monthCloses.closeEarnings(company.id(), OCTOBER, fx.adminId()).creditsReleased(),
                    () -> ingestion.releaseAtExit(a.applicationId(), null));

            assertThat(attempts).as(at).allSatisfy(attempt -> assertThat(attempt.failure())
                    .as("no thread failed (a deadlock would fail one)").isNull());
            int byRelease = attempts.get(0).result();
            int byExit = attempts.get(1).result();
            assertThat(byRelease + byExit).as("%s: each credit released once", at).isEqualTo(3);
            assertThat(versions(a.applicationId())).as("%s: each version moved on exactly once", at)
                    .isEqualTo(plusOne(before));

            List<CreditRow> credits = fx.credits(a.applicationId());
            assertThat(credits).as(at).hasSize(3).allSatisfy(c -> assertThat(c.status()).isEqualTo("RELEASED"));
            assertThat(creditOn(a, NOV_2).releaseKind()).as("%s: November isn't released", at).isEqualTo("EXIT");
            String octoberKind = byRelease == 2 ? "MONTH_RELEASE" : "EXIT";
            assertThat(byRelease).as("%s: all of October or none of it", at).isIn(0, 2);
            assertThat(credits.stream().filter(c -> c.payrollMonth().equals(OCT_1)).map(CreditRow::releaseKind))
                    .as(at).containsExactly(octoberKind, octoberKind);
            assertThat(closeState(company.id())).as(at).isEqualTo("EARNINGS_CLOSED");
        }
    }

    /**
     * An admin's release and the System's release of the same month at once, the month having no close row yet: the
     * exclusive lock makes them run one after the other, so one creates the row and releases the month and the other
     * finds it released (no duplicate-row error). The row records whoever went first. Three rounds, a company each.
     */
    @Test
    void twoReleasesOfTheSameMonthAtOnce_releaseItOnce() throws Exception {
        for (int round = 1; round <= 3; round++) {
            String at = "round " + round;
            Company company = fx.newCompany();
            Assignment a = salaryAssignment(company, OCT_31);
            creditWorkedDay(a, OCT_1);
            creditWorkedDay(a, OCT_2);
            Map<UUID, Long> before = versions(a.applicationId());

            List<Attempt<PayrollMonthCloseView>> attempts = race(
                    () -> monthCloses.closeEarnings(company.id(), OCTOBER, fx.adminId()),
                    () -> monthCloses.closeEarnings(company.id(), OCTOBER, null));

            assertThat(attempts).as(at).allSatisfy(attempt -> assertThat(attempt.failure())
                    .as("no thread failed").isNull());
            PayrollMonthCloseView byAdmin = attempts.get(0).result();
            PayrollMonthCloseView bySystem = attempts.get(1).result();
            assertThat(byAdmin.changed() ^ bySystem.changed()).as("%s: exactly one released it", at).isTrue();
            PayrollMonthCloseView winner = byAdmin.changed() ? byAdmin : bySystem;
            PayrollMonthCloseView loser = byAdmin.changed() ? bySystem : byAdmin;
            assertThat(winner.creditsReleased()).as(at).isEqualTo(2);
            assertThat(loser.creditsReleased()).as(at).isZero();
            assertThat(loser.id()).as("%s: one close row", at).isEqualTo(winner.id());
            assertThat(versions(a.applicationId())).as(at).isEqualTo(plusOne(before));

            Map<String, Object> row = jdbc.queryForMap("SELECT count(*) OVER () AS rows_, state, "
                    + "earnings_closed_by_admin_id FROM payroll_month_close WHERE company_id = ? AND period_month = ?",
                    company.id(), OCT_1);
            assertThat(((Number) row.get("rows_")).intValue()).as(at).isEqualTo(1);
            assertThat(row.get("state")).as(at).isEqualTo(PayrollMonthCloseState.EARNINGS_CLOSED.name());
            assertThat(row.get("earnings_closed_by_admin_id")).as("%s: whoever went first", at)
                    .isEqualTo(byAdmin.changed() ? fx.adminId() : null);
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
                Callable<T> task = () -> {
                    ready.countDown();
                    go.await();
                    return action.get();
                };
                futures.add(pool.submit(task));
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

    /**
     * Waits until some transaction of this database waits for an advisory lock (the month locks are advisory locks).
     * The suite runs one test at a time, so the waiting one is this test's.
     */
    private void awaitAnAdvisoryLockWait() {
        await().atMost(Duration.ofSeconds(TIMEOUT_SECONDS)).pollInterval(Duration.ofMillis(50)).until(() -> {
            Integer waiting = jdbc.queryForObject("SELECT count(*) FROM pg_locks WHERE locktype = 'advisory' "
                    + "AND NOT granted AND database = (SELECT oid FROM pg_database WHERE datname = current_database())",
                    Integer.class);
            return waiting != null && waiting > 0;
        });
    }

    /** Holds the calling transaction open until {@code latch} opens; gives up (rolling it back) after the timeout. */
    private static void awaitLatch(CountDownLatch latch) {
        try {
            if (!latch.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                throw new IllegalStateException("The test never let this transaction commit.");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while holding the transaction open.", e);
        }
    }

    // ============================================================================================= helpers

    /** A ₹20,000-a-month Salary assignment from 1 Oct to {@code end}. */
    private Assignment salaryAssignment(Company company, LocalDate end) {
        return fx.assign(fx.newWorker(), company, VacancyType.SALARY, MONTHLY_SALARY, OCT_1, end, false, null, null,
                false);
    }

    /** A full 09:00-18:00 day on {@code date}, as attendance hands a final day to payroll (not credited yet). */
    private PayrollIngestionRequest workedDay(Assignment a, LocalDate date) {
        UUID attendanceId = fx.present(a, date, SHIFT_START, SHIFT_END, null);
        return fx.workedDay(a, date, attendanceId, SHIFT_START, SHIFT_END);
    }

    /** The same day, credited now; its one credit. */
    private CreditRow creditWorkedDay(Assignment a, LocalDate date) {
        assertThat(ingestion.ingestDay(workedDay(a, date))).as("credits made for %s", date).isEqualTo(1);
        return creditOn(a, date);
    }

    /** The assignment's one credit on {@code date}, read back from the database. */
    private CreditRow creditOn(Assignment a, LocalDate date) {
        List<CreditRow> found = fx.credits(a.applicationId()).stream().filter(c -> c.date().equals(date)).toList();
        assertThat(found).as("one credit on %s", date).hasSize(1);
        return found.get(0);
    }

    /** The assignment's credits' versions, by credit id. */
    private Map<UUID, Long> versions(UUID applicationId) {
        return jdbc.query("SELECT id, version FROM payroll_credit WHERE vacancy_application_id = ?",
                        (rs, n) -> Map.entry(rs.getObject("id", UUID.class), rs.getLong("version")), applicationId)
                .stream().collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    private static Map<UUID, Long> plusOne(Map<UUID, Long> versions) {
        return versions.entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey, e -> e.getValue() + 1));
    }

    /** How many of the company's credits paid in {@code payrollMonth} are still PENDING. */
    private int pendingIn(UUID companyId, LocalDate payrollMonth) {
        Integer count = jdbc.queryForObject("SELECT count(*) FROM payroll_credit WHERE company_id = ? "
                + "AND payroll_month = ? AND status = 'PENDING'", Integer.class, companyId, payrollMonth);
        return count == null ? 0 : count;
    }

    /** The company's October close row's state. */
    private String closeState(UUID companyId) {
        return jdbc.queryForObject("SELECT state FROM payroll_month_close WHERE company_id = ? AND period_month = ?",
                String.class, companyId, OCT_1);
    }
}
