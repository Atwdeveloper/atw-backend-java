package in.anytimework.atwbackend.attendance.correction.application;

import in.anytimework.atwbackend.attendance.application.AttendanceApprovals;
import in.anytimework.atwbackend.attendance.application.AttendanceDayCreditor;
import in.anytimework.atwbackend.attendance.application.AttendanceDayCreditor.AssignmentPayContext;
import in.anytimework.atwbackend.attendance.application.AttendanceService;
import in.anytimework.atwbackend.attendance.application.AttendanceSettingService;
import in.anytimework.atwbackend.attendance.application.AttendanceSettingView;
import in.anytimework.atwbackend.attendance.application.CreditedDayLock;
import in.anytimework.atwbackend.attendance.application.ManualEntryRules;
import in.anytimework.atwbackend.attendance.application.UnitsLimits;
import in.anytimework.atwbackend.attendance.domain.ApprovalMode;
import in.anytimework.atwbackend.attendance.domain.Attendance;
import in.anytimework.atwbackend.attendance.domain.AttendanceApproval;
import in.anytimework.atwbackend.attendance.domain.AttendanceStatus;
import in.anytimework.atwbackend.attendance.domain.CorrectionFacts;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentSummary;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.UUID;

import static in.anytimework.atwbackend.attendance.correction.application.CorrectionTexts.MAX_REASON;
import static in.anytimework.atwbackend.attendance.correction.application.CorrectionTexts.dateText;
import static in.anytimework.atwbackend.attendance.correction.application.CorrectionTexts.orZero;
import static in.anytimework.atwbackend.attendance.correction.application.CorrectionTexts.requestLabel;

/**
 * The day an attendance correction is about and the checks a correction passes against it (plan §18 AS-45 to
 * AS-53): the day as read ({@link DayState}), the correction as the maker asks for it or as a pending request stores
 * it ({@link Wanted}), and the checks that work out what the day becomes ({@link Facts}), in the order the
 * service's Javadoc lists its refusals; also the credited-day check and the Piece Rate units a day's decisions pay.
 *
 * <p>Split out of {@link AttendanceCorrectionService} as a pure move (plan {@code docs/payroll-redesign-plan.md} §18
 * BC-10). Not a bean: the service builds it over the beans it already has, so its constructor doesn't change. It
 * writes nothing and keeps no state between calls. The refusal texts stay on the service.</p>
 */
final class CorrectionFactsCheck {

    /**
     * The attendance id a preview hands payroll for a credited Salary week-off that has no row yet (AS-53: only the
     * submit creates it). Payroll's preview doesn't read it, and its fingerprint leaves it out.
     */
    private static final UUID NO_ROW_YET = new UUID(0L, 0L);

    private final AttendanceSettingService settingService;
    private final AttendanceApprovals approvals;
    private final AttendanceService attendanceService;
    private final AttendanceDayCreditor creditor;
    private final CreditedDayLock creditedDayLock;
    private final Clock clock;
    /** A first entry's checks and texts, shared with manual entry (AS-47). */
    private final ManualEntryRules rules;

    CorrectionFactsCheck(AttendanceSettingService settingService, AttendanceApprovals approvals,
                         AttendanceService attendanceService, AttendanceDayCreditor creditor,
                         CreditedDayLock creditedDayLock, ManualEntryRules rules, Clock clock) {
        this.settingService = settingService;
        this.approvals = approvals;
        this.attendanceService = attendanceService;
        this.creditor = creditor;
        this.creditedDayLock = creditedDayLock;
        this.rules = rules;
        this.clock = clock;
    }

    /**
     * The day a correction is about, as read (under the locks for a submit or an approval).
     *
     * @param row          the day's row; for the preview of a credited Salary week-off with no row, an unsaved
     *                     {@code WEEK_OFF} row standing for it (AS-53)
     * @param attendanceId the row's id ({@link #NO_ROW_YET} for that unsaved row)
     * @param current      the day's current decisions
     */
    record DayState(VacancyAssignmentSummary assignment, AssignmentPayContext ctx,
                    AttendanceSettingView settings, Attendance row, UUID attendanceId,
                    List<AttendanceApproval> current) {

        LocalDate date() {
            return row.getAttendanceDate();
        }
    }

