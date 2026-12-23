package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.attendance.application.CreditedDayLock.LockedEdit;
import in.anytimework.atwbackend.attendance.domain.ApprovalMode;
import in.anytimework.atwbackend.attendance.domain.ApprovalSubject;
import in.anytimework.atwbackend.attendance.domain.Attendance;
import in.anytimework.atwbackend.attendance.domain.AttendanceAdjustment;
import in.anytimework.atwbackend.attendance.domain.AttendanceAdjustmentRepository;
import in.anytimework.atwbackend.attendance.domain.AttendanceApproval;
import in.anytimework.atwbackend.attendance.domain.AttendanceRepository;
import in.anytimework.atwbackend.attendance.domain.AttendanceStatus;
import in.anytimework.atwbackend.attendance.domain.EntryMethod;
import in.anytimework.atwbackend.identity.application.lookup.AdminActorLookupService;
import in.anytimework.atwbackend.shared.api.BulkActionFailure;
import in.anytimework.atwbackend.shared.api.BulkActionResult;
import in.anytimework.atwbackend.shared.exception.ApplicationException;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import in.anytimework.atwbackend.shared.kernel.ActorRef;
import in.anytimework.atwbackend.shared.kernel.ActorRefs;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentLookupService;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentSummary;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import in.anytimework.atwbackend.worker.application.lookup.WorkerLookupService;
import in.anytimework.atwbackend.worker.application.lookup.WorkerSummary;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * The admin-side interventions on an {@link Attendance} row: manual entry (single + bulk), flagging a forgotten
 * check-out, and a Piece Rate day's units. Each one is a request that a person decides afterwards: an
 * {@code AttendanceApproval} (payroll redesign step 1h-2), approved or rejected through
 * {@link AttendanceApprovalService}. Authorization ({@code attendance.manual_entry}/{@code .mark_forgotten_checkout})
 * is left entirely to the admin controller, this codebase's standing "service layer has zero permission checks"
 * convention.
 *
 * <p><strong>Maker-checker (MS §7.4).</strong> A manual entry and recorded units are requests by the admin who made
 * them, decided by a DIFFERENT admin holding {@code attendance.approve}. If the maker is the only ACTIVE admin who could
 * approve, demanding a second approval would leave the day waiting for ever, so the maker's own requests are
 * self-approved at once ({@link AttendanceApprovals#otherApproverExists}).</p>
 *
 * <p><strong>Forgotten check-out.</strong> {@link #markForgottenCheckout} is the admin's "flag as forgotten" button.
 * The same flag is raised by the system when the worker checks out, or checks in for a later shift, once the day's
 * check-out has closed ({@link AttendanceService#checkOutClosesAt}), when the assignment ends (plan §18 AO-Q3), and from
 * step 1h-4 by an hourly job. It pre-fills the check-out with the shift end, or the moment the assignment ended when
 * that came earlier ({@link AttendanceService#forgottenCheckoutLimit}; never an observed time); the approver may only
 * move it earlier. The governing spec
 * wants the COMPANY OWNER to approve a forgotten check-out; no company-facing login exists yet, so until then any
 * {@code attendance.approve} holder does - a KNOWN, DOCUMENTED LIMITATION.</p>
 *
 * <p><strong>Credited days (step 1h-3).</strong> A day payroll has already credited is locked ({@link CreditedDayLock},
 * plan §18 AP-6): a manual entry and recorded units are refused with 422 {@value DayCreditedException#DAY_CREDITED}.
 * Both are refused too on an assignment whose pay is settled (AP-1, a plain 422 rule failure). An accepted entry moves
 * the assignment's settled mark back before its day (AP-5), and an entry or units that leave the day final have
 * payroll credit it right after the commit (AP-4).</p>
 */
@Service
public class ManualAttendanceService {

    private static final Logger log = LoggerFactory.getLogger(ManualAttendanceService.class);

    /** The failure text for a bulk item this class didn't expect; the details go to the server log only. */
    static final String UNEXPECTED_ERROR = "Unexpected error; see the server logs.";

    /** The most assignments one bulk manual entry takes (the request's own limit, checked here too). */
    public static final int MAX_BULK = 200;

    private final AttendanceRepository attendances;
    private final AttendanceAdjustmentRepository adjustments;
    private final AttendanceApprovals approvals;
    private final AttendanceService attendanceService;
    private final CreditedDayLock creditedDayLock;
    private final AttendanceSettingService settingService;
    private final VacancyAssignmentLookupService vacancyApplicationLookup;
    private final WorkerLookupService workerLookup;
    private final AdminActorLookupService adminActorLookup;
    private final Clock clock;
    private final TransactionTemplate requiresNewTransaction;

    public ManualAttendanceService(AttendanceRepository attendances, AttendanceAdjustmentRepository adjustments,
                                   AttendanceApprovals approvals, AttendanceService attendanceService,
                                   CreditedDayLock creditedDayLock, AttendanceSettingService settingService,
                                   VacancyAssignmentLookupService vacancyApplicationLookup, WorkerLookupService workerLookup,
                                   AdminActorLookupService adminActorLookup, Clock clock,
                                   PlatformTransactionManager transactionManager) {
        this.attendances = attendances;
        this.adjustments = adjustments;
        this.approvals = approvals;
        this.attendanceService = attendanceService;
        this.creditedDayLock = creditedDayLock;
        this.settingService = settingService;
        this.vacancyApplicationLookup = vacancyApplicationLookup;
        this.workerLookup = workerLookup;
        this.adminActorLookup = adminActorLookup;
        this.clock = clock;
        this.requiresNewTransaction = new TransactionTemplate(transactionManager);
        this.requiresNewTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /**
     * Records one worker's attendance for a day that could not be punched online, or corrects the day's existing row
     * ({@link Attendance#reapplyManualEntry}): a close-out absence the worker did come for, an earlier manual entry, or
     * a rejected one entered again (plan §18 AN-2). {@code checkInAt} is required (a manual entry asserts the worker WAS
     * present; an absence is derived, never entered); {@code checkOutAt} may be omitted while the shift's check-out is
     * still taken (the shift may still be going on).
     *
     * <p>The rules (step 1h-2): no time in the future; the check-out not before the check-in, and before the shift
     * stops taking check-outs (AL-10, AO-Q1: the cut-off, or the next date's check-in opening when that is sooner; the
     * limit a punch has, plan §18 AO-15) - the shift end itself always allowed, also on a day that closes at it; the
     * date one of the assignment's employed days (from day 1, never after it
     * ended, and none for a day-1 no-show: payroll walks no such day); the check-in not before the worker was accepted
     * (plan §18 AO-Q4, read to the minute as the app shows both times) and before the assignment ended (AO-18); the
     * check-in inside that shift's check-in window (AN-1, the window a punch uses); a face-verified check-in is never
     * replaced (a forgotten check-out is flagged instead), nor a day whose forgotten check-out still waits for its
     * decision; a face-verified check-out is never changed (leaving the check-out out keeps it, and so does sending it
     * back to the minute); a flagged forgotten check-out stays capped at its limit (the shift end, or the moment the
     * assignment ended when earlier) and is never left open again (AO-17); and an entry without a check-out may not leave
     * the worker checked in on two days, or on a day whose check-out has closed. Once the assignment has ended (plan §18
     * AO-Q3, the punch's rule) the check-out can't be after the ending - after an extension clash, after the later of the
     * ending and the day's shift end ({@link AttendanceService#endingCap}) - and no day can be left open.</p>
     *
     * <p>The entry opens its decisions: {@code MANUAL_ENTRY} (with the times), {@code OVERTIME} when the times record
     * overtime and the company's overtime mode is Manual (plan answer 3), and {@code WEEK_OFF_WORK} on a week-off day
     * when that mode is Manual (kept when one is already open or decided). All are the recorder's requests,
     * self-approved when no other admin could approve.</p>
     *
     * <p>Step 1h-3 adds two refusals ahead of most of these rules. After the request's own checks (a check-in given,
     * no time in the future, the check-out not before the check-in), an assignment whose pay is settled is refused as
     * soon as it is read (plan §18 AP-1). After the employed-day check the day is locked - the assignment's day lock,
     * then the day's row, the global lock order of {@link CreditedDayLock} - and a day payroll has already credited is
     * refused with 422 {@value DayCreditedException#DAY_CREDITED} before every other rule (AP-6); on a week-off date
     * with no row, or only a {@code WEEK_OFF} row, the refusal says it was credited as a paid day off. A
     * {@code WEEK_OFF} row that isn't credited (not Salary, or not credited yet) is entered like any other day and
     * becomes a day worked. Once the entry is saved, the assignment's settled mark moves back before its day (AP-5)
     * and, when the entry leaves the day final (a self-approved entry, say), payroll credits it right after the commit
     * (AP-4).</p>
     */
    @Transactional
    public AttendanceDetailView recordManualAttendance(UUID vacancyApplicationId, LocalDate attendanceDate,
                                                       Instant checkInAt, Instant checkOutAt, UUID recordedByAdminId) {
        Recorded recorded = recordOne(vacancyApplicationId, attendanceDate, checkInAt, checkOutAt, recordedByAdminId, false);
        return toDetailView(recorded.attendance(), recorded.summary());
    }

    /**
     * The bulk sibling of {@link #recordManualAttendance} - one shared date/check-in/check-out applied
     * across several workers' assignments in one admin action (each resulting row is stamped {@code
     * isBulkEntry = true} - see {@link Attendance}'s own class Javadoc). Partial success is the expected
     * outcome, not an all-or-nothing failure - each item's {@link #recordOne} attempt therefore runs in its
     * OWN {@code REQUIRES_NEW} transaction ({@link #requiresNewTransaction}), not inside one shared
     * transaction spanning the whole loop. This method is deliberately NOT itself {@code @Transactional}:
     * {@code recordOne} calls {@code vacancyApplicationLookup.get(...)}, itself a separately-proxied
     * {@code @Transactional(readOnly = true)} bean - when that throws for an unknown id, Spring marks the
     * CURRENT physical transaction rollback-only the moment the exception crosses THAT bean's own proxy
     * boundary, regardless of whether an outer caller goes on to catch it. A single shared transaction
     * across the whole loop would therefore silently fail EVERY item (not just the bad one) with an opaque
     * {@code UnexpectedRollbackException} at the very end, contradicting this method's own partial-success
     * contract. An item failing for an unexpected reason (a database error, say) is logged and reported as
     * "Unexpected error" (step 1h-2: it used to abort the rest of the batch). Each item takes and releases its own day
     * lock; a credited day or a settled assignment fails only its own item, with the refusal's message (plan §18 AP-6,
     * AP-1).
     */
    public BulkActionResult recordManualAttendanceBulk(List<UUID> vacancyApplicationIds, LocalDate attendanceDate,
                                                        Instant checkInAt, Instant checkOutAt, UUID recordedByAdminId) {
        if (vacancyApplicationIds == null || vacancyApplicationIds.isEmpty()) {
            throw new ValidationException("vacancyApplicationIds is required.");
        }
        if (vacancyApplicationIds.size() > MAX_BULK) {
            throw new ValidationException("At most " + MAX_BULK + " assignments can be entered at once.");
        }
        int successCount = 0;
        List<BulkActionFailure> failures = new ArrayList<>();
        // A repeated id is entered once (it would otherwise replace its own fresh entry and count twice).
        for (UUID vacancyApplicationId : new LinkedHashSet<>(vacancyApplicationIds)) {
            try {
                requiresNewTransaction.executeWithoutResult(status ->
                        recordOne(vacancyApplicationId, attendanceDate, checkInAt, checkOutAt, recordedByAdminId, true));
                successCount++;
            } catch (ApplicationException e) {
                failures.add(new BulkActionFailure(vacancyApplicationId, e.getMessage()));
            } catch (RuntimeException e) {
                log.error("Bulk manual attendance failed for assignment {}", vacancyApplicationId, e);
                failures.add(new BulkActionFailure(vacancyApplicationId, UNEXPECTED_ERROR));
            }
        }
        return new BulkActionResult(successCount, failures);
    }

    /** One entered day: the saved row and its assignment (the single entry builds its detail view from them). */
    private record Recorded(Attendance attendance, VacancyAssignmentSummary summary) {
    }

    private Recorded recordOne(UUID vacancyApplicationId, LocalDate attendanceDate, Instant checkInAt,
                               Instant checkOutAt, UUID recordedByAdminId, boolean bulkEntry) {
        if (checkInAt == null) {
            throw new ValidationException("checkInAt is required.");
        }
        if (attendanceDate == null) {
            throw new ValidationException("attendanceDate is required.");
        }
        if (checkOutAt != null && checkOutAt.isBefore(checkInAt)) {
            throw new ValidationException("checkOutAt cannot be before checkInAt.");
        }
        Instant now = clock.instant();
        if (checkInAt.isAfter(now) || (checkOutAt != null && checkOutAt.isAfter(now))) {
            throw new ValidationException("Attendance can't be recorded for a time still to come.");
        }
        // Also the existence check for vacancyApplicationId (throws ResourceNotFoundException).
        VacancyAssignmentSummary summary = vacancyApplicationLookup.get(vacancyApplicationId);
        creditedDayLock.requireNotSettled(summary); // plan §18 AP-1: before any lock or time rule
        attendanceService.requireEmployedOn(summary, attendanceDate);
        // The credited-day lock (plan §18 AP-6), in the global lock order: the assignment's day lock (the day may have
        // no row yet), then the day's row, then payroll's answer, so no credit can land between this check and the
        // save. A credited day is refused before every time rule: its attendance is locked whatever the times say.
        creditedDayLock.lockDays(vacancyApplicationId);
        Attendance attendance = attendances
                .findByVacancyApplicationIdAndAttendanceDateForUpdate(vacancyApplicationId, attendanceDate)
                .orElse(null);
        boolean weekOffDate = summary.weekOffDays().contains(attendanceDate.getDayOfWeek());
        creditedDayLock.requireNotCredited(vacancyApplicationId, attendanceDate,
                weekOffDate && (attendance == null || attendance.getStatus() == AttendanceStatus.WEEK_OFF)
                        ? LockedEdit.ENTRY_PAID_DAY_OFF : LockedEdit.ENTRY);
        Instant endedAt = summary.assignmentEndedAt();
        if (endedAt != null && !checkInAt.isBefore(endedAt)) {
            // Nobody works after the ending: e.g. an auto-exit recorded just after midnight ends the assignment before
            // that day's shift (plan §18 AO-18).
            throw new BusinessRuleException("The assignment ended at " + attendanceService.timeText(endedAt)
                    + ", so a check-in at " + attendanceService.timeText(checkInAt) + " can't be recorded: attendance "
                    + "must start before the ending.");
        }
        Instant acceptedAt = summary.assignmentStartedAt();
        if (checkInAt.isBefore(acceptedAt.truncatedTo(ChronoUnit.MINUTES))) {
            // Nobody works before they were accepted (plan §18 AO-Q4): day 1 can be the acceptance date itself, so the
            // date check above still lets in a check-in from earlier that day. Read to the minute, as the app shows
            // both times: a check-in typed as 17:30 for an acceptance at 17:30:40 is not "before" it.
            throw new BusinessRuleException("The worker was accepted at " + attendanceService.timeText(acceptedAt)
                    + ", so a check-in at " + attendanceService.timeText(checkInAt) + " can't be recorded: attendance "
                    + "must start after the acceptance.");
        }
        if (!attendanceService.inCheckInWindow(summary, attendanceDate, checkInAt)) {
            throw new BusinessRuleException("The check-in must be inside the check-in window of the shift of "
                    + AttendanceService.DATE.format(attendanceDate) + " ("
                    + attendanceService.checkInWindowText(summary, attendanceDate) + ").");
        }
        if (checkOutAt != null) {
            // A punch can't check out once the day's check-out has closed (AL-10, AO-Q1), so neither can an entry: no
            // more overtime by hand than by face, and a mistyped next-morning check-out isn't recorded as a night of
            // overtime (plan §18 AO-15). The shift end itself is always allowed: a day that closes AT its shift end (a
            // 24-hour shift, or a long one whose next check-in opens by then) still takes its full shift by hand, as a
            // forgotten check-out pre-filled there would.
            Instant closesAt = attendanceService.checkOutClosesAt(attendanceDate, summary);
            Instant shiftEnd = attendanceService.shiftEndAt(attendanceDate, summary);
            if (checkOutAt.isAfter(shiftEnd) && !checkOutAt.isBefore(closesAt)) {
                // An ended assignment's cap can come first: name the limit that binds (plan §18 AO-Q3).
                requireCheckOutByTheEnding(attendanceDate, checkOutAt, summary);
                throw new BusinessRuleException(closesAt.equals(shiftEnd)
                        ? "The check-out can be at most the shift end (" + attendanceService.timeText(shiftEnd)
                                + "): the shift of " + AttendanceService.DATE.format(attendanceDate)
                                + " stops taking check-outs at its end, the same limit a punch has."
                        : "The check-out must be before the shift of " + AttendanceService.DATE.format(attendanceDate)
                                + " stops taking check-outs (" + attendanceService.timeText(closesAt)
                                + "), the same limit a punch has.");
            }
        }

        List<AttendanceApproval> current = attendance == null ? List.of() : approvals.current(attendance.getId());
        // A face-verified check-out sent back as the app shows it (to the minute) is that same check-out: the exact
        // punch is kept (AO-17).
        Instant enteredCheckOut = checkOutAt;
        boolean faceCheckOutOnFile = attendance != null && attendance.getCheckOutAt() != null
                && Boolean.TRUE.equals(attendance.getCheckOutFaceVerified());
        if (faceCheckOutOnFile && checkOutAt != null && checkOutAt.truncatedTo(ChronoUnit.MINUTES)
                .equals(attendance.getCheckOutAt().truncatedTo(ChronoUnit.MINUTES))) {
            enteredCheckOut = null;
        }
        if (attendance != null) {
            requireReplaceable(attendance, current, enteredCheckOut, summary);
        }
        if (enteredCheckOut != null) {
            requireCheckOutByTheEnding(attendanceDate, enteredCheckOut, summary);
        }
        Instant resultingCheckOut = enteredCheckOut != null ? enteredCheckOut
                : attendance != null ? attendance.getCheckOutAt() : null;
        if (resultingCheckOut != null && resultingCheckOut.isBefore(checkInAt)) {
            throw new ValidationException(faceCheckOutOnFile && enteredCheckOut == null
                    ? "This day's face-verified check-out (" + attendanceService.timeText(resultingCheckOut)
                            + ") is before this check-in; enter a check-in before it."
                    : "The check-out on file (" + attendanceService.timeText(resultingCheckOut)
                            + ") is before this check-in; enter the check-out time too.");
        }
        if (resultingCheckOut == null) {
            requireCanStayOpen(vacancyApplicationId, attendanceDate, summary, now);
        }

        Integer overtime = attendanceService.recordedOvertimeMinutes(checkInAt, resultingCheckOut, attendanceDate, summary);
        if (attendance == null) {
            attendance = attendances.save(new Attendance(vacancyApplicationId, attendanceDate, checkInAt, checkOutAt,
                    overtime, recordedByAdminId, bulkEntry));
        } else {
            attendance.reapplyManualEntry(checkInAt, enteredCheckOut, overtime, recordedByAdminId, bulkEntry);
            attendance = attendances.save(attendance);
        }
        openEntryDecisions(attendance, current, resultingCheckOut, overtime, summary, recordedByAdminId, now);
        // The entry may change a day the walk has already passed (a close-out absence the worker did come for, say):
        // move the settled mark back before it (plan §18 AP-5). When the entry leaves the day final (self-approved,
        // say), payroll credits it right after this transaction commits (AP-4).
        attendanceService.reopenPayProgress(vacancyApplicationId, attendanceDate);
        attendanceService.publishIfFinal(attendance, summary);
        return new Recorded(attendance, summary);
    }

    /** The rules for entering a day that already has a row (see {@link #recordManualAttendance}). */
    private void requireReplaceable(Attendance attendance, List<AttendanceApproval> current, Instant checkOutAt,
                                    VacancyAssignmentSummary summary) {
        if (attendance.getEntryMethod() == EntryMethod.ONLINE_PUNCH) {
            throw new BusinessRuleException("This day has a face-verified check-in, which a manual entry can't replace. "
                    + "If the worker forgot to check out, flag a forgotten check-out instead.");
        }
        if (AttendanceApprovals.currentOf(current, ApprovalSubject.FORGOTTEN_CHECKOUT)
                .filter(AttendanceApproval::isPending).isPresent()) {
            throw new BusinessRuleException("This day's forgotten check-out is waiting for a decision; decide it first.");
        }
        Instant onFile = attendance.getCheckOutAt();
        if (Boolean.TRUE.equals(attendance.getCheckOutFaceVerified()) && onFile != null && checkOutAt != null
                && !checkOutAt.equals(onFile)) {
            // A face punch is evidence, like a face-verified check-in (AO-5); typing over it would also leave the punch's
            // face score and location on a typed time.
            throw new BusinessRuleException("This day's check-out (" + attendanceService.timeText(onFile) + ") was "
                    + "face-verified, which a manual entry can't replace; leave the check-out out to keep it.");
        }
        if (attendance.isCheckOutPrefilled()) {
            // Capped where the flag pre-filled it (plan §18 AO-Q3): the shift end, or the ending when that came earlier.
            ForgottenCheckoutLimit limit = attendanceService.forgottenCheckoutLimit(attendance.getAttendanceDate(), summary);
            if (checkOutAt == null && onFile == null) {
                // Only a rejected entry leaves a flagged day without a check-out; opening it again would let a later
                // punch record overtime past the shift end.
                throw new BusinessRuleException("This day was a forgotten check-out, so it can't be left open again; "
                        + "enter its check-out time too (no later than " + limit.label() + ", "
                        + attendanceService.timeText(limit.at()) + ").");
            }
            if (checkOutAt != null && checkOutAt.isAfter(limit.at())) {
                throw new BusinessRuleException("This day was a forgotten check-out, so its check-out can't be later than "
                        + limit.label() + " (" + attendanceService.timeText(limit.at()) + ").");
            }
        }
    }

    /**
     * Once the assignment has ended, an entered check-out can't be after its ending cap ({@link AttendanceService#endingCap},
     * plan §18 AO-Q3 - the punch takes none at all): the moment it ended, or the day's shift end when an extension clash
     * ended it earlier (the worker keeps the old end date and finishes that shift).
     */
    private void requireCheckOutByTheEnding(LocalDate attendanceDate, Instant checkOutAt, VacancyAssignmentSummary summary) {
        Instant cap = attendanceService.endingCap(attendanceDate, summary);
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
     * An entry without a check-out leaves the worker checked in: only on one day, only while it takes a check-out, and
     * never once the assignment has ended (plan §18 AO-Q3: it takes no more check-outs, so the day would never close).
     */
    private void requireCanStayOpen(UUID vacancyApplicationId, LocalDate attendanceDate, VacancyAssignmentSummary summary,
                                    Instant now) {
        Instant endedAt = summary.assignmentEndedAt();
        if (endedAt != null) {
            throw new BusinessRuleException("The assignment ended at " + attendanceService.timeText(endedAt)
                    + ", so this day can't be left open; enter its check-out time too.");
        }
        if (attendances.existsOpenCheckInOnOtherDate(vacancyApplicationId, attendanceDate)) {
            throw new BusinessRuleException("The worker is still checked in on another day; record that day's check-out "
                    + "first, or enter this day's check-out time.");
        }
        Instant closesAt = attendanceService.checkOutClosesAt(attendanceDate, summary);
        if (!now.isBefore(closesAt)) {
            throw new BusinessRuleException("The shift of " + AttendanceService.DATE.format(attendanceDate)
                    + " no longer takes a check-out (it closed at " + attendanceService.timeText(closesAt)
                    + "); enter the check-out time too.");
        }
    }

    /**
     * Opens a manual entry's decisions. A decision of a subject that no longer applies is superseded: the day's old
     * forgotten check-out, late arrival or normal day (the entry replaces those times), and its overtime when the new
     * times record none (or the company pays overtime without approval).
     */
    private void openEntryDecisions(Attendance attendance, List<AttendanceApproval> current, Instant checkOutAt,
                                    Integer overtime, VacancyAssignmentSummary summary, UUID recordedByAdminId,
                                    Instant now) {
        UUID id = attendance.getId();
        boolean selfApprove = !approvals.otherApproverExists(recordedByAdminId);
        AttendanceSettingView settings = settingService.getEffective(summary.companyId(), attendance.getAttendanceDate());
        approvals.supersede(id, List.of(ApprovalSubject.FORGOTTEN_CHECKOUT, ApprovalSubject.LATE_ARRIVAL,
                ApprovalSubject.NORMAL_DAY), now);
        approvals.open(AttendanceApproval.manualEntry(id, recordedByAdminId, attendance.getCheckInAt(), checkOutAt, now),
                selfApprove);
        if (overtime != null && settings.overtimeApprovalMode() == ApprovalMode.MANUAL) {
            approvals.open(AttendanceApproval.overtime(id, overtime, recordedByAdminId, now), selfApprove);
        } else {
            approvals.supersede(id, List.of(ApprovalSubject.OVERTIME), now);
        }
        boolean weekOff = summary.weekOffDays().contains(attendance.getAttendanceDate().getDayOfWeek());
        if (weekOff && settings.weekOffWorkApprovalMode() == ApprovalMode.MANUAL
                && AttendanceApprovals.currentOf(current, ApprovalSubject.WEEK_OFF_WORK).isEmpty()) {
            approvals.open(AttendanceApproval.request(id, ApprovalSubject.WEEK_OFF_WORK, recordedByAdminId, now),
                    selfApprove);
        }
    }

    /**
     * The admin's "flag as forgotten check-out" button (plan §18 AJ-13): for a day checked in but never checked out,
     * once its shift has ended - or at any time once the assignment has ended (plan §18 AO-Q3: the worker can't check out
     * any more, so AO-8's reason to wait is gone). Pre-fills the check-out with its limit (the shift end, or the ending
     * when that came earlier) and opens a {@code FORGOTTEN_CHECKOUT} decision for an approver - see
     * {@link AttendanceService#flagForgottenCheckout}. Refused for a day with no check-in, a day already checked out, and
     * a day already flagged (step 1h-2: re-flagging used to reset an approved day).
     *
     * @param flaggedByAdminId the admin pressing the button (kept on the decision as who asked)
     */
    @Transactional
    public AttendanceDetailView markForgottenCheckout(UUID attendanceId, UUID flaggedByAdminId) {
        Attendance attendance = attendances.findByIdForUpdate(attendanceId)
                .orElseThrow(() -> new ResourceNotFoundException("Attendance record not found"));
        if (attendance.getCheckInAt() == null) {
            throw new BusinessRuleException("Cannot mark a forgotten check-out for a day with no check-in recorded.");
        }
        if (attendance.getCheckOutAt() != null) {
            throw new BusinessRuleException(attendance.isCheckOutPrefilled()
                    ? "This day is already flagged as a forgotten check-out."
                    : "This day already has a check-out recorded.");
        }
        VacancyAssignmentSummary summary = vacancyApplicationLookup.get(attendance.getVacancyApplicationId());
        Instant now = clock.instant();
        Instant shiftEnd = attendanceService.shiftEndAt(attendance.getAttendanceDate(), summary);
        if (summary.assignmentEndedAt() == null && now.isBefore(shiftEnd)) {
            throw new BusinessRuleException("The shift of " + AttendanceService.DATE.format(attendance.getAttendanceDate())
                    + " hasn't ended yet (it ends at " + attendanceService.timeText(shiftEnd)
                    + "); the worker can still check out.");
        }
        attendanceService.flagForgottenCheckout(attendance, summary, flaggedByAdminId, now);
        return toDetailView(attendance, summary);
    }

    /**
     * Records (or corrects) a PIECE_RATE day's completed units and opens their {@code UNITS} decision (plan §18 AN-4:
     * the approver may allow the count or fewer, or reject it), replacing any earlier one - same maker-checker shape as
     * a manual entry. Refused for a non-PIECE_RATE assignment, a day that isn't {@code PRESENT} (units only make sense
     * for a day worked), and a negative count; then (step 1h-3) for an assignment whose pay is settled (plan §18 AP-1)
     * and, read under the day's row lock, for a day payroll has already credited (422
     * {@value DayCreditedException#DAY_CREDITED}, AP-6). Units that leave the day final (self-approved, say) have
     * payroll credit it right after the commit (AP-4).
     */
    @Transactional
    public AttendanceDetailView recordUnitsCompleted(UUID attendanceId, BigDecimal unitsCompleted, UUID recordedByAdminId) {
        if (unitsCompleted == null || unitsCompleted.signum() < 0) {
            throw new ValidationException("unitsCompleted is required and cannot be negative.");
        }
        UnitsLimits.require(unitsCompleted, "unitsCompleted"); // the request's own @Digits limits, checked here too
        Attendance attendance = attendances.findByIdForUpdate(attendanceId)
                .orElseThrow(() -> new ResourceNotFoundException("Attendance record not found"));
        if (attendance.getStatus() != AttendanceStatus.PRESENT) {
            throw new BusinessRuleException(
                    "Units-completed can only be recorded for a PRESENT day (current status: " + attendance.getStatus() + ").");
        }
        VacancyAssignmentSummary summary = vacancyApplicationLookup.get(attendance.getVacancyApplicationId());
        if (summary.vacancyType() != VacancyType.PIECE_RATE) {
            throw new BusinessRuleException("Units-completed can only be recorded for a PIECE_RATE assignment.");
        }
        creditedDayLock.requireNotSettled(summary); // plan §18 AP-1
        // Read under the row lock taken above (plan §18 AP-6). No day lock: a units day always has its row, and the day
        // lock is never taken while holding a row lock.
        creditedDayLock.requireNotCredited(attendance.getVacancyApplicationId(), attendance.getAttendanceDate(),
                LockedEdit.UNITS);
        Instant now = clock.instant();
        attendance.recordUnitsCompleted(unitsCompleted, recordedByAdminId);
        attendance = attendances.save(attendance);
        approvals.open(AttendanceApproval.units(attendance.getId(), unitsCompleted, recordedByAdminId, now),
                !approvals.otherApproverExists(recordedByAdminId));
        attendanceService.publishIfFinal(attendance, summary); // plan §18 AP-4
        return toDetailView(attendance, summary);
    }

    /**
     * One day's full detail (step 1h-2, plan §18 AO-16): its row with the current decisions, who entered it by hand,
     * every decision ever made about it (oldest first, replaced and cancelled ones included) and every edit - the
     * approvals queue's "open the day" view, and the only way to read back the adjustment an approver writes when moving
     * a forgotten check-out's time.
     */
    @Transactional(readOnly = true)
    public AttendanceDetailView getDetail(UUID attendanceId) {
        Attendance attendance = attendances.findById(attendanceId)
                .orElseThrow(() -> new ResourceNotFoundException("Attendance record not found"));
        return toDetailView(attendance, vacancyApplicationLookup.get(attendance.getVacancyApplicationId()));
    }

    /**
     * The detail view of one day: worker, current decisions, every decision ever made, edits - names looked up once -
     * and whether payroll has already credited the day (plan §18 AP-6).
     */
    AttendanceDetailView toDetailView(Attendance attendance, VacancyAssignmentSummary appSummary) {
        WorkerSummary worker = resolveWorkerOrNull(appSummary.workerId());
        List<AttendanceAdjustment> adjustmentRows = adjustments.findByAttendanceIdOrderByCreatedAtAsc(attendance.getId());
        List<AttendanceApproval> history = approvals.history(attendance.getId());

        Set<UUID> adminIds = AttendanceApprovals.adminIds(history);
        if (attendance.getRecordedByAdminId() != null) {
            adminIds.add(attendance.getRecordedByAdminId());
        }
        adjustmentRows.stream().map(AttendanceAdjustment::getChangedByAdminId).filter(Objects::nonNull)
                .forEach(adminIds::add);
        Map<UUID, String> adminNames = adminActorLookup.findNames(adminIds);
        Instant now = clock.instant();

        AttendanceView row = new AttendanceView(attendance.getId(), attendance.getVacancyApplicationId(), appSummary.workerId(),
                worker != null ? worker.workerCode() : "Unknown worker", worker != null ? worker.fullName() : "Unknown worker",
                attendance.getAttendanceDate(), attendance.getStatus(), attendance.getEntryMethod(), attendance.getCheckInAt(),
                attendance.getCheckOutAt(), attendance.isCheckOutPrefilled(), attendance.getOvertimeMinutes(),
                attendance.isBulkEntry(), attendance.getUnitsCompleted(),
                creditedDayLock.isCredited(attendance.getVacancyApplicationId(), attendance.getAttendanceDate()),
                AttendanceApprovals.views(history.stream().filter(AttendanceApproval::isCurrent).toList(), adminNames, now));

        // Unlike ActorRefs.fromAdminId's own "null means SYSTEM" convention (right for an automatic transition), a null
        // recordedBy here means "not entered by hand" - so this stays a plain null, never ActorRef.SYSTEM.
        ActorRef recordedBy = attendance.getRecordedByAdminId() == null ? null
                : ActorRefs.fromAdminId(attendance.getRecordedByAdminId(), adminNames);
        List<AttendanceAdjustmentView> adjustmentViews = adjustmentRows.stream()
                .map(a -> new AttendanceAdjustmentView(a.getId(), a.getFieldName(), a.getOldValue(), a.getNewValue(),
                        ActorRefs.fromAdminId(a.getChangedByAdminId(), adminNames), a.getReason(), a.getCreatedAt()))
                .toList();
        return new AttendanceDetailView(row, recordedBy, AttendanceApprovals.views(history, adminNames, now), adjustmentViews);
    }

    /**
     * Deliberately NOT {@code workerLookup.get(workerId)} wrapped in try/catch: {@code get}'s
     * {@code ResourceNotFoundException}, thrown from {@code WorkerLookupServiceImpl}'s own
     * {@code @Transactional} boundary, marks THIS method's ambient transaction rollback-only the instant
     * it propagates out of that bean, poisoning the caller even though the exception looked fully
     * handled here - the exact class of bug this class's own {@link #recordManualAttendanceBulk}
     * Javadoc already describes for a different call ({@code vacancyApplicationLookup.get}).
     * {@link WorkerLookupService#getAll} simply omits an id that doesn't resolve, never throwing in the
     * first place - same tolerant contract as {@code VacancyApplicationService.resolveWorkers}.
     */
    private WorkerSummary resolveWorkerOrNull(UUID workerId) {
        return workerLookup.getAll(List.of(workerId)).get(workerId);
    }
}
