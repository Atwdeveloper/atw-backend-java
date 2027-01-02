package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.attendance.domain.ApprovalMode;
import in.anytimework.atwbackend.attendance.domain.ApprovalSubject;
import in.anytimework.atwbackend.attendance.domain.Attendance;
import in.anytimework.atwbackend.attendance.domain.AttendanceApproval;
import in.anytimework.atwbackend.attendance.domain.AttendanceRepository;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentSummary;

import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import in.anytimework.atwbackend.attendance.correction.application.AttendanceCorrectionService;

/**
 * The rules a day entered by hand must pass, with their messages: a manual entry's ({@link ManualAttendanceService},
 * where they were written for step 1h-2) and, since payroll redesign step 2a-2, a correction's of a credited day
 * ({@link AttendanceCorrectionService}): the corrected facts pass exactly the checks a first entry of the day would
 * (plan §18 AS-47), so the two can never drift apart. Each rule is one method; the caller decides the order (manual
 * entry's order is described on {@link ManualAttendanceService#recordManualAttendance}). The times themselves come from
 * {@link AttendanceService}, the one place a shift's windows and limits are worked out.
 *
 * <p>Not a bean: each service makes its own over the beans it already has, so neither's constructor changes. It keeps
 * no state of its own.</p>
 */
public final class ManualEntryRules {

    private final AttendanceService attendanceService;
    private final AttendanceRepository attendances;

    public ManualEntryRules(AttendanceService attendanceService, AttendanceRepository attendances) {
        this.attendanceService = attendanceService;
        this.attendances = attendances;
    }

    /** No time still to come: refused with a {@link ValidationException} (400), like the request's own checks. */
    public static void requireNotInTheFuture(Instant checkInAt, Instant checkOutAt, Instant now) {
        if (checkInAt.isAfter(now) || (checkOutAt != null && checkOutAt.isAfter(now))) {
            throw new ValidationException("Attendance can't be recorded for a time still to come.");
        }
    }

    /**
     * Nobody works after the ending: e.g. an auto-exit recorded just after midnight ends the assignment before that
     * day's shift (plan §18 AO-18).
     */
    public void requireCheckInBeforeTheEnding(VacancyAssignmentSummary summary, Instant checkInAt) {
        Instant endedAt = summary.assignmentEndedAt();
        if (endedAt != null && !checkInAt.isBefore(endedAt)) {
            throw new BusinessRuleException("The assignment ended at " + attendanceService.timeText(endedAt)
                    + ", so a check-in at " + attendanceService.timeText(checkInAt) + " can't be recorded: attendance "
                    + "must start before the ending.");
        }
    }

    /**
     * Nobody works before they were accepted (plan §18 AO-Q4): day 1 can be the acceptance date itself, so the date
     * check still lets in a check-in from earlier that day. Read to the minute, as the app shows both times: a check-in
     * typed as 17:30 for an acceptance at 17:30:40 is not "before" it.
     */
    public void requireCheckInAfterTheAcceptance(VacancyAssignmentSummary summary, Instant checkInAt) {
        Instant acceptedAt = summary.assignmentStartedAt();
        if (checkInAt.isBefore(acceptedAt.truncatedTo(ChronoUnit.MINUTES))) {
            throw new BusinessRuleException("The worker was accepted at " + attendanceService.timeText(acceptedAt)
                    + ", so a check-in at " + attendanceService.timeText(checkInAt) + " can't be recorded: attendance "
                    + "must start after the acceptance.");
        }
    }

    /** The check-in inside the check-in window of the shift of {@code date} (AN-1, the window a punch uses). */
    public void requireCheckInInsideTheWindow(VacancyAssignmentSummary summary, LocalDate date, Instant checkInAt) {
        if (!attendanceService.inCheckInWindow(summary, date, checkInAt)) {
            throw new BusinessRuleException("The check-in must be inside the check-in window of the shift of "
                    + AttendanceService.DATE.format(date) + " ("
                    + attendanceService.checkInWindowText(summary, date) + ").");
        }
    }

    /**
     * A punch can't check out once the day's check-out has closed (AL-10, AO-Q1), so neither can an entry: no more
     * overtime by hand than by face, and a mistyped next-morning check-out isn't recorded as a night of overtime (plan
     * §18 AO-15). The shift end itself is always allowed: a day that closes AT its shift end (a 24-hour shift, or a long
     * one whose next check-in opens by then) still takes its full shift by hand, as a forgotten check-out pre-filled
     * there would. An ended assignment's cap can come first: the limit that binds is named (plan §18 AO-Q3).
     */
    public void requireCheckOutWhileTaken(VacancyAssignmentSummary summary, LocalDate date, Instant checkOutAt) {
        Instant closesAt = attendanceService.checkOutClosesAt(date, summary);
        Instant shiftEnd = attendanceService.shiftEndAt(date, summary);
        if (checkOutAt.isAfter(shiftEnd) && !checkOutAt.isBefore(closesAt)) {
            requireCheckOutByTheEnding(date, checkOutAt, summary);
            throw new BusinessRuleException(closesAt.equals(shiftEnd)
                    ? "The check-out can be at most the shift end (" + attendanceService.timeText(shiftEnd)
                            + "): the shift of " + AttendanceService.DATE.format(date)
                            + " stops taking check-outs at its end, the same limit a punch has."
                    : "The check-out must be before the shift of " + AttendanceService.DATE.format(date)
                            + " stops taking check-outs (" + attendanceService.timeText(closesAt)
                            + "), the same limit a punch has.");
        }
    }

