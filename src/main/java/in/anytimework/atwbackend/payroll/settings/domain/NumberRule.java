package in.anytimework.atwbackend.payroll.settings.domain;

import java.math.BigDecimal;

/**
 * The limits a {@link SettingType#NUMBER} setting's value must keep (plan §11 Settings rule 1). Most are sanity
 * guards rather than law (e.g. hours 1-24); the few that come from the plan say so on the key.
 *
 * @param min          the lowest allowed value
 * @param minExclusive {@code true} when the value must be ABOVE {@code min} (e.g. a ceiling above ₹0)
 * @param max          the highest allowed value, or {@code null} for none (the column still caps the size)
 * @param wholeNumber  {@code true} when no decimals are allowed (day and minute counts)
 */
public record NumberRule(BigDecimal min, boolean minExclusive, BigDecimal max, boolean wholeNumber) {

    static NumberRule between(String min, String max) {
        return new NumberRule(new BigDecimal(min), false, new BigDecimal(max), false);
    }

    static NumberRule wholeBetween(String min, String max) {
        return new NumberRule(new BigDecimal(min), false, new BigDecimal(max), true);
    }

    static NumberRule atLeastZero() {
        return new NumberRule(BigDecimal.ZERO, false, null, false);
    }

    static NumberRule aboveZero() {
        return new NumberRule(BigDecimal.ZERO, true, null, false);
    }
}
