package in.anytimework.atwbackend.payroll.engine;

/**
 * When the worker receives Benefits (Bonus, Earned Leave, Other Benefits): with each credit, or held in their funds
 * and paid out later (plan §4.4 settings {@code PAYOUT_SALARY} / {@code PAYOUT_OTHER}, mockup {@code SETTINGS_SEED}).
 * The engine needs it because it decides two numbers: a line that goes to a fund is taken out of "Net to wallet",
 * and the fund total is shown on its own.
 *
 * <p>The real settings arrive in step 1c; until then the settings reader passes the plan's starting values (Salary:
 * {@link #INTO_FUND}; every other type: {@link #WITH_EACH_CREDIT}).</p>
 */
public enum BenefitPayout {

    /** Paid with every credit, so the Benefits lines go to the wallet. */
    WITH_EACH_CREDIT("With each credit"),
    /** Held in the Benefit's fund (Bonus fund, EL fund ...) and paid per plan §11, so not in "Net to wallet". */
    INTO_FUND("Into the fund");

    private final String label;

    BenefitPayout(String label) {
        this.label = label;
    }

    /** The setting's value as the mockup and plan word it, e.g. {@code Into the fund}. */
    public String label() {
        return label;
    }
}
