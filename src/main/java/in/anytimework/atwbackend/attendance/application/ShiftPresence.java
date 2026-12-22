package in.anytimework.atwbackend.attendance.application;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;

/**
 * How many minutes of the scheduled shift a worker was present for (plan §18 AJ-8, spec §7.2's grace table). Payroll
 * pays a day by this figure's share of the shift ({@code PayrollIngestionRequest.Shift#share}), and the trial clock
 * counts the same paid time (plan §18 AL-8).
 *
 * <ul>
 *   <li>A check-in before the shift start, or within the grace after it, counts from the shift start. A later check-in
 *       counts from its own time (the same "after the grace" test that routes a late arrival at check-in).</li>
 *   <li>Leaving early counts to the actual check-out; nothing after the shift end counts here (only overtime pays
 *       time after the shift end).</li>
 *   <li>Times are read to the minute as the screens show them (9:16:40 is 9:16), so the result is whole minutes.</li>
 * </ul>
 *
 * <p>A night shift belongs to the date it starts: its end is on the next day when it is at or before its start.</p>
 */
final class ShiftPresence {

    private ShiftPresence() {
    }

    /**
     * The minutes present inside the shift that starts on {@code attendanceDate}; 0 when no minute falls inside it
     * (for example a check-in after the shift ended).
     *
     * @param graceMinutes the company's grace on {@code attendanceDate}
     * @param zone         the zone the shift times are in (the application clock's)
     */
    static long minutesInShift(Instant checkInAt, Instant checkOutAt, LocalDate attendanceDate, LocalTime shiftStart,
                               LocalTime shiftEnd, int graceMinutes, ZoneId zone) {
        Instant shiftStartAt = attendanceDate.atTime(shiftStart).atZone(zone).toInstant();
        Instant shiftEndAt = AttendanceService.scheduledEndDateTime(attendanceDate, shiftStart, shiftEnd)
                .atZone(zone).toInstant();
        boolean lateArrival = checkInAt.isAfter(shiftStartAt.plus(graceMinutes, ChronoUnit.MINUTES));
        Instant from = lateArrival ? checkInAt.truncatedTo(ChronoUnit.MINUTES) : shiftStartAt;
        Instant checkOut = checkOutAt.truncatedTo(ChronoUnit.MINUTES);
        Instant to = checkOut.isBefore(shiftEndAt) ? checkOut : shiftEndAt;
        return to.isAfter(from) ? Duration.between(from, to).toMinutes() : 0;
    }
}
