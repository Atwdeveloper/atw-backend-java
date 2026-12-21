package in.anytimework.atwbackend.payroll.paystructure.domain;

/**
 * What a Pay Structure component is (plan §9.2, in the plan's order). Nine kinds are built-ins: the seed creates
 * one of each per structure (Piece Rate has no Overtime Pay), they can't be added or deleted, and their rules are
 * fixed by the kind. The three plain kinds ({@link #ALLOWANCE}, {@link #OTHER_BENEFIT}, {@link #OTHER_EXTRA_PAY})
 * are what "+ Add" creates, as many as the admin wants.
 *
 * <p>Stored as text in {@code pay_component.component_kind} (the identity) and copied onto every version row. The
 * database CHECK {@code chk_pay_component_kind_section} lists the same kind-per-section pairs as {@link #section()},
 * and {@code chk_pay_component_built_in} the same built-in flag as {@link #builtIn()}.</p>
 */
public enum ComponentKind {

    BASIC_PAY("Basic Pay", PaySection.PAY_RATE_BREAKUP, true, null, 0),
    BALANCE_OF_PAY_RATE("Balance of Pay Rate", PaySection.PAY_RATE_BREAKUP, true, null, 1),
    ALLOWANCE("Allowance", PaySection.PAY_RATE_BREAKUP, false, null, -1),
    STATUTORY_BONUS("Statutory Bonus", PaySection.BENEFITS, true, null, 2),
    EARNED_LEAVE("Earned Leave", PaySection.BENEFITS, true, null, 3),
    OTHER_BENEFIT("Other Benefit", PaySection.BENEFITS, false, null, -1),
    OVERTIME_PAY("Overtime Pay", PaySection.EXTRA_PAY, true, PayEvent.OVERTIME_HOURS, 4),
    NIGHT_ALLOWANCE("Night Allowance", PaySection.EXTRA_PAY, true, PayEvent.NIGHT_SHIFT, 5),
    WEEK_OFF_WORK_PAY("Week-off Work Pay", PaySection.EXTRA_PAY, true, PayEvent.WEEK_OFF_WORKED, 6),
    FESTIVAL_PAY("Festival Pay", PaySection.EXTRA_PAY, true, PayEvent.FESTIVAL_WORKED, 7),
    CANCELLATION_COMPENSATION("Cancellation Compensation", PaySection.EXTRA_PAY, true, PayEvent.LATE_CANCELLATION, 8),
    OTHER_EXTRA_PAY("Other Extra Pay", PaySection.EXTRA_PAY, false, null, -1);

    private final String label;
    private final PaySection section;
    private final boolean builtIn;
    private final PayEvent fixedEvent;
    private final int builtInOrder;

    ComponentKind(String label, PaySection section, boolean builtIn, PayEvent fixedEvent, int builtInOrder) {
        this.label = label;
        this.section = section;
        this.builtIn = builtIn;
        this.fixedEvent = fixedEvent;
        this.builtInOrder = builtInOrder;
    }

    /** The kind's label, e.g. {@code Week-off Work Pay}. A component's own name is separate and can be changed. */
    public String label() {
        return label;
    }

    /** The section this kind always lives in. */
    public PaySection section() {
        return section;
    }

    /** Whether this is one of the nine built-ins (created by the seed, never by "+ Add"). */
    public boolean builtIn() {
        return builtIn;
    }

    /**
     * The event a built-in Extra Pay is paid for (e.g. Overtime Pay per approved overtime hour); {@code null} for
     * every other kind. An Other Extra Pay's event is its own {@code paidWhen}.
     */
    public PayEvent fixedEvent() {
        return fixedEvent;
    }

    /**
     * This built-in's place in the mockup's {@code BUILT_IN} list (rules §1.4), counted from 0: Basic Pay, Balance
     * of Pay Rate, Statutory Bonus, Earned Leave, Overtime Pay, Night Allowance, Week-off Work Pay, Festival Pay,
     * Cancellation Compensation. The checker lists built-in problems in this order. {@code -1} for a plain kind.
     */
    public int builtInOrder() {
        return builtInOrder;
    }

    /**
     * Whether a component of this kind has a calculation method (and so a value). Only the Balance of Pay Rate and
     * Cancellation Compensation have none; the database CHECK {@code chk_pay_structure_component_method_presence}
     * says the same.
     */
    public boolean hasMethod() {
        return this != BALANCE_OF_PAY_RATE && this != CANCELLATION_COMPENSATION;
    }

    /** Whether a structure of this type can hold this kind: Piece Rate never has Overtime Pay (plan §4.1, spec §3.6). */
    public boolean availableFor(PayStructureType type) {
        return !(this == OVERTIME_PAY && type == PayStructureType.PIECE_RATE);
    }
}
