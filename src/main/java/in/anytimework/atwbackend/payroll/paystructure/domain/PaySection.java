package in.anytimework.atwbackend.payroll.paystructure.domain;

/**
 * The three sections of a Pay Structure, in screen and calculation order (plan §4.1):
 * <ul>
 *   <li>{@link #PAY_RATE_BREAKUP}: splits the pay rate; always inside it, % only, and the parts fit in 100%;</li>
 *   <li>{@link #BENEFITS}: inside the pay rate ("Included") or on top ("Not included");</li>
 *   <li>{@link #EXTRA_PAY}: paid when an event happens; always on top.</li>
 * </ul>
 * Stored as text in {@code pay_component.section} and {@code pay_structure_component.section}.
 */
public enum PaySection {

    PAY_RATE_BREAKUP("Pay Rate Breakup"),
    BENEFITS("Benefits"),
    EXTRA_PAY("Extra Pay");

    private final String label;

    PaySection(String label) {
        this.label = label;
    }

    /** The short section name used inside messages, e.g. {@code Pay Rate Breakup} (mockup {@code SECTION_INFO.short}). */
    public String label() {
        return label;
    }

    /**
     * The plain kind "+ Add" creates in this section: {@link ComponentKind#ALLOWANCE},
     * {@link ComponentKind#OTHER_BENEFIT} or {@link ComponentKind#OTHER_EXTRA_PAY} (mockup {@code PLAIN_KIND}).
     * Built-ins can never be added; only the seed creates them.
     *
     * <p>A {@code switch} rather than a constructor field on purpose: {@link ComponentKind}'s constants already
     * refer to {@code PaySection}'s, and two enums whose constants refer to each other at class-initialisation time
     * can see each other's constants as {@code null}.</p>
     */
    public ComponentKind plainKind() {
        return switch (this) {
            case PAY_RATE_BREAKUP -> ComponentKind.ALLOWANCE;
            case BENEFITS -> ComponentKind.OTHER_BENEFIT;
            case EXTRA_PAY -> ComponentKind.OTHER_EXTRA_PAY;
        };
    }
}