    DayState dayState(AssignmentPayContext ctx, LocalDate date, Attendance row) {
        VacancyAssignmentSummary assignment = ctx.assignment();
        AttendanceSettingView settings = settingService.getEffective(assignment.companyId(), date);
        if (row != null) {
            return new DayState(assignment, ctx, settings, row, row.getId(), approvals.current(row.getId()));
        }
        if (ctx.salary() && ctx.dayOff(date)) {
            Attendance unworkedWeekOff = new Attendance(assignment.vacancyApplicationId(), date, AttendanceStatus.WEEK_OFF);
            return new DayState(assignment, ctx, settings, unworkedWeekOff, NO_ROW_YET, List.of());
        }
        // Not reached in practice: only a Salary week-off is credited without a row (a paid day off).
        throw new BusinessRuleException(dateText(date) + " has no attendance record, so there is nothing to correct.");
    }

    /** A correction as asked for: the times to the microsecond (as stored), the reason without its outer spaces. */
    record Wanted(boolean absent, Instant checkInAt, Instant checkOutAt, BigDecimal units,
                  Integer overtimeMinutes, String reason) {
    }

    /** The maker's command, after the checks Bean Validation makes at the controller (made here too). */
    static Wanted wanted(CorrectionCommand command) {
        Objects.requireNonNull(command, "command");
        String reason = command.reason() == null ? "" : command.reason().strip();
        if (reason.isEmpty() || reason.length() > MAX_REASON) {
            throw new ValidationException(AttendanceCorrectionService.INVALID_REASON);
        }
        if (command.unitsCompleted() != null && command.unitsCompleted().signum() < 0) {
            throw new ValidationException("unitsCompleted cannot be negative.");
        }
        if (command.overtimeMinutes() != null && command.overtimeMinutes() < 0) {
            throw new ValidationException("overtimeMinutes cannot be negative.");
        }
        return new Wanted(command.absent(), micros(command.checkInAt()), micros(command.checkOutAt()),
                command.unitsCompleted(), command.overtimeMinutes(), reason);
    }

    /** A pending request's stored facts, checked again at the checker's preview and at the approval. */
    static Wanted stored(AttendanceApproval request) {
        CorrectionFacts facts = request.correctedFacts();
        return new Wanted(facts.absent(), facts.checkInAt(), facts.checkOutAt(), facts.units(),
                facts.overtimeMinutes(), request.getRequestReason());
    }

    /**
     * A correction checked against the day and worked out: what the day becomes.
     *
     * @param status           PRESENT for a worked day; for a day not worked, WEEK_OFF on a week-off date, else an
     *                         absence (excused when leave covers the day, AS-52)
     * @param recordedOvertime the overtime minutes the corrected times record, by the check-out rule (AS-50)
     * @param overtimeManual   whether the company's overtime mode on the date is Manual
     * @param approvedOvertime Manual mode: the overtime minutes the correction approves (left out: 0)
     * @param units            the units as sent; {@code null} keeps the day's approved units
     * @param unitsChange      whether those units differ from the units the day pays now
     * @param opensWeekOffWork whether the correction makes a week-off worked that needs a WEEK_OFF_WORK decision
     *                         (Manual mode and none yet, AS-51)
     */
    record Facts(boolean absent, AttendanceStatus status, Instant checkInAt, Instant checkOutAt,
                 Integer recordedOvertime, boolean overtimeManual, int approvedOvertime, BigDecimal units,
                 boolean unitsChange, boolean opensWeekOffWork, String reason) {

        /** The facts the request keeps (V84): the times, the units as sent, Manual mode's approved minutes. */
        CorrectionFacts requested() {
            if (absent) {
                return new CorrectionFacts(null, null, null, null, null, true);
            }
            return new CorrectionFacts(null, checkInAt, checkOutAt, units, overtimeManual ? approvedOvertime : null,
                    false);
        }
    }

