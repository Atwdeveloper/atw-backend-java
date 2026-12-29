package in.anytimework.atwbackend.wallet.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Every wallet setting (wallet v1, build spec D16): its label, unit, limits and what it is used for. Screen order =
 * declaration order.
 *
 * <p>Every key follows the date, like a Payroll Setting: a change is a row from a future date with a reason, and a
 * withdrawal uses the values in force on the day it is requested.</p>
 *
 * <p>The limits here only stop typos (for example a charge of ₹1,00,000 typed for ₹10). They are not business rules,
 * so the owner can change them; changing one needs no migration. The database keeps only the hard floors (V99's
 * {@code chk_wallet_setting_value}: a minimum above 0, a whole count of 0 or more, a charge of 0 or more).</p>
 *
 * <p><b>Stored contract.</b> The names are saved in {@code wallet_setting.setting_key}, and V99's
 * {@code chk_wallet_setting_value} lists them: never rename a value without migrating the rows. A new key needs a
 * migration that adds it to that CHECK.</p>
 */
public enum WalletSettingKey {

    MIN_WITHDRAWAL_AMOUNT("Minimum withdrawal", Unit.RUPEES, "0.01", "100000.00",
            "The smallest amount an admin can withdraw for a worker at one time. The charge, when there is one, is "
                    + "taken out of this amount."),
    FREE_WITHDRAWALS_PER_MONTH("Free withdrawals per month", Unit.COUNT, "0", "100",
            "How many withdrawals a worker can make in one calendar month (India time) without a charge. Requested, "
                    + "processing and paid withdrawals count; cancelled, rejected, failed and returned ones don't."),
    EXTRA_WITHDRAWAL_CHARGE("Charge per extra withdrawal", Unit.RUPEES, "0.00", "10000.00",
            "Taken out of each withdrawal after the month's free ones: the bank sends the amount minus this charge.");

    private final String label;
    private final Unit unit;
    private final BigDecimal min;
    private final BigDecimal max;
    private final String usedFor;

    WalletSettingKey(String label, Unit unit, String min, String max, String usedFor) {
        this.label = label;
        this.unit = unit;
        this.min = new BigDecimal(min);
        this.max = new BigDecimal(max);
        this.usedFor = usedFor;
    }

    /** The name the screen and the messages use, e.g. {@code Minimum withdrawal}. */
    public String label() {
        return label;
    }

    public Unit unit() {
        return unit;
    }

    /** The lowest value allowed (included). */
    public BigDecimal min() {
        return min;
    }

    /** The highest value allowed (included). */
    public BigDecimal max() {
        return max;
    }

    /** {@code true} when no decimals are allowed (a count). */
    public boolean wholeNumber() {
        return unit.decimals() == 0;
    }

    /** The most decimals a value can have: 2 for rupees, 0 for a count. */
    public int maxDecimals() {
        return unit.decimals();
    }

    /** What the setting is used for, in plain words. */
    public String usedFor() {
        return usedFor;
    }

    /** The value as the screen and the messages print it: {@code ₹1,00,000.00} or {@code 4}. */
    public String format(BigDecimal value) {
        return unit.format(value);
    }

    /**
     * How a value is counted and printed. Money always prints with 2 decimals, grouped in lakhs, the way payroll
     * prints it: {@code ₹1,234.50}, {@code ₹12,34,567.89}, and {@code −₹50.00} (U+2212) below zero. Payroll's own
     * formatter ({@code payroll.engine.PayText}) is internal to payroll, so the wallet keeps this copy.
     */
    public enum Unit {
        /** Rupees with 2 decimals. */
        RUPEES(2, "₹"),
        /** A whole number. */
        COUNT(0, "");

        /** U+2212 MINUS SIGN, as payroll prints a negative amount. */
        private static final String MINUS = "−";
        /** U+2014 EM DASH, printed for "no value". */
        private static final String NONE = "—";

        private final int decimals;
        private final String prefix;

        Unit(int decimals, String prefix) {
            this.decimals = decimals;
            this.prefix = prefix;
        }

        /** The decimals a value of this unit is stored and printed with: 2 for rupees, 0 for a count. */
        public int decimals() {
            return decimals;
        }

        /**
         * {@code value} rounded HALF_UP to this unit's decimals and grouped in lakhs: {@code ₹1,00,000.00} or
         * {@code 4}. A value below zero after rounding prints with {@code −} in front; {@code null} prints as
         * {@code —}.
         */
        public String format(BigDecimal value) {
            if (value == null) {
                return NONE;
            }
            BigDecimal rounded = value.setScale(decimals, RoundingMode.HALF_UP);
            String sign = rounded.signum() < 0 ? MINUS : "";
            return sign + prefix + grouped(rounded.abs());
        }

        /** {@code 1234567.89} → {@code 12,34,567.89}: the last three whole digits, then groups of two. */
        private static String grouped(BigDecimal nonNegative) {
            String plain = nonNegative.toPlainString();
            int point = plain.indexOf('.');
            String whole = point < 0 ? plain : plain.substring(0, point);
            String fraction = point < 0 ? "" : plain.substring(point);
            if (whole.length() <= 3) {
                return whole + fraction;
            }
            String lastThree = whole.substring(whole.length() - 3);
            String rest = whole.substring(0, whole.length() - 3);
            StringBuilder text = new StringBuilder(whole.length() + whole.length() / 2 + fraction.length());
            int head = rest.length() % 2;
            if (head > 0) {
                text.append(rest, 0, head);
            }
            for (int i = head; i < rest.length(); i += 2) {
                if (!text.isEmpty()) {
                    text.append(',');
                }
                text.append(rest, i, i + 2);
            }
            return text.append(',').append(lastThree).append(fraction).toString();
        }
    }
}
