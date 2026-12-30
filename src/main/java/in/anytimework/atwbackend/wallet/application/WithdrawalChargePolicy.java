package in.anytimework.atwbackend.wallet.application;

import in.anytimework.atwbackend.wallet.domain.WithdrawalQuote;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Objects;

/**
 * The money rules of one withdrawal (build spec D15): which India month it falls in, the minimum, the balance check,
 * and the charge once the month's free withdrawals are used up. Pure: it reads no database and no clock. The caller
 * works out today once, from the injected clock, and passes it in with the counts and the settings in force today.
 *
 * <ul>
 *   <li><b>The month</b> is the India calendar month of today, half-open: from the 1st at 00:00 India time up to the
 *       next 1st at 00:00. A withdrawal at 23:59 on the 31st is in that month; one at 00:00 on the 1st is in the
 *       next.</li>
 *   <li><b>Counted</b> withdrawals are the worker's REQUESTED, PROCESSING and PAID ones asked for in that month. A
 *       failed, returned, rejected or cancelled one frees its place.</li>
 *   <li><b>The charge</b> is 0.00 while fewer than the free withdrawals are counted, then the extra-withdrawal
 *       charge. It is taken out of the amount: the bank receives the amount less the charge, which must be more than
 *       0.</li>
 * </ul>
 */
public final class WithdrawalChargePolicy {

    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(2, RoundingMode.UNNECESSARY);

    private WithdrawalChargePolicy() {
    }

    /**
     * The India month that holds {@code today}: from its 1st at 00:00 (included) to the next month's 1st at 00:00
     * (left out).
     *
     * @param zone the clock's zone (Asia/Kolkata)
     */
    public static MonthRange monthOf(LocalDate today, ZoneId zone) {
        Objects.requireNonNull(today, "today");
        Objects.requireNonNull(zone, "zone");
        LocalDate first = today.withDayOfMonth(1);
        return new MonthRange(first.atStartOfDay(zone).toInstant(), first.plusMonths(1).atStartOfDay(zone).toInstant());
    }

    /**
     * Refuses an amount below the minimum withdrawal in force today.
     *
     * @throws WalletException BELOW_MINIMUM_WITHDRAWAL (422)
     */
    public static void requireMinimum(BigDecimal amount, WithdrawalRules rules) {
        if (amount.compareTo(rules.minimumAmount()) < 0) {
            throw WalletException.belowMinimum(rules.minimumAmount());
        }
    }

    /**
     * Refuses an amount above what can be withdrawn now. When Available is below 0, every amount is refused.
     *
     * @throws WalletException INSUFFICIENT_BALANCE (422), naming what is available
     */
    public static void requireAvailable(BigDecimal amount, BigDecimal available) {
        if (amount.compareTo(available) > 0) {
            throw WalletException.insufficientBalance(available);
        }
    }

    /**
     * The charge for the next withdrawal of the month: 0.00 while fewer than the free withdrawals are counted, then
     * the extra-withdrawal charge. Always 2 decimals.
     *
     * @param countedThisMonth the worker's REQUESTED, PROCESSING and PAID withdrawals asked for this month
     */
    public static BigDecimal chargeFor(int countedThisMonth, WithdrawalRules rules) {
        if (countedThisMonth < rules.freePerMonth()) {
            return ZERO;
        }
        return rules.extraCharge().setScale(2, RoundingMode.UNNECESSARY);
    }

    /** The free withdrawals left this month before the next one; never below 0. */
    public static int freeLeft(int countedThisMonth, WithdrawalRules rules) {
        return Math.max(0, rules.freePerMonth() - countedThisMonth);
    }

    /**
     * The figures a withdrawal of {@code amount} gets, frozen on its row: the charge, what the bank receives, which
     * withdrawal of the month it is, and the free count in force today.
     *
     * @param amount           already checked: more than 0, at most 2 decimals
     * @param countedThisMonth the worker's REQUESTED, PROCESSING and PAID withdrawals asked for this month
     * @throws WalletException AMOUNT_NOT_ENOUGH_FOR_CHARGE (422) when the charge leaves nothing to send
     */
    public static WithdrawalQuote quote(BigDecimal amount, int countedThisMonth, WithdrawalRules rules) {
        BigDecimal charge = chargeFor(countedThisMonth, rules);
        if (amount.subtract(charge).signum() <= 0) {
            throw WalletException.amountNotEnoughForCharge(charge);
        }
        return new WithdrawalQuote(amount, charge, countedThisMonth + 1, rules.freePerMonth());
    }

    /**
     * One India month as instants, half-open.
     *
     * @param start the month's 1st at 00:00 India time (included)
     * @param end   the next month's 1st at 00:00 India time (left out)
     */
    public record MonthRange(Instant start, Instant end) {
    }
}