    /**
     * Checks {@code wanted} against the day, refusals 5 to 11 of the brief in order, and works out what the day
     * becomes. {@code firstSubmit} (the maker's preview and submit) adds a first entry's checks (AS-47) and the
     * nothing-changes refusal (AS-48); the checker's preview and the approval check the stored request again without
     * them (its facts passed them at the submit).
     */
    Facts check(DayState day, Wanted wanted, boolean firstSubmit, Instant now) {
        Attendance row = day.row();
        LocalDate date = day.date();
        VacancyAssignmentSummary assignment = day.assignment();
        // 5. A paid leave day belongs to the leave flow (AS-45).
        if (row.getStatus() == AttendanceStatus.ON_LEAVE_PAID) {
            throw new BusinessRuleException(dateText(date) + " is a paid leave day; change it through the leave "
                    + "application, not a correction.");
        }

        // 6. The facts' shape (AS-45, AS-50).
        boolean absent = wanted.absent();
        if (absent) {
            if (wanted.checkInAt() != null || wanted.checkOutAt() != null || wanted.units() != null
                    || wanted.overtimeMinutes() != null) {
                throw new BusinessRuleException(AttendanceCorrectionService.ABSENT_CARRIES_NOTHING);
            }
        } else if (wanted.checkInAt() == null || wanted.checkOutAt() == null) {
            throw new BusinessRuleException(AttendanceCorrectionService.BOTH_TIMES);
        }
        // AS-46: a time sent as the app shows the day's own (to the minute) is that time, kept to the second.
        Instant checkIn = absent ? null : keepIfSameMinute(wanted.checkInAt(), row.getCheckInAt());
        Instant checkOut = absent ? null : keepIfSameMinute(wanted.checkOutAt(), row.getCheckOutAt());
        if (!absent && !checkOut.isAfter(checkIn)) {
            throw new BusinessRuleException(AttendanceCorrectionService.CHECK_OUT_AFTER_CHECK_IN);
        }
        if (wanted.units() != null && !day.ctx().pieceRate()) {
            throw new BusinessRuleException(AttendanceCorrectionService.UNITS_PIECE_RATE_ONLY);
        }
        boolean overtimeManual = day.settings().overtimeApprovalMode() == ApprovalMode.MANUAL;
        if (wanted.overtimeMinutes() != null && !overtimeManual) {
            throw new BusinessRuleException(AttendanceCorrectionService.AUTO_OVERTIME);
        }
        if (!absent && day.ctx().pieceRate() && wanted.units() == null
                && !AttendanceApprovals.unitsDecided(day.current())) {
            // A Piece Rate day pays its decided units; one that has none (it was corrected to absent) must be sent them.
            throw new BusinessRuleException("A Piece Rate day needs its units: " + dateText(date)
                    + " has none approved to keep, so send them.");
        }

        // 7. A first entry's checks and texts (AS-47), on the effective times.
        if (firstSubmit && !absent) {
            ManualEntryRules.requireNotInTheFuture(checkIn, checkOut, now);
            rules.requireCheckInBeforeTheEnding(assignment, checkIn);
            rules.requireCheckInAfterTheAcceptance(assignment, checkIn);
            rules.requireCheckInInsideTheWindow(assignment, date, checkIn);
            rules.requireCheckOutWhileTaken(assignment, date, checkOut);
            rules.requireCheckOutByTheEnding(date, checkOut, assignment);
            rules.requireWithinForgottenCheckoutLimit(row, checkOut, assignment);
            if (wanted.units() != null) {
                UnitsLimits.require(wanted.units(), "unitsCompleted");
            }
        }

        // 8. Face-verified punches stay (AS-46).
        requireFacePunchesKept(row, absent, checkIn, checkOut, date);

        // 9. Manual mode's overtime minutes (AS-50).
        int approvedOvertime = wanted.overtimeMinutes() == null ? 0 : wanted.overtimeMinutes();
        if (overtimeManual && !absent && approvedOvertime > 0) {
            requireOvertimeWithinLimits(assignment, date, checkIn, checkOut, approvedOvertime);
        }

        // 10. No other request of the day waiting (AS-49): a correction posted while overtime waits could pay twice.
        List<AttendanceApproval> waiting = AttendanceApprovals.pendingOtherThanCorrection(day.current());
        if (!waiting.isEmpty()) {
            throw new BusinessRuleException(dateText(date) + " has " + requestLabel(waiting.getFirst().getSubject())
                    + " request waiting for a decision. Decide it first, then correct the day.");
        }

        BigDecimal paidUnits = paidUnits(day.ctx(), day.current());
        boolean unitsChange = !absent && wanted.units() != null
                && (paidUnits == null || wanted.units().compareTo(paidUnits) != 0);
        boolean newlyWorked = !absent && row.getStatus() != AttendanceStatus.PRESENT;
        Facts facts = new Facts(absent, absent ? notWorkedStatus(day) : AttendanceStatus.PRESENT, checkIn, checkOut,
                absent ? null : attendanceService.recordedOvertimeMinutes(checkIn, checkOut, date, assignment),
                overtimeManual, approvedOvertime, wanted.units(), unitsChange,
                newlyWorked && ManualEntryRules.opensWeekOffWork(assignment, date, day.settings(), day.current())
                        && creditor.weekOffWorkNeedsApproval(day.ctx(), date, day.attendanceId(), checkIn),
                wanted.reason());

        // 11. A request that changes nothing (AS-48).
        if (firstSubmit && unchanged(day, facts)) {
            throw new BusinessRuleException(AttendanceCorrectionService.NOTHING_CHANGES);
        }
        return facts;
    }

