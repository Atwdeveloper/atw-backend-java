package in.anytimework.atwbackend.wallet.application;

import in.anytimework.atwbackend.payroll.application.lookup.WorkerEarningsLookup;
import in.anytimework.atwbackend.wallet.application.WithdrawalChargePolicy.MonthRange;
import in.anytimework.atwbackend.wallet.domain.WalletWithdrawalRepository;
import in.anytimework.atwbackend.wallet.domain.WithdrawalQuote;
import in.anytimework.atwbackend.worker.application.lookup.WorkerLookupService;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link WithdrawalChargePolicy}: the money rules of one withdrawal (wallet v1, build spec D15).
 *
 * <ul>
 *   <li>The charge is 0.00 while fewer than the free withdrawals are counted, then the extra-withdrawal charge. The
 *       free ones left never go below 0.</li>
 *   <li>The charge is taken out of the amount, and something must be left for the bank.</li>
 *   <li>The minimum and the balance allow the exact amount and refuse one paisa more (or less). Each message names
 *       the amount in rupees.</li>
 *   <li>The month is the India calendar month, half-open. A withdrawal at 23:59:59 India time on the 31st is in that
 *       month; one at 00:00 on the 1st is in the next, although in UTC it is still the day before.</li>
 * </ul>
 *
 * <p>Pure: no Spring, no database. Time comes from {@code Clock.fixed} in India time, as the application clock is. The
 * last two tests run {@link WalletBalanceService} on Mockito mocks to show the wallet counts the withdrawals of the
 * India month of its clock's today.</p>
 */
class WithdrawalChargePolicyTest {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final LocalDate TODAY = LocalDate.of(2027, 1, 15);
    /** At least ₹50.00 a withdrawal; 4 free withdrawals a month, then ₹10.00 each. */
    private static final WithdrawalRules RULES = rules("50.00", 4, "10.00");
    /** 23:59:59 India time on 31 January 2027: the last second of January in India (18:29:59 UTC). */
    private static final Instant LAST_SECOND_OF_JANUARY = LocalDateTime.of(2027, 1, 31, 23, 59, 59).atZone(IST)
            .toInstant();
    /** 00:00 India time on 1 February 2027: February in India, still 31 January in UTC (18:30 UTC). */
    private static final Instant FIRST_MOMENT_OF_FEBRUARY = LocalDate.of(2027, 2, 1).atStartOfDay(IST).toInstant();
    private static final Instant FIRST_MOMENT_OF_JANUARY = LocalDate.of(2027, 1, 1).atStartOfDay(IST).toInstant();
    private static final Instant FIRST_MOMENT_OF_MARCH = LocalDate.of(2027, 3, 1).atStartOfDay(IST).toInstant();
    private static final UUID WORKER = UUID.randomUUID();

    private static WithdrawalRules rules(String minimum, int freePerMonth, String charge) {
        return new WithdrawalRules(TODAY, money(minimum), freePerMonth, money(charge));
    }

    private static BigDecimal money(String amount) {
        return new BigDecimal(amount);
    }

    /** {@code call} fails with the wallet error {@code code}, a 422. */
    private static void assertRefused(ThrowingCallable call, String code, String message) {
        assertThatThrownBy(call).isInstanceOfSatisfying(WalletException.class, e -> {
            assertThat(e.getCode()).isEqualTo(code);
            assertThat(e.getStatus().value()).isEqualTo(422);
            assertThat(e.getMessage()).isEqualTo(message);
        });
    }

    // ================================================================================== the charge and the free count

    @Test
    void theCharge_isZero_whileFewerThanTheFreeWithdrawalsAreCounted() {
        for (int counted = 0; counted < 4; counted++) {
            assertThat(WithdrawalChargePolicy.chargeFor(counted, RULES)).as("counted %d", counted)
                    .isEqualTo(money("0.00"));
        }
    }

    @Test
    void theCharge_appliesFromTheFirstWithdrawalPastTheFreeOnes_withTwoDecimals() {
        assertThat(WithdrawalChargePolicy.chargeFor(4, RULES)).as("the 5th of the month").isEqualTo(money("10.00"));
        assertThat(WithdrawalChargePolicy.chargeFor(5, RULES)).isEqualTo(money("10.00"));
        assertThat(WithdrawalChargePolicy.chargeFor(40, RULES)).isEqualTo(money("10.00"));
        assertThat(WithdrawalChargePolicy.chargeFor(4, new WithdrawalRules(TODAY, money("1"), 4, money("7.5"))))
                .as("kept with 2 decimals").isEqualTo(money("7.50"));
    }

