package in.anytimework.atwbackend.wallet.application;

import in.anytimework.atwbackend.shared.api.ApiError;
import in.anytimework.atwbackend.shared.exception.ConflictException;
import in.anytimework.atwbackend.shared.security.WorkerEncryptedStringConverter;
import in.anytimework.atwbackend.wallet.WalletTestFixture;
import in.anytimework.atwbackend.wallet.api.admin.AdminWithdrawalController;
import in.anytimework.atwbackend.wallet.api.admin.dto.MarkWithdrawalPaidRequest;
import in.anytimework.atwbackend.wallet.api.admin.dto.WithdrawalAmountRequest;
import in.anytimework.atwbackend.wallet.api.admin.dto.WithdrawalReasonRequest;
import in.anytimework.atwbackend.wallet.api.admin.dto.WithdrawalResponse;
import in.anytimework.atwbackend.wallet.api.admin.dto.WithdrawalVersionRequest;
import in.anytimework.atwbackend.wallet.domain.WalletWithdrawal;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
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
import java.sql.SQLException;
import java.time.Duration;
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
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static in.anytimework.atwbackend.wallet.WalletTestFixture.ACCOUNT_HOLDER;
import static in.anytimework.atwbackend.wallet.WalletTestFixture.ACCOUNT_LAST4;
import static in.anytimework.atwbackend.wallet.WalletTestFixture.ACCOUNT_NUMBER;
import static in.anytimework.atwbackend.wallet.WalletTestFixture.BANK_NAME;
import static in.anytimework.atwbackend.wallet.WalletTestFixture.IFSC;
import static in.anytimework.atwbackend.wallet.WalletTestFixture.OCT_5;
import static in.anytimework.atwbackend.wallet.WalletTestFixture.uniqueUtr;
import static in.anytimework.atwbackend.wallet.domain.WithdrawalStatus.CANCELLED;
import static in.anytimework.atwbackend.wallet.domain.WithdrawalStatus.PAID;
import static in.anytimework.atwbackend.wallet.domain.WithdrawalStatus.PROCESSING;
import static in.anytimework.atwbackend.wallet.domain.WithdrawalStatus.REQUESTED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * Withdrawals under concurrency (wallet v1, build spec D6, D7, D10, D13) against the real database: two threads act on
 * the same worker or the same withdrawal at the same moment, and the result must be what the two would have produced
 * one after the other. No attempt may end in a deadlock (SQL state 40P01).
 *
 * <ul>
 *   <li><b>A double tap</b> of "Request" saves one withdrawal; the other tap is told 409 WITHDRAWAL_ALREADY_OPEN,
 *       naming the saved one (D7).</li>
 *   <li><b>The worker's wallet lock</b> (D6): while one request for a worker is not committed yet, a second request
 *       for the same worker waits for the lock before it reads anything, then sees the first and is told 409. A
 *       request for another worker doesn't wait.</li>
 *   <li><b>The one-open-per-worker index</b> backs the lock up (D7): a REQUESTED row written with SQL, by a writer that
 *       skips the lock, makes the service's insert wait and then fail; the service tells it as the same 409, naming
 *       the row that was saved first.</li>
 *   <li><b>Two payers</b> mark the same withdrawal paid at once: it is paid once, with the winner's UTR, and the other
 *       is told 409 CONFLICT, because both sent the version their screen showed (D10). A cancel racing a take to the
 *       bank is the same: one happens, the other is a 409.</li>
 *   <li><b>One UTR on two withdrawals</b> at once is recorded once; the other is told 409 DUPLICATE_UTR, naming the
 *       withdrawal that has it (D13).</li>
 * </ul>
 *
 * <p><b>How.</b> As in {@code PayrollCreditConcurrencyIntegrationTest}: {@code race()} starts two threads together on
 * one latch, and the tests commit (they are not {@code @Transactional}: two threads can't share one test
 * transaction). Each thread signs its admin in itself ({@link WalletTestFixture#actingAs} inside the thread), because
 * a sign-in belongs to one thread. The lock and index tests don't rely on timing: one transaction is held open in a
 * thread of its own, the test waits until Postgres shows the other session waiting for it ({@code pg_locks},
 * {@code pg_blocking_pids}), then lets it commit. {@link WalletTestFixture} makes each worker's pay through the real
 * payroll services (one full Daily day in October 2026; the tests withdraw ₹10.00 of it) and runs the wallet on its
 * test clock with its own rules. The fixture deletes every row a test made, the SQL row included.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class WithdrawalConcurrencyIntegrationTest {

    private static final BigDecimal TEN = new BigDecimal("10.00");
    /** Postgres' SQL state for a deadlock: never expected here. */
    private static final String DEADLOCK = "40P01";
    /** What a stale screen is told (D10). */
    private static final String STALE = "This withdrawal was changed by someone else. Refresh and try again.";
    /** How many double taps the double-tap test makes, one after the other, on the same worker. */
    private static final int DOUBLE_TAPS = 5;
    /** How long a test waits to see a session waiting for a lock. */
    private static final Duration WAIT = Duration.ofSeconds(30);

    @Autowired
    private ApplicationContext context;
    @Autowired
    private WithdrawalService service;
    @Autowired
    private AdminWithdrawalController controller;
    @Autowired
    private WorkerEncryptedStringConverter accountNumbers;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private JdbcTemplate jdbc;

    private WalletTestFixture fx;
    /** Asks for withdrawals and cancels them (wallet.view, wallet.withdraw). */
    private UUID requester;
    /** A second admin who asks for withdrawals (wallet.view, wallet.withdraw). */
    private UUID secondRequester;
    /** Two finance admins who pay them (wallet.view, wallet.payout). */
    private UUID payerA;
    private UUID payerB;

    @BeforeAll
    void createMasterData() {
        fx = new WalletTestFixture(context);
        fx.createMasterData();
        requester = fx.staff("wallet.view", "wallet.withdraw");
        secondRequester = fx.staff("wallet.view", "wallet.withdraw");
        payerA = fx.staff("wallet.view", "wallet.payout");
        payerB = fx.staff("wallet.view", "wallet.payout");
    }

    @BeforeEach
    void useTheTestDayAndRules() {
        fx.useTestClock();
        fx.useRules("1.00", 10, "0.00");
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

    // ================================================================================================ requests

    /**
     * The same admin taps "Request" twice and both taps reach the server at once, five times over: each time one
     * withdrawal is saved and the other tap is told it is already open (409), naming the saved one. The saved one is
     * cancelled before the next double tap.
     */
    @Test
    void aDoubleTap_savesOneWithdrawal_andTellsTheOtherTapItIsAlreadyOpen() throws Exception {
        UUID worker = fx.payableWorker(OCT_5).workerId();

        for (int tap = 1; tap <= DOUBLE_TAPS; tap++) {
            List<Attempt<WithdrawalResponse>> attempts = race(() -> request(requester, worker),
                    () -> request(requester, worker));

            assertNoDeadlock(attempts);
            WithdrawalResponse saved = theOneThatWorked(attempts);
            assertThat(saved.status()).as("double tap %s", tap).isEqualTo(REQUESTED);
            assertAlreadyOpen(theOneRefused(attempts), saved.referenceNumber());
            assertThat(openWithdrawals(worker)).as("double tap %s: one open withdrawal", tap)
                    .containsExactly(saved.id());

            service.cancel(saved.id(), saved.version(), null, requester);
        }
        assertThat(fx.withdrawalCount(worker)).as("one row per double tap").isEqualTo(DOUBLE_TAPS);
    }

    /**
     * A request for a worker holds the worker's wallet lock until it commits. A second request for the same worker
     * (another admin) is seen waiting for exactly that lock, so it has read nothing yet; once the first commits, it
     * sees the first and is told 409, naming it. Meanwhile a request for another worker goes through: the lock is per
     * worker.
     */
    @Test
    void aSecondRequestForTheSameWorker_waitsForTheWorkersLock_thenSeesTheFirst() throws Exception {
        UUID worker = fx.payableWorker(OCT_5).workerId();
        UUID otherWorker = fx.payableWorker(OCT_5).workerId();
        CountDownLatch commit = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(3);
        try {
            Held<WithdrawalView> first = holdOpen(pool, () -> service.request(worker, TEN, requester), commit);
            Future<WithdrawalView> second = pool.submit(() -> service.request(worker, TEN, secondRequester));

            await().atMost(WAIT).until(() -> waitsForTheWorkersLock(worker, first.backendPid()));
            assertThat(second.isDone()).as("the second request waits for the lock").isFalse();
            assertThat(fx.withdrawalCount(worker)).as("nothing committed yet").isZero();

            WithdrawalView otherWorkers = pool.submit(() -> service.request(otherWorker, TEN, secondRequester))
                    .get(60, TimeUnit.SECONDS);
            assertThat(otherWorkers.status()).as("another worker's request doesn't wait").isEqualTo(REQUESTED);

            commit.countDown();
            WithdrawalView saved = first.answer().get(60, TimeUnit.SECONDS);
            assertAlreadyOpen(failureOf(second), saved.referenceNumber());
            assertThat(openWithdrawals(worker)).containsExactly(saved.id());
        } finally {
            finish(pool, commit);
        }
    }

    /**
     * The index backs the lock up: another transaction writes a REQUESTED row with SQL, without the lock, and keeps it
     * uncommitted. The service's request takes the lock, sees no open withdrawal yet and inserts, and the insert waits
     * on the index for the other transaction. Once that commits, the insert fails and the service tells it as 409
     * WITHDRAWAL_ALREADY_OPEN, naming the SQL row (read again after the failed insert). Only the SQL row is kept.
     */
    @Test
    void aRowSavedWithoutTheLock_isCaughtByTheIndex_andToldAs409() throws Exception {
        UUID worker = fx.payableWorker(OCT_5).workerId();
        CountDownLatch commit = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Held<String> sqlRow = holdOpen(pool, () -> insertRequestedRow(worker), commit);
            Future<WithdrawalView> request = pool.submit(() -> service.request(worker, TEN, requester));

            await().atMost(WAIT).until(() -> waitsForTheTransactionOf(sqlRow.backendPid()));
            assertThat(request.isDone()).as("the insert waits on the index").isFalse();

            commit.countDown();
            String reference = sqlRow.answer().get(60, TimeUnit.SECONDS);
            assertAlreadyOpen(failureOf(request), reference);
            assertThat(fx.withdrawalCount(worker)).as("only the row saved first").isEqualTo(1);
        } finally {
            finish(pool, commit);
        }
    }

    // ================================================================================================ payments

    /**
     * Two finance admins mark the same withdrawal paid at once, each with the UTR of their own transfer: it is paid
     * once, by the winner and with the winner's UTR. The other is told 409 CONFLICT: both sent the version their screen
     * showed, and the winner's change made it stale. The other UTR is recorded nowhere.
     */
    @Test
    void twoPayersMarkingTheSameWithdrawalPaidAtOnce_payItOnce() throws Exception {
        UUID worker = fx.payableWorker(OCT_5).workerId();
        WithdrawalView processing = fx.withdrawal(worker, TEN, PROCESSING, requester, payerA);
        String utrA = uniqueUtr();
        String utrB = uniqueUtr();

        List<Attempt<WithdrawalResponse>> attempts = race(() -> markPaid(payerA, processing, utrA),
                () -> markPaid(payerB, processing, utrB));

        assertNoDeadlock(attempts);
        WithdrawalResponse paid = theOneThatWorked(attempts);
        boolean aWon = attempts.get(0).failure() == null;
        String winningUtr = aWon ? utrA : utrB;
        String losingUtr = aWon ? utrB : utrA;
        assertThat(paid.status()).isEqualTo(PAID);
        assertThat(paid.utr()).isEqualTo(winningUtr);
        assertThat(paid.paidBy().id()).isEqualTo(aWon ? payerA : payerB);
        assertStale(theOneRefused(attempts));
        assertThat(statusAndVersion(processing.id())).as("changed once")
                .isEqualTo("PAID/" + (processing.version() + 1));
        assertThat(withUtr(winningUtr)).isEqualTo(1);
        assertThat(withUtr(losingUtr)).as("the other transfer's UTR is recorded nowhere").isZero();
    }

    /**
     * Two finance admins record the same UTR on two different withdrawals at once (a copy-paste slip). Whether the
     * check before saving or the unique index catches it, the UTR is recorded once and the other is told 409
     * DUPLICATE_UTR on the field {@code utr}, naming the withdrawal that has it; that other withdrawal is left as it
     * was.
     */
    @Test
    void theSameUtrOnTwoWithdrawalsAtOnce_isRecordedOnce() throws Exception {
        WithdrawalView first = fx.withdrawal(fx.payableWorker(OCT_5).workerId(), TEN, PROCESSING, requester, payerA);
        WithdrawalView second = fx.withdrawal(fx.payableWorker(OCT_5).workerId(), TEN, PROCESSING, requester, payerA);
        String utr = uniqueUtr();

        List<Attempt<WithdrawalResponse>> attempts = race(() -> markPaid(payerA, first, utr),
                () -> markPaid(payerB, second, utr));

        assertNoDeadlock(attempts);
        WithdrawalResponse paid = theOneThatWorked(attempts);
        WithdrawalView left = paid.id().equals(first.id()) ? second : first;
        assertThat(theOneRefused(attempts)).isInstanceOfSatisfying(WalletException.class, e -> {
            assertThat(e.getCode()).isEqualTo(WalletException.DUPLICATE_UTR);
            assertThat(e.getStatus().value()).isEqualTo(409);
            assertThat(e.getMessage())
                    .isEqualTo("This UTR is already recorded on withdrawal " + paid.referenceNumber() + ".");
            assertThat(e.getFieldErrors()).extracting(ApiError.FieldError::field).containsExactly("utr");
        });
        assertThat(statusAndVersion(left.id())).as("left as it was").isEqualTo("PROCESSING/" + left.version());
        assertThat(withUtr(utr)).isEqualTo(1);
    }

    /**
     * The requester cancels a withdrawal at the moment finance takes it to the bank: exactly one of the two happens,
     * and the other is told 409 CONFLICT. So a withdrawal is never cancelled after finance started paying it, nor
     * taken to the bank after it was cancelled.
     */
    @Test
    void aCancelAndATakeToTheBankAtOnce_onlyOneHappens() throws Exception {
        UUID worker = fx.payableWorker(OCT_5).workerId();
        WithdrawalView requested = service.request(worker, TEN, requester);

        List<Attempt<WithdrawalResponse>> attempts = race(
                () -> fx.actingAs(requester, () -> controller.cancel(requested.id(),
                        new WithdrawalReasonRequest(requested.version(), null)).data()),
                () -> fx.actingAs(payerA, () -> controller.startProcessing(requested.id(),
                        new WithdrawalVersionRequest(requested.version())).data()));

        assertNoDeadlock(attempts);
        WithdrawalResponse done = theOneThatWorked(attempts);
        assertThat(done.status()).isIn(CANCELLED, PROCESSING);
        assertStale(theOneRefused(attempts));
        assertThat(statusAndVersion(requested.id())).as("changed once").isEqualTo(done.status().name() + "/1");
    }

    // ============================================================================================ the race

    /** What one thread got: its answer, or the exception it ended with. */
    private record Attempt<T>(T result, Throwable failure) {
    }

    /**
     * Runs both actions at the same moment, each in its own thread (both wait on one latch, then start together), and
     * returns what each got, in the order given. Copied from {@code PayrollCreditConcurrencyIntegrationTest}.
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

    /** The answer of the one attempt that worked: exactly one did. */
    private static <T> T theOneThatWorked(List<Attempt<T>> attempts) {
        List<Attempt<T>> worked = attempts.stream().filter(a -> a.failure() == null).toList();
        assertThat(worked).as("the attempts that worked, of %s", attempts).hasSize(1);
        return worked.get(0).result();
    }

    /** What the one refused attempt ended with: exactly one was refused. */
    private static Throwable theOneRefused(List<? extends Attempt<?>> attempts) {
        List<Throwable> failures = attempts.stream().map(Attempt::failure).filter(Objects::nonNull).toList();
        assertThat(failures).as("the refused attempts").hasSize(1);
        return failures.get(0);
    }

    /** No attempt ended in a deadlock (Postgres SQL state 40P01), however deep in the causes. */
    private static void assertNoDeadlock(List<? extends Attempt<?>> attempts) {
        for (Attempt<?> attempt : attempts) {
            for (Throwable cause = attempt.failure(); cause != null;
                 cause = cause.getCause() == cause ? null : cause.getCause()) {
                if (cause instanceof SQLException sql) {
                    assertThat(sql.getSQLState()).as("a deadlock: %s", attempt.failure()).isNotEqualTo(DEADLOCK);
                }
            }
        }
    }

    // ===================================================================================== a held transaction

    /** A transaction kept open in a thread of its own ({@link #holdOpen}): its answer once it ends, and its session. */
    private record Held<T>(Future<T> answer, int backendPid) {
    }

    /**
     * Runs {@code work} in a transaction of its own, in a thread of {@code pool}, and keeps that transaction open (its
     * locks held, its rows not committed) until {@code commit} is counted down. Returns once the work is done, with the
     * transaction's Postgres session id; if the work fails, throws its failure.
     */
    private <T> Held<T> holdOpen(ExecutorService pool, Supplier<T> work, CountDownLatch commit) throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        AtomicInteger backendPid = new AtomicInteger();
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        Future<T> answer = pool.submit(() -> transaction.execute(status -> {
            T result = work.get();
            backendPid.set(currentBackendPid());
            done.countDown();
            waitFor(commit);
            return result;
        }));
        await().atMost(WAIT).until(() -> done.getCount() == 0 || answer.isDone());
        if (done.getCount() > 0) {
            answer.get();
            throw new IllegalStateException("The held transaction ended before its work was done");
        }
        return new Held<>(answer, backendPid.get());
    }

    /** The Postgres session id of the connection in use: inside a transaction, the transaction's own. */
    private int currentBackendPid() {
        Integer pid = jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
        return Objects.requireNonNull(pid, "pg_backend_pid()");
    }

    /** Waits until the test counts {@code latch} down (at most a few minutes, in case the test failed meanwhile). */
    private static void waitFor(CountDownLatch latch) {
        try {
            if (!latch.await(3, TimeUnit.MINUTES)) {
                throw new IllegalStateException("The test never let the held transaction go on");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while held open", e);
        }
    }

    /** Lets a held transaction commit and waits for every thread to end, so the clean-up never waits on them. */
    private static void finish(ExecutorService pool, CountDownLatch commit) throws InterruptedException {
        commit.countDown();
        pool.shutdown();
        if (!pool.awaitTermination(2, TimeUnit.MINUTES)) {
            pool.shutdownNow();
        }
    }

    /** What the thread ended with: it must have been refused. */
    private static Throwable failureOf(Future<?> future) throws Exception {
        try {
            future.get(60, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            return e.getCause();
        }
        throw new AssertionError("Expected a refusal, but the call worked");
    }

    /**
     * Whether a session waits for the worker's wallet lock (D6), held by the session {@code holderPid}. Postgres shows
     * a bigint advisory key as its high half in {@code classid}, its low half in {@code objid}, and
     * {@code objsubid = 1}.
     */
    private boolean waitsForTheWorkersLock(UUID workerId, int holderPid) {
        Integer waiting = jdbc.queryForObject("SELECT COUNT(*) FROM pg_locks WHERE locktype = 'advisory' "
                        + "AND NOT granted AND objsubid = 1 AND ((classid::bigint << 32) | objid::bigint) = ? "
                        + "AND ? = ANY (pg_blocking_pids(pid))", Integer.class,
                WithdrawalService.workerLockKey(workerId), holderPid);
        return waiting != null && waiting > 0;
    }

    /**
     * Whether a session waits for the transaction of the session {@code holderPid} to end: what an insert does when a
     * unique index already holds the same key from a transaction not committed yet.
     */
    private boolean waitsForTheTransactionOf(int holderPid) {
        Integer waiting = jdbc.queryForObject("SELECT COUNT(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock' "
                + "AND wait_event = 'transactionid' AND ? = ANY (pg_blocking_pids(pid))", Integer.class, holderPid);
        return waiting != null && waiting > 0;
    }

    // ============================================================================================= helpers

    /** The admin asks for a ₹10.00 withdrawal for the worker, through the controller, signed in in this thread. */
    private WithdrawalResponse request(UUID adminId, UUID workerId) {
        return fx.actingAs(adminId, () -> controller.request(workerId, new WithdrawalAmountRequest(TEN)).data());
    }

    /** The admin marks the withdrawal paid with {@code utr}, sending the version it was seen with. */
    private WithdrawalResponse markPaid(UUID adminId, WithdrawalView withdrawal, String utr) {
        return fx.actingAs(adminId, () -> controller.markPaid(withdrawal.id(),
                new MarkWithdrawalPaidRequest(withdrawal.version(), utr)).data());
    }

    /**
     * A REQUESTED withdrawal for ₹10.00 written with SQL, as a writer that skips the wallet lock would: every column
     * the table needs, the account number encrypted the way the application stores it (so the row can be read back).
     * Returns its reference.
     */
    private String insertRequestedRow(UUID workerId) {
        Long sequence = jdbc.queryForObject("SELECT nextval('wallet_withdrawal_reference_seq')", Long.class);
        String reference = WalletWithdrawal.referenceNumberOf(Objects.requireNonNull(sequence, "nextval"));
        jdbc.update("INSERT INTO wallet_withdrawal (id, reference_number, worker_id, amount, charge_amount, "
                        + "bank_amount, month_sequence, free_count_at_request, status, requested_via, payout_method, "
                        + "bank_account_number, bank_account_last4, bank_ifsc, bank_holder_name, bank_name, "
                        + "requested_by_admin_id, requested_at, created_by) "
                        + "VALUES (?, ?, ?, ?, 0.00, ?, 1, 10, 'REQUESTED', 'ADMIN', 'MANUAL', "
                        + "?, ?, ?, ?, ?, ?, now(), 'test')",
                UUID.randomUUID(), reference, workerId, TEN, TEN,
                accountNumbers.convertToDatabaseColumn(ACCOUNT_NUMBER), ACCOUNT_LAST4, IFSC, ACCOUNT_HOLDER,
                BANK_NAME, secondRequester);
        return reference;
    }

    /** 409 WITHDRAWAL_ALREADY_OPEN, naming the open withdrawal. */
    private static void assertAlreadyOpen(Throwable failure, String openReference) {
        assertThat(failure).isInstanceOfSatisfying(WalletException.class, e -> {
            assertThat(e.getCode()).isEqualTo(WalletException.WITHDRAWAL_ALREADY_OPEN);
            assertThat(e.getStatus().value()).isEqualTo(409);
            assertThat(e.getMessage()).isEqualTo("This worker already has an open withdrawal, " + openReference
                    + ". A new one can be requested once that one is paid or closed.");
        });
    }

    /** 409 CONFLICT: the version the screen sent is no longer the withdrawal's. */
    private static void assertStale(Throwable failure) {
        assertThat(failure).isInstanceOfSatisfying(ConflictException.class, e -> {
            assertThat(e.getCode()).isEqualTo("CONFLICT");
            assertThat(e.getStatus().value()).isEqualTo(409);
            assertThat(e.getMessage()).isEqualTo(STALE);
        });
    }

    /** The worker's REQUESTED and PROCESSING withdrawals, as stored. */
    private List<UUID> openWithdrawals(UUID workerId) {
        return jdbc.queryForList("SELECT id FROM wallet_withdrawal WHERE worker_id = ? "
                + "AND status IN ('REQUESTED', 'PROCESSING')", UUID.class, workerId);
    }

    /** The withdrawal's status and version as stored, e.g. {@code PAID/2}. */
    private String statusAndVersion(UUID withdrawalId) {
        return jdbc.queryForObject("SELECT status || '/' || version FROM wallet_withdrawal WHERE id = ?",
                String.class, withdrawalId);
    }

    /** How many withdrawals record this UTR. */
    private int withUtr(String utr) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM wallet_withdrawal WHERE utr = ?", Integer.class,
                utr);
        return count == null ? 0 : count;
    }
}