    /** A day not worked: an unworked week-off on a week-off date (never an absence, AP-3), else an absence (AS-52). */
    private AttendanceStatus notWorkedStatus(DayState day) {
        return day.ctx().dayOff(day.date())
                ? AttendanceStatus.WEEK_OFF
                : attendanceService.absenceStatus(day.assignment().vacancyApplicationId(), day.date());
    }

    /**
     * AS-46: a face-verified check-in or check-out can't change (sent to the minute, it is the same punch), and a day
     * with one can't become absent: the punch proves the worker was there.
     */
    private void requireFacePunchesKept(Attendance row, boolean absent, Instant checkIn, Instant checkOut,
                                        LocalDate date) {
        boolean faceCheckIn = row.getCheckInAt() != null && Boolean.TRUE.equals(row.getCheckInFaceVerified());
        boolean faceCheckOut = row.getCheckOutAt() != null && Boolean.TRUE.equals(row.getCheckOutFaceVerified());
        if (absent) {
            if (faceCheckIn || faceCheckOut) {
                throw new BusinessRuleException(dateText(date) + " has a face-verified punch, which proves the worker "
                        + "was there, so it can't be corrected to absent.");
            }
            return;
        }
        if (faceCheckIn && !checkIn.equals(row.getCheckInAt())) {
            throw new BusinessRuleException("The check-in at " + attendanceService.timeText(row.getCheckInAt())
                    + " was verified by face, so a correction can't change it.");
        }
        if (faceCheckOut && !checkOut.equals(row.getCheckOutAt())) {
            throw new BusinessRuleException("The check-out at " + attendanceService.timeText(row.getCheckOutAt())
                    + " was verified by face, so a correction can't change it.");
        }
    }

    /**
     * AS-50, Manual mode: minutes above 0 need a vacancy that pays overtime (checked first: its other limits mean
     * nothing without it), then at most the time from the shift end to the check-out, and at least the "starts after"
     * minimum. Within them, the minutes are at most what the corrected times record, as V78's OVERTIME CHECK needs.
     */
    private void requireOvertimeWithinLimits(VacancyAssignmentSummary assignment, LocalDate date, Instant checkIn,
                                             Instant checkOut, int minutes) {
        OptionalInt minimum = attendanceService.minimumOvertimeMinutes(assignment, date);
        if (!assignment.overtimeAllowed() || minimum.isEmpty()) {
            throw new BusinessRuleException(AttendanceCorrectionService.NO_OVERTIME);
        }
        long afterShiftEnd = AttendanceService.minutesAfterShiftEnd(checkIn, checkOut, date, assignment,
                clock.getZone());
        if (minutes > afterShiftEnd) {
            throw new BusinessRuleException("The overtime can be at most " + afterShiftEnd + " minutes: the time from "
                    + "the shift end to the check-out.");
        }
        if (minutes < minimum.getAsInt()) {
            throw new BusinessRuleException("Overtime counts only from " + minimum.getAsInt() + " minutes after the "
                    + "shift end; send 0 for none.");
        }
    }

    /**
     * AS-48: whether the correction leaves the day as it is - both not worked, or both worked with the same times to
     * the minute, the same paid units and (Manual mode) the same paid overtime minutes.
     */
    private boolean unchanged(DayState day, Facts facts) {
        Attendance row = day.row();
        boolean workedNow = row.getStatus() == AttendanceStatus.PRESENT;
        if (facts.absent() || !workedNow) {
            return facts.absent() && !workedNow;
        }
        if (!ManualEntryRules.sameMinute(facts.checkInAt(), row.getCheckInAt())
                || !ManualEntryRules.sameMinute(facts.checkOutAt(), row.getCheckOutAt()) || facts.unitsChange()) {
            return false;
        }
        return !facts.overtimeManual()
                || facts.approvedOvertime() == orZero(creditor.paidOvertimeMinutes(day.assignment(), row, day.current()));
    }

    void requireCredited(UUID assignmentId, LocalDate date) {
        if (!creditedDayLock.isCredited(assignmentId, date)) {
            throw new BusinessRuleException(dateText(date) + " has no credit for this assignment, so there is nothing "
                    + "to correct: enter the day normally.");
        }
    }

    static BigDecimal paidUnits(AssignmentPayContext ctx, List<AttendanceApproval> decisions) {
        return ctx.pieceRate() && AttendanceApprovals.unitsDecided(decisions)
                ? AttendanceApprovals.paidUnits(decisions)
                : null;
    }

    private static Instant micros(Instant instant) {
        return instant == null ? null : instant.truncatedTo(ChronoUnit.MICROS);
    }

    private static Instant keepIfSameMinute(Instant sent, Instant onFile) {
        return ManualEntryRules.sameMinute(sent, onFile) ? onFile : sent;
    }
}