    @Test
    void withNoFreeWithdrawals_theFirstOneIsCharged() {
        WithdrawalRules noneFree = rules("1.00", 0, "10.00");

        assertThat(WithdrawalChargePolicy.chargeFor(0, noneFree)).isEqualTo(money("10.00"));
        assertThat(WithdrawalChargePolicy.freeLeft(0, noneFree)).isZero();
    }

    @Test
    void aZeroCharge_isNeverCharged() {
        WithdrawalRules noCharge = rules("1.00", 0, "0.00");

        WithdrawalQuote quote = WithdrawalChargePolicy.quote(money("100.00"), 7, noCharge);

        assertThat(quote.chargeAmount()).isEqualTo(money("0.00"));
        assertThat(quote.bankAmount()).isEqualTo(money("100.00"));
        assertThat(quote.chargeApplies()).isFalse();
    }

    @Test
    void theFreeOnesLeft_countDown_andNeverGoBelowZero() {
        assertThat(WithdrawalChargePolicy.freeLeft(0, RULES)).isEqualTo(4);
        assertThat(WithdrawalChargePolicy.freeLeft(3, RULES)).isEqualTo(1);
        assertThat(WithdrawalChargePolicy.freeLeft(4, RULES)).isZero();
        assertThat(WithdrawalChargePolicy.freeLeft(9, RULES)).isZero();
    }

    // ================================================================================================= the quote

    @Test
    void theLastFreeWithdrawal_isQuotedWithoutACharge() {
        WithdrawalQuote quote = WithdrawalChargePolicy.quote(money("500.00"), 3, RULES);

        assertThat(quote.amount()).isEqualTo(money("500.00"));
        assertThat(quote.chargeAmount()).isEqualTo(money("0.00"));
        assertThat(quote.bankAmount()).isEqualTo(money("500.00"));
        assertThat(quote.monthSequence()).as("the 4th of the month").isEqualTo(4);
        assertThat(quote.freeCountAtRequest()).isEqualTo(4);
        assertThat(quote.chargeApplies()).isFalse();
    }

    @Test
    void theFirstWithdrawalPastTheFreeOnes_hasTheChargeTakenOutOfItsAmount() {
        WithdrawalQuote quote = WithdrawalChargePolicy.quote(money("500.00"), 4, RULES);

        assertThat(quote.amount()).as("what leaves Available").isEqualTo(money("500.00"));
        assertThat(quote.chargeAmount()).isEqualTo(money("10.00"));
        assertThat(quote.bankAmount()).as("what the bank sends").isEqualTo(money("490.00"));
        assertThat(quote.monthSequence()).isEqualTo(5);
        assertThat(quote.freeCountAtRequest()).isEqualTo(4);
        assertThat(quote.chargeApplies()).isTrue();
    }

    /** The charge must leave at least one paisa for the bank: an amount equal to or below it is refused. */
    @Test
    void anAmountTheChargeWouldEatUp_isRefused_andOnePaisaMoreIsSent() {
        String message = "After the ₹10.00 charge nothing is left to send. Withdraw more than ₹10.00.";

        assertRefused(() -> WithdrawalChargePolicy.quote(money("10.00"), 4, RULES),
                WalletException.AMOUNT_NOT_ENOUGH_FOR_CHARGE, message);
        assertRefused(() -> WithdrawalChargePolicy.quote(money("9.99"), 4, RULES),
                WalletException.AMOUNT_NOT_ENOUGH_FOR_CHARGE, message);
        assertRefused(() -> WithdrawalChargePolicy.quote(money("0.01"), 4, RULES),
                WalletException.AMOUNT_NOT_ENOUGH_FOR_CHARGE, message);

        WithdrawalQuote quote = WithdrawalChargePolicy.quote(money("10.01"), 4, RULES);
        assertThat(quote.bankAmount()).isEqualTo(money("0.01"));
        assertThat(WithdrawalChargePolicy.quote(money("0.01"), 3, RULES).bankAmount())
                .as("a free withdrawal keeps every paisa").isEqualTo(money("0.01"));
    }

    // =============================================================================================== the minimum

    @Test
    void theMinimum_allowsExactlyTheMinimum_andRefusesOnePaisaLess() {
        assertThatCode(() -> WithdrawalChargePolicy.requireMinimum(money("50.00"), RULES)).doesNotThrowAnyException();
        assertThatCode(() -> WithdrawalChargePolicy.requireMinimum(money("50"), RULES)).as("any scale")
                .doesNotThrowAnyException();

        assertRefused(() -> WithdrawalChargePolicy.requireMinimum(money("49.99"), RULES),
                WalletException.BELOW_MINIMUM_WITHDRAWAL, "The minimum withdrawal is ₹50.00. Enter ₹50.00 or more.");
    }

