package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest;
import in.anytimework.atwbackend.vacancy.application.lookup.ShiftCalendar;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.function.ToIntFunction;

/**
 * When a shift takes its punches (payroll redesign step 1h-2; plan §18 AM-12, AN-1, AL-10, AO-Q1). Pure functions in
 * the clock's zone (Asia/Kolkata has no daylight saving, so every day is exactly 24 hours). A shift belongs to the date
 * it starts (MS §7.8); for the shift of date D:
 * <ul>
 *   <li><b>start(D)</b>: D at the shift start.</li>
 *   <li><b>end(D)</b>: the shift end, on the next day when the end is at or before the start (a shift whose end equals
 *       its start is a 24-hour shift): the one shift-end formula, {@link ShiftCalendar#shiftEnd}.</li>
 *   <li><b>Check-in window</b>: from start(D) less the earliest check-in hours (a Payroll Setting, AM-12) up to end(D),
 *       end(D) itself excluded (AN-1): a check-in at or after the shift end would earn no day pay (AM-3).</li>
 *   <li><b>Check-out closes</b>: the earlier of end(D) plus the forgotten check-out cut-off hours (a Payroll Setting,
 *       AL-10) and the opening of the next date's check-in window, never before end(D) (AO-Q1). A check-out at or after
 *       it is refused and the day is flagged as a forgotten check-out instead.</li>
 * </ul>
 */
final class ShiftWindow {

    private ShiftWindow() {
    }

    static Instant startAt(LocalDate date, LocalTime shiftStart, ZoneId zone) {
        return date.atTime(shiftStart).atZone(zone).toInstant();
    }

    static Instant endAt(LocalDate date, LocalTime shiftStart, LocalTime shiftEnd, ZoneId zone) {
        return ShiftCalendar.shiftEnd(date, shiftStart, shiftEnd).atZone(zone).toInstant();
    }

    static Instant opensAt(LocalDate date, LocalTime shiftStart, ZoneId zone, int earliestCheckInHours) {
        return startAt(date, shiftStart, zone).minus(earliestCheckInHours, ChronoUnit.HOURS);
    }

    /**
     * When the shift of {@code date} stops taking its check-out (plan §18 AL-10, AO-Q1): the earlier of its end plus
     * the cut-off and the opening of the next date's check-in window, never before its own end. So a check-in that
     * {@link #shiftDateFor} gives a later date always finds this day closed, unless this day's shift is still going
     * on (only when the shift and the next date's earliest check-in last over 24 hours, e.g. a 24-hour shift). The time
     * after the end is {@link PayrollIngestionRequest.Shift#checkOutWindow}, the one formula vacancy publish checks
     * overtime against too (AO-Q2). <em>Example:</em> 06:00 to 02:00 with a 4-hour cut-off and a 2-hour earliest
     * check-in: the shift of 1 Dec ends at 02:00 on 2 Dec and closes at 04:00, when the shift of 2 Dec starts taking
     * check-ins.
     *
     * @param cutOffHours                  the forgotten check-out cut-off in force on {@code date}
     * @param nextDateEarliestCheckInHours the earliest check-in in force on the next date (it opens that date's window)
     */
    static Instant checkOutClosesAt(LocalDate date, LocalTime shiftStart, LocalTime shiftEnd, ZoneId zone,
                                    int cutOffHours, int nextDateEarliestCheckInHours) {
        return endAt(date, shiftStart, shiftEnd, zone).plus(PayrollIngestionRequest.Shift.checkOutWindow(shiftStart,
                shiftEnd, cutOffHours, nextDateEarliestCheckInHours));
    }

    /**
     * The shift a check-in at {@code at} belongs to: the date D whose window (start(D) less the earliest check-in, up
     * to end(D)) holds it, or empty when no window does. Windows of consecutive days overlap only for very long shifts
     * (the shift plus the earliest check-in over 24 hours); then the next shift wins (AN-1), so the later dates are
     * tried first. A shift is at most 24 hours and the earliest check-in at most 12, so only the day before, the day of
     * and the day after the check-in can hold it.
     *
     * @param earliestCheckInHours the earliest check-in setting in force on a shift date
     */
    static Optional<LocalDate> shiftDateFor(Instant at, LocalTime shiftStart, LocalTime shiftEnd, ZoneId zone,
                                            ToIntFunction<LocalDate> earliestCheckInHours) {
        LocalDate day = at.atZone(zone).toLocalDate();
        for (LocalDate date = day.plusDays(1); !date.isBefore(day.minusDays(1)); date = date.minusDays(1)) {
            Instant opens = opensAt(date, shiftStart, zone, earliestCheckInHours.applyAsInt(date));
            Instant ends = endAt(date, shiftStart, shiftEnd, zone);
            if (!at.isBefore(opens) && at.isBefore(ends)) {
                return Optional.of(date);
            }
        }
        return Optional.empty();
    }

    /** When the next check-in window opens after {@code at} (for the refusal message). */
    static Instant nextOpening(Instant at, LocalTime shiftStart, ZoneId zone, ToIntFunction<LocalDate> earliestCheckInHours) {
        LocalDate date = nextOpeningShiftDate(at, shiftStart, zone, earliestCheckInHours);
        return opensAt(date, shiftStart, zone, earliestCheckInHours.applyAsInt(date));
    }

    /** The date of the shift whose check-in window opens next after {@code at} (its window may open the day before). */
    static LocalDate nextOpeningShiftDate(Instant at, LocalTime shiftStart, ZoneId zone,
                                          ToIntFunction<LocalDate> earliestCheckInHours) {
        LocalDate day = at.atZone(zone).toLocalDate();
        for (LocalDate date = day.minusDays(1); ; date = date.plusDays(1)) {
            if (opensAt(date, shiftStart, zone, earliestCheckInHours.applyAsInt(date)).isAfter(at)) {
                return date;
            }
        }
    }
}
