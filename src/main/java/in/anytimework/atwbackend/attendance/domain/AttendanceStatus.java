package in.anytimework.atwbackend.attendance.domain;

/**
 * The day-level FACT one {@link Attendance} row represents - present/absent/on-leave, never a half-day
 * concept (the governing spec is explicit: one calendar day = one attendance record, full stop). Named
 * and ordered exactly per the SHARED SCHEMA CONTRACT both concurrently-written attendance migrations
 * (V53/V54) were given identically - see {@link Attendance}'s own class Javadoc.
 *
 * <p>{@code ABSENT_EXCUSED} vs {@code ABSENT_UNEXCUSED} is the distinction the 3-consecutive-absence
 * auto-exit rule depends on: an excused absence (covered by an applied, non-rejected leave - see {@code
 * attendance.application.LeaveApplicationService#hasApprovedOrPendingLeave}) never counts toward
 * auto-exit, regardless of whether it ends up paid or unpaid; only {@code ABSENT_UNEXCUSED} (truly
 * unannounced, no leave application on file) does. This module does not itself compute which of the four
 * values applies on a given day from raw punches (that derivation - the "daily-fact engine" - is the
 * concurrently-built online-punch side's job); it only READS/WRITES this field directly for the rows its
 * own manual-entry/forgotten-checkout/leave-decision flows touch.</p>
 */
public enum AttendanceStatus {
    PRESENT,
    ON_LEAVE_PAID,
    ABSENT_EXCUSED,
    ABSENT_UNEXCUSED
}