    @Test
    void theMinimumMessage_printsTheAmountInIndianGroups() {
        assertRefused(() -> WithdrawalChargePolicy.requireMinimum(money("999.00"), rules("1500.00", 4, "0.00")),
                WalletException.BELOW_MINIMUM_WITHDRAWAL,
                "The minimum withdrawal is ₹1,500.00. Enter ₹1,500.00 or more.");
    }

    // =============================================================================================== the balance

    @Test
    void theBalance_allowsExactlyWhatIsAvailable_andRefusesOnePaisaMore() {
        assertThatCode(() -> WithdrawalChargePolicy.requireAvailable(money("1234.50"), money("1234.50")))
                .doesNotThrowAnyException();

        assertRefused(() -> WithdrawalChargePolicy.requireAvailable(money("1234.51"), money("1234.50")),
                WalletException.INSUFFICIENT_BALANCE,
                "Only ₹1,234.50 is available to withdraw. Enter ₹1,234.50 or less.");
    }

    /** At zero or below zero (payroll lowered pay already withdrawn) nothing can be withdrawn, not even one paisa. */
    @Test
    void withNothingAvailable_everyAmountIsRefused() {
        assertRefused(() -> WithdrawalChargePolicy.requireAvailable(money("0.01"), money("0.00")),
                WalletException.INSUFFICIENT_BALANCE,
                "Nothing is available to withdraw: the available balance is ₹0.00.");
        assertRefused(() -> WithdrawalChargePolicy.requireAvailable(money("0.01"), money("-50.00")),
                WalletException.INSUFFICIENT_BALANCE,
                "Nothing is available to withdraw: the available balance is \u2212₹50.00.");
    }

    // ============================================================================================ the India month

    @Test
    void theMonth_isTheIndiaCalendarMonth_fromThe1stAtMidnight_toTheNext1st() {
        MonthRange january = WithdrawalChargePolicy.monthOf(TODAY, IST);

        assertThat(january.start()).isEqualTo(FIRST_MOMENT_OF_JANUARY)
                .isEqualTo(Instant.parse("2026-12-31T18:30:00Z"));
        assertThat(january.end()).isEqualTo(FIRST_MOMENT_OF_FEBRUARY)
                .isEqualTo(Instant.parse("2027-01-31T18:30:00Z"));
        assertThat(WithdrawalChargePolicy.monthOf(LocalDate.of(2027, 2, 1), IST).start())
                .as("the next month starts where this one ends").isEqualTo(january.end());
    }

    @Test
    void december_endsAtNewYearInIndia() {
        MonthRange december = WithdrawalChargePolicy.monthOf(LocalDate.of(2026, 12, 31), IST);

        assertThat(december.start()).isEqualTo(LocalDate.of(2026, 12, 1).atStartOfDay(IST).toInstant());
        assertThat(december.end()).isEqualTo(FIRST_MOMENT_OF_JANUARY);
    }

    /** At 23:59:59 on 31 January (India) today is still the 31st, and the moment is inside January. */
    @Test
    void atTheLastSecondOfTheMonth_theClockIsStillInThatMonth() {
        Clock clock = Clock.fixed(LAST_SECOND_OF_JANUARY, IST);

        LocalDate today = LocalDate.now(clock);
        MonthRange month = WithdrawalChargePolicy.monthOf(today, clock.getZone());

        assertThat(today).isEqualTo(LocalDate.of(2027, 1, 31));
        assertThat(month.start()).isEqualTo(FIRST_MOMENT_OF_JANUARY);
        assertThat(month.end()).isEqualTo(FIRST_MOMENT_OF_FEBRUARY);
        assertThat(inMonth(clock.instant(), month)).as("a withdrawal now counts in January").isTrue();
    }

