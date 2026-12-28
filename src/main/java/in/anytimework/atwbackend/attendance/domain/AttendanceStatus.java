package in.anytimework.atwbackend.attendance.domain;

/**
 * The day-level FACT one {@link Attendance} row represents - present/absent/on-leave, or an unworked week-off, never a
 * half-day concept (the governing spec is explicit: one calendar day = one attendance record, full stop). The first four
 * are named and ordered exactly per the SHARED SCHEMA CONTRACT both concurrently-written attendance migrations
 * (V53/V54) were given identically - see {@link Attendance}'s own class Javadoc. {@link #WEEK_OFF} was appended by
 * payroll redesign step 1h-3 (plan §18 AP-3) with no DDL: the {@code status} column is a {@code VARCHAR(20)} with no
 * CHECK constraint.
 *
 * <p>{@code ABSENT_EXCUSED} vs {@code ABSENT_UNEXCUSED} is the distinction the 3-consecutive-absence
 * auto-exit rule depends on: an excused absence (covered by an applied, non-rejected leave - see {@code
 * attendance.application.LeaveApplicationService#hasApprovedOrPendingLeave}) never counts toward
 * auto-exit, regardless of whether it ends up paid or unpaid; only {@code ABSENT_UNEXCUSED} (truly
 * unannounced, no leave application on file) does. {@link #WEEK_OFF} is never an absence: the auto-exit run skips it
 * exactly like a week-off with no row ({@code attendance.application.AttendanceService#endIfAbsenceStreak}). This
 * module does not itself compute which value applies on a given day from raw punches (that derivation - the
 * "daily-fact engine" - is the concurrently-built online-punch side's job); it only READS/WRITES this field directly
 * for the rows its own manual-entry/forgotten-checkout/leave-decision flows touch.</p>
 */
public enum AttendanceStatus {
    PRESENT,
    ON_LEAVE_PAID,
    ABSENT_EXCUSED,
    ABSENT_UNEXCUSED,
    /**
     * A week-off day that has a record but was not worked: a rejected manual entry on a week-off date (plan §18 AP-3),
     * a correction of a worked week-off to absent (payroll redesign step 2a-2, AS-52), or the row a correction request
     * creates for a credited Salary week-off that had none (AS-53). Pays like a week-off with no record: a Salary paid
     * day off, nothing for other types; never an absence.
     */
    WEEK_OFF
}