    /**
     * Once the assignment has ended, an entered check-out can't be after its ending cap ({@link AttendanceService#endingCap},
     * plan §18 AO-Q3 - the punch takes none at all): the moment it ended, or the day's shift end when an extension clash
     * ended it earlier (the worker keeps the old end date and finishes that shift).
     */
    public void requireCheckOutByTheEnding(LocalDate date, Instant checkOutAt, VacancyAssignmentSummary summary) {
        Instant cap = attendanceService.endingCap(date, summary);
        if (cap == null || !checkOutAt.isAfter(cap)) {
            return;
        }
        Instant endedAt = summary.assignmentEndedAt();
        String endedText = "The assignment ended at " + attendanceService.timeText(endedAt);
        throw new BusinessRuleException(cap.equals(endedAt)
                ? endedText + ", so a check-out at " + attendanceService.timeText(checkOutAt)
                        + " can't be recorded: attendance must end by the ending."
                : endedText + " (an extension clash), so this day's check-out can be at most its shift end ("
                        + attendanceService.timeText(cap) + "); a check-out at " + attendanceService.timeText(checkOutAt)
                        + " can't be recorded.");
    }

    /**
     * A day that was a forgotten check-out ({@link Attendance#isCheckOutPrefilled}) stays capped where the flag
     * pre-filled it (TR-ATT-31, MS §7.5, plan §18 AO-Q3): the shift end, or the ending when that came earlier. It is
     * never left open again: only a rejected entry leaves a flagged day without a check-out, and opening it again would
     * let a later punch record overtime past the shift end. Nothing for any other day.
     *
     * @param checkOutAt the check-out the day would get; {@code null} keeps the one on file (none, after a rejection)
     */
    public void requireWithinForgottenCheckoutLimit(Attendance attendance, Instant checkOutAt,
                                             VacancyAssignmentSummary summary) {
        if (!attendance.isCheckOutPrefilled()) {
            return;
        }
        ForgottenCheckoutLimit limit = attendanceService.forgottenCheckoutLimit(attendance.getAttendanceDate(), summary);
        if (checkOutAt == null && attendance.getCheckOutAt() == null) {
            throw new BusinessRuleException("This day was a forgotten check-out, so it can't be left open again; "
                    + "enter its check-out time too (no later than " + limit.label() + ", "
                    + attendanceService.timeText(limit.at()) + ").");
        }
        if (checkOutAt != null && checkOutAt.isAfter(limit.at())) {
            throw new BusinessRuleException("This day was a forgotten check-out, so its check-out can't be later than "
                    + limit.label() + " (" + attendanceService.timeText(limit.at()) + ").");
        }
    }

    /**
     * An entry without a check-out leaves the worker checked in: only on one day, only while it takes a check-out, and
     * never once the assignment has ended (plan §18 AO-Q3: it takes no more check-outs, so the day would never close).
     */
    void requireCanStayOpen(UUID vacancyApplicationId, LocalDate date, VacancyAssignmentSummary summary, Instant now) {
        Instant endedAt = summary.assignmentEndedAt();
        if (endedAt != null) {
            throw new BusinessRuleException("The assignment ended at " + attendanceService.timeText(endedAt)
                    + ", so this day can't be left open; enter its check-out time too.");
        }
        if (attendances.existsOpenCheckInOnOtherDate(vacancyApplicationId, date)) {
            throw new BusinessRuleException("The worker is still checked in on another day; record that day's check-out "
                    + "first, or enter this day's check-out time.");
        }
        Instant closesAt = attendanceService.checkOutClosesAt(date, summary);
        if (!now.isBefore(closesAt)) {
            throw new BusinessRuleException("The shift of " + AttendanceService.DATE.format(date)
                    + " no longer takes a check-out (it closed at " + attendanceService.timeText(closesAt)
                    + "); enter the check-out time too.");
        }
    }

    /**
     * Whether two times are the same as the app shows them, to the minute: a face-verified punch sent back that way is
     * that same punch, and is kept to the second (plan §18 AO-17, AS-46). False when either is missing.
     */
    public static boolean sameMinute(Instant first, Instant second) {
        return first != null && second != null
                && first.truncatedTo(ChronoUnit.MINUTES).equals(second.truncatedTo(ChronoUnit.MINUTES));
    }

    /**
     * Whether a day worked on {@code date} needs a {@code WEEK_OFF_WORK} request opened (AO-5): the date is one of the
     * vacancy's week-off days, the company's week-off work mode on it is Manual, and the day has no week-off decision
     * yet (an existing one, open or decided, is kept: AS-16). A manual entry and a correction that makes a week-off
     * worked (plan §18 AS-51) ask it the same way.
     *
     * @param current the day's current decisions
     */
    public static boolean opensWeekOffWork(VacancyAssignmentSummary summary, LocalDate date,
                                           AttendanceSettingView settings,
                                    List<AttendanceApproval> current) {
        return summary.weekOffDays().contains(date.getDayOfWeek())
                && settings.weekOffWorkApprovalMode() == ApprovalMode.MANUAL
                && AttendanceApprovals.currentOf(current, ApprovalSubject.WEEK_OFF_WORK).isEmpty();
    }
}
