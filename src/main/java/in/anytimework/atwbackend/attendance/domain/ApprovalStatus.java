package in.anytimework.atwbackend.attendance.domain;

/**
 * Whether one {@link Attendance} row needs, is awaiting, or has received a second admin's sign-off.
 * Named per the SHARED SCHEMA CONTRACT - see {@link Attendance}'s own class Javadoc. {@code NOT_REQUIRED}
 * is the DB default (an ordinary {@code ONLINE_PUNCH} row the daily-fact engine is confident in, never
 * touched by this module). {@code SELF_APPROVED} and {@code APPROVED} are deliberately distinct values,
 * not collapsed into one "resolved" state - see {@code ManualAttendanceService}'s own Javadoc on exactly
 * when each applies (whether a genuinely distinct eligible approver existed at creation time) - the two
 * cases must stay tellable apart in the data, not just in a transient decision.
 */
public enum ApprovalStatus {
    NOT_REQUIRED,
    PENDING_APPROVAL,
    APPROVED,
    SELF_APPROVED
}
