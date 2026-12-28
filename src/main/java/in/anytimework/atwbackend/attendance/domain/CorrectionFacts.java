package in.anytimework.atwbackend.attendance.domain;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * One side of a correction request (payroll redesign step 2a-2, plan §18 AS-45, AS-59): the day's facts before the
 * correction (the prior facts, kept on the request for the audit) or the facts it asks for (the corrected facts).
 *
 * <p>For prior facts, {@code status} is the day's status before the correction and {@code absent} says whether that
 * status is an absence ({@link #isAbsence}); {@code overtimeMinutes} is the overtime the day paid before. For corrected
 * facts, {@code status} is null on the request: the service works it out from the facts (an absence is excused when
 * leave covers the day, a week-off date becomes an unworked week-off, AS-52). {@code overtimeMinutes} is the approved
 * overtime a Manual overtime mode correction carries (null in Auto mode, where the times decide it, AS-50).</p>
 *
 * @param status          the day's status (prior facts), or null (corrected facts, until worked out)
 * @param checkInAt       the check-in; null for an absence or an unworked week-off
 * @param checkOutAt      the check-out; null for an absence or an unworked week-off
 * @param units           the Piece Rate units; null when they don't apply or are kept as they are
 * @param overtimeMinutes the overtime minutes (see above); null when they don't apply
 * @param absent          whether the day is (prior) or becomes (corrected) a day not worked
 */
public record CorrectionFacts(AttendanceStatus status, Instant checkInAt, Instant checkOutAt, BigDecimal units,
                              Integer overtimeMinutes, boolean absent) {

    /** The prior facts of a day in {@code status}: {@code absent} follows from the status ({@link #isAbsence}). */
    public static CorrectionFacts prior(AttendanceStatus status, Instant checkInAt, Instant checkOutAt,
                                        BigDecimal units, Integer overtimeMinutes) {
        return new CorrectionFacts(status, checkInAt, checkOutAt, units, overtimeMinutes, isAbsence(status));
    }

    /** Whether {@code status} is an absence, excused or not. An unworked week-off ({@code WEEK_OFF}) never is (AP-3). */
    public static boolean isAbsence(AttendanceStatus status) {
        return status == AttendanceStatus.ABSENT_EXCUSED || status == AttendanceStatus.ABSENT_UNEXCUSED;
    }
}
