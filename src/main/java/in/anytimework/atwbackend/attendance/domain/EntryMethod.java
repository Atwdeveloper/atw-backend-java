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
 *
 * <p>An approved correction of a credited day ({@code AttendanceCorrectionService}, payroll redesign step 2a-2, plan
 * §18 AS-60) stamps {@code MANUAL} when it changes a time, also on an {@code ONLINE_PUNCH} row whose face-verified
 * check-in it keeps (AS-46 never changes a face punch). A correction that changes only the units or the overtime
 * minutes keeps the entry method.</p>
 */
public enum EntryMethod {
    ONLINE_PUNCH,
    MANUAL,
    SYSTEM_DERIVED
}
