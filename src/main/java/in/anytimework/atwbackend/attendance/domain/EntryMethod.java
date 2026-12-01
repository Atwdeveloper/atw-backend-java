package in.anytimework.atwbackend.attendance.domain;

/**
 * How one {@link Attendance} row's check-in/check-out times were captured. Named per the SHARED SCHEMA
 * CONTRACT - see {@link Attendance}'s own class Javadoc.
 *
 * <p>{@code ONLINE_PUNCH} (the worker's own device, with GPS/face-verification) is this module's "never
 * overwrite" value - {@code ManualAttendanceService.markForgottenCheckout} explicitly preserves it rather
 * than replacing it with {@code MANUAL} just because an admin is now approving the missing check-out time
 * (the check-IN was still a real punch; only the check-out is a system-stamped stand-in). {@code MANUAL}
 * is stamped by {@code ManualAttendanceService.recordManualAttendance} unconditionally, even when
 * correcting a row that already existed - see that method's own Javadoc for why this is deliberately
 * asymmetric with {@code markForgottenCheckout}'s preservation rule. {@code SYSTEM_DERIVED} is reserved
 * for the concurrently-built online-punch/daily-fact engine (e.g. a day the engine itself marks
 * {@code ABSENT_UNEXCUSED} with no punch at all) - no code in this module ever writes it.
 */
public enum EntryMethod {
    ONLINE_PUNCH,
    MANUAL,
    SYSTEM_DERIVED
}
