package in.anytimework.atwbackend.payroll.statutory.application;

import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityPeriod;
import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityRule;
import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryRounding;

import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** Small text helpers so every statutory message reads the same way ("12%", "₹15,000.00", "01-Jan-2026"). */
public final class StatutoryFormat {

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd-MMM-yyyy", Locale.ENGLISH);

    private StatutoryFormat() {
    }

    static String date(LocalDate date) {
        return date == null ? "-" : DATE.format(date);
    }

    static String percent(BigDecimal value) {
        return value == null ? "-" : value.stripTrailingZeros().toPlainString() + "%";
    }

    /**
     * A rate in a late-notice text (plan §18 AT-3, AT-9): at least 2 decimals, more only when the rate has them, so
     * {@code 1} → {@code 1.00%}, {@code 0.7500} → {@code 0.75%} and {@code 0.1250} → {@code 0.125%} (a stored rate has at
     * most 4 decimals, so nothing is lost). Public for the arrears lines' notes ({@code ArrearsCalculator}), so the save
     * warning and the arrears it leads to write a rate the same way.
     */
    public static String ratePercent(BigDecimal value) {
        if (value == null) {
            return "-";
        }
        BigDecimal stripped = value.stripTrailingZeros();
        return (stripped.scale() < 2 ? stripped.setScale(2) : stripped).toPlainString() + "%";
    }

    static String money(BigDecimal value) {
        if (value == null) {
            return "none";
        }
        DecimalFormat format = new DecimalFormat("#,##0.00", DecimalFormatSymbols.getInstance(Locale.ENGLISH));
        return "₹" + format.format(value);
    }

    static String side(PaidBy paidBy) {
        return paidBy == PaidBy.WORKER ? "Worker" : "Company";
    }

    static String eligibility(EligibilityRule rule, BigDecimal wageLimit) {
        return rule == EligibilityRule.WAGE_LIMIT ? "wages up to " + money(wageLimit) + " a month" : "everyone";
    }

    static String period(EligibilityPeriod period) {
        return period == EligibilityPeriod.HALF_YEAR ? "half-year (Apr-Sep, Oct-Mar)" : "month";
    }

    static String rounding(StatutoryRounding rounding) {
        return switch (rounding) {
            case UP -> "up to the rupee";
            case NEAREST -> "nearest rupee";
            case NONE -> "no rounding";
        };
    }

    /** Names are compared ignoring case and spaces (plan §9.1): "E P F" and "epf" are the same name. */
    static String normalizeName(String name) {
        return name == null ? "" : name.replaceAll("\\s", "").toLowerCase(Locale.ROOT);
    }
}
