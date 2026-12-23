package in.anytimework.atwbackend.payroll.paystructure.domain;

/**
 * How a component's amount is worked out (plan §4.1, mockup {@code METHODS}). Stored as text in
 * {@code pay_structure_component.calculation_method}; NULL there means "no method" (the Balance of Pay Rate and
 * Cancellation Compensation). Which methods a kind may use is the rule checker's business, not this enum's.
 */
public enum CalculationMethod {

    /** A percentage of the pay rate, e.g. Basic Pay 50%. */
    PCT_OF_PAY_RATE("% of Pay Rate"),
    /** A percentage of the components ticked under "Of which components?", e.g. HRA 50% of Basic Pay. */
    PCT_OF_COMPONENTS("% of Other Components"),
    /** A rupee amount, e.g. Night Allowance ₹30 per night shift. */
    FLAT_AMOUNT("Flat Amount"),
    /** Days of pay a month, e.g. Salary Earned Leave 1.25 days. */
    DAYS_OF_PAY("Days of Pay"),
    /** A multiple of the ticked components' rate, e.g. Overtime Pay 2× the hourly rate of Basic Pay. */
    MULTIPLE_OF_RATE("Multiple of Rate");

    private final String label;

    CalculationMethod(String label) {
        this.label = label;
    }

    /** The label shown in the dialog and in messages, e.g. {@code % of Other Components} (rules §0). */
    public String label() {
        return label;
    }

    /** Whether the method works on other components, so "Of which components?" must list at least one (mockup {@code needsBase}). */
    public boolean needsBase() {
        return this == PCT_OF_COMPONENTS || this == MULTIPLE_OF_RATE;
    }

    /** Whether the value is a percentage: the only methods allowed inside the pay rate (plan §9.2). */
    public boolean isPercent() {
        return this == PCT_OF_PAY_RATE || this == PCT_OF_COMPONENTS;
    }
}
