package in.anytimework.atwbackend.payroll.engine;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * The Payroll Settings the engine reads, as of one date (design §7.1, D3). The engine never reads a database or a
 * clock: the caller (the settings reader in the services) looks the values up and passes them here, so the same
 * structure always gives the same result for the same settings, and tests can pass any values.
 *
 * <p>Every value is required. A setting that has no value on the date is the caller's problem to report (D3: a 422
 * {@code No value for “{setting label}” on {date}.} in Try it, a {@code SETTING_MISSING} block at Activate); the
 * engine never guesses one, so it never silently uses the mockup's typed-in 8 hours or ₹7,000.</p>
 *
 * @param normalHours       {@code NORMAL_WORKING_DAY_HOURS}: the minimum-wage floor of a day credit is
 *                          {@code minimum daily wage × hours ÷ normalHours}, and Salary overtime is per
 *                          {@code day ÷ normalHours}. Must be above 0.
 * @param bonusCeiling      {@code BONUS_BASE_CEILING}: the government ceiling on the Statutory Bonus base is
 *                          {@code max(bonusCeiling, minimum daily wage × days in month)} (spec §3.6)
 * @param pieceRateTopUp    {@code PIECE_TOPUP}: whether a Piece Rate credit below minimum wage gets a top-up
 *                          ({@code false} = Off, the plan's starting value: the day goes on the RM's list instead)
 * @param salaryPayout      {@code PAYOUT_SALARY}: when Salary Benefits are paid
 * @param otherPayout       {@code PAYOUT_OTHER}: when Daily, Hourly and Piece Rate Benefits are paid
 * @param gstPercent        {@code GST_PERCENT}, on the company cost plus the service fee
 * @param serviceFeePercent the example billing slab (design D4: a Try-it request field, default 8; the billing
 *                          module will own the real rule)
 */
public record PaySettings(
        BigDecimal normalHours,
        BigDecimal bonusCeiling,
        boolean pieceRateTopUp,
        BenefitPayout salaryPayout,
        BenefitPayout otherPayout,
        BigDecimal gstPercent,
        BigDecimal serviceFeePercent) {

    public PaySettings {
        Objects.requireNonNull(normalHours, "normalHours");
        Objects.requireNonNull(bonusCeiling, "bonusCeiling");
        Objects.requireNonNull(salaryPayout, "salaryPayout");
        Objects.requireNonNull(otherPayout, "otherPayout");
        Objects.requireNonNull(gstPercent, "gstPercent");
        Objects.requireNonNull(serviceFeePercent, "serviceFeePercent");
        if (normalHours.signum() <= 0) {
            // It divides every day credit's minimum-wage floor: 0 would be a division by zero, not a business case.
            throw new IllegalArgumentException("normalHours must be above 0, not " + normalHours);
        }
    }
}