    /**
     * At 00:00 on 1 February (India) today is the 1st and the moment opens February: the start is included and
     * January's end left out. In UTC it is still 31 January, so a UTC month would count it in January.
     */
    @Test
    void atMidnightOnThe1st_theClockIsInTheNewMonth_thoughUtcIsStillTheDayBefore() {
        Clock clock = Clock.fixed(FIRST_MOMENT_OF_FEBRUARY, IST);

        LocalDate today = LocalDate.now(clock);
        MonthRange february = WithdrawalChargePolicy.monthOf(today, clock.getZone());
        MonthRange january = WithdrawalChargePolicy.monthOf(LocalDate.of(2027, 1, 31), IST);

        assertThat(today).isEqualTo(LocalDate.of(2027, 2, 1));
        assertThat(LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC)).as("the UTC trap")
                .isEqualTo(LocalDate.of(2027, 1, 31));
        assertThat(february.start()).isEqualTo(clock.instant());
        assertThat(february.end()).isEqualTo(FIRST_MOMENT_OF_MARCH);
        assertThat(inMonth(clock.instant(), february)).as("a withdrawal now counts in February").isTrue();
        assertThat(inMonth(clock.instant(), january)).as("and not in January").isFalse();
        assertThat(inMonth(LAST_SECOND_OF_JANUARY, february)).as("one a second earlier is January's").isFalse();
    }

    /** {@code at} is in the month as the count reads it: {@code requested_at >= start AND requested_at < end}. */
    private static boolean inMonth(Instant at, MonthRange month) {
        return !at.isBefore(month.start()) && at.isBefore(month.end());
    }

    // ========================================================= the wallet counts the clock's India month (mocks)

    @Test
    void theWallet_atTheLastSecondOfJanuary_countsJanuarysWithdrawals_withJanuarysRules() {
        Mocks mocks = new Mocks();
        WalletBalanceService service = mocks.serviceAt(LAST_SECOND_OF_JANUARY);

        WalletSummaryView summary = service.summary(WORKER);

        verify(mocks.withdrawals).sumForWorker(WORKER, FIRST_MOMENT_OF_JANUARY, FIRST_MOMENT_OF_FEBRUARY);
        verify(mocks.settings).rulesOn(LocalDate.of(2027, 1, 31));
        assertThat(summary.asOf()).isEqualTo(LAST_SECOND_OF_JANUARY);
        assertThat(summary.thisMonth().countedThisMonth()).isEqualTo(1);
        assertThat(summary.thisMonth().freeLeft()).isEqualTo(3);
        assertThat(summary.available()).as("800.00 released − 100.00 on the way").isEqualTo(money("700.00"));
    }

    @Test
    void theWallet_atMidnightOnThe1st_countsTheNewMonthsWithdrawals_withItsRules() {
        Mocks mocks = new Mocks();
        WalletBalanceService service = mocks.serviceAt(FIRST_MOMENT_OF_FEBRUARY);

        service.summary(WORKER);

        verify(mocks.withdrawals).sumForWorker(WORKER, FIRST_MOMENT_OF_FEBRUARY, FIRST_MOMENT_OF_MARCH);
        verify(mocks.settings).rulesOn(LocalDate.of(2027, 2, 1));
    }

    /**
     * The wallet's collaborators as Mockito mocks: 800.00 released, one withdrawal of 100.00 on its way this month,
     * the settings 1.00 / 4 free / no charge on any day, no open withdrawal and no bank account (the mocks' empty
     * answers).
     */
    private static final class Mocks {

        private final WorkerEarningsLookup earnings = mock(WorkerEarningsLookup.class);
        private final WalletWithdrawalRepository withdrawals = mock(WalletWithdrawalRepository.class);
        private final WalletSettingReader settings = mock(WalletSettingReader.class);
        private final WorkerLookupService workers = mock(WorkerLookupService.class);

        private Mocks() {
            when(earnings.totals(WORKER)).thenReturn(
                    new WorkerEarningsLookup.Totals(money("800.00"), money("0.00"), money("0.00")));
            when(withdrawals.sumForWorker(eq(WORKER), any(), any())).thenReturn(sums("100.00", "0.00", 1L));
            when(settings.rulesOn(any())).thenAnswer(call ->
                    new WithdrawalRules(call.getArgument(0), money("1.00"), 4, money("0.00")));
        }

        private WalletBalanceService serviceAt(Instant now) {
            return new WalletBalanceService(earnings, withdrawals, settings, workers,
                    mock(NegativeBalanceService.class), Clock.fixed(now, IST));
        }

        private static WalletWithdrawalRepository.WorkerWithdrawalSums sums(String onTheWay, String withdrawn,
                                                                         long counted) {
            return new WalletWithdrawalRepository.WorkerWithdrawalSums() {
                @Override
                public BigDecimal getOnTheWay() {
                    return money(onTheWay);
                }

                @Override
                public BigDecimal getWithdrawn() {
                    return money(withdrawn);
                }

                @Override
                public Long getCountedThisMonth() {
                    return counted;
                }
            };
        }
    }
}
