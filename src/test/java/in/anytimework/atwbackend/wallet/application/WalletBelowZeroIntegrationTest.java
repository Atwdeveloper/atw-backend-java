package in.anytimework.atwbackend.wallet.application;

import in.anytimework.atwbackend.payroll.application.lookup.CorrectionMeta;
import in.anytimework.atwbackend.payroll.application.lookup.CorrectionPreview;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCorrectionService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest;
import in.anytimework.atwbackend.payroll.application.lookup.ReleasedPayGuard;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.Assignment;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.CreditRow;
import in.anytimework.atwbackend.shared.api.PageResponse;
import in.anytimework.atwbackend.shared.exception.ApplicationException;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import in.anytimework.atwbackend.wallet.WalletTestFixture;
import in.anytimework.atwbackend.wallet.domain.WithdrawalStatus;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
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
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.SHIFT_START;
import static in.anytimework.atwbackend.wallet.WalletTestFixture.OCT_5;
import static in.anytimework.atwbackend.wallet.WalletTestFixture.OCT_6;
import static in.anytimework.atwbackend.wallet.WalletTestFixture.OCT_7;
import static in.anytimework.atwbackend.wallet.WalletTestFixture.OCT_8;
import static in.anytimework.atwbackend.wallet.WalletTestFixture.RETURNED_REASON;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

