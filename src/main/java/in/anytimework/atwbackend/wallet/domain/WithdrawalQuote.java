package in.anytimework.atwbackend.wallet.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;

/**
 * The money of one withdrawal, frozen on its row when it is requested (wallet v1 plan §5.6, build spec D15): the
 * amount taken from Available, the charge inside it, which withdrawal of the India month it is, and how many were free
 * that day. A later settings change never rewrites it.
 *
 * <p>This record refuses only what can never be right (the table's CHECKs say the same). The charge policy works out
 * the values.</p>
 *
 * @param amount             what leaves Available: more than 0, at most 2 decimals and 12 digits before the point;
 *                           kept with 2 decimals
 * @param chargeAmount       the extra-withdrawal charge inside {@code amount}: 0 or more, at most 2 decimals; kept with
 *                           2 decimals
 * @param monthSequence      which withdrawal of the India month this is, from 1. Not unique: a cancelled one frees its
 *                           place.
 * @param freeCountAtRequest the free withdrawals a month allowed on the request day
 */
public record WithdrawalQuote(BigDecimal amount, BigDecimal chargeAmount, int monthSequence, int freeCountAtRequest) {

    /** The most digits before the decimal point ({@code wallet_withdrawal.amount}, NUMERIC(14, 2)). */
    public static final int MAX_INTEGER_DIGITS = 12;

    public WithdrawalQuote {
        amount = money(amount, "amount");
        chargeAmount = money(chargeAmount, "chargeAmount");
        if (amount.signum() <= 0) {
            throw new IllegalArgumentException("A withdrawal's amount is more than 0, not " + amount);
        }
        if (chargeAmount.signum() < 0) {
            throw new IllegalArgumentException("A withdrawal's charge is 0 or more, not " + chargeAmount);
        }
        if (amount.compareTo(chargeAmount) <= 0) {
            throw new IllegalArgumentException("A withdrawal of " + amount + " with a charge of " + chargeAmount
                    + " leaves nothing to send to the bank");
        }
        if (monthSequence < 1) {
            throw new IllegalArgumentException("A withdrawal's place in the month starts at 1, not " + monthSequence);
        }
        if (freeCountAtRequest < 0) {
            throw new IllegalArgumentException("The free withdrawals of a month are 0 or more, not "
                    + freeCountAtRequest);
        }
    }

    /** What the bank receives: the amount less the charge, always more than 0. */
    public BigDecimal bankAmount() {
        return amount.subtract(chargeAmount);
    }

    /** Whether this withdrawal pays a charge (the month's free withdrawals were used up and the charge is not 0). */
    public boolean chargeApplies() {
        return chargeAmount.signum() > 0;
    }

    private static BigDecimal money(BigDecimal value, String name) {
        Objects.requireNonNull(value, name);
        BigDecimal money;
        try {
            money = value.setScale(2, RoundingMode.UNNECESSARY);
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException(name + " has more than 2 decimals: " + value, e);
        }
        if (money.precision() - money.scale() > MAX_INTEGER_DIGITS) {
            throw new IllegalArgumentException(name + " has more than " + MAX_INTEGER_DIGITS
                    + " digits before the point: " + value);
        }
        return money;
    }
}
