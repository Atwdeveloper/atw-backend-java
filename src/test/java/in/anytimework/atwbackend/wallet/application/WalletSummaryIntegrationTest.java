package in.anytimework.atwbackend.wallet.application;

import in.anytimework.atwbackend.payroll.application.PayrollReportService;
import in.anytimework.atwbackend.payroll.application.PayslipView;
import in.anytimework.atwbackend.payroll.application.lookup.WorkerEarningsLookup;
import in.anytimework.atwbackend.payroll.application.lookup.WorkerEarningsLookup.EarningLine;
import in.anytimework.atwbackend.payroll.application.lookup.WorkerEarningsLookup.Totals;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.Assignment;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.CreditRow;
import in.anytimework.atwbackend.shared.api.PageResponse;
import in.anytimework.atwbackend.shared.exception.ApplicationException;
import in.anytimework.atwbackend.wallet.WalletTestFixture;
import in.anytimework.atwbackend.wallet.WalletTestFixture.PayableWorker;
import in.anytimework.atwbackend.wallet.domain.WithdrawalStatus;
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

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

import static in.anytimework.atwbackend.wallet.WalletTestFixture.ACCOUNT_HOLDER;
import static in.anytimework.atwbackend.wallet.WalletTestFixture.ACCOUNT_LAST4;
import static in.anytimework.atwbackend.wallet.WalletTestFixture.ACCOUNT_NUMBER;
import static in.anytimework.atwbackend.wallet.WalletTestFixture.BANK_NAME;
import static in.anytimework.atwbackend.wallet.WalletTestFixture.BEFORE_SETTINGS;
import static in.anytimework.atwbackend.wallet.WalletTestFixture.IFSC;
import static in.anytimework.atwbackend.wallet.WalletTestFixture.IST;
import static in.anytimework.atwbackend.wallet.WalletTestFixture.OCTOBER;
import static in.anytimework.atwbackend.wallet.WalletTestFixture.OCT_12;
import static in.anytimework.atwbackend.wallet.WalletTestFixture.OCT_5;
import static in.anytimework.atwbackend.wallet.WalletTestFixture.OCT_6;
import static in.anytimework.atwbackend.wallet.WalletTestFixture.OCT_7;
import static in.anytimework.atwbackend.wallet.WalletTestFixture.OCT_8;
import static in.anytimework.atwbackend.wallet.WalletTestFixture.OCT_9;
import static in.anytimework.atwbackend.wallet.WalletTestFixture.TEST_NOW;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A worker's wallet figures and Earnings page ({@link WalletBalanceService}, wallet v1, build spec D2-D4, D21) on real
 * pay and real withdrawals.
 *
 * <ul>
 *   <li>Released, Pending and Trial pay are payroll's own figures ({@link WorkerEarningsLookup#totals}): Released and
 *       Pending equal the worker's pay slips added up. Releasing the month and passing the trial move pay into
 *       Released.</li>
 *   <li>Available = Released − on the way − withdrawn. A requested or processing withdrawal is on its way, a paid one
 *       is withdrawn, a returned one gives everything back.</li>
 *   <li>When payroll takes back pay that was already paid out, Available goes below zero and nothing can be withdrawn,
 *       until new pay covers it.</li>
 *   <li>This month's free withdrawals follow the rules in force; the bank account says whether the worker can be
 *       paid, with the account number's last 4 characters only.</li>
 *   <li>The Earnings page is payroll's page: newest first, no forfeited pay, paged and filtered by month and status.
 *       A sort or an unknown status is a 400; an id that was never a worker a 404. A soft-deleted worker keeps their
 *       wallet.</li>
 * </ul>
 *
 * <p><b>How.</b> {@link WalletTestFixture} makes the pay through the real payroll services (October 2026) and the
 * withdrawals through the real {@link WithdrawalService}, and runs the wallet on a test clock in March 2300 with its
 * own settings, so no other test's data or the real month end changes a figure. The tests commit; the fixture deletes
 * every row a test made. Every check is on this test's own workers.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class WalletSummaryIntegrationTest {

    private static final BigDecimal ZERO = money("0.00");
    private static final Pageable FIRST_PAGE = PageRequest.of(0, 20);
    private static final Set<String> ALL_EARNINGS = Set.of("HELD", "PENDING", "RELEASED");
    private static final String NOT_FOUND = "RESOURCE_NOT_FOUND";
    private static final String VALIDATION_ERROR = "VALIDATION_ERROR";

    @Autowired
    private ApplicationContext context;
    @Autowired
    private WalletBalanceService wallet;
    @Autowired
    private WithdrawalService withdrawals;
    @Autowired
    private WorkerEarningsLookup lookup;
    @Autowired
    private PayrollReportService reports;
    @Autowired
    private JdbcTemplate jdbc;

    private WalletTestFixture fx;
    /** Asks for withdrawals (wallet.view, wallet.withdraw). */
    private UUID requester;
    /** Pays them (wallet.view, wallet.payout). */
    private UUID payer;

    @BeforeAll
    void createMasterData() {
        fx = new WalletTestFixture(context);
        fx.createMasterData();
        requester = fx.staff("wallet.view", "wallet.withdraw");
        payer = fx.staff("wallet.view", "wallet.payout");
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

    // ====================================================================================== payroll's figures

    @Test
    void releasedPendingAndTrialPay_arePayrollsFigures_andNothingIsWithdrawnYet() {
        Paid paid = aWorkerPaidEveryWay();
        UUID worker = paid.workerId();
        Totals totals = lookup.totals(worker);

        WalletSummaryView summary = wallet.summary(worker);

        assertThat(summary.workerId()).isEqualTo(worker);
        assertThat(summary.released()).as("the Daily days").isEqualTo(totals.released()).isPositive()
                .isEqualByComparingTo(paySlipSum(worker, PayslipView::totalReleasedNet));
        assertThat(summary.pending()).as("the Salary days").isEqualTo(totals.pending()).isPositive()
                .isEqualByComparingTo(paySlipSum(worker, PayslipView::totalPendingNet));
        assertThat(summary.trialPay()).as("the live trial's day; the failed trial's never counts")
                .isEqualTo(totals.held()).isPositive();
        assertThat(summary.onTheWay()).isEqualTo(ZERO);
        assertThat(summary.withdrawn()).isEqualTo(ZERO);
        assertThat(summary.available()).as("all of Released").isEqualTo(summary.released());
        assertThat(summary.belowZero()).isFalse();
        assertThat(summary.openWithdrawal()).isNull();
        assertThat(summary.bankAccount()).isEqualTo(new WalletSummaryView.BankAccount(true, true, ACCOUNT_LAST4));
        assertThat(summary.asOf()).as("the wallet's clock").isBetween(testNow(), testNow().plusSeconds(60));
    }

    @Test
    void releasingTheMonthAndPassingTheTrial_moveTheirPayIntoReleased() {
        Paid paid = aWorkerPaidEveryWay();
        UUID worker = paid.workerId();
        WalletSummaryView before = wallet.summary(worker);

        assertThat(fx.releaseMonth(paid.salary(), OCTOBER)).as("the two Salary days").isEqualTo(2);
        WalletSummaryView monthReleased = wallet.summary(worker);

        assertThat(monthReleased.pending()).isEqualTo(ZERO);
        assertThat(monthReleased.released()).isEqualTo(lookup.totals(worker).released())
                .isGreaterThan(before.released());
        assertThat(monthReleased.available()).isEqualTo(monthReleased.released());
        assertThat(monthReleased.trialPay()).isEqualTo(before.trialPay());

        fx.passTrial(paid.trial());
        WalletSummaryView trialPassed = wallet.summary(worker);

        assertThat(trialPassed.trialPay()).isEqualTo(ZERO);
        assertThat(trialPassed.released()).isEqualTo(lookup.totals(worker).released())
                .isGreaterThan(monthReleased.released());
        assertThat(trialPassed.available()).isEqualTo(trialPassed.released());
    }

    // ================================================================================== withdrawals and Available

    @Test
    void eachWithdrawalStep_movesItsAmountBetweenAvailableOnTheWayAndWithdrawn() {
        fx.useRules("1.00", 4, "0.00");
        UUID worker = fx.payableWorker(OCT_5).workerId();
        BigDecimal released = wallet.summary(worker).released();
        BigDecimal amount = money("100.00");

        WithdrawalView requested = withdrawals.request(worker, amount, requester);
        WalletSummaryView asked = wallet.summary(worker);
        assertFigures(asked, released, amount, ZERO);
        assertThat(asked.openWithdrawal()).isEqualTo(new WalletSummaryView.OpenWithdrawal(requested.id(),
                requested.referenceNumber(), WithdrawalStatus.REQUESTED, amount, requested.requestedAt(), 0L));
        assertThat(asked.thisMonth().countedThisMonth()).isEqualTo(1);

        WithdrawalView processing = withdrawals.startProcessing(requested.id(), requested.version(), payer);
        WalletSummaryView atTheBank = wallet.summary(worker);
        assertFigures(atTheBank, released, amount, ZERO);
        assertThat(atTheBank.openWithdrawal().status()).isEqualTo(WithdrawalStatus.PROCESSING);
        assertThat(atTheBank.openWithdrawal().version()).isEqualTo(processing.version()).isEqualTo(1L);

        WithdrawalView paid = withdrawals.markPaid(processing.id(), processing.version(),
                WalletTestFixture.uniqueUtr(), payer);
        WalletSummaryView paidOut = wallet.summary(worker);
        assertFigures(paidOut, released, ZERO, amount);
        assertThat(paidOut.openWithdrawal()).as("a paid withdrawal is no longer open").isNull();
        assertThat(paidOut.thisMonth().countedThisMonth()).as("a paid one still counts").isEqualTo(1);

        withdrawals.markReturned(paid.id(), paid.version(), "The bank sent it back", payer);
        WalletSummaryView returned = wallet.summary(worker);
        assertFigures(returned, released, ZERO, ZERO);
        assertThat(returned.thisMonth().countedThisMonth()).as("a returned one frees its place").isZero();
    }

    /**
     * Payroll pays less for a day whose pay was already paid out in full: Released drops below what was withdrawn,
     * so Available is below zero and nothing can be withdrawn; the message names the balance with a minus sign. New
     * pay covers it again.
     *
     * <p>Since slice 3 an admin's correction can't do this (it is refused), so the money comes back the automatic way:
     * a Salary day of October, released, is corrected after it was paid out; the correction waits Pending in November,
     * and releasing November takes the worker below zero.</p>
     */
    @Test
    void whenPayrollTakesBackPayAlreadyPaidOut_theWalletIsBelowZero_untilNewPayCoversIt() {
        fx.useRules("1.00", 4, "0.00");
        PayableWorker p = fx.payableWorker(OCT_5);
        UUID worker = p.workerId();
        Assignment salary = fx.salary(worker);
        CreditRow salaryDay = fx.workedDay(salary, OCT_7);
        fx.releaseMonth(salary, OCTOBER);
        BigDecimal everything = wallet.summary(worker).available();
        fx.withdrawal(worker, everything, WithdrawalStatus.PAID, requester, payer);
        assertThat(wallet.summary(worker).available()).isEqualTo(ZERO);

        BigDecimal netChange = fx.correctDay(salary, salaryDay, LocalTime.of(13, 0), requester, payer);
        assertThat(netChange).as("a day that ended at 13:00 pays less").isNegative();
        assertThat(wallet.summary(worker).available()).as("Pending in November: not taken back yet").isEqualTo(ZERO);
        fx.releaseMonth(salary, OCTOBER.plusMonths(1));

        WalletSummaryView below = wallet.summary(worker);
        assertThat(below.released()).isEqualTo(lookup.totals(worker).released()).isLessThan(everything)
                .as("the pay slips' Released net, the correction included")
                .isEqualByComparingTo(paySlipSum(worker, PayslipView::totalReleasedNet));
        assertThat(below.withdrawn()).isEqualTo(everything);
        assertThat(below.available()).isEqualTo(below.released().subtract(everything)).isNegative();
        assertThat(below.belowZero()).isTrue();

        BigDecimal shortBy = below.available().negate();
        assertThat(shortBy).as("under ₹1,000, so printed without grouping").isLessThan(new BigDecimal("1000"));
        String message = "Nothing is available to withdraw: the available balance is \u2212₹" + shortBy.toPlainString()
                + ".";
        BigDecimal theMinimum = money("1.00");
        assertWalletError(() -> withdrawals.quote(worker, theMinimum), WalletException.INSUFFICIENT_BALANCE, 422,
                message);
        assertWalletError(() -> withdrawals.request(worker, theMinimum, requester),
                WalletException.INSUFFICIENT_BALANCE, 422, message);
        assertThat(wallet.summary(worker).withdrawn()).as("nothing new was saved").isEqualTo(everything);

        fx.workedDay(p.daily(), OCT_6);
        WalletSummaryView covered = wallet.summary(worker);
        assertThat(covered.belowZero()).isFalse();
        assertThat(covered.available()).isEqualTo(covered.released().subtract(everything)).isPositive();
    }

    // ====================================================================================== this month, the bank

    @Test
    void thisMonth_showsTheRulesInForce_andTheFreeWithdrawalsLeft() {
        fx.useRules("25.00", 3, "7.50");
        UUID worker = fx.payableWorker(OCT_5).workerId();

        assertThat(wallet.summary(worker).thisMonth()).isEqualTo(thisMonth(3, 0, 3));

        fx.withdrawal(worker, money("30.00"), WithdrawalStatus.PAID, requester, payer);
        assertThat(wallet.summary(worker).thisMonth()).isEqualTo(thisMonth(3, 1, 2));

        WithdrawalView open = withdrawals.request(worker, money("30.00"), requester);
        assertThat(wallet.summary(worker).thisMonth()).isEqualTo(thisMonth(3, 2, 1));

        withdrawals.cancel(open.id(), open.version(), null, requester);
        assertThat(wallet.summary(worker).thisMonth()).as("a cancelled one frees its place")
                .isEqualTo(thisMonth(3, 1, 2));
    }

    @Test
    void theBankAccount_saysWhetherTheWorkerCanBePaid_andShowsOnlyItsLastFour() {
        UUID worker = fx.worker();
        assertThat(wallet.summary(worker).bankAccount()).as("none saved")
                .isEqualTo(new WalletSummaryView.BankAccount(false, false, null));

        fx.saveBank(worker, ACCOUNT_HOLDER, BANK_NAME, ACCOUNT_NUMBER, IFSC);
        assertThat(wallet.summary(worker).bankAccount()).as("saved, not verified")
                .isEqualTo(new WalletSummaryView.BankAccount(true, false, ACCOUNT_LAST4));

        fx.verifyBank(worker);
        assertThat(wallet.summary(worker).bankAccount()).as("verified")
                .isEqualTo(new WalletSummaryView.BankAccount(true, true, ACCOUNT_LAST4));

        fx.saveBank(worker, null, BANK_NAME, ACCOUNT_NUMBER, IFSC);
        fx.verifyBank(worker);
        assertThat(wallet.summary(worker).bankAccount()).as("verified, but no account holder's name to pay")
                .isEqualTo(new WalletSummaryView.BankAccount(true, false, ACCOUNT_LAST4));
    }

    @Test
    void withNoSettingInForce_theSummaryIsAServerError_butAnUnknownWorkerIsStillNotFound() {
        UUID worker = fx.worker();
        fx.useClock(BEFORE_SETTINGS);

        assertError(() -> wallet.summary(worker), WalletException.WALLET_SETTING_NOT_CONFIGURED, 500);
        assertError(() -> wallet.summary(UUID.randomUUID()), NOT_FOUND, 404);
    }

    @Test
    void anIdThatWasNeverAWorker_isNotFound() {
        UUID unknown = UUID.randomUUID();

        assertError(() -> wallet.summary(unknown), NOT_FOUND, 404);
        assertError(() -> wallet.earnings(unknown, null, null, FIRST_PAGE), NOT_FOUND, 404);
    }

    // ===================================================================================== the Earnings page

    @Test
    void theEarningsPage_isPayrollsPage_withoutForfeitedPay() {
        Paid paid = aWorkerPaidEveryWay();
        UUID worker = paid.workerId();

        PageResponse<EarningLine> page = wallet.earnings(worker, null, null, FIRST_PAGE);

        assertThat(page).isEqualTo(PageResponse.from(lookup.earnings(worker, null, ALL_EARNINGS, FIRST_PAGE)));
        assertThat(page.totalElements()).as("2 Daily days, 2 Salary days and the live trial's day").isEqualTo(5);
        assertThat(page.content()).extracting(EarningLine::status).containsOnly("RELEASED", "PENDING", "HELD");
        assertThat(page.content()).extracting(EarningLine::creditId).doesNotContain(paid.forfeitedCreditId());
    }

    @Test
    void theEarningsPage_pagesAndFilters_byPayrollMonthAndStatus() {
        Paid paid = aWorkerPaidEveryWay();
        UUID worker = paid.workerId();
        Pageable secondPage = PageRequest.of(1, 2);

        PageResponse<EarningLine> second = wallet.earnings(worker, null, null, secondPage);
        assertThat(second).isEqualTo(PageResponse.from(lookup.earnings(worker, null, ALL_EARNINGS, secondPage)));
        assertThat(second.page()).isEqualTo(1);
        assertThat(second.size()).isEqualTo(2);
        assertThat(second.totalElements()).isEqualTo(5);
        assertThat(second.totalPages()).isEqualTo(3);
        assertThat(second.content()).hasSize(2);

        PageResponse<EarningLine> pending = wallet.earnings(worker, OCTOBER, Set.of("PENDING"), FIRST_PAGE);
        assertThat(pending.content()).extracting(EarningLine::status).hasSize(2).containsOnly("PENDING");
        assertThat(pending).isEqualTo(PageResponse.from(lookup.earnings(worker, OCTOBER, Set.of("PENDING"),
                FIRST_PAGE)));

        PageResponse<EarningLine> heldAndReleased = wallet.earnings(worker, null, Set.of("HELD", " RELEASED "),
                FIRST_PAGE);
        assertThat(heldAndReleased.content()).extracting(EarningLine::status).as("spaces around a status are ignored")
                .hasSize(3).containsOnly("HELD", "RELEASED");

        assertThat(wallet.earnings(worker, null, Set.of("", "  "), FIRST_PAGE)).as("blank statuses mean all three")
                .isEqualTo(wallet.earnings(worker, null, null, FIRST_PAGE));
        assertThat(wallet.earnings(worker, YearMonth.of(2026, 11), null, FIRST_PAGE).content())
                .as("no pay in November").isEmpty();
    }

    /** Both are the caller's mistakes, so they are refused before the worker is looked up. */
    @Test
    void theEarningsPage_refusesASortOrAnUnknownStatus_beforeLookingUpTheWorker() {
        UUID unknown = UUID.randomUUID();

        assertError(() -> wallet.earnings(unknown, null, null, PageRequest.of(0, 20, Sort.by("creditDate"))),
                VALIDATION_ERROR, 400);
        for (String status : List.of("FORFEITED", "released", "PAID")) {
            assertError(() -> wallet.earnings(unknown, null, Set.of(status), FIRST_PAGE), VALIDATION_ERROR, 400);
        }
    }

    // ================================================================================== a soft-deleted worker

    /** Earned pay is never withheld (D4): the wallet of a soft-deleted worker is exactly what it was. */
    @Test
    void aSoftDeletedWorker_keepsTheirWallet() {
        fx.useRules("1.00", 4, "0.00");
        UUID worker = fx.payableWorker(OCT_5).workerId();
        fx.withdrawal(worker, money("100.00"), WithdrawalStatus.REQUESTED, requester, payer);
        WalletSummaryView before = wallet.summary(worker);
        PageResponse<EarningLine> earningsBefore = wallet.earnings(worker, null, null, FIRST_PAGE);

        fx.softDelete(worker);
        try {
            assertThat(wallet.summary(worker)).usingRecursiveComparison().ignoringFields("asOf").isEqualTo(before);
            assertThat(wallet.earnings(worker, null, null, FIRST_PAGE)).isEqualTo(earningsBefore);
        } finally {
            fx.undelete(worker);
        }
    }

    // ================================================================================================ helpers

    /** The worker's pay, made the real way: see {@link #aWorkerPaidEveryWay()}. */
    private record Paid(UUID workerId, Assignment daily, Assignment salary, Assignment trial, UUID forfeitedCreditId) {
    }

    /**
     * One worker with a verified bank account, paid every way in October 2026:
     * <ul>
     *   <li>Daily: 5 and 6 Oct, RELEASED at once;</li>
     *   <li>Salary (a company of its own): 7 and 8 Oct, PENDING until the month is released;</li>
     *   <li>an unpaid trial: 9 Oct, HELD;</li>
     *   <li>another unpaid trial: 12 Oct, failed, so its credit is FORFEITED.</li>
     * </ul>
     */
    private Paid aWorkerPaidEveryWay() {
        UUID worker = fx.workerWithVerifiedBank();
        Assignment daily = fx.daily(worker);
        Assignment salary = fx.salary(worker);
        Assignment trial = fx.unpaidTrial(worker);
        Assignment lostTrial = fx.unpaidTrial(worker);
        for (LocalDate date : List.of(OCT_5, OCT_6)) {
            assertThat(fx.workedDay(daily, date).status()).as("Daily pay on %s", date).isEqualTo("RELEASED");
        }
        for (LocalDate date : List.of(OCT_7, OCT_8)) {
            assertThat(fx.workedDay(salary, date).status()).as("Salary pay on %s", date).isEqualTo("PENDING");
        }
        fx.heldTrialDay(trial, OCT_9);
        CreditRow lost = fx.heldTrialDay(lostTrial, OCT_12);
        fx.failTrial(lostTrial);
        assertThat(fx.creditOn(lostTrial, OCT_12).status()).isEqualTo("FORFEITED");
        return new Paid(worker, daily, salary, trial, lost.id());
    }

    /** One pay slip figure, added up over the worker's payroll months. */
    private BigDecimal paySlipSum(UUID workerId, Function<PayslipView, BigDecimal> figure) {
        List<LocalDate> months = jdbc.queryForList("SELECT DISTINCT payroll_month FROM payroll_credit "
                + "WHERE worker_id = ? ORDER BY payroll_month", LocalDate.class, workerId);
        BigDecimal sum = ZERO;
        for (LocalDate month : months) {
            sum = sum.add(figure.apply(reports.payslip(workerId, YearMonth.from(month))));
        }
        return sum;
    }

    private static void assertFigures(WalletSummaryView summary, BigDecimal released, BigDecimal onTheWay,
                                      BigDecimal withdrawn) {
        assertThat(summary.released()).isEqualTo(released);
        assertThat(summary.onTheWay()).as("on the way").isEqualTo(onTheWay);
        assertThat(summary.withdrawn()).as("withdrawn").isEqualTo(withdrawn);
        assertThat(summary.available()).as("Released − on the way − withdrawn")
                .isEqualTo(released.subtract(onTheWay).subtract(withdrawn));
        assertThat(summary.belowZero()).isFalse();
    }

    private static WalletSummaryView.ThisMonth thisMonth(int freePerMonth, int counted, int freeLeft) {
        return new WalletSummaryView.ThisMonth(freePerMonth, counted, freeLeft, money("7.50"), money("25.00"));
    }

    /** {@code call} fails with the application error {@code code} and HTTP status {@code status}. */
    private static void assertError(ThrowingCallable call, String code, int status) {
        assertThatThrownBy(call).isInstanceOfSatisfying(ApplicationException.class, e -> {
            assertThat(e.getCode()).isEqualTo(code);
            assertThat(e.getStatus().value()).isEqualTo(status);
        });
    }

    /** The same for a wallet error whose message names an amount, so the message is checked too. */
    private static void assertWalletError(ThrowingCallable call, String code, int status, String message) {
        assertThatThrownBy(call).isInstanceOfSatisfying(WalletException.class, e -> {
            assertThat(e.getCode()).isEqualTo(code);
            assertThat(e.getStatus().value()).isEqualTo(status);
            assertThat(e.getMessage()).isEqualTo(message);
        });
    }

    private static Instant testNow() {
        return TEST_NOW.atZone(IST).toInstant();
    }

    private static BigDecimal money(String amount) {
        return new BigDecimal(amount);
    }
}
