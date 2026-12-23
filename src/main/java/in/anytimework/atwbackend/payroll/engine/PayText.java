package in.anytimework.atwbackend.payroll.engine;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * The one place payroll turns numbers, dates and names into text (design §7.2), so every Pay Structure message,
 * formula and note reads exactly like the approved mockup, character for character. Pure Java: no Spring, no
 * database, no clock, so it can be used anywhere and tested in milliseconds.
 *
 * <p>Why not {@code String.format} or {@code java.text.DecimalFormat}? Two traps (mockup-engine §3.4): their
 * default rounding is HALF_EVEN, so ₹7,407.525 would print as {@code ₹7,407.52} where the mockup shows
 * {@code ₹7,407.53}; and they only know Western grouping ({@code 1,234,567.89}), while Indian amounts are grouped
 * in lakhs ({@code 12,34,567.89}). This class rounds HALF_UP on {@link BigDecimal} and groups digits itself.</p>
 */
public final class PayText {

    /** Separator for base names in formula texts, e.g. {@code Basic Pay + House Rent Allowance}. */
    public static final String PLUS = " + ";
    /** Separator for plain lists: names in warnings, duplicate names, limits, the "in the base of" owners. */
    public static final String COMMA = ", ";
    /** Separator for the statutory words and the 100% rows line, e.g. {@code EPF · ESIC · Gratuity}. */
    public static final String DOT = " · ";

    private static final String RUPEE = "₹";
    /** U+2212 MINUS SIGN, as the mockup prints negative amounts ({@code −₹50.00}), not the ASCII hyphen. */
    private static final String MINUS = "−";
    /** U+2014 EM DASH: what the mockup prints for "no value". */
    private static final String NONE = "—";
    private static final int FMTV_MAX_DECIMALS = 4;
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd-MMM-yyyy", Locale.ENGLISH);
    /**
     * One whitespace character, as people really paste it: every Unicode White_Space character (space, tab, line
     * breaks, the no-break spaces that Word, Excel and web pages insert such as U+00A0, U+202F and U+2007, U+3000
     * from an Asian keyboard), plus U+FEFF (a byte-order mark), which JavaScript's {@code \s} and {@code trim()}
     * also count as a space. That is exactly the set the mockup's name rules use, so a pasted name is cleaned and
     * compared as the approved screen does it. Java's plain {@code \s} matches only six ASCII characters, so
     * {@code Shift<no-break space>Allowance} would not clash with {@code Shift Allowance}, and a name made only of
     * no-break spaces would not count as empty. The zero-width joiners U+200C / U+200D are deliberately NOT spaces:
     * Indian scripts use them inside words.
     */
    private static final String WHITESPACE_CHAR = "[\\p{IsWhite_Space}\\x{FEFF}]";
    private static final Pattern WHITESPACE = Pattern.compile(WHITESPACE_CHAR);
    private static final Pattern WHITESPACE_RUN = Pattern.compile(WHITESPACE_CHAR + "+");

    private PayText() {
    }

    /** {@link #inr(BigDecimal, int)} with 2 decimals, as every note and the events table use. */
    public static String inr(BigDecimal amount) {
        return inr(amount, 2);
    }

    /**
     * A rupee amount with exactly {@code decimals} decimals, rounded HALF_UP, grouped in lakhs:
     * {@code inr(1234567.891, 2)} = {@code ₹12,34,567.89}. A negative amount prints as {@code −₹50.00} (U+2212), but
     * only when the ROUNDED value is below zero, so {@code inr(-0.004, 2)} = {@code ₹0.00}. {@code null} prints as
     * {@code —}.
     */
    public static String inr(BigDecimal amount, int decimals) {
        return amount == null ? NONE : signed(amount, decimals, RUPEE);
    }

    /**
     * The same number as {@link #inr(BigDecimal, int)} without the {@code ₹}: same rounding, grouping and sign rule,
     * e.g. {@code num(7000, 0)} = {@code 7,000} and {@code num(53.8455, 1)} = {@code 53.8}.
     */
    public static String num(BigDecimal amount, int decimals) {
        return amount == null ? NONE : signed(amount, decimals, "");
    }

    /**
     * A percentage or multiplier as typed by people: at most 4 decimals (design D21), rounded HALF_UP, trailing
     * zeros dropped, never scientific notation. {@code 8.3300} → {@code 8.33}, {@code 2.0000} → {@code 2},
     * {@code 16.25255} → {@code 16.2526}, {@code 1E+1} → {@code 10}. Stored values have 4 decimals, so nothing is
     * lost. {@code null} prints as an empty string, as in the mockup. A negative value keeps the plain {@code -}.
     */
    public static String fmtv(BigDecimal value) {
        if (value == null) {
            return "";
        }
        return value.setScale(FMTV_MAX_DECIMALS, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
    }

    /** A date as {@code dd-MMM-yyyy} in English, e.g. {@code 01-Jan-2026}; {@code null} prints as {@code —}. */
    public static String date(LocalDate date) {
        return date == null ? NONE : DATE.format(date);
    }

    /**
     * A name as it is saved (design D1): trimmed, every run of whitespace (pasted no-break spaces included) replaced
     * by one ordinary space, capitals kept. {@code "  Shift \t Allowance "} → {@code "Shift Allowance"}. {@code null}
     * gives an empty string, so a caller can test "is the name missing" with {@code cleanName(s).isEmpty()}; a name
     * made only of no-break spaces is missing too.
     */
    public static String cleanName(String name) {
        return name == null ? "" : WHITESPACE_RUN.matcher(name).replaceAll(" ").trim();
    }

    /**
     * The key names are compared by (design D1, the same rule as step 1a's statutory names): lower case
     * ({@code Locale.ROOT}) with ALL whitespace removed, pasted no-break spaces included, so {@code ShiftAllowance}
     * and {@code Shift Allowance} are the same name. Use it only to compare; always print the name as stored.
     */
    public static String normalizeName(String name) {
        return name == null ? "" : WHITESPACE.matcher(name).replaceAll("").toLowerCase(Locale.ROOT);
    }

    /** Joins texts with one of the separators above ({@link #PLUS}, {@link #COMMA}, {@link #DOT}); empty for none. */
    public static String join(List<String> parts, String separator) {
        return parts == null ? "" : String.join(separator, parts);
    }

    private static String signed(BigDecimal amount, int decimals, String prefix) {
        if (decimals < 0) {
            throw new IllegalArgumentException("decimals must be 0 or more, not " + decimals);
        }
        BigDecimal rounded = amount.setScale(decimals, RoundingMode.HALF_UP);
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
