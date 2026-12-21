package in.anytimework.atwbackend.payroll.application.lookup;

/**
 * The nine statutory numbers today's engine and vacancy cost preview read, by their old {@code payroll_rate} names.
 * Since step 1c they come from the Statutory screen's tables (plan §4.2, §13): each name points at one row by its
 * category code and the row's display order, which never change. Deleted with the old engine in step 1f.
 */
public enum LegacyStatutoryRate {
    EMPLOYEE_PF_PERCENT("EPF", 1, false),
    EMPLOYER_EPF_PERCENT("EPF", 2, false),
    EMPLOYER_EPS_PERCENT("EPF", 3, false),
    EMPLOYER_EDLI_PERCENT("EPF", 4, false),
    EMPLOYER_PF_ADMIN_PERCENT("EPF", 5, false),
    /** The wage ceiling on the Employee PF row (₹ a month). */
    PF_WAGE_CEILING("EPF", 1, true),
    EMPLOYEE_ESIC_PERCENT("ESIC", 1, false),
    EMPLOYER_ESIC_PERCENT("ESIC", 2, false),
    GRATUITY_PERCENT("GRATUITY", 1, false);

    private final String categoryCode;
    private final int displayOrder;
    private final boolean wageCeiling;

    LegacyStatutoryRate(String categoryCode, int displayOrder, boolean wageCeiling) {
        this.categoryCode = categoryCode;
        this.displayOrder = displayOrder;
        this.wageCeiling = wageCeiling;
    }

    public String categoryCode() {
        return categoryCode;
    }

    public int displayOrder() {
        return displayOrder;
    }

    /** {@code true} for the wage ceiling, {@code false} for a rate %. */
    public boolean wageCeiling() {
        return wageCeiling;
    }
}
