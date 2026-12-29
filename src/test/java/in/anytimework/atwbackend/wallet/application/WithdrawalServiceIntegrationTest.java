package in.anytimework.atwbackend.wallet.application;

import in.anytimework.atwbackend.shared.api.ApiError;
import in.anytimework.atwbackend.shared.api.PageResponse;
import in.anytimework.atwbackend.shared.exception.ApplicationException;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.security.WorkerEncryptedStringConverter;
import in.anytimework.atwbackend.wallet.WalletTestFixture;
import in.anytimework.atwbackend.wallet.api.admin.AdminWithdrawalController;
import in.anytimework.atwbackend.wallet.api.admin.dto.MarkWithdrawalPaidRequest;
import in.anytimework.atwbackend.wallet.api.admin.dto.WithdrawalAmountRequest;
import in.anytimework.atwbackend.wallet.api.admin.dto.WithdrawalReasonRequest;
import in.anytimework.atwbackend.wallet.api.admin.dto.WithdrawalResponse;
import in.anytimework.atwbackend.wallet.api.admin.dto.WithdrawalVersionRequest;
import in.anytimework.atwbackend.wallet.application.lookup.WithdrawalStatusChangedEvent;
import in.anytimework.atwbackend.wallet.domain.PayoutMethod;
import in.anytimework.atwbackend.wallet.domain.WalletSettingKey;
import in.anytimework.atwbackend.wallet.domain.WalletWithdrawal;
import in.anytimework.atwbackend.wallet.domain.WithdrawalRequestedVia;
import in.anytimework.atwbackend.wallet.domain.WithdrawalStatus;
import in.anytimework.atwbackend.worker.api.admin.dto.WorkerBankDetailResponse;
import in.anytimework.atwbackend.worker.application.WorkerBankDetailService;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static in.anytimework.atwbackend.wallet.WalletTestFixture.ACCOUNT_HOLDER;
import static in.anytimework.atwbackend.wallet.WalletTestFixture.ACCOUNT_LAST4;
import static in.anytimework.atwbackend.wallet.WalletTestFixture.ACCOUNT_NUMBER;
import static in.anytimework.atwbackend.wallet.WalletTestFixture.BANK_NAME;
import static in.anytimework.atwbackend.wallet.WalletTestFixture.BEFORE_SETTINGS;
import static in.anytimework.atwbackend.wallet.WalletTestFixture.FAILED_REASON;
import static in.anytimework.atwbackend.wallet.WalletTestFixture.IFSC;
import static in.anytimework.atwbackend.wallet.WalletTestFixture.OCT_5;
import static in.anytimework.atwbackend.wallet.WalletTestFixture.REJECT_REASON;
import static in.anytimework.atwbackend.wallet.WalletTestFixture.TEST_NOW;
import static in.anytimework.atwbackend.wallet.WalletTestFixture.uniqueUtr;
import static in.anytimework.atwbackend.wallet.domain.WithdrawalStatus.CANCELLED;
import static in.anytimework.atwbackend.wallet.domain.WithdrawalStatus.FAILED;
import static in.anytimework.atwbackend.wallet.domain.WithdrawalStatus.PAID;
import static in.anytimework.atwbackend.wallet.domain.WithdrawalStatus.PROCESSING;
import static in.anytimework.atwbackend.wallet.domain.WithdrawalStatus.REJECTED;
import static in.anytimework.atwbackend.wallet.domain.WithdrawalStatus.REQUESTED;
import static in.anytimework.atwbackend.wallet.domain.WithdrawalStatus.RETURNED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

