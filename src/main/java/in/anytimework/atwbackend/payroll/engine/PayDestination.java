package in.anytimework.atwbackend.payroll.engine;

/**
 * Where one earning line's money goes (design §7.1 {@code goesTo}). Only Benefits lines can go to a fund, and only
 * when the {@link BenefitPayout} setting for the structure type says {@link BenefitPayout#INTO_FUND}; everything else
 * is paid to the wallet (after the worker's own statutory deductions).
 */
public enum PayDestination {
    /** Paid to the worker's wallet with this credit. */
    WALLET,
    /** Held in the Benefit's fund and paid out later (plan §11). */
    FUND
}
