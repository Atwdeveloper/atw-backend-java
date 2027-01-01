package in.anytimework.atwbackend.payroll.paystructure.application;

import java.math.BigDecimal;

/**
 * The dated legal limits the Pay Structure rules compare with (design D2, D3), as of the date the check is about.
 * {@link PayStructureSettingsReader#legalLimits} fills them from the Payroll Settings ({@code payroll_setting}); the
 * rules never read settings themselves (spec §0.2: no
 * typed-in law numbers in code).
 *
 * <p>Each value may be {@code null}, meaning "no value on that date". The rules never throw for that: Activate shows
 * the {@code LEGAL_LIMIT_MISSING} block where the limit is compared, and texts print {@code (not set)}.</p>
 *
 * @param bonusMinPercent       "Bonus legal minimum" (%), e.g. 8.33
 * @param bonusCeiling          "Bonus base ceiling" (₹), e.g. 7000; used in the Bonus rule text and ceiling label
 * @param overtimeMinMultiplier "Overtime legal minimum multiplier" (×), e.g. 2
 * @param earnedLeaveMinDays    "EL floor (Salary)" (days a month), e.g. 1.25
 */
public record LegalLimits(BigDecimal bonusMinPercent, BigDecimal bonusCeiling, BigDecimal overtimeMinMultiplier,
                          BigDecimal earnedLeaveMinDays) {

    /** Every limit missing. */
    public static LegalLimits none() {
        return new LegalLimits(null, null, null, null);
    }
}
