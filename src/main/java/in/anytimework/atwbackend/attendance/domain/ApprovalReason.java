package in.anytimework.atwbackend.attendance.domain;

/**
 * WHY one {@link Attendance} row needs approval. Named per the SHARED SCHEMA CONTRACT - see
 * {@link Attendance}'s own class Javadoc. {@code MANUAL_ENTRY} and {@code FORGOTTEN_CHECKOUT} are the
 * two values this module's own {@code ManualAttendanceService} writes - see that class's Javadoc for the
 * materially different rules each one carries (a forgotten-checkout row can never be edited to a time
 * later than the vacancy's scheduled shift-end; an ordinary manual entry carries no such ceiling).
 * {@code LATE_ARRIVAL_MANUAL_MODE}/{@code OVERTIME_MANUAL_MODE}/{@code WEEK_OFF_WORK_MANUAL_MODE} are
 * seeded now as forward-looking placeholders (same "define the name now, wire the caller later"
 * precedent as {@code vacancy.domain.AssignmentEndedReason}) for the concurrently-built online-punch/
 * daily-fact engine's own company-configurable "auto vs. manual approval" switches for late arrival,
 * overtime, and week-off work - this module never writes any of those three values.
 */
public enum ApprovalReason {
    MANUAL_ENTRY,
    FORGOTTEN_CHECKOUT,
    LATE_ARRIVAL_MANUAL_MODE,
    OVERTIME_MANUAL_MODE,
    WEEK_OFF_WORK_MANUAL_MODE
}
