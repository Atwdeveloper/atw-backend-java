package in.anytimework.atwbackend.payroll.paystructure.domain;

/**
 * What an Extra Pay item is paid for (mockup {@code EVENTS}, rules §1.6). A built-in Extra Pay has a fixed event
 * ({@link ComponentKind#fixedEvent()}); an Other Extra Pay picks one of the {@link #pickable()} events under
 * "Paid when" (stored in {@code pay_structure_component.paid_when}).
 */
public enum PayEvent {

    EVERY_SHIFT("Every worked shift", "shift", true),
    NIGHT_SHIFT("Night shift", "night shift", true),
    WEEK_OFF_WORKED("Week-off worked", "week-off day", true),
    FESTIVAL_WORKED("Festival worked", "festival day", true),
    OVERTIME_HOURS("Approved overtime hours", "overtime hour", false),
    LATE_CANCELLATION("Company cancels a booked day late", "cancelled worker-day", false);

    private final String label;
    private final String unit;
    private final boolean pickable;

    PayEvent(String label, String unit, boolean pickable) {
        this.label = label;
        this.unit = unit;
        this.pickable = pickable;
    }

    /** The label shown under "Paid when", e.g. {@code Approved overtime hours}. */
    public String label() {
        return label;
    }

    /** What one payment is "per", e.g. {@code week-off day} in "₹933.35 per week-off day". */
    public String unit() {
        return unit;
    }

    /**
     * Whether an Other Extra Pay may pick this event (mockup {@code PAID_WHEN}): the first four. Overtime hours and
     * late cancellations belong to their built-ins only (plan §11 rule 2).
     */
    public boolean pickable() {
        return pickable;
    }
}