/**
 * Asking for, paying and closing withdrawals ({@link WithdrawalService}, wallet v1, build spec D5, D8-D15) on real pay,
 * real bank accounts and real admins.
 *
 * <ul>
 *   <li><b>The checks, in the order of D15</b>, the same for a quote and a request: the amount (400), the worker
 *       (404), an open withdrawal (409), the settings in force (500), the minimum, the balance, the bank account and
 *       the charge (422 each). A refused request saves nothing.</li>
 *   <li><b>The quote is what the request freezes</b>: the amount, the charge, what the bank receives, the month's
 *       place and free count. A later settings change rewrites nothing.</li>
 *   <li><b>The moves</b> (D8): every allowed move records who and when and publishes one
 *       {@link WithdrawalStatusChangedEvent}; every other move is refused and changes nothing. The admin who asked
 *       for a withdrawal can't move it on, a Super Admin included, but may cancel it. A stale version is a 409.</li>
 *   <li><b>The UTR</b> is stored without spaces and in upper case, once only. Failed, returned and rejected need a
 *       reason; a cancel may have none.</li>
 *   <li><b>The bank copy</b> is stored encrypted and shown in full only with {@code workers.view_bank_details}.</li>
 *   <li><b>The free count</b> counts the month's REQUESTED, PROCESSING and PAID withdrawals; a closed one frees its
 *       place and gives its whole amount back to Available, charge included.</li>
 *   <li>A soft-deleted worker can still be paid. The lists filter by status, worker and day and sort only by
 *       {@code requestedAt} or {@code amount}.</li>
 * </ul>
 *
 * <p><b>How.</b> {@link WalletTestFixture} makes each worker's pay through the real payroll services (one full Daily
 * day in October 2026 at ₹1,000 a day, RELEASED at once; the tests withdraw at most ₹200 of it) and saves and verifies
 * the bank account the real way.
 * The wallet runs on a test clock in March 2300, where {@link WalletTestFixture#useRules} sets the settings, so no
 * other test's data or the real month end changes a figure. Staff admins hold exactly the permissions they need; the
 * two-person rule for Super Admins goes through the controller. Events are recorded with
 * {@link RecordApplicationEvents}. The tests commit; the fixture deletes every row a test made, and every check is on
 * this test's own workers and withdrawals.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@RecordApplicationEvents
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class WithdrawalServiceIntegrationTest {

    private static final BigDecimal ZERO = money("0.00");
    private static final BigDecimal TEN = money("10.00");
    private static final BigDecimal HUNDRED = money("100.00");
    private static final String REASON = "The bank could not complete it";
    private static final Pageable FIRST_PAGE = PageRequest.of(0, 20);
    private static final Pageable OLDEST_FIRST = PageRequest.of(0, 20, Sort.by("requestedAt"));
    private static final Pageable NEWEST_FIRST = PageRequest.of(0, 20, Sort.by(Sort.Direction.DESC, "requestedAt"));
    private static final Pageable BY_UTR = PageRequest.of(0, 20, Sort.by("utr"));

    private static final String VALIDATION_ERROR = "VALIDATION_ERROR";
    private static final String NOT_FOUND = "RESOURCE_NOT_FOUND";
    private static final String CONFLICT = "CONFLICT";
    private static final String BUSINESS_RULE_VIOLATION = "BUSINESS_RULE_VIOLATION";

    @Autowired
    private ApplicationContext context;
    @Autowired
    private WithdrawalService service;
    @Autowired
    private WalletBalanceService wallet;
    @Autowired
    private AdminWithdrawalController controller;
    @Autowired
    private WorkerBankDetailService bankDetails;
    @Autowired
    private WorkerEncryptedStringConverter accountNumbers;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ApplicationEvents events;

    private WalletTestFixture fx;
    /** Asks for withdrawals and cancels them (wallet.view, wallet.withdraw). */
    private UUID requester;
    /** Pays them (wallet.view, wallet.payout). */
    private UUID payer;
    /** Only sees them (wallet.view). */
    private UUID viewer;
    /** Sees them with the full bank details (wallet.view, workers.view_bank_details). */
    private UUID bankViewer;
    /** Two Super Admins: they pass every permission check, but not the two-person rule. */
    private UUID superA;
    private UUID superB;

    @BeforeAll
    void createMasterData() {
        fx = new WalletTestFixture(context);
        fx.createMasterData();
        requester = fx.staff("wallet.view", "wallet.withdraw");
        payer = fx.staff("wallet.view", "wallet.payout");
        viewer = fx.staff("wallet.view");
        bankViewer = fx.staff("wallet.view", "workers.view_bank_details");
        superA = fx.superAdmin();
        superB = fx.superAdmin();
    }

    @BeforeEach
    void useTheTestDay() {
        fx.useTestClock();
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

    // ================================================================================ the checks, in D15 order

    @Test
    void aBadAmount_isRefusedFirst_evenForAnUnknownWorker() {
        UUID unknown = UUID.randomUUID();

        for (BigDecimal amount : Arrays.asList(null, money("0.00"), money("-1.00"), money("1.001"),
                money("1000000000000.00"))) {
            assertError(() -> service.quote(unknown, amount), VALIDATION_ERROR, 400);
            assertError(() -> service.request(unknown, amount, requester), VALIDATION_ERROR, 400);
        }
    }

    @Test
    void anIdThatWasNeverAWorker_isNotFound() {
        UUID unknown = UUID.randomUUID();

        assertError(() -> service.quote(unknown, TEN), NOT_FOUND, 404);
        assertError(() -> service.request(unknown, TEN, requester), NOT_FOUND, 404);
    }

    /** Checked before the settings: with no setting in force the answer is still the 409, requested or processing. */
    @Test
    void anOpenWithdrawal_isRefused_beforeTheSettingsAreRead() {
        fx.useRules("1.00", 10, "0.00");
        UUID worker = fx.payableWorker(OCT_5).workerId();
        WithdrawalView open = service.request(worker, TEN, requester);

        fx.useClock(BEFORE_SETTINGS);
        assertError(() -> service.quote(worker, TEN), WalletException.WITHDRAWAL_ALREADY_OPEN, 409);
        assertError(() -> service.request(worker, TEN, requester), WalletException.WITHDRAWAL_ALREADY_OPEN, 409);

        fx.useTestClock();
        service.startProcessing(open.id(), open.version(), payer);
        assertError(() -> service.request(worker, TEN, requester), WalletException.WITHDRAWAL_ALREADY_OPEN, 409);
        assertThat(fx.withdrawalCount(worker)).isEqualTo(1);
    }

    @Test
    void withNoSettingInForce_itIsAServerError() {
        UUID worker = fx.payableWorker(OCT_5).workerId();
        fx.useClock(BEFORE_SETTINGS);

        assertError(() -> service.quote(worker, TEN), WalletException.WALLET_SETTING_NOT_CONFIGURED, 500);
        assertError(() -> service.request(worker, TEN, requester), WalletException.WALLET_SETTING_NOT_CONFIGURED,
                500);
        assertThat(fx.withdrawalCount(worker)).isZero();
    }

    /** A worker with no pay and no bank account: the minimum is checked before both. */
    @Test
    void belowTheMinimum_isRefused_beforeTheBalanceAndTheBank() {
        fx.useRules("100.00", 4, "0.00");
        UUID worker = fx.worker();

        assertWalletError(() -> service.quote(worker, money("99.99")), WalletException.BELOW_MINIMUM_WITHDRAWAL,
                "The minimum withdrawal is ₹100.00. Enter ₹100.00 or more.");
        assertError(() -> service.request(worker, money("99.99"), requester),
                WalletException.BELOW_MINIMUM_WITHDRAWAL, 422);

        assertWalletError(() -> service.quote(worker, money("100.00")), WalletException.INSUFFICIENT_BALANCE,
                "Nothing is available to withdraw: the available balance is ₹0.00.");
        assertThat(fx.withdrawalCount(worker)).isZero();
    }

    /** A worker with pay but no bank account: the balance is checked before the bank. */
    @Test
    void moreThanAvailable_isRefused_beforeTheBank() {
        fx.useRules("1.00", 4, "0.00");
        UUID worker = fx.worker();
        fx.workedDay(fx.daily(worker), OCT_5);
        BigDecimal available = wallet.summary(worker).available();
        BigDecimal onePaisaMore = available.add(money("0.01"));
        String shown = WalletSettingKey.Unit.RUPEES.format(available);

        assertWalletError(() -> service.quote(worker, onePaisaMore), WalletException.INSUFFICIENT_BALANCE,
                "Only " + shown + " is available to withdraw. Enter " + shown + " or less.");
        assertError(() -> service.request(worker, onePaisaMore, requester), WalletException.INSUFFICIENT_BALANCE,
                422);

        assertError(() -> service.quote(worker, available), WalletException.BANK_NOT_VERIFIED, 422);
        assertError(() -> service.request(worker, available, requester), WalletException.BANK_NOT_VERIFIED, 422);
        assertThat(fx.withdrawalCount(worker)).isZero();
    }

    /**
     * Every withdrawal is charged ₹10.00, so ₹10.00 would leave nothing to send; but an account that can't be paid
     * (none saved, not verified, no holder's name) is refused first.
     */
    @Test
    void aBankAccountThatCantBePaid_isRefused_beforeTheCharge() {
        fx.useRules("1.00", 0, "10.00");
        UUID worker = fx.worker();
        fx.workedDay(fx.daily(worker), OCT_5);

        assertBankRefused(worker, "no bank account saved");
        fx.saveBank(worker, ACCOUNT_HOLDER, BANK_NAME, ACCOUNT_NUMBER, IFSC);
        assertBankRefused(worker, "saved, not verified");

        fx.verifyBank(worker);
        assertWalletError(() -> service.quote(worker, TEN), WalletException.AMOUNT_NOT_ENOUGH_FOR_CHARGE,
                "After the ₹10.00 charge nothing is left to send. Withdraw more than ₹10.00.");
        assertError(() -> service.request(worker, TEN, requester), WalletException.AMOUNT_NOT_ENOUGH_FOR_CHARGE,
                422);
        WithdrawalQuoteView onePaisaLeft = service.quote(worker, money("10.01"));
        assertThat(onePaisaLeft.chargeAmount()).isEqualTo(TEN);
        assertThat(onePaisaLeft.bankAmount()).isEqualTo(money("0.01"));

        fx.saveBank(worker, null, BANK_NAME, ACCOUNT_NUMBER, IFSC);
        fx.verifyBank(worker);
        assertBankRefused(worker, "verified, but no account holder's name");
        assertThat(fx.withdrawalCount(worker)).isZero();
    }

    // ============================================================================= the quote and the frozen row

    @Test
    void theQuote_isExactlyWhatTheRequestFreezes_andALaterSettingsChangeRewritesNothing() {
        fx.useRules("1.00", 1, "10.00");
        UUID worker = fx.payableWorker(OCT_5).workerId();
        BigDecimal available = wallet.summary(worker).available();

        WithdrawalQuoteView free = service.quote(worker, HUNDRED);
        assertThat(free).isEqualTo(new WithdrawalQuoteView(worker, HUNDRED, ZERO, HUNDRED, available,
                available.subtract(HUNDRED), 1, 1, 1, false, money("1.00")));
        WithdrawalView first = service.request(worker, HUNDRED, requester);
        assertFrozenAsQuoted(first, free);

        WithdrawalView processing = service.startProcessing(first.id(), first.version(), payer);
        service.markPaid(processing.id(), processing.version(), uniqueUtr(), payer);
        BigDecimal left = available.subtract(HUNDRED);

        WithdrawalQuoteView charged = service.quote(worker, HUNDRED);
        assertThat(charged).isEqualTo(new WithdrawalQuoteView(worker, HUNDRED, TEN, money("90.00"), left,
                left.subtract(HUNDRED), 2, 1, 0, true, money("1.00")));
        WithdrawalView second = service.request(worker, HUNDRED, requester);
        assertFrozenAsQuoted(second, charged);

        fx.useRules("1.00", 5, "0.00");
        assertFrozenAsQuoted(service.get(second.id()), charged);
    }

    // ================================================================================================ the moves

    @Test
    void everyMove_recordsWhoDidItAndWhen() {
        fx.useRules("1.00", 10, "0.00");
        UUID worker = fx.payableWorker(OCT_5).workerId();

        WithdrawalView requested = service.request(worker, TEN, requester);
        assertThat(requested.status()).isEqualTo(REQUESTED);
        assertThat(requested.version()).isZero();
        assertThat(requested.referenceNumber()).matches("WDR\\d{7,}");
        assertThat(requested.workerId()).isEqualTo(worker);
        assertThat(requested.workerName()).isNotEqualTo(WithdrawalService.DELETED_WORKER);
        assertThat(requested.requestedBy().id()).isEqualTo(requester);
        assertThat(requested.requestedVia()).isEqualTo(WithdrawalRequestedVia.ADMIN);
        assertThat(requested.payoutMethod()).isEqualTo(PayoutMethod.MANUAL);
        assertThat(requested.bankAccountLast4()).isEqualTo(ACCOUNT_LAST4);
        assertThat(requested.processingBy()).isNull();
        assertThat(requested.paidBy()).isNull();
        assertThat(requested.closedBy()).isNull();

        WithdrawalView processing = service.startProcessing(requested.id(), requested.version(), payer);
        assertThat(processing.status()).isEqualTo(PROCESSING);
        assertThat(processing.version()).isEqualTo(1L);
        assertThat(processing.processingBy().id()).isEqualTo(payer);
        assertThat(processing.processingAt()).isAfter(requested.requestedAt());

        String utr = uniqueUtr();
        WithdrawalView paid = service.markPaid(processing.id(), processing.version(), utr, payer);
        assertThat(paid.status()).isEqualTo(PAID);
        assertThat(paid.version()).isEqualTo(2L);
        assertThat(paid.utr()).isEqualTo(utr);
        assertThat(paid.paidBy().id()).isEqualTo(payer);
        assertThat(paid.paidAt()).isAfter(paid.processingAt());

        WithdrawalView returned = service.markReturned(paid.id(), paid.version(), "  The account was closed  ", payer);
        assertThat(returned.status()).isEqualTo(RETURNED);
        assertThat(returned.version()).isEqualTo(3L);
        assertThat(returned.closedBy().id()).isEqualTo(payer);
        assertThat(returned.closedAt()).isAfter(returned.paidAt());
        assertThat(returned.closeReason()).as("kept trimmed").isEqualTo("The account was closed");
        assertThat(returned.utr()).as("the payment stays on it").isEqualTo(utr);
        assertThat(service.get(returned.id())).as("read back as it was left").isEqualTo(returned);

        WithdrawalView failed = fx.withdrawal(worker, TEN, FAILED, requester, payer);
        assertThat(failed.processingBy().id()).isEqualTo(payer);
        assertThat(failed.paidBy()).isNull();
        assertThat(failed.utr()).isNull();
        assertThat(failed.closedBy().id()).isEqualTo(payer);
        assertThat(failed.closeReason()).isEqualTo(FAILED_REASON);

        WithdrawalView rejected = fx.withdrawal(worker, TEN, REJECTED, requester, payer);
        assertThat(rejected.processingBy()).as("never taken to the bank").isNull();
        assertThat(rejected.closedBy().id()).isEqualTo(payer);
        assertThat(rejected.closeReason()).isEqualTo(REJECT_REASON);

        WithdrawalView cancelled = fx.withdrawal(worker, TEN, CANCELLED, requester, payer);
        assertThat(cancelled.closedBy().id()).as("the requester cancelled it").isEqualTo(requester);
        assertThat(cancelled.closeReason()).isNull();
        assertThat(cancelled.closedAt()).isNotNull();
    }

    /** One event per move, with the frozen money and the moment of the move; a quote or a refusal publishes none. */
    @Test
    void eachMove_publishesOneStatusEvent_andAQuoteOrARefusalNone() {
        fx.useRules("1.00", 0, "5.00");
        UUID worker = fx.payableWorker(OCT_5).workerId();

        service.quote(worker, HUNDRED);
        assertError(() -> service.request(worker, money("5.00"), requester),
                WalletException.AMOUNT_NOT_ENOUGH_FOR_CHARGE, 422);
        assertThat(eventsFor(worker)).isEmpty();

        WithdrawalView requested = service.request(worker, HUNDRED, requester);
        WithdrawalView processing = service.startProcessing(requested.id(), requested.version(), payer);
        assertError(() -> service.reject(processing.id(), processing.version(), REASON, payer),
                BUSINESS_RULE_VIOLATION, 422);
        WithdrawalView paid = service.markPaid(processing.id(), processing.version(), uniqueUtr(), payer);
        WithdrawalView returned = service.markReturned(paid.id(), paid.version(), REASON, payer);
        WithdrawalView cancelled = fx.withdrawal(worker, HUNDRED, CANCELLED, requester, payer);
        WithdrawalView rejected = fx.withdrawal(worker, HUNDRED, REJECTED, requester, payer);
        WithdrawalView failed = fx.withdrawal(worker, HUNDRED, FAILED, requester, payer);

        assertThat(eventsFor(worker)).containsExactly(
                event(requested, REQUESTED, requested.requestedAt()),
                event(processing, PROCESSING, processing.processingAt()),
                event(paid, PAID, paid.paidAt()),
                event(returned, RETURNED, returned.closedAt()),
                event(cancelled, REQUESTED, cancelled.requestedAt()),
                event(cancelled, CANCELLED, cancelled.closedAt()),
                event(rejected, REQUESTED, rejected.requestedAt()),
                event(rejected, REJECTED, rejected.closedAt()),
                event(failed, REQUESTED, failed.requestedAt()),
                event(failed, PROCESSING, failed.processingAt()),
                event(failed, FAILED, failed.closedAt()));
        assertThat(requested.chargeAmount()).as("the event carries the charge too").isEqualTo(money("5.00"));
    }

    /**
     * A withdrawal in each of the 7 statuses (two workers: one may have only one open withdrawal). Each of the 6
     * actions from any status but its own is refused with 422 and changes nothing: 36 refusals.
     */
    @Test
    void aMoveFromTheWrongStatus_isRefused_andChangesNothing() {
        fx.useRules("1.00", 20, "0.00");
        UUID first = fx.payableWorker(OCT_5).workerId();
        UUID second = fx.payableWorker(OCT_5).workerId();
        Map<WithdrawalStatus, WithdrawalView> inEachStatus = new EnumMap<>(WithdrawalStatus.class);
        for (WithdrawalStatus status : List.of(PAID, FAILED, RETURNED, REJECTED, CANCELLED, REQUESTED)) {
            inEachStatus.put(status, fx.withdrawal(first, TEN, status, requester, payer));
        }
        inEachStatus.put(PROCESSING, fx.withdrawal(second, TEN, PROCESSING, requester, payer));
        int eventsBefore = eventsFor(first).size() + eventsFor(second).size();

        int refused = 0;
        for (WithdrawalStatus status : WithdrawalStatus.values()) {
            WithdrawalView w = inEachStatus.get(status);
            for (Move move : Move.values()) {
                if (move.from == status) {
                    continue;
                }
                assertThatThrownBy(() -> move.by(service, w.id(), w.version(), payer))
                        .as("%s on a %s withdrawal", move, status)
                        .isInstanceOfSatisfying(BusinessRuleException.class, e ->
                                assertThat(e.getCode()).isEqualTo(BUSINESS_RULE_VIOLATION));
                assertThat(statusAndVersion(w.id())).isEqualTo(status.name() + "/" + w.version());
                refused++;
            }
        }
        assertThat(refused).isEqualTo(36);
        assertThat(eventsFor(first).size() + eventsFor(second).size()).as("no event").isEqualTo(eventsBefore);

        WithdrawalView paid = inEachStatus.get(PAID);
        assertError(() -> service.startProcessing(paid.id(), paid.version() + 1, payer), CONFLICT, 409);
        assertError(() -> service.startProcessing(paid.id(), paid.version(), requester), BUSINESS_RULE_VIOLATION,
                422);
    }

    // ===================================================================================== the two-person rule

    @Test
    void theAdminWhoAskedForAWithdrawal_isRefusedEveryStepButTheCancel() {
        fx.useRules("1.00", 10, "0.00");
        UUID worker = fx.payableWorker(OCT_5).workerId();

        WithdrawalView requested = service.request(worker, TEN, requester);
        for (Move move : List.of(Move.START_PROCESSING, Move.REJECT)) {
            assertError(() -> move.by(service, requested.id(), requested.version(), requester),
                    WalletException.SAME_ADMIN_NOT_ALLOWED, 422);
        }
        WithdrawalView processing = service.startProcessing(requested.id(), requested.version(), payer);
        for (Move move : List.of(Move.MARK_PAID, Move.MARK_FAILED)) {
            assertError(() -> move.by(service, processing.id(), processing.version(), requester),
                    WalletException.SAME_ADMIN_NOT_ALLOWED, 422);
        }
        WithdrawalView paid = service.markPaid(processing.id(), processing.version(), uniqueUtr(), payer);
        assertError(() -> Move.MARK_RETURNED.by(service, paid.id(), paid.version(), requester),
                WalletException.SAME_ADMIN_NOT_ALLOWED, 422);
        assertThat(statusAndVersion(paid.id())).isEqualTo("PAID/2");

        WithdrawalView mine = service.request(worker, TEN, requester);
        WithdrawalView cancelled = service.cancel(mine.id(), mine.version(), "Asked for by mistake", requester);
        assertThat(cancelled.status()).isEqualTo(CANCELLED);
        assertThat(cancelled.closedBy().id()).isEqualTo(requester);
    }

    /** Through the controller, as two Super Admins: holding every permission doesn't lift the two-person rule. */
    @Test
    void aSuperAdminWhoAskedForAWithdrawal_cantMoveItOnEither_butAnotherSuperAdminCan() {
        fx.useRules("1.00", 10, "0.00");
        UUID worker = fx.payableWorker(OCT_5).workerId();

        WithdrawalResponse requested = fx.actingAs(superA, () ->
                controller.request(worker, new WithdrawalAmountRequest(TEN)).data());
        assertThat(requested.requestedBy().id()).isEqualTo(superA);
        assertSameAdmin(() -> fx.actingAs(superA, () ->
                controller.startProcessing(requested.id(), new WithdrawalVersionRequest(requested.version()))));
        assertSameAdmin(() -> fx.actingAs(superA, () ->
                controller.reject(requested.id(), new WithdrawalReasonRequest(requested.version(), REASON))));

        WithdrawalResponse processing = fx.actingAs(superB, () ->
                controller.startProcessing(requested.id(), new WithdrawalVersionRequest(requested.version())).data());
        assertThat(processing.processingBy().id()).isEqualTo(superB);
        assertSameAdmin(() -> fx.actingAs(superA, () -> controller.markPaid(processing.id(),
                new MarkWithdrawalPaidRequest(processing.version(), uniqueUtr()))));
        assertSameAdmin(() -> fx.actingAs(superA, () -> controller.markFailed(processing.id(),
                new WithdrawalReasonRequest(processing.version(), REASON))));

        WithdrawalResponse paid = fx.actingAs(superB, () -> controller.markPaid(processing.id(),
                new MarkWithdrawalPaidRequest(processing.version(), uniqueUtr())).data());
        assertThat(paid.paidBy().id()).isEqualTo(superB);
        assertSameAdmin(() -> fx.actingAs(superA, () -> controller.markReturned(paid.id(),
                new WithdrawalReasonRequest(paid.version(), REASON))));

        WithdrawalResponse returned = fx.actingAs(superB, () -> controller.markReturned(paid.id(),
                new WithdrawalReasonRequest(paid.version(), REASON)).data());
        assertThat(returned.status()).isEqualTo(RETURNED);
        assertThat(returned.closedBy().id()).isEqualTo(superB);

        WithdrawalResponse again = fx.actingAs(superA, () ->
                controller.request(worker, new WithdrawalAmountRequest(TEN)).data());
        WithdrawalResponse cancelled = fx.actingAs(superA, () ->
                controller.cancel(again.id(), new WithdrawalReasonRequest(again.version(), null)).data());
        assertThat(cancelled.status()).as("the requester may cancel").isEqualTo(CANCELLED);
        assertThat(cancelled.closedBy().id()).isEqualTo(superA);
    }

    @Test
    void aStaleVersion_isAConflict_forEveryMove_andChangesNothing() {
        fx.useRules("1.00", 10, "0.00");
        UUID worker = fx.payableWorker(OCT_5).workerId();

        WithdrawalView requested = service.request(worker, TEN, requester);
        for (Move move : List.of(Move.START_PROCESSING, Move.REJECT, Move.CANCEL)) {
            assertError(() -> move.by(service, requested.id(), requested.version() + 1, payer), CONFLICT, 409);
        }
        assertThat(statusAndVersion(requested.id())).isEqualTo("REQUESTED/0");

        WithdrawalView processing = service.startProcessing(requested.id(), requested.version(), payer);
        for (Move move : List.of(Move.MARK_PAID, Move.MARK_FAILED)) {
            assertError(() -> move.by(service, processing.id(), requested.version(), payer), CONFLICT, 409);
        }
        assertThat(statusAndVersion(processing.id())).isEqualTo("PROCESSING/1");

        WithdrawalView paid = service.markPaid(processing.id(), processing.version(), uniqueUtr(), payer);
        assertError(() -> Move.MARK_RETURNED.by(service, paid.id(), processing.version(), payer), CONFLICT, 409);
        assertThat(statusAndVersion(paid.id())).isEqualTo("PAID/2");
    }

    // ================================================================================== the UTR and the reasons

    @Test
    void theUtr_isCleanedOfSpacesAndUpperCased_thenMustBe6To30LettersOrDigits() {
        assertThat(WithdrawalService.normalizeUtr("abc123")).isEqualTo("ABC123");
        assertThat(WithdrawalService.normalizeUtr(" sbin 4265\u00A01234\t5678\n")).isEqualTo("SBIN426512345678");
        assertThat(WithdrawalService.normalizeUtr("A".repeat(30))).hasSize(30);

        for (String bad : Arrays.asList(null, "", "   ", "ABC12", "A".repeat(31), "SBIN-4265-1234", "SBIN/42651234")) {
            assertThatThrownBy(() -> WithdrawalService.normalizeUtr(bad)).as("UTR %s", bad)
                    .isInstanceOfSatisfying(BusinessRuleException.class, e -> {
                        assertThat(e.getCode()).isEqualTo(BUSINESS_RULE_VIOLATION);
                        assertThat(e.getFieldErrors()).extracting(ApiError.FieldError::field).containsExactly("utr");
                    });
        }
    }

    @Test
    void markingPaid_storesTheCleanUtr_andTheSameUtrAgain_inAnySpelling_isAConflict() {
        fx.useRules("1.00", 10, "0.00");
        UUID first = fx.payableWorker(OCT_5).workerId();
        UUID second = fx.payableWorker(OCT_5).workerId();
        String utr = uniqueUtr();
        String messy = " " + utr.substring(0, 8).toLowerCase(Locale.ROOT) + "\u00A0" + utr.substring(8) + "\t";

        WithdrawalView processing = fx.withdrawal(first, TEN, PROCESSING, requester, payer);
        WithdrawalView paid = service.markPaid(processing.id(), processing.version(), messy, payer);
        assertThat(paid.utr()).isEqualTo(utr);
        assertThat(jdbc.queryForObject("SELECT utr FROM wallet_withdrawal WHERE id = ?", String.class, paid.id()))
                .isEqualTo(utr);

        WithdrawalView other = fx.withdrawal(second, TEN, PROCESSING, requester, payer);
        assertThatThrownBy(() -> service.markPaid(other.id(), other.version(), utr.toLowerCase(Locale.ROOT), payer))
                .isInstanceOfSatisfying(WalletException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(WalletException.DUPLICATE_UTR);
                    assertThat(e.getStatus().value()).isEqualTo(409);
                    assertThat(e.getFieldErrors()).extracting(ApiError.FieldError::field).containsExactly("utr");
                    assertThat(e.getMessage()).as("names the withdrawal that has it").contains(paid.referenceNumber());
                });
        assertThat(statusAndVersion(other.id())).isEqualTo("PROCESSING/1");

        assertError(() -> service.markPaid(UUID.randomUUID(), 0, "ABC", payer), BUSINESS_RULE_VIOLATION, 422);
    }

    @Test
    void failedReturnedAndRejected_needAReasonOf1To500Characters_andACancelMayHaveNone() {
        fx.useRules("1.00", 10, "0.00");
        UUID worker = fx.payableWorker(OCT_5).workerId();
        String tooLong = "x".repeat(WalletWithdrawal.REASON_MAX_LENGTH + 1);
        List<String> missingOrTooLong = Arrays.asList(null, "", "   ", tooLong);

        WithdrawalView requested = service.request(worker, TEN, requester);
        for (String reason : missingOrTooLong) {
            assertReasonRefused(() -> service.reject(requested.id(), requested.version(), reason, payer));
        }
        assertReasonRefused(() -> service.cancel(requested.id(), requested.version(), tooLong, requester));
        assertReasonRefused(() -> service.reject(UUID.randomUUID(), 0, " ", payer));

        WithdrawalView processing = service.startProcessing(requested.id(), requested.version(), payer);
        for (String reason : missingOrTooLong) {
            assertReasonRefused(() -> service.markFailed(processing.id(), processing.version(), reason, payer));
        }
        WithdrawalView paid = service.markPaid(processing.id(), processing.version(), uniqueUtr(), payer);
        for (String reason : missingOrTooLong) {
            assertReasonRefused(() -> service.markReturned(paid.id(), paid.version(), reason, payer));
        }
        assertThat(statusAndVersion(paid.id())).isEqualTo("PAID/2");

        String longest = "y".repeat(WalletWithdrawal.REASON_MAX_LENGTH);
        WithdrawalView returned = service.markReturned(paid.id(), paid.version(), "  " + longest + "  ", payer);
        assertThat(returned.closeReason()).as("500 characters once trimmed").isEqualTo(longest);

        WithdrawalView another = service.request(worker, TEN, requester);
        WithdrawalView cancelled = service.cancel(another.id(), another.version(), "   ", requester);
        assertThat(cancelled.status()).isEqualTo(CANCELLED);
        assertThat(cancelled.closeReason()).as("a blank reason is none").isNull();
    }

    // ==================================================================================== the bank copy, masked

    @Test
    void theAccountNumber_isStoredEncrypted_andShownInFullOnlyWithBankDetailsPermission() {
        fx.useRules("1.00", 10, "0.00");
        UUID worker = fx.payableWorker(OCT_5).workerId();
        WithdrawalView w = service.request(worker, TEN, requester);

        String stored = fx.storedAccountNumber(w.id());
        assertThat(stored).isNotBlank().doesNotContain(ACCOUNT_NUMBER);
        assertThat(accountNumbers.convertToEntityAttribute(stored)).isEqualTo(ACCOUNT_NUMBER);
        assertThat(jdbc.queryForObject("SELECT bank_account_last4 FROM wallet_withdrawal WHERE id = ?", String.class,
                w.id())).isEqualTo(ACCOUNT_LAST4);

        WithdrawalView.Bank masked = new WithdrawalView.Bank("********umar", "***************ndia", "*******7890",
                "SB*******34", ACCOUNT_LAST4, false);
        WithdrawalView.Bank full = new WithdrawalView.Bank(ACCOUNT_HOLDER, BANK_NAME, ACCOUNT_NUMBER, IFSC,
                ACCOUNT_LAST4, true);
        assertThat(w.bank()).as("the request's answer, nobody signed in").isEqualTo(masked);
        assertThat(service.get(w.id()).bank()).as("nobody signed in").isEqualTo(masked);
        assertThat(fx.actingAs(viewer, () -> service.get(w.id())).bank()).isEqualTo(masked);
        assertThat(fx.actingAs(requester, () -> service.get(w.id())).bank()).isEqualTo(masked);
        assertThat(fx.actingAs(bankViewer, () -> service.get(w.id())).bank()).isEqualTo(full);
        assertThat(fx.actingAs(superA, () -> service.get(w.id())).bank()).isEqualTo(full);

        for (UUID admin : List.of(viewer, bankViewer)) {
            WithdrawalView.Bank shown = fx.actingAs(admin, () -> service.get(w.id())).bank();
            WorkerBankDetailResponse onFile = fx.actingAs(admin, () -> bankDetails.get(worker));
            assertThat(Arrays.asList(shown.accountHolderName(), shown.bankName(), shown.accountNumber(),
                    shown.ifscCode()))
                    .as("masked like the worker's bank screen")
                    .isEqualTo(Arrays.asList(onFile.accountHolderName(), onFile.bankName(), onFile.accountNumber(),
                            onFile.ifscCode()));
        }

        fx.saveBank(worker, "Suresh Patel", "HDFC Bank", "50100123456789", "HDFC0000123");
        assertThat(fx.actingAs(bankViewer, () -> service.get(w.id())).bank())
                .as("finance pays the account it was asked for, not a later one").isEqualTo(full);
    }

    // ======================================================================= the free count and Available

    @Test
    void theFreeCount_countsRequestedProcessingAndPaid_andAClosedOneFreesItsPlace() {
        fx.useRules("1.00", 2, "5.00");
        UUID worker = fx.payableWorker(OCT_5).workerId();

        for (WithdrawalStatus closed : List.of(CANCELLED, FAILED, REJECTED, RETURNED)) {
            WithdrawalView w = fx.withdrawal(worker, TEN, closed, requester, payer);
            assertThat(w.monthSequence()).as("%s: the earlier ones freed their place", closed).isEqualTo(1);
            assertThat(w.chargeAmount()).isEqualTo(ZERO);
            assertCounted(worker, 0);
        }

        WithdrawalView paid = fx.withdrawal(worker, TEN, PAID, requester, payer);
        assertThat(paid.monthSequence()).isEqualTo(1);
        assertCounted(worker, 1);

        WithdrawalView requested = service.request(worker, TEN, requester);
        assertThat(requested.monthSequence()).isEqualTo(2);
        assertThat(requested.chargeAmount()).as("the last free one").isEqualTo(ZERO);
        assertCounted(worker, 2);
        WithdrawalView processing = service.startProcessing(requested.id(), requested.version(), payer);
        assertCounted(worker, 2);
        service.markPaid(processing.id(), processing.version(), uniqueUtr(), payer);
        assertCounted(worker, 2);

        WithdrawalQuoteView next = service.quote(worker, TEN);
        assertThat(next.monthSequence()).isEqualTo(3);
        assertThat(next.freeLeft()).isZero();
        assertThat(next.chargeApplies()).isTrue();
        assertThat(next.chargeAmount()).isEqualTo(money("5.00"));
        assertThat(next.bankAmount()).isEqualTo(money("5.00"));
    }

    /** The count is per India month: a withdrawal paid in February 2300 doesn't count in March, though it's paid. */
    @Test
    void aWithdrawalOfAnEarlierMonth_doesNotCountThisMonth() {
        UUID worker = fx.payableWorker(OCT_5).workerId();
        fx.useClock(LocalDateTime.of(2300, 2, 20, 11, 0));
        WithdrawalView february = fx.withdrawal(worker, TEN, PAID, requester, payer);
        assertThat(february.monthSequence()).isEqualTo(1);

        fx.useTestClock();
        fx.useRules("1.00", 1, "5.00");
        WalletSummaryView march = wallet.summary(worker);
        assertThat(march.thisMonth().countedThisMonth()).isZero();
        assertThat(march.thisMonth().freeLeft()).isEqualTo(1);
        assertThat(march.withdrawn()).as("it is still paid out").isEqualTo(TEN);

        WithdrawalQuoteView quote = service.quote(worker, TEN);
        assertThat(quote.monthSequence()).isEqualTo(1);
        assertThat(quote.chargeAmount()).isEqualTo(ZERO);
    }

    @Test
    void aFailedReturnedRejectedOrCancelledWithdrawal_givesTheWholeAmountBack_chargeIncluded() {
        fx.useRules("1.00", 0, "10.00");
        UUID worker = fx.payableWorker(OCT_5).workerId();
        BigDecimal available = wallet.summary(worker).available();

        for (WithdrawalStatus closed : List.of(CANCELLED, REJECTED, FAILED, RETURNED)) {
            WithdrawalView w = fx.withdrawal(worker, HUNDRED, closed, requester, payer);
            assertThat(w.chargeAmount()).isEqualTo(TEN);
            WalletSummaryView after = wallet.summary(worker);
            assertThat(after.available()).as("after %s", closed).isEqualTo(available);
            assertThat(after.onTheWay()).isEqualTo(ZERO);
            assertThat(after.withdrawn()).isEqualTo(ZERO);
        }

        service.request(worker, HUNDRED, requester);
        assertThat(wallet.summary(worker).available()).as("while on its way, all of it is out, charge included")
                .isEqualTo(available.subtract(HUNDRED));
    }

    // ============================================================================ a deleted worker, the lists

    @Test
    void aSoftDeletedWorker_canStillBePaid_andShowsAsADeletedWorker() {
        fx.useRules("1.00", 10, "0.00");
        UUID worker = fx.payableWorker(OCT_5).workerId();
        fx.softDelete(worker);

        WithdrawalView w = service.request(worker, TEN, requester);

        assertThat(w.workerName()).isEqualTo(WithdrawalService.DELETED_WORKER);
        assertThat(w.workerCode()).isNull();
        assertThat(service.listForWorker(worker, null, FIRST_PAGE).content())
                .extracting(WithdrawalSummaryView::id, WithdrawalSummaryView::workerName,
                        WithdrawalSummaryView::workerCode)
                .containsExactly(tuple(w.id(), WithdrawalService.DELETED_WORKER, null));
    }

    @Test
    void theLists_filterByStatusWorkerAndDay_andSortOnlyByRequestedAtOrAmount() {
        fx.useRules("1.00", 10, "0.00");
        UUID worker = fx.payableWorker(OCT_5).workerId();
        WithdrawalView cancelled = fx.withdrawal(worker, TEN, CANCELLED, requester, payer);
        WithdrawalView rejected = fx.withdrawal(worker, money("30.00"), REJECTED, requester, payer);
        WithdrawalView open = fx.withdrawal(worker, money("20.00"), REQUESTED, requester, payer);

        assertThat(ids(service.listForWorker(worker, null, NEWEST_FIRST)))
                .containsExactly(open.id(), rejected.id(), cancelled.id());
        assertThat(ids(service.listForWorker(worker, Set.of(), OLDEST_FIRST)))
                .containsExactly(cancelled.id(), rejected.id(), open.id());
        assertThat(ids(service.listForWorker(worker, EnumSet.of(CANCELLED, REJECTED),
                PageRequest.of(0, 20, Sort.by(Sort.Direction.DESC, "amount")))))
                .containsExactly(rejected.id(), cancelled.id());

        WithdrawalSummaryView row = service.listForWorker(worker, Set.of(REQUESTED), FIRST_PAGE).content().get(0);
        assertThat(row.id()).isEqualTo(open.id());
        assertThat(row.status()).isEqualTo(REQUESTED);
        assertThat(row.amount()).isEqualTo(money("20.00"));
        assertThat(row.bankAccountLast4()).isEqualTo(ACCOUNT_LAST4);
        assertThat(row.requestedBy().id()).isEqualTo(requester);
        assertThat(row.workerName()).isEqualTo(open.workerName());
        assertThat(row.version()).isZero();

        LocalDate testDay = TEST_NOW.toLocalDate();
        assertThat(ids(service.list(new WithdrawalSearchCriteria(Set.of(REQUESTED), worker, testDay, testDay),
                OLDEST_FIRST))).as("both days included").containsExactly(open.id());
        assertThat(ids(service.list(new WithdrawalSearchCriteria(null, worker, null, null), OLDEST_FIRST)))
                .containsExactly(cancelled.id(), rejected.id(), open.id());
        assertThat(ids(service.list(new WithdrawalSearchCriteria(null, worker, testDay.plusDays(1), null),
                OLDEST_FIRST))).isEmpty();
        assertThat(ids(service.list(new WithdrawalSearchCriteria(null, worker, null, testDay.minusDays(1)),
                OLDEST_FIRST))).isEmpty();

        assertError(() -> service.list(new WithdrawalSearchCriteria(null, worker, testDay, testDay.minusDays(1)),
                FIRST_PAGE), VALIDATION_ERROR, 400);
        assertError(() -> service.list(new WithdrawalSearchCriteria(null, worker, null, null), BY_UTR),
                VALIDATION_ERROR, 400);
        assertError(() -> service.listForWorker(UUID.randomUUID(), null, BY_UTR), VALIDATION_ERROR, 400);
        assertError(() -> service.listForWorker(UUID.randomUUID(), null, FIRST_PAGE), NOT_FOUND, 404);
    }

    @Test
    void anUnknownWithdrawal_isNotFound_andEveryActionNeedsTheActingAdmin() {
        UUID unknown = UUID.randomUUID();

        assertError(() -> service.get(unknown), NOT_FOUND, 404);
        for (Move move : Move.values()) {
            assertError(() -> move.by(service, unknown, 0, payer), NOT_FOUND, 404);
            assertThatIllegalArgumentException().as("%s with no admin", move)
                    .isThrownBy(() -> move.by(service, unknown, 0, null));
        }
        assertThatIllegalArgumentException().isThrownBy(() -> service.request(UUID.randomUUID(), TEN, null));
    }

    // ================================================================================================ helpers

    /** The six actions, each with the only status it moves a withdrawal from. */
    private enum Move {
        START_PROCESSING(REQUESTED),
        MARK_PAID(PROCESSING),
        MARK_FAILED(PROCESSING),
        MARK_RETURNED(PAID),
        REJECT(REQUESTED),
        CANCEL(REQUESTED);

        private final WithdrawalStatus from;

        Move(WithdrawalStatus from) {
            this.from = from;
        }

        /** Does the action through the service, with a fresh UTR or a plain reason where it needs one. */
        WithdrawalView by(WithdrawalService service, UUID id, long version, UUID adminId) {
            return switch (this) {
                case START_PROCESSING -> service.startProcessing(id, version, adminId);
                case MARK_PAID -> service.markPaid(id, version, uniqueUtr(), adminId);
                case MARK_FAILED -> service.markFailed(id, version, REASON, adminId);
                case MARK_RETURNED -> service.markReturned(id, version, REASON, adminId);
                case REJECT -> service.reject(id, version, REASON, adminId);
                case CANCEL -> service.cancel(id, version, REASON, adminId);
            };
        }
    }

    private void assertBankRefused(UUID worker, String why) {
        assertThatThrownBy(() -> service.quote(worker, TEN)).as("quote: %s", why)
                .isInstanceOfSatisfying(WalletException.class, e ->
                        assertThat(e.getCode()).isEqualTo(WalletException.BANK_NOT_VERIFIED));
        assertThatThrownBy(() -> service.request(worker, TEN, requester)).as("request: %s", why)
                .isInstanceOfSatisfying(WalletException.class, e ->
                        assertThat(e.getCode()).isEqualTo(WalletException.BANK_NOT_VERIFIED));
    }

    /** The money and the month's place on the withdrawal, and on its row as stored, are the quote's. */
    private void assertFrozenAsQuoted(WithdrawalView w, WithdrawalQuoteView quote) {
        assertThat(List.of(w.amount(), w.chargeAmount(), w.bankAmount()))
                .isEqualTo(List.of(quote.amount(), quote.chargeAmount(), quote.bankAmount()));
        assertThat(w.monthSequence()).isEqualTo(quote.monthSequence());
        assertThat(w.freeCountAtRequest()).isEqualTo(quote.freePerMonth());
        Map<String, Object> row = jdbc.queryForMap("SELECT amount, charge_amount, bank_amount, month_sequence, "
                + "free_count_at_request FROM wallet_withdrawal WHERE id = ?", w.id());
        assertThat(row).containsEntry("amount", quote.amount())
                .containsEntry("charge_amount", quote.chargeAmount())
                .containsEntry("bank_amount", quote.bankAmount())
                .containsEntry("month_sequence", quote.monthSequence())
                .containsEntry("free_count_at_request", quote.freePerMonth());
    }

    private void assertCounted(UUID worker, int counted) {
        WalletSummaryView.ThisMonth thisMonth = wallet.summary(worker).thisMonth();
        assertThat(thisMonth.countedThisMonth()).as("counted this month").isEqualTo(counted);
        assertThat(thisMonth.freeLeft()).isEqualTo(Math.max(0, thisMonth.freePerMonth() - counted));
    }

    /** The withdrawal's status and version as stored, e.g. {@code PAID/2}. */
    private String statusAndVersion(UUID withdrawalId) {
        return jdbc.queryForObject("SELECT status || '/' || version FROM wallet_withdrawal WHERE id = ?",
                String.class, withdrawalId);
    }

    /** The status events this test recorded for the worker, in the order they were published. */
    private List<WithdrawalStatusChangedEvent> eventsFor(UUID workerId) {
        return events.stream(WithdrawalStatusChangedEvent.class).filter(e -> e.workerId().equals(workerId)).toList();
    }

    private static WithdrawalStatusChangedEvent event(WithdrawalView w, WithdrawalStatus status, Instant at) {
        return new WithdrawalStatusChangedEvent(w.id(), w.workerId(), w.referenceNumber(), status.name(), w.amount(),
                w.chargeAmount(), w.bankAmount(), at);
    }

    private static List<UUID> ids(PageResponse<WithdrawalSummaryView> page) {
        return page.content().stream().map(WithdrawalSummaryView::id).toList();
    }

    /** {@code call} fails with the application error {@code code} and HTTP status {@code status}. */
    private static void assertError(ThrowingCallable call, String code, int status) {
        assertThatThrownBy(call).isInstanceOfSatisfying(ApplicationException.class, e -> {
            assertThat(e.getCode()).isEqualTo(code);
            assertThat(e.getStatus().value()).isEqualTo(status);
        });
    }

    /** A 422 wallet error whose message names an amount, so the message is checked too. */
    private static void assertWalletError(ThrowingCallable call, String code, String message) {
        assertThatThrownBy(call).isInstanceOfSatisfying(WalletException.class, e -> {
            assertThat(e.getCode()).isEqualTo(code);
            assertThat(e.getStatus().value()).isEqualTo(422);
            assertThat(e.getMessage()).isEqualTo(message);
        });
    }

    private static void assertSameAdmin(ThrowingCallable call) {
        assertError(call, WalletException.SAME_ADMIN_NOT_ALLOWED, 422);
    }

    /** {@code call} fails with a 422 whose field error is on {@code reason}. */
    private static void assertReasonRefused(ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BusinessRuleException.class, e -> {
            assertThat(e.getCode()).isEqualTo(BUSINESS_RULE_VIOLATION);
            assertThat(e.getFieldErrors()).extracting(ApiError.FieldError::field).containsExactly("reason");
        });
    }

    private static BigDecimal money(String amount) {
        return new BigDecimal(amount);
    }
}
