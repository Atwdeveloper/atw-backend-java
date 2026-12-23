package in.anytimework.atwbackend.vacancy.application.lookup;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Set;

/**
 * A vacancy's shift calendar: when a dated shift ends, which shift is an assignment's day 1, and which day is its first
 * working day. The one implementation of these rules (payroll redesign plan §18 AO-Q4), shared by the attendance module
 * (check-in, close-out, manual entry, payroll sweep) and the vacancy module (publish, direct assign, extension
 * conflicts), so every place that asks "on which day does this worker start?" gets the same answer.
 *
 * <p><b>A shift is named by the date it starts on</b>: the 22:00-06:00 shift of 1 Dec runs from 22:00 on 1 Dec to 06:00
 * on 2 Dec. Week-off days are shift dates too.</p>
 *
 * <p>Pure functions of their arguments; the caller passes the time zone (the application clock's). Not for the payroll
 * module: payroll must not depend on vacancy (vacancy already depends on payroll), so attendance works these dates out
 * and sends them to payroll.</p>
 */
public final class ShiftCalendar {

    private ShiftCalendar() {
    }

    /**
     * When the shift of {@code shiftDate} ends (MS §7.8): on the same date when the end time is after the start time,
     * otherwise on the next date, so an end equal to the start is a 24-hour shift. The one shift-end formula: the
     * check-in window, the close-out, the overtime start, the forgotten check-out pre-fill and day 1 all use it.
     */
    public static LocalDateTime shiftEnd(LocalDate shiftDate, LocalTime shiftStart, LocalTime shiftEnd) {
        LocalDate endsOn = shiftEnd.isAfter(shiftStart) ? shiftDate : shiftDate.plusDays(1);
        return endsOn.atTime(shiftEnd);
    }

    /**
     * Day 1 of an assignment (plan §18 AO-Q4): the first shift whose check-in window was still open when the worker
     * was accepted. A shift takes its check-in until it ends (AN-1), so day 1 is the date the worker was accepted on
     * (in {@code zone}), or the vacancy's start date when that is later - unless that shift had already ended when
     * they were accepted; then day 1 is the next date.
     *
     * <p><b>Never goes back</b>: day 1 is never dated before the acceptance date. A worker accepted at 01:00 on 2 Dec onto
     * a 22:00-06:00 shift starts with the shift of 2 Dec (at 22:00 that evening), not with the shift of 1 Dec that is
     * still running at 01:00. (So day 1 is also never before the vacancy's pay terms start: they start on the day it
     * was published, or for a vacancy published before the payroll redesign on its first day (V80), and no worker
     * is accepted before either.)</p>
     *
     * <p>Not limited to the vacancy's end date: when the worker was accepted after the last shift ended, day 1 is after
     * the end date, so the assignment has no employed day at all. Callers check for that.</p>
     *
     * @param acceptedAt       when the worker was accepted (the application's {@code respondedAt})
     * @param vacancyStartDate the vacancy's first shift date; {@code null} is read as "already started"
     */
    public static LocalDate firstEmployedDay(Instant acceptedAt, LocalDate vacancyStartDate, LocalTime shiftStart,
                                             LocalTime shiftEnd, ZoneId zone) {
        LocalDate acceptedOn = acceptedAt.atZone(zone).toLocalDate();
        LocalDate candidate = vacancyStartDate != null && vacancyStartDate.isAfter(acceptedOn) ? vacancyStartDate : acceptedOn;
        Instant candidateEndsAt = shiftEnd(candidate, shiftStart, shiftEnd).atZone(zone).toInstant();
        return acceptedAt.isBefore(candidateEndsAt) ? candidate : candidate.plusDays(1);
    }

    /**
     * The first date on or after {@code from} that is not a week-off day, or {@code null} when every day of the week is
     * a week-off. Checks at most 7 dates; the caller compares the result with the vacancy's end date.
     */
    public static LocalDate firstWorkingDayOnOrAfter(LocalDate from, Set<DayOfWeek> weekOffDays) {
        for (int i = 0; i < 7; i++) {
            LocalDate date = from.plusDays(i);
            if (!weekOffDays.contains(date.getDayOfWeek())) {
                return date;
            }
        }
        return null;
    }
}