/**
 * The wallet's below-zero rule (wallet v1, slice 3) against the real database, through the real payroll and wallet
 * services.
 *
 * <ul>
 *   <li><b>An admin's correction</b> that takes back pay already released is refused (422
 *       {@code CORRECTION_MAKES_BALANCE_NEGATIVE}) when it would leave the worker below zero, and nothing is saved; the
 *       preview says so first. One that leaves the balance at zero or more is posted, and the balance is then exactly
 *       what the preview said (payroll's month rounding included).</li>
 *   <li><b>A correction and a withdrawal at the same moment</b>: they take the worker's wallet lock one after the other,
 *       so whichever commits first, the other sees it. Each order is played out with one transaction held open.</li>
 *   <li><b>Automatic postings</b> are never refused: a Salary correction lands in the next month while it is Pending
 *       (not checked), and releasing that month takes the worker below zero. The worker is then on the list, opening
 *       their wallet keeps the list right, and once the money comes back the list drops them by itself.</li>
 * </ul>
 *
 * <p>The tests commit; {@link WalletTestFixture} deletes what they made (a worker's below-zero row goes with the worker,
 * and is also deleted here). The wallet runs on the real clock with the seeded settings (minimum ₹1.00, 4 free
 * withdrawals a month, no charge); each test uses new workers, so the free count never matters.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class WalletBelowZeroIntegrationTest {

    private static final YearMonth NOVEMBER = YearMonth.of(2026, 11);
    private static final String CORRECTION_REASON = "Wallet below-zero test: the day was shorter";
    /** An odd Daily rate, so the month's net carries fractions of a rupee and the month rounding matters. */
    private static final BigDecimal ODD_DAILY_RATE = new BigDecimal("777.77");
    private static final Duration WAIT = Duration.ofSeconds(30);

    @Autowired
    private ApplicationContext context;
    @Autowired
    private PayrollCorrectionService corrections;
    @Autowired
    private WalletBalanceService balances;
    @Autowired
    private WithdrawalService withdrawals;
    @Autowired
    private NegativeBalanceService negativeBalances;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private JdbcTemplate jdbc;

    private WalletTestFixture fx;
    /** The admins: the correction's maker and checker, and the withdrawal's requester and payer. */
    private UUID maker;
    private UUID checker;
    private UUID requester;
    private UUID payer;
    /** The workers the current test made, whose below-zero rows are deleted after it. */
    private final List<UUID> workers = new ArrayList<>();

    @BeforeAll
    void createMasterData() {
        fx = new WalletTestFixture(context);
        fx.createMasterData();
        maker = fx.superAdmin();
        checker = fx.superAdmin();
        requester = fx.superAdmin();
        payer = fx.superAdmin();
    }

    @AfterEach
    void deleteTheTestsOwnRows() {
        try {
            workers.forEach(id -> jdbc.update("DELETE FROM wallet_negative_balance WHERE worker_id = ?", id));
            workers.clear();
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

    // ======================================================================================= an admin's correction

    /**
     * ₹100.00 is left after a withdrawal, and a correction would take back most of a day already released: the preview
     * warns that it is blocked, with the amounts, and posting it is refused with 422. Nothing is saved: no correction,
     * no credit, the same balance, and the worker is not on the list.
     */
    @Test
    void aCorrectionThatWouldTakeTheWorkerBelowZero_isRefused_andNothingIsSaved() {
        WalletTestFixture.PayableWorker w = payable(OCT_5, OCT_6);
        withdrawAllBut(w.workerId(), "100.00", WithdrawalStatus.PAID);
        CreditRow day = w.credits().get(0);
        PayrollIngestionRequest corrected = shortened(w.daily(), day, LocalTime.of(10, 0));

        CorrectionPreview preview = corrections.previewCorrection(corrected);

        ReleasedPayGuard.BalanceImpact impact = preview.balanceImpact();
        assertThat(impact).as("the preview's balance impact").isNotNull();
        assertThat(impact.availableNow()).isEqualByComparingTo("100.00");
        assertThat(impact.change()).isNegative();
        assertThat(impact.availableAfter()).isEqualByComparingTo(impact.availableNow().add(impact.change()))
                .isNegative();
        assertThat(impact.blocked()).isTrue();
        assertThat(impact.message()).contains("can't be approved").contains("₹100.00");

        UUID approvalId = approvedDecision(day);
        assertThatThrownBy(() -> post(corrected, approvalId, preview))
                .isInstanceOfSatisfying(ApplicationException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(e.getCode()).isEqualTo(WalletException.CORRECTION_MAKES_BALANCE_NEGATIVE);
                    assertThat(e.getMessage()).isEqualTo(impact.message());
                });

        assertThat(count("SELECT COUNT(*) FROM payroll_correction WHERE attendance_approval_id = ?", approvalId))
                .as("no correction saved").isZero();
        assertThat(count("SELECT COUNT(*) FROM payroll_credit WHERE vacancy_application_id = ? "
                + "AND credit_type = 'CORRECTION'", w.daily().applicationId())).as("no correction credit").isZero();
        assertThat(balances.summary(w.workerId()).available()).isEqualByComparingTo("100.00");
        assertThat(listed(w.workerId())).as("not on the below-zero list").isFalse();
    }

    /**
     * A correction that lowers the balance but leaves it above zero is posted. The preview's figures are exact: the
     * balance before is the wallet's Available, and after the posting the wallet shows exactly the preview's
     * {@code availableAfter} (an odd day rate, so the month rounding is in play).
     */
    @Test
    void aCorrectionThatKeepsTheBalanceAtZeroOrMore_isPosted_andTheBalanceIsWhatThePreviewSaid() {
        UUID workerId = newWorker();
        Assignment daily = fx.credits().assign(workerId, fx.credits().company(), VacancyType.DAILY, ODD_DAILY_RATE,
                OCT_1, OCT_31, false, null, null, false);
        CreditRow day = fx.workedDay(daily, OCT_5);
        fx.workedDay(daily, OCT_6);
        fx.withdrawal(workerId, new BigDecimal("300.00"), WithdrawalStatus.PAID, requester, payer);
        BigDecimal before = balances.summary(workerId).available();
        PayrollIngestionRequest corrected = shortened(daily, day, LocalTime.of(13, 17));

        CorrectionPreview preview = corrections.previewCorrection(corrected);

        ReleasedPayGuard.BalanceImpact impact = preview.balanceImpact();
        assertThat(impact).isNotNull();
        assertThat(impact.blocked()).isFalse();
        assertThat(impact.availableNow()).isEqualByComparingTo(before);
        assertThat(impact.availableAfter()).isPositive().isLessThan(before);
        assertThat(impact.message()).contains("goes from");

        post(corrected, approvedDecision(day), preview);

        assertThat(balances.summary(workerId).available()).as("the wallet after the posting")
                .isEqualByComparingTo(impact.availableAfter());
        assertThat(listed(workerId)).isFalse();
    }

    // ============================================================================ a correction and a withdrawal

    /**
     * A withdrawal's transaction holds the worker's wallet lock and is not committed yet. A correction that would only
     * be refused together with that withdrawal waits for the lock (Postgres shows it waiting), then sees the
     * withdrawal and is refused. The balance never goes below zero.
     */
    @Test
    void aCorrectionWhileAWithdrawalIsNotCommitted_waitsForTheWorkersLock_thenIsRefused() throws Exception {
        Race race = aRace();
        CountDownLatch commit = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Object> withdrawal = holdOpen(pool, () -> withdrawals.request(race.workerId(), race.amount(),
                    requester), commit);
            Future<Object> correction = pool.submit(() -> {
                post(race.corrected(), race.approvalId(), race.preview());
                return null;
            });

            await().atMost(WAIT).until(() -> waitsForTheWorkersLock(race.workerId()));
            assertThat(correction.isDone()).as("the correction waits for the lock").isFalse();

            commit.countDown();
            withdrawal.get(60, TimeUnit.SECONDS);
            assertThat(failureOf(correction)).isInstanceOfSatisfying(ApplicationException.class, e ->
                    assertThat(e.getCode()).isEqualTo(WalletException.CORRECTION_MAKES_BALANCE_NEGATIVE));
        } finally {
            finish(pool, commit);
        }
        assertThat(balances.summary(race.workerId()).available()).isNotNegative();
    }

    /**
     * The other order: the correction's transaction holds the worker's wallet lock (posted, not committed yet). The
     * withdrawal waits for the lock, then sees the lower balance and is refused as more than is available.
     */
    @Test
    void aWithdrawalWhileACorrectionIsNotCommitted_waitsForTheWorkersLock_thenIsRefused() throws Exception {
        Race race = aRace();
        CountDownLatch commit = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Object> correction = holdOpen(pool, () -> {
                post(race.corrected(), race.approvalId(), race.preview());
                return null;
            }, commit);
            Future<WithdrawalView> withdrawal = pool.submit(() -> withdrawals.request(race.workerId(), race.amount(),
                    requester));

            await().atMost(WAIT).until(() -> waitsForTheWorkersLock(race.workerId()));
            assertThat(withdrawal.isDone()).as("the withdrawal waits for the lock").isFalse();

            commit.countDown();
            correction.get(60, TimeUnit.SECONDS);
            assertThat(failureOf(withdrawal)).isInstanceOfSatisfying(ApplicationException.class, e ->
                    assertThat(e.getCode()).isEqualTo(WalletException.INSUFFICIENT_BALANCE));
        } finally {
            finish(pool, commit);
        }
        assertThat(balances.summary(race.workerId()).available()).isNotNegative();
    }

    // ======================================================================================= automatic postings

    /**
     * A Salary day of October (released) is corrected after nearly all the worker's pay was withdrawn: the correction
     * goes into November, Pending, so it is not checked and is posted. Releasing November (an automatic step) takes the
     * worker below zero: they are listed with the source MONTH_RELEASE and the list shows their current Available, and
     * a new withdrawal is refused. Opening their wallet puts back a row deleted behind its back (WALLET_CHECK). Once
     * the paid withdrawal comes back (RETURNED), the next read of the list drops them by itself.
     */
    @Test
    void releasingAMonthThatAddsUpBelowZero_listsTheWorker_untilTheMoneyComesBack() {
        UUID workerId = newWorker();
        fx.workedDay(fx.daily(workerId), OCT_5);
        Assignment salary = fx.salary(workerId);
        CreditRow salaryDay = fx.workedDay(salary, OCT_7);
        fx.workedDay(salary, OCT_8);
        fx.releaseMonth(salary, WalletTestFixture.OCTOBER);
        WithdrawalView paid = withdrawAllBut(workerId, "50.00", WithdrawalStatus.PAID);

        PayrollIngestionRequest corrected = shortened(salary, salaryDay, LocalTime.of(10, 0));
        CorrectionPreview preview = corrections.previewCorrection(corrected);
        assertThat(preview.corrections()).singleElement().satisfies(c -> {
            assertThat(c.status()).as("a Salary correction after its month's release waits in the next month")
                    .isEqualTo("PENDING");
            assertThat(c.payrollMonth()).isEqualTo(NOVEMBER);
            assertThat(c.netChange()).isNegative();
        });
        assertThat(preview.balanceImpact()).as("Pending pay doesn't touch Available").isNull();
        post(corrected, approvedDecision(salaryDay), preview);
        assertThat(listed(workerId)).isFalse();

        fx.releaseMonth(salary, NOVEMBER);

        WalletSummaryView below = balances.summary(workerId);
        assertThat(below.belowZero()).isTrue();
        assertThat(below.available()).isNegative();
        NegativeBalanceView row = listRow(workerId);
        assertThat(row.available()).isEqualByComparingTo(below.available());
        assertThat(row.lastSource()).isEqualTo("MONTH_RELEASE");
        assertThat(row.workerName()).isNotBlank();
        assertThatThrownBy(() -> withdrawals.request(workerId, new BigDecimal("1.00"), requester))
                .isInstanceOfSatisfying(ApplicationException.class, e ->
                        assertThat(e.getCode()).isEqualTo(WalletException.INSUFFICIENT_BALANCE));

        jdbc.update("DELETE FROM wallet_negative_balance WHERE worker_id = ?", workerId);
        balances.summary(workerId);
        assertThat(listRow(workerId).lastSource()).as("put back when the wallet was opened")
                .isEqualTo(NegativeBalanceService.WALLET_CHECK);

        withdrawals.markReturned(paid.id(), paid.version(), RETURNED_REASON, payer);
        assertThat(listedIn(negativeBalances.list(PageRequest.of(0, 100, Sort.by("firstSeenAt"))), workerId))
                .as("dropped once the money came back").isFalse();
        assertThat(listed(workerId)).isFalse();
        assertThat(balances.summary(workerId).belowZero()).isFalse();
    }

    /** A row left for a worker at zero or more (it got pay meanwhile) is removed when their wallet is opened. */
    @Test
    void openingTheWalletOfAListedWorkerAtZeroOrMore_takesThemOffTheList() {
        WalletTestFixture.PayableWorker w = payable(OCT_5);
        jdbc.update("INSERT INTO wallet_negative_balance (worker_id, first_seen_at, last_balance, last_source, "
                + "updated_at) VALUES (?, now(), -5.00, 'MONTH_RELEASE', now())", w.workerId());

        assertThat(balances.summary(w.workerId()).belowZero()).isFalse();

        assertThat(listed(w.workerId())).isFalse();
    }

    // ================================================================================================== helpers

    /**
     * A worker with two released Daily days, a correction of the first (to 10:00) previewed, and a withdrawal amount
     * that, together with the correction, would take the worker ₹100.00 below zero, while each alone leaves them above
     * zero.
     */
    private Race aRace() {
        WalletTestFixture.PayableWorker w = payable(OCT_5, OCT_6);
        BigDecimal available = balances.summary(w.workerId()).available();
        CreditRow day = w.credits().get(0);
        PayrollIngestionRequest corrected = shortened(w.daily(), day, LocalTime.of(10, 0));
        CorrectionPreview preview = corrections.previewCorrection(corrected);
        BigDecimal change = Objects.requireNonNull(preview.balanceImpact(), "impact").change();
        BigDecimal amount = available.add(change).add(new BigDecimal("100.00"));
        assertThat(amount).as("the withdrawal alone fits").isPositive().isLessThanOrEqualTo(available);
        return new Race(w.workerId(), amount, corrected, preview, approvedDecision(day));
    }

    private record Race(UUID workerId, BigDecimal amount, PayrollIngestionRequest corrected,
                        CorrectionPreview preview, UUID approvalId) {
    }

    private WalletTestFixture.PayableWorker payable(java.time.LocalDate... days) {
        WalletTestFixture.PayableWorker w = fx.payableWorker(days);
        workers.add(w.workerId());
        return w;
    }

    /** A new worker whose bank account is saved and verified, with no pay yet. */
    private UUID newWorker() {
        UUID workerId = fx.workerWithVerifiedBank();
        workers.add(workerId);
        return workerId;
    }

    /** A withdrawal of all the worker's Available but {@code left}, moved to {@code status}. */
    private WithdrawalView withdrawAllBut(UUID workerId, String left, WithdrawalStatus status) {
        BigDecimal amount = balances.summary(workerId).available().subtract(new BigDecimal(left));
        WithdrawalView view = fx.withdrawal(workerId, amount, status, requester, payer);
        assertThat(balances.summary(workerId).available()).isEqualByComparingTo(left);
        return view;
    }

    /** The day's corrected facts: worked from 09:00 to {@code checkOut}. */
    private static PayrollIngestionRequest shortened(Assignment a, CreditRow day, LocalTime checkOut) {
        return CreditTestFixture.request(a, false, PayrollIngestionRequest.Trial.NONE,
                CreditTestFixture.worked(day.date(), day.attendanceId(), SHIFT_START, checkOut));
    }

    /** A new approved decision of the day's attendance row, as attendance saves it before payroll posts. */
    private UUID approvedDecision(CreditRow day) {
        UUID approvalId = UUID.randomUUID();
        jdbc.update("INSERT INTO attendance_approval (id, attendance_id, subject, status, requested_at, "
                        + "decided_by_admin_id, decided_at) VALUES (?, ?, 'NORMAL_DAY', 'APPROVED', now(), ?, now())",
                approvalId, day.attendanceId(), checker);
        return approvalId;
    }

    /** Payroll posts the reviewed correction under the approval (maker and checker are different admins). */
    private void post(PayrollIngestionRequest corrected, UUID approvalId, CorrectionPreview preview) {
        corrections.correctDay(corrected, new CorrectionMeta(approvalId, CORRECTION_REASON, maker, checker, false,
                preview.fingerprint()));
    }

    private boolean listed(UUID workerId) {
        return count("SELECT COUNT(*) FROM wallet_negative_balance WHERE worker_id = ?", workerId) > 0;
    }

    private NegativeBalanceView listRow(UUID workerId) {
        PageResponse<NegativeBalanceView> page = negativeBalances.list(PageRequest.of(0, 100,
                Sort.by("firstSeenAt")));
        return page.content().stream().filter(v -> v.workerId().equals(workerId)).findFirst()
                .orElseThrow(() -> new AssertionError("Worker " + workerId + " is not on the below-zero list"));
    }

    private static boolean listedIn(PageResponse<NegativeBalanceView> page, UUID workerId) {
        return page.content().stream().anyMatch(v -> v.workerId().equals(workerId));
    }

    private int count(String sql, UUID id) {
        Integer count = jdbc.queryForObject(sql, Integer.class, id);
        return count == null ? 0 : count;
    }

    /**
     * Runs {@code work} in a transaction of its own, in a thread of {@code pool}, and keeps it open (its locks held)
     * until {@code commit} is counted down. Returns once the work is done.
     */
    private <T> Future<T> holdOpen(ExecutorService pool, Supplier<T> work, CountDownLatch commit) {
        CountDownLatch done = new CountDownLatch(1);
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        Future<T> answer = pool.submit(() -> transaction.execute(status -> {
            T result = work.get();
            done.countDown();
            try {
                if (!commit.await(3, TimeUnit.MINUTES)) {
                    throw new IllegalStateException("The test never let the held transaction go on");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted while held open", e);
            }
            return result;
        }));
        await().atMost(WAIT).until(() -> done.getCount() == 0 || answer.isDone());
        assertThat(done.getCount()).as("the held work finished without failing").isZero();
        return answer;
    }

    /** Whether a session waits for the worker's wallet lock (a bigint advisory key: classid high half, objid low). */
    private boolean waitsForTheWorkersLock(UUID workerId) {
        Integer waiting = jdbc.queryForObject("SELECT COUNT(*) FROM pg_locks WHERE locktype = 'advisory' "
                        + "AND NOT granted AND objsubid = 1 AND ((classid::bigint << 32) | objid::bigint) = ?",
                Integer.class, WithdrawalService.workerLockKey(workerId));
        return waiting != null && waiting > 0;
    }

    private static Throwable failureOf(Future<?> future) throws Exception {
        try {
            future.get(60, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            return e.getCause();
        }
        throw new AssertionError("Expected a refusal, but the call worked");
    }

    private static void finish(ExecutorService pool, CountDownLatch commit) throws InterruptedException {
        commit.countDown();
        pool.shutdown();
        if (!pool.awaitTermination(2, TimeUnit.MINUTES)) {
            pool.shutdownNow();
        }
    }
}
