package in.anytimework.atwbackend.attendance.correction.application;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * What a correction of a credited day asks for (payroll redesign step 2a-2, plan §18 AS-45): a worked day's check-in and
 * check-out, a Piece Rate day's units and, in Manual overtime mode, the overtime minutes; or "absent" (no times, units
 * or minutes). {@link AttendanceCorrectionService} checks it against the day (AS-46 to AS-50) with its own messages.
 *
 * @param checkInAt       the corrected check-in; required for a worked day, left out ({@code null}) for absent. A
 *                        face-verified check-in can't change: send it as the app shows it, to the minute, to keep it
 *                        (AS-46)
 * @param checkOutAt      the corrected check-out, after the check-in; the same rules as {@code checkInAt}
 * @param unitsCompleted  Piece Rate only: the corrected units (0 or more, at most 2 decimals); {@code null} keeps the
 *                        day's approved units
 * @param overtimeMinutes Manual overtime mode only: the approved overtime minutes of the corrected day ({@code null}
 *                        means 0); left out in Auto mode, where the times decide them (AS-50)
 * @param absent          whether the day becomes a day not worked: an absence, or an unworked week-off on a week-off
 *                        date (AS-52)
 * @param reason          why the day is corrected (1 to 500 characters once spaces at either end are removed); the
 *                        request, the audit rows and the pay slip keep it
 */
public record CorrectionCommand(Instant checkInAt, Instant checkOutAt, BigDecimal unitsCompleted,
                                Integer overtimeMinutes, boolean absent, String reason) {
}
