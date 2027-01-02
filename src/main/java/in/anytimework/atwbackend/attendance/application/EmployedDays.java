package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentSummary;
import in.anytimework.atwbackend.vacancy.domain.AssignmentEndedReason;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Optional;
import in.anytimework.atwbackend.attendance.leave.application.LeaveApplicationService;

/**
 * Which dates an assignment employs its worker on: the days payroll walks (step 1h-2, plan §18 AO-18, AO-Q4). Day 1
 * ({@link VacancyAssignmentSummary#firstEmployedDay}) to the vacancy's end date, never after the assignment ended, and
 * none at all for an application never accepted or an assignment that ended as a day-1 no-show (it earns nothing,
 * AI-4).
 *
 * <p>One rule, two users: check-in and manual entry refuse any other date
 * ({@code AttendanceService#requireEmployedOn}, with this class's reason as the message), and a leave approval draws no
 * Earned Leave for one ({@code LeaveApplicationService}, step 1h-4 review: there is no working day to fill).</p>
 */
public final class EmployedDays {

    private static final DateTimeFormatter TIME_ON_DATE =
            DateTimeFormatter.ofPattern("HH:mm 'on' d MMM yyyy", Locale.ENGLISH);

    private EmployedDays() {
    }

    /**
     * Why {@code date} isn't one of {@code assignment}'s employed days, in words a refusal can show; empty when it is
     * one. When a date is before day 1 only because the worker was accepted after that shift (not because the vacancy
     * starts later), the reason says so; when the worker was accepted after the vacancy's last shift ended, the
     * assignment has no working day at all and every date gets that reason.
     *
     * @param zone the business zone dates are read in (the clock's)
     */
    public static Optional<String> notEmployedReason(VacancyAssignmentSummary assignment, LocalDate date, ZoneId zone) {
        Instant endedAt = assignment.assignmentEndedAt();
        if (!assignment.active() && endedAt == null) {
            return Optional.of("This application was never accepted, so it has no working days to record.");
        }
        LocalDate endedOn = endedAt == null ? null : endedAt.atZone(zone).toLocalDate();
        if (assignment.assignmentEndedReason() == AssignmentEndedReason.DAY1_NO_SHOW) {
            return Optional.of("This assignment ended as a day-1 no-show on " + AttendanceService.DATE.format(endedOn)
                    + ", so payroll pays none of its days; no day can be recorded for it.");
        }
        LocalDate first = assignment.firstEmployedDay(zone);
        LocalDate last = assignment.vacancyEndDate();
        if (last != null && first.isAfter(last)) {
            return Optional.of("This assignment has no working days: the worker was accepted at "
                    + timeText(assignment.assignmentStartedAt(), zone) + ", too late for the vacancy's last shift ("
                    + AttendanceService.DATE.format(last) + ").");
        }
        if (date.isBefore(first) || (last != null && date.isAfter(last))) {
            // Before day 1 but not before the vacancy's start: the acceptance came too late for that shift - say so.
            LocalDate vacancyStart = assignment.vacancyStartDate();
            boolean acceptedTooLate = date.isBefore(first) && (vacancyStart == null || !date.isBefore(vacancyStart));
            String reason = acceptedTooLate
                    ? ": the worker was accepted at " + timeText(assignment.assignmentStartedAt(), zone)
                    + ", too late for that shift."
                    : ".";
            return Optional.of("The shift of " + AttendanceService.DATE.format(date)
                    + " is outside this assignment's working days (" + AttendanceService.DATE.format(first)
                    + (last != null ? " to " + AttendanceService.DATE.format(last) : " onwards") + ")" + reason);
        }
        if (endedOn != null && date.isAfter(endedOn)) {
            return Optional.of("The assignment ended on " + AttendanceService.DATE.format(endedOn)
                    + ", so the shift of " + AttendanceService.DATE.format(date)
                    + " can't be recorded: payroll pays no day after the ending.");
        }
        return Optional.empty();
    }

    private static String timeText(Instant instant, ZoneId zone) {
        return TIME_ON_DATE.format(instant.atZone(zone));
    }
}
