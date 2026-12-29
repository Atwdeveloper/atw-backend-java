package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.attendance.domain.ApprovalMode;
import in.anytimework.atwbackend.attendance.domain.ApprovalStatus;
import in.anytimework.atwbackend.attendance.domain.ApprovalSubject;
import in.anytimework.atwbackend.attendance.domain.Attendance;
import in.anytimework.atwbackend.attendance.domain.AttendanceApproval;
import in.anytimework.atwbackend.attendance.domain.AttendancePayProgressRepository;
import in.anytimework.atwbackend.attendance.domain.AttendanceRepository;
import in.anytimework.atwbackend.attendance.domain.AttendanceStatus;
import in.anytimework.atwbackend.faceauth.application.FaceAuthService;
import in.anytimework.atwbackend.faceauth.application.dto.FaceVerificationResult;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollSettingLookup;
import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayTermsService;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.vacancy.domain.AssignmentEndedReason;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentEndingService;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentLookupService;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentSummary;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;

/**
 * Core of the attendance module: online check-in/check-out capture (with 1:1 face verification), the shift's punch
 * windows (step 1h-2: from the earliest check-in to the check-out closing time, {@link ShiftWindow}), grace-window
 * late-arrival/overtime computation, absence derivation for days nobody punched in for ({@link #closeOutMissedDays},
 * feeding the 3-consecutive-absence auto-exit and day-1-no-show rules), and trial-period pass/fail determination
 * ({@link #isTrialPassed}). Zero permission checks (the controller's job, same precedent as {@code VacancyService}/
 * {@code VacancyApplicationService}).
 *
 * <p>Depends on the vacancy module ONLY through {@link VacancyAssignmentLookupService} (reads) and
 * {@link VacancyAssignmentEndingService} (the one write, ending an assignment for an attendance-driven
 * reason) - never a direct repository/entity reference, this codebase's standing cross-module-reference
 * convention - and the {@code VacancyAssignmentEndedEvent} every ending publishes: {@link VacancyAssignmentEndedListener}
 * then flags the worker's open day ({@link #flagForgottenCheckouts}, plan §18 AO-Q3). Depends on the leave module ONLY
 * through {@link LeaveLookup}, which {@code LeaveApplicationService} implements - see that interface's own Javadoc for
 * why it is a port.</p>
 *
 * <p><b>Decisions</b> (payroll redesign step 1h-2, plan §18 AL-2): what a day needs approved is a set of
 * {@code AttendanceApproval} rows ({@link AttendanceApprovals}), one per subject: a late arrival or a normal day in
 * Manual mode and week-off work are opened at check-in, overtime at check-out, a forgotten check-out when the day is
 * flagged. Each is decided on its own, so an approved late arrival never lets the day's overtime through (the 22 Dec
 * bug).</p>
 *
 * <p><b>Pay</b> (payroll redesign step 1h-3, plan §18 AP-4, AP-5): this class never credits a day itself. A write that
 * makes a day final for pay publishes {@link AttendanceDayFinalizedEvent} in its own transaction
 * ({@link #publishIfFinal}), and {@link AttendanceDayCreditor} credits the day after that commits. The close-out resumes
 * from the assignment's settled mark ({@code attendance_pay_progress}), which a manual entry on or before it moves back
 * ({@link #reopenPayProgress}).</p>
 *
 * <p><strong>What this class deliberately does NOT do</strong>: compute or store any wage amount at all - payroll
 * does, from the raw {@code check_in_at}/{@code check_out_at} facts this class persists, the vacancy's shift and the
 * {@link AttendanceSettingService}'s effective-dated grace value for that date. This class only persists
 * {@code overtime_minutes} (a duration, not an amount), the {@link AttendanceStatus} and the decisions.</p>
 */
@Service
public class AttendanceService {

    private static final Logger log = LoggerFactory.getLogger(AttendanceService.class);

    /** How many present days the trial clock reads at a time; it stops at the page where the trial is passed. */
    private static final int TRIAL_CLOCK_PAGE_SIZE = 31;

    /**
     * The "d MMM yyyy" date of every attendance message (e.g. "3 Dec 2026"). Package-private, so {@link CreditedDayLock}
     * and {@code ManualAttendanceService} share this one formatter instead of keeping copies.
     */
    static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);
    private static final DateTimeFormatter TIME_ON_DATE = DateTimeFormatter.ofPattern("HH:mm 'on' d MMM yyyy", Locale.ENGLISH);

    /** Why a check-in is refused on an assignment that isn't active: checked first, and again after the face. */
    private static final String NOT_ACTIVE = "This assignment is not currently active (already ended, or never accepted).";

    private final AttendanceRepository attendances;
    private final AttendanceApprovals approvals;
    private final VacancyAssignmentLookupService scheduleLookup;
    private final VacancyAssignmentEndingService assignmentEnding;
    private final AttendanceSettingService settingService;
    private final FaceAuthService faceAuthService;
    private final LeaveLookup leaveLookup;
    private final PayrollSettingLookup payrollSettingLookup;
    private final VacancyPayTermsService vacancyPayTerms;
    private final AttendancePayProgressRepository payProgress;
    private final CreditedDayLock creditedDayLock;
    /** The company festivals (step 2f): a festival is a day off like a week-off. */
    private final FestivalCalendar festivalCalendar;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final TransactionTemplate requiresNewTransaction;

    public AttendanceService(AttendanceRepository attendances, AttendanceApprovals approvals,
                             VacancyAssignmentLookupService scheduleLookup,
                             VacancyAssignmentEndingService assignmentEnding, AttendanceSettingService settingService,
                             FaceAuthService faceAuthService, LeaveLookup leaveLookup,
                             PayrollSettingLookup payrollSettingLookup, VacancyPayTermsService vacancyPayTerms,
                             AttendancePayProgressRepository payProgress, CreditedDayLock creditedDayLock,
                             FestivalCalendar festivalCalendar, ApplicationEventPublisher events, Clock clock,
                             PlatformTransactionManager transactionManager) {
        this.attendances = attendances;
        this.approvals = approvals;
        this.scheduleLookup = scheduleLookup;
        this.assignmentEnding = assignmentEnding;
        this.settingService = settingService;
        this.faceAuthService = faceAuthService;
        this.leaveLookup = leaveLookup;
        this.payrollSettingLookup = payrollSettingLookup;
        this.vacancyPayTerms = vacancyPayTerms;
        this.payProgress = payProgress;
        this.creditedDayLock = creditedDayLock;
        this.festivalCalendar = festivalCalendar;
        this.events = events;
        this.clock = clock;
        this.requiresNewTransaction = new TransactionTemplate(transactionManager);
        this.requiresNewTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Transactional(readOnly = true)
    public AttendanceFactView get(UUID id) {
        return toView(findOrThrow(id));
    }

    /**
     * Records an online check-in. In order (step 1h-2, plan §18 AM-12, AN-1, AL-10):
     * <ol>
     *   <li>The assignment exists and is ACTIVE (status ACCEPTED, not ended) - otherwise
     *       {@link ResourceNotFoundException}/{@link BusinessRuleException}.</li>
     *   <li>Its open days (checked in, never checked out) are locked: one whose check-out hasn't closed yet
     *       ({@link #checkOutClosesAt}: the cut-off, or the next date's check-in opening when that is sooner, never
     *       before the shift end; plan §18 AO-Q1) refuses the check-in ("check out first"); one whose check-out has
     *       closed is flagged as a forgotten check-out (pre-filled at the shift end, waiting for an approver) and the
     *       check-in goes on. The hourly job flags such days too ({@link #flagForgottenCheckouts}, step 1h-4), so
     *       this is the backstop for one closed since its last run; the flag rolls back if this check-in is refused
     *       later on.</li>
     *   <li>The shift the check-in belongs to ({@link ShiftWindow#shiftDateFor}): the one whose check-in window, from
     *       the earliest check-in (a Payroll Setting) before its start up to its end, holds the time; the next shift
     *       wins an overlap. Outside every window: {@link AttendanceTimeLimitException} {@code CHECK_IN_CLOSED}.</li>
     *   <li>That date is one of the assignment's employed days ({@link #requireEmployedOn}): from day 1, the first shift
     *       whose check-in window was still open when the worker was accepted (plan §18 AO-Q4), to the vacancy's end.</li>
     *   <li>No attendance row exists for that date yet (one calendar day = one attendance record).</li>
     *   <li>1:1 face verification against the assigned worker - last, so a request refused above never costs a
     *       face-auth call.</li>
     *   <li>The assignment is still active, read once more fresh from the database
     *       ({@link VacancyAssignmentLookupService#isActive}, plan §18 AO-Q3): the face call can take seconds, and an
     *       ending that committed meanwhile has already flagged the open days it saw, so a new open day saved now
     *       would never be flagged. Refused with the same message as the first check, and nothing is saved.</li>
     * </ol>
     * The decisions the day needs are then opened: {@code LATE_ARRIVAL} for a check-in after the grace when the
     * company's late-arrival mode is Manual, else {@code NORMAL_DAY} when its normal-day mode is Manual; and
     * {@code WEEK_OFF_WORK} on one of the vacancy's week-off days when the week-off mode is Manual. GPS/mock-location/
     * device-id are stored verbatim as raw facts - never validated or used to block the check-in (real geofencing
     * doesn't exist yet, so there is nothing to compare the GPS against).
     */
    @Transactional
    public AttendanceFactView checkIn(UUID vacancyApplicationId, byte[] imageBytes, String contentType, Double latitude,
                                      Double longitude, boolean mockLocation, String deviceId) {
        VacancyAssignmentSummary assignment = scheduleLookup.get(vacancyApplicationId);
        requireActiveAssignment(assignment);
        Instant now = clock.instant();
        for (Attendance open : attendances.findOpenCheckInsForUpdate(vacancyApplicationId)) {
            Instant closesAt = checkOutClosesAt(open.getAttendanceDate(), assignment);
            if (now.isBefore(closesAt)) {
                throw new BusinessRuleException("Still checked in for the shift of " + DATE.format(open.getAttendanceDate())
                        + ": check out first (check-out is taken until " + timeText(closesAt) + ").");
            }
            flagForgottenCheckout(open, assignment, null, now);
        }

        LocalDate attendanceDate = ShiftWindow.shiftDateFor(now, assignment.shiftStartTime(), assignment.shiftEndTime(),
                clock.getZone(), this::earliestCheckInHours).orElseThrow(() -> checkInClosed(now, assignment));
        requireEmployedOn(assignment, attendanceDate);
        if (attendances.findByVacancyApplicationIdAndAttendanceDate(vacancyApplicationId, attendanceDate).isPresent()) {
            throw new BusinessRuleException("An attendance record for " + attendanceDate + " already exists on this assignment.");
        }

        FaceVerificationResult verification = faceAuthService.verify(assignment.workerId(), imageBytes, contentType);
        if (!verification.matched()) {
            throw new BusinessRuleException("Face verification failed - the photo does not match the assigned worker.");
        }
        if (!scheduleLookup.isActive(vacancyApplicationId)) {
            throw new BusinessRuleException(NOT_ACTIVE); // ended during the face call (plan §18 AO-Q3)
        }

        Attendance fact = attendances.save(new Attendance(vacancyApplicationId, attendanceDate, now, latitude, longitude,
                mockLocation, deviceId, true, verification.score()));

        AttendanceSettingView settings = settingService.getEffective(assignment.companyId(), attendanceDate);
        boolean late = isLateArrival(now, attendanceDate, assignment.shiftStartTime(), settings.graceMinutes());
        if (late && settings.lateArrivalApprovalMode() == ApprovalMode.MANUAL) {
            approvals.open(AttendanceApproval.request(fact.getId(), ApprovalSubject.LATE_ARRIVAL, null, now));
        } else if (settings.normalDayApprovalMode() == ApprovalMode.MANUAL) {
            approvals.open(AttendanceApproval.request(fact.getId(), ApprovalSubject.NORMAL_DAY, null, now));
        }
        // On a festival the decision is asked only when the week-off extra pays more (step 2f, plan §18 AY-8).
        if (assignment.weekOffDays().contains(attendanceDate.getDayOfWeek())
                && settings.weekOffWorkApprovalMode() == ApprovalMode.MANUAL
                && festivalCalendar.weekOffWorkNeedsApproval(assignment, attendanceDate, fact.getId(), now)) {
            approvals.open(AttendanceApproval.request(fact.getId(), ApprovalSubject.WEEK_OFF_WORK, null, now));
        }
        return toView(fact);
    }

    /**
     * Whether the company's week-off work is approved by hand (Manual week-off mode) on {@code date} (step 2f, plan §18
     * AY-8, AY-26): on a festival in that mode, a worked week-off with no Week-off Work decision was settled when its
     * decision would have been opened, in Festival Work's favour.
     */
    boolean weekOffWorkManual(UUID companyId, LocalDate date) {
        return settingService.getEffective(companyId, date).weekOffWorkApprovalMode() == ApprovalMode.MANUAL;
    }

    /**
     * After the company's festival calendar changed on {@code dates} (step 2f, plan §18 AY-27): an open day there (checked
     * in, not yet out), on a week-off of its vacancy, in the Manual week-off mode, with no Week-off Work decision, gets
     * that decision opened when it now needs one ({@link FestivalCalendar#weekOffWorkNeedsApproval}). That happens when
     * the worker checked in early, before the festival's date began, while the festival paid at least the week-off
     * extra, and the festival was then deleted or its multiplier lowered: without it the day would pay Week-off Work
     * nobody approved. A day whose decision is already open is left as it is. Each day is locked first.
     *
     * @return how many decisions were opened
     */
    @Transactional
    public int recheckWeekOffWorkOnFestivalDates(UUID companyId, Set<LocalDate> dates) {
        Objects.requireNonNull(companyId, "companyId");
        if (dates == null || dates.isEmpty()) {
            return 0;
        }
        int opened = 0;
        for (UUID id : attendances.findOpenDayIdsOn(dates)) {
            Attendance row = attendances.findByIdForUpdate(id).orElse(null);
            if (row == null || row.getCheckInAt() == null || row.getCheckOutAt() != null) {
                continue;
            }
            VacancyAssignmentSummary assignment = scheduleLookup.getAll(List.of(row.getVacancyApplicationId()))
                    .get(row.getVacancyApplicationId());
            LocalDate date = row.getAttendanceDate();
            if (assignment == null || !companyId.equals(assignment.companyId())
                    || !assignment.weekOffDays().contains(date.getDayOfWeek()) || !weekOffWorkManual(companyId, date)
                    || AttendanceApprovals.currentOf(approvals.current(row.getId()), ApprovalSubject.WEEK_OFF_WORK)
                            .isPresent()
                    || !festivalCalendar.weekOffWorkNeedsApproval(assignment, date, row.getId(), row.getCheckInAt())) {
                continue;
            }
            approvals.open(AttendanceApproval.request(row.getId(), ApprovalSubject.WEEK_OFF_WORK, null, clock.instant()));
            log.info("Festival calendar of company {} changed: the Week-off Work decision of day {} ({}) is now asked",
                    companyId, row.getId(), date);
            opened++;
        }
        return opened;
    }

    /**
     * Completes the assignment's open day (resolved automatically - see
     * {@link AttendanceRepository#findOpenCheckInsForUpdate}; the caller never supplies an attendance id or date).
     *
     * <p><b>When the check-out closes</b> (step 1h-2, plan §18 AL-10, AJ-13, AO-Q1): a check-out at or after the day's
     * check-out closing time ({@link #checkOutClosesAt}: the shift end plus the forgotten check-out cut-off, or the
     * opening of the next date's check-in window when that is sooner, never before the shift end) is refused with
     * {@link AttendanceTimeLimitException} {@code CHECK_OUT_CLOSED}, and the day is flagged as a forgotten check-out at
     * once (pre-filled at the shift end, waiting for an approver, who may move it earlier). A day the hourly job already
     * flagged is no longer open, but a check-out for it gets the same refusal while its flag waits for an approver
     * (step 1h-4, {@link #closedAndFlagged}; a day an admin flagged early only once its check-out closed); with nothing
     * open otherwise, the refusal says so. The flag must survive the
     * refusal, so this method has no transaction of its own: the work runs in one ({@link #requiresNewTransaction})
     * that commits, and the refusal is thrown after it. The closing time is checked before the face check (it needs no
     * outside call). Before step 1h-2 a next-morning check-out recorded every hour since the shift end as overtime;
     * before AO-Q1 a very long shift kept taking its check-out after the next shift's check-in had opened, so a worker
     * who forgot it was told to check out first and that check-out recorded overtime nobody worked.</p>
     *
     * <p><b>After the assignment ended</b> (plan §18 AO-Q3) no check-out is taken at all: every open day is flagged as a
     * forgotten check-out at its limit ({@link #forgottenCheckoutLimit}), that is committed, and the check-out is refused
     * with {@code CHECK_OUT_CLOSED} naming the ending - with no face check and no setting read. With nothing open the
     * refusal says when the assignment ended. The open days are locked BEFORE the assignment is read, so an ending
     * committed before that read is always seen. One committing after it (during the face check, say) is a race the
     * check-out wins: the check-out is recorded, and the ending's listener ({@link #flagForgottenCheckouts}), waiting
     * on the day's lock, then finds the day closed.</p>
     *
     * <p>Otherwise the face is verified like at check-in, and the grace-window paid-to rules decide the overtime (see
     * {@link #recordedOvertimeMinutes}). Recorded overtime opens an {@code OVERTIME} decision when the company's
     * overtime mode is Manual (the default, AJ-11) - always, whatever else the day waits for. A day that is then final for
     * pay publishes {@link AttendanceDayFinalizedEvent} in the same transaction ({@link #publishIfFinal}, plan §18 AP-4),
     * also while its overtime waits for that decision (a pending overtime decision holds only the overtime pay). A
     * check-out that isn't taken publishes nothing.</p>
     */
    public AttendanceFactView checkOut(UUID vacancyApplicationId, byte[] imageBytes, String contentType, Double latitude,
                                       Double longitude, boolean mockLocation, String deviceId) {
        CheckOutOutcome outcome = requiresNewTransaction.execute(status -> checkOutInTransaction(vacancyApplicationId,
                imageBytes, contentType, latitude, longitude, mockLocation, deviceId));
        if (outcome == null) {
            throw new IllegalStateException("The check-out transaction returned nothing");
        }
        if (outcome.view() != null) {
            return outcome.view();
        }
        if (outcome.assignmentEndedAt() != null) {
            throw AttendanceTimeLimitException.checkOutClosed("This assignment ended at "
                    + timeText(outcome.assignmentEndedAt()) + ", so it takes no more check-outs. The shift of "
                    + DATE.format(outcome.closedDate()) + " is flagged as a forgotten check-out with the check-out at "
                    + timeText(outcome.prefilledCheckOut()) + "; an approver may move it earlier.");
        }
        throw AttendanceTimeLimitException.checkOutClosed("Check-out for the shift of "
                + DATE.format(outcome.closedDate()) + " closed at " + timeText(outcome.closedAt())
                + ". The day is flagged as a forgotten check-out with the check-out at the shift end ("
                + timeText(outcome.prefilledCheckOut()) + "); an approver may move it earlier.");
    }

    private CheckOutOutcome checkOutInTransaction(UUID vacancyApplicationId, byte[] imageBytes, String contentType,
                                                  Double latitude, Double longitude, boolean mockLocation,
                                                  String deviceId) {
        // Lock first, then read the assignment (plan §18 AO-Q3): an ending committed before the lock is seen. An unknown
        // id still gets its 404 from get.
        List<Attendance> open = attendances.findOpenCheckInsForUpdate(vacancyApplicationId);
        VacancyAssignmentSummary assignment = scheduleLookup.get(vacancyApplicationId);
        Instant endedAt = assignment.assignmentEndedAt();
        if (open.isEmpty()) {
            if (endedAt == null) {
                Optional<CheckOutOutcome> flagged = closedAndFlagged(vacancyApplicationId, assignment, clock.instant());
                if (flagged.isPresent()) {
                    return flagged.get();
                }
            }
            throw new BusinessRuleException("No open check-in to check out of on this assignment"
                    + (endedAt != null ? " (it ended at " + timeText(endedAt) + ")" : "") + ".");
        }
        Instant now = clock.instant();
        if (endedAt != null) {
            flagEveryOpenDay(open, assignment, now);
            Attendance latest = open.get(open.size() - 1);
            return CheckOutOutcome.closed(latest.getAttendanceDate(), null, latest.getCheckOutAt(), endedAt);
        }
        Attendance target = null;
        Attendance flagged = null;
        Instant flaggedClosedAt = null;
        for (Attendance row : open) {
            Instant closesAt = checkOutClosesAt(row.getAttendanceDate(), assignment);
            if (now.isBefore(closesAt)) {
                target = row; // the latest open day still taking its check-out
            } else {
                flagForgottenCheckout(row, assignment, null, now);
                flagged = row;
                flaggedClosedAt = closesAt;
            }
        }
        if (target == null) {
            return CheckOutOutcome.closed(flagged.getAttendanceDate(), flaggedClosedAt, flagged.getCheckOutAt(), null);
        }

        FaceVerificationResult verification = faceAuthService.verify(assignment.workerId(), imageBytes, contentType);
        if (!verification.matched()) {
            throw new BusinessRuleException("Face verification failed - the photo does not match the assigned worker.");
        }

        AttendanceSettingView settings = settingService.getEffective(assignment.companyId(), target.getAttendanceDate());
        Integer overtime = recordedOvertimeMinutes(target.getCheckInAt(), now, target.getAttendanceDate(), assignment,
                settings);
        target.recordCheckOut(now, latitude, longitude, mockLocation, deviceId, true, verification.score(), overtime);
        target = attendances.save(target);
        if (overtime != null && settings.overtimeApprovalMode() == ApprovalMode.MANUAL) {
            approvals.open(AttendanceApproval.overtime(target.getId(), overtime, null, now));
        }
        publishIfFinal(target, assignment); // the row is still locked: credited after this transaction commits (AP-4)
        return CheckOutOutcome.recorded(toView(target));
    }

    /**
     * Flags an open day as a forgotten check-out (plan §18 AJ-13, AL-10): the check-out is pre-filled with the day's
     * limit ({@link #forgottenCheckoutLimit}: the shift end, or the moment the assignment ended when that came earlier,
     * plan §18 AO-Q3; never earlier than the check-in), no overtime is recorded (a forgotten check-out stays capped at
     * that limit), and a {@code FORGOTTEN_CHECKOUT} decision is opened - always for a person to approve, never
     * self-approved (MS §7.5). Shared by check-in, check-out, the admin's "flag as forgotten" action, the ending's
     * listener and the hourly job (both through {@link #flagForgottenCheckouts}); the caller holds the day's row lock
     * and has checked the day is open.
     *
     * @param flaggedByAdminId the admin who flagged it by hand; null when the system did (a late punch, an ending, the
     *                         job)
     */
    void flagForgottenCheckout(Attendance row, VacancyAssignmentSummary assignment, UUID flaggedByAdminId, Instant now) {
        Instant limit = forgottenCheckoutLimit(row.getAttendanceDate(), assignment).at();
        Instant prefill = row.getCheckInAt() != null && row.getCheckInAt().isAfter(limit) ? row.getCheckInAt() : limit;
        row.markForgottenCheckout(prefill);
        attendances.save(row);
        approvals.open(AttendanceApproval.request(row.getId(), ApprovalSubject.FORGOTTEN_CHECKOUT, flaggedByAdminId, now));
    }

    /**
     * Flags an assignment's open days (checked in, never checked out) that can no longer take their check-out as
     * forgotten check-outs at their limit, and returns how many it flagged:
     * <ul>
     *   <li><b>An ended assignment:</b> every open day, at once (plan §18 AO-Q3): it takes no more check-outs, so its
     *       open day would otherwise stay open for good. Reads no setting.</li>
     *   <li><b>A running assignment:</b> each open day whose check-out has closed ({@link #checkOutClosesAt}: the
     *       cut-off, or the next date's check-in opening when that is sooner; plan §18 AJ-13, AO-Q1). A day still
     *       taking its check-out stays open.</li>
     * </ul>
     * Run by {@link VacancyAssignmentEndedListener} after an ending commits, and by the hourly job for every assignment
     * with an open day ({@code AttendanceJobs#flagClosedCheckOuts}, payroll redesign step 1h-4): that is also the
     * backstop for a manual entry racing an ending.
     *
     * <p>Locks the open days first ({@link AttendanceRepository#findOpenCheckInsForUpdate}, the lock order every writer
     * of a day uses: the attendance row, then its decision rows), and reads the assignment only after the lock, so a
     * concurrent check-out, check-in or manual entry of the same days queues up behind it or in front of it. Nothing
     * open - the usual case: the worker wasn't checked in, already checked out, or the day is already flagged - returns
     * 0 at once without reading the assignment. Safe to repeat: a flagged day is no longer open, so a redelivered event
     * flags nothing twice. Never locks a vacancy row.</p>
     *
     * @return the number of days flagged: 0 when nothing is open, or nothing open has closed on a running assignment
     * @throws in.anytimework.atwbackend.payroll.application.lookup.PayrollRateNotConfiguredException when a running
     *         assignment's day needs a setting with no value then (the forgotten check-out cut-off, the earliest
     *         check-in): nothing is flagged
     */
    @Transactional
    public int flagForgottenCheckouts(UUID vacancyApplicationId) {
        List<Attendance> open = attendances.findOpenCheckInsForUpdate(vacancyApplicationId);
        if (open.isEmpty()) {
            return 0;
        }
        VacancyAssignmentSummary assignment = scheduleLookup.get(vacancyApplicationId);
        Instant now = clock.instant();
        if (assignment.assignmentEndedAt() != null) {
            flagEveryOpenDay(open, assignment, now);
            return open.size();
        }
        int flagged = 0;
        for (Attendance row : open) {
            if (!now.isBefore(checkOutClosesAt(row.getAttendanceDate(), assignment))) {
                flagForgottenCheckout(row, assignment, null, now);
                flagged++;
            }
        }
        return flagged;
    }

    /** An ended assignment takes no more check-outs: each of its open days is flagged at its limit (plan §18 AO-Q3). */
    private void flagEveryOpenDay(List<Attendance> open, VacancyAssignmentSummary assignment, Instant now) {
        for (Attendance row : open) {
            flagForgottenCheckout(row, assignment, null, now);
        }
    }

    /**
     * On-demand "close out missed days" - for every currently-active assignment, walks forward from the
     * day after its settled mark (plan §18 AP-5: every employed day up to the mark is credited in full or pays nothing),
     * or from its first employed day while it has none (step 1f review: NOT from the newest attendance row, so a day
     * missed before a later check-in is filled too), through the last shift that has
     * ended (yesterday's, or the day before while a shift crossing midnight is still going on - step 1h-2: a shift
     * takes its check-in until it ends) or the vacancy's own end date, whichever is earlier, creating a
     * {@code SYSTEM_DERIVED} row for every non-week-off day with no punch. The walk never starts before the
     * assignment's day 1 ({@link VacancyAssignmentSummary#firstEmployedDay}, plan §18 AO-Q4): the first shift whose
     * check-in window was still open when the worker was accepted, never dated before the acceptance date. A worker
     * assigned a week before the vacancy starts is not absent, or a day-1 no-show, before it starts (step 1f); one
     * accepted at 20:00, after that day's 09:00-18:00 shift ended, starts the next day; and an assignment whose day 1
     * falls after the vacancy's end date has no day to close. A day-1 no-show is checked on the first working day of
     * the employed days ({@link VacancyAssignmentSummary#firstWorkingDay}); there is none when every day is a week-off,
     * so such an assignment never becomes one. No HTTP endpoint exposes this on its own; the payroll sweep
     * ({@link PayrollCreditSweepService#runSweep}) runs it first: on demand ("retry now") and every night (the nightly
     * job, step 1h-4).
     *
     * <p>Each assignment is processed in its own {@code REQUIRES_NEW} transaction ({@link
     * #requiresNewTransaction}), not inside one shared transaction spanning the whole loop - the same reason
     * {@link PayrollCreditSweepService#runSweep} has no outer transaction either (one assignment's failure must
     * never undo another's work). This method is deliberately NOT itself {@code @Transactional}: the active-id
     * snapshot ({@link VacancyAssignmentLookupService#findActiveAssignmentIds}) and this per-id lookup
     * ({@link VacancyAssignmentLookupService#get}, a separately-proxied {@code @Transactional(readOnly =
     * true)} bean) are not transactionally consistent with each other - an assignment can legitimately end
     * between the snapshot and this call reaching it. If that per-id lookup throws for a since-ended
     * assignment, Spring marks the CURRENT physical transaction rollback-only the moment the exception
     * crosses THAT bean's own proxy boundary, regardless of whether this loop goes on to catch it. One
     * shared transaction across the whole loop would therefore silently discard every {@code
     * SYSTEM_DERIVED} row created for every OTHER (perfectly valid) assignment earlier in the SAME run,
     * surfacing only as an opaque {@code UnexpectedRollbackException} once the run finally tried to
     * commit - not just skip the one stale assignment, as the catch below looks like it does.</p>
     *
     * <p>Since step 1f this runs as the first step of every payroll sweep, so one assignment that fails here (any
     * error, e.g. a missing setting or a row written at the same moment by a second run) is logged and skipped: the
     * rest are still closed out and the sweep still credits everyone. The skipped assignment's payroll walk then
     * waits at its first unrecorded day (listed as {@code ATTENDANCE_MISSING} in the sweep result) until a later run
     * succeeds.</p>
     *
     * @return how many new {@code SYSTEM_DERIVED} rows were created across every assignment processed
     */
    public int closeOutMissedDays() {
        int created = 0;
        for (UUID vacancyApplicationId : scheduleLookup.findActiveAssignmentIds()) {
            try {
                created += closeOutMissedDays(vacancyApplicationId);
            } catch (ResourceNotFoundException e) {
                // Tolerant of a stale id (see this method's own Javadoc) - skip and continue with the rest.
            } catch (RuntimeException e) {
                log.error("Attendance close-out failed for assignment {}; skipped this run", vacancyApplicationId, e);
            }
        }
        return created;
    }

    /**
     * {@link #closeOutMissedDays()} for one assignment, in its own {@code REQUIRES_NEW} transaction: records the
     * absences of its missed working days from the day after its settled mark (plan §18 AP-5; day 1 while it has none)
     * up to the last ended shift (or the vacancy's end). The transaction takes the assignment's day lock first
     * ({@link CreditedDayLock#lockDays}, plan §18 AP-6: the first lock of the global lock order), so a manual entry or a
     * row-less paid day off of the same assignment runs wholly before or wholly after it. Nothing for an assignment that
     * is no longer active.
     *
     * @return how many new {@code SYSTEM_DERIVED} rows were created
     * @throws ResourceNotFoundException if the assignment doesn't exist
     */
    public int closeOutMissedDays(UUID vacancyApplicationId) {
        Integer processed = requiresNewTransaction.execute(status -> closeOutMissedDaysForAssignment(vacancyApplicationId));
        return processed != null ? processed : 0;
    }

    private int closeOutMissedDaysForAssignment(UUID vacancyApplicationId) {
        creditedDayLock.lockDays(vacancyApplicationId); // first, before any row (plan §18 AP-6)
        VacancyAssignmentSummary assignment = scheduleLookup.get(vacancyApplicationId);
        if (!assignment.active()) {
            return 0;
        }
        LocalDate firstEmployedDay = assignment.firstEmployedDay(clock.getZone());
        LocalDate boundary = lastEndedShiftDate(assignment, clock);
        if (assignment.vacancyEndDate() != null && assignment.vacancyEndDate().isBefore(boundary)) {
            boundary = assignment.vacancyEndDate();
        }
        // The scan starts at the settled mark (plan §18 AP-5) - the day after it, or day 1 - and NOT after the newest
        // attendance row: a working day missed before a later check-in must still get its absence, or the payroll walk
        // would wait at it for ever (step 1f review). Nothing up to the mark can be missing: the mark never passes a
        // row-less working day of an active assignment, and a manual entry on or before it moves it back.
        LocalDate resumeFrom = payProgress.findSettledThrough(vacancyApplicationId).map(d -> d.plusDays(1))
                .filter(d -> d.isAfter(firstEmployedDay)).orElse(firstEmployedDay);
        if (resumeFrom.isAfter(boundary)) {
            return 0;
        }
        Set<LocalDate> recorded = new HashSet<>(
                attendances.findAttendanceDatesBetween(vacancyApplicationId, resumeFrom, boundary));
        // A day-1 no-show only while the worker has no row at all (today's check-in included; an unworked WEEK_OFF row
        // doesn't count, plan §18 AP-3): a later row proves the worker came, so a missed first day is then an ordinary
        // absence. Auto-exit reads the newest rows, so filling
        // a day behind a later check-in never ends the assignment either. Null (no working day: every day is a
        // week-off) never matches, so such an assignment is never a day-1 no-show.
        // A festival is a day off like a week-off (step 2f, plan §18 AY-5, AY-7): no absence is recorded for it, and the
        // day-1 check waits for the first day that is neither.
        boolean hadNoRowsAtAll = attendances.findLatestAttendanceDate(vacancyApplicationId).isEmpty();
        LocalDate firstExpectedWorkingDay = hadNoRowsAtAll ? festivalCalendar.firstWorkingDay(assignment) : null;
        Set<LocalDate> festivals = festivalCalendar.between(assignment, resumeFrom, boundary).keySet();

        int created = 0;
        for (LocalDate cursor = resumeFrom; !cursor.isAfter(boundary); cursor = cursor.plusDays(1)) {
            if (assignment.weekOffDays().contains(cursor.getDayOfWeek()) || festivals.contains(cursor)
                    || recorded.contains(cursor)) {
                continue;
            }
            boolean isFirstExpectedDay = cursor.equals(firstExpectedWorkingDay);
            boolean stillActive = closeOutOneDay(vacancyApplicationId, cursor, assignment, isFirstExpectedDay);
            created++;
            if (!stillActive) {
                break; // assignment just ended (auto-exit/day-1-no-show) - nothing further to process
            }
        }
        return created;
    }

    /** @return false if this call ended the assignment (auto-exit or day-1-no-show), true otherwise */
    private boolean closeOutOneDay(UUID vacancyApplicationId, LocalDate date, VacancyAssignmentSummary assignment, boolean isFirstExpectedDay) {
        if (attendances.findByVacancyApplicationIdAndAttendanceDate(vacancyApplicationId, date).isPresent()) {
            return true; // already covered (e.g. a punch recorded after all) - nothing to derive
        }
        // ON_LEAVE_PAID (SALARY-type, EL-balance-covered) is NOT produced here - see this class's own
        // Javadoc and LeaveLookup's: distinguishing it from ABSENT_EXCUSED requires EL-balance data this
        // phase does not compute. Every leave-covered day is conservatively ABSENT_EXCUSED for now (still
        // correctly never counts toward auto-exit either way).
        AttendanceStatus status = absenceStatus(vacancyApplicationId, date);
        attendances.save(new Attendance(vacancyApplicationId, date, status));

        if (status == AttendanceStatus.ABSENT_EXCUSED) {
            return true;
        }

        if (isFirstExpectedDay) {
            assignmentEnding.endAssignment(assignment.vacancyId(), assignment.workerId(), AssignmentEndedReason.DAY1_NO_SHOW);
            return false;
        }
        return !endIfAbsenceStreak(assignment, date);
    }

    /** An absence on {@code date}: excused when leave covers it (approved or pending), else unexcused. */
    AttendanceStatus absenceStatus(UUID vacancyApplicationId, LocalDate date) {
        return leaveLookup.hasApprovedOrPendingLeave(vacancyApplicationId, date)
                ? AttendanceStatus.ABSENT_EXCUSED : AttendanceStatus.ABSENT_UNEXCUSED;
    }

    /**
     * The auto-exit rule (plan answer 5: a run of unexcused absences ends the assignment; how many is the
     * {@code AUTO_EXIT_ABSENCE_DAYS} setting on {@code date}): ends the still-active assignment when its newest rows
     * are all unexcused absences. {@code WEEK_OFF} rows are left out of those newest rows: an unworked week-off with a
     * row is skipped exactly like a week-off with no row, so it neither breaks nor extends a run (plan §18 AP-3). Run by
     * the close-out after each absence it records, and after a manual entry on a working day is rejected (it becomes an
     * absence, plan §18 AN-2; one rejected on a week-off becomes {@code WEEK_OFF}, never an absence, AP-3).
     *
     * @return whether it ended the assignment
     */
    boolean endIfAbsenceStreak(VacancyAssignmentSummary assignment, LocalDate date) {
        if (!assignment.active()) {
            return false;
        }
        int threshold = payrollSettingLookup.getNumber(PayrollSettingKey.AUTO_EXIT_ABSENCE_DAYS, date).intValue();
        List<Attendance> recent = attendances.findByVacancyApplicationIdAndStatusNotOrderByAttendanceDateDesc(
                assignment.vacancyApplicationId(), AttendanceStatus.WEEK_OFF, PageRequest.of(0, threshold));
        boolean allUnexcused = recent.size() == threshold
                && recent.stream().allMatch(a -> a.getStatus() == AttendanceStatus.ABSENT_UNEXCUSED);
        if (allUnexcused) {
            assignmentEnding.endAssignment(assignment.vacancyId(), assignment.workerId(), AssignmentEndedReason.AUTO_EXIT_ABSENCE);
            return true;
        }
        return false;
    }

    /**
     * Trial-period pass/fail, determined purely by cumulative PAID WORKED TIME (never wall-clock
     * calendar time) - see this method's own threshold derivation in {@link #trialThresholdMinutes}.
     * {@code true} when no trial is configured at all (trivially satisfied - there is nothing to pass).
     *
     * <p>Plan §18 AL-8 (fixes a 22 Dec bug): each final day ({@link #isFinalWorkedDay}) counts its share of the
     * shift's paid minutes (the paid minutes × the minutes present inside the shift ÷ the shift's minutes: time before
     * the shift, after it and an unpaid lunch never count), the same measure payroll pays by and the publish fit check
     * uses. A day still waiting for a decision about the day itself counts nothing yet; overtime never counts (and a
     * pending overtime or week-off decision doesn't hold the day back). Each paid-leave day counts one shift's paid
     * minutes. Both sides are compared multiplied by the shift's minutes, in whole numbers, so a part day's share is
     * never rounded and an exact tie is never pushed over the line. The present days are read in date order, a page at
     * a time with each page's decisions in one more query, and the reading stops as soon as the trial is passed.</p>
     * A query, not an action: this never pays anyone or mutates anything (the actual financial
     * consequence is explicitly a later payroll phase's job) - callers re-evaluate it whenever they need
     * the current answer (e.g. at the same point the 3-consecutive-absence auto-exit fires, per the
     * governing spec's "trial outcome is only ever finally settled at that point" rule - this method
     * itself does not special-case that moment, it simply always reports the true current state).
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ) // the days and their decisions: one snapshot
    public boolean isTrialPassed(UUID vacancyApplicationId) {
        VacancyAssignmentSummary assignment = scheduleLookup.get(vacancyApplicationId);
        PayrollIngestionRequest.Shift shift = shiftOf(assignment);
        Long thresholdMinutes = trialThresholdMinutes(assignment, shift);
        if (thresholdMinutes == null) {
            return true;
        }
        boolean pieceRate = assignment.vacancyType() == VacancyType.PIECE_RATE;
        long span = shift.spanMinutes();
        long paidMinutes = shift.paidMinutes();
        // Everything below is in paid minutes × span (whole numbers): a day present m minutes inside the shift counts
        // paidMinutes × m ÷ span paid minutes, so × span it is paidMinutes × m, exact.
        long target = Math.multiplyExact(thresholdMinutes, span);
        long onLeavePaidDays = attendances.countByVacancyApplicationIdAndStatus(vacancyApplicationId, AttendanceStatus.ON_LEAVE_PAID);
        long counted = Math.multiplyExact(onLeavePaidDays, paidMinutes * span);
        // Strictly GREATER than the threshold, not >= - the governing spec's own worked example is explicit:
        // for a 4-hour trial, 4h00m of worked time is "not yet passed", only 4h01m (and beyond) "is passed".
        if (counted > target) {
            return true;
        }
        for (int page = 0; ; page++) {
            List<Attendance> rows = attendances.findByVacancyApplicationIdAndStatusOrderByAttendanceDateAsc(
                    vacancyApplicationId, AttendanceStatus.PRESENT, PageRequest.of(page, TRIAL_CLOCK_PAGE_SIZE));
            Map<UUID, List<AttendanceApproval>> decisions = approvals.currentByDay(
                    rows.stream().map(Attendance::getId).toList());
            for (Attendance row : rows) {
                if (isFinalWorkedDay(row, decisions.getOrDefault(row.getId(), List.of()), pieceRate)) {
                    counted += paidMinutes * Math.min(minutesInShift(assignment, row), span);
                    if (counted > target) {
                        return true;
                    }
                }
            }
            if (rows.size() < TRIAL_CLOCK_PAGE_SIZE) {
                return false;
            }
        }
    }

    /**
     * The trial's length in paid minutes (plan §18 AL-8, the measure the publish fit check uses). {@code SALARY}
     * vacancies express their trial in DAYS - that many of the shift's paid minutes (start to end less an unpaid lunch,
     * AJ-7), the reading that keeps "elapsed WORKED time, not calendar time" self-consistent across both variants.
     * Every other type expresses its trial directly in HOURS. {@code null} when this vacancy has no trial configured at
     * all for its own type.
     */
    private static Long trialThresholdMinutes(VacancyAssignmentSummary assignment, PayrollIngestionRequest.Shift shift) {
        if (assignment.vacancyType() == VacancyType.SALARY) {
            if (assignment.trialPeriodDays() == null) {
                return null;
            }
            return assignment.trialPeriodDays() * shift.paidMinutes();
        }
        if (assignment.trialPeriodHours() == null) {
            return null;
        }
        return assignment.trialPeriodHours() * 60L;
    }

    /**
     * A checked-out day's minutes present inside its shift (plan §18 AJ-8, {@link ShiftPresence}), with the company's
     * grace on that date: payroll pays the day by their share of the shift, and the trial clock counts the same time.
     * Package-private: {@link AttendanceDayCreditor} hands it to payroll with each worked day.
     */
    long minutesInShift(VacancyAssignmentSummary assignment, Attendance row) {
        return minutesInShift(assignment, row.getAttendanceDate(), row.getCheckInAt(), row.getCheckOutAt());
    }

    /**
     * {@link #minutesInShift(VacancyAssignmentSummary, Attendance)} for the shift of {@code date} worked from
     * {@code checkIn} to {@code checkOut}, given as times rather than a row (payroll redesign step 2a-2, plan §18 AS-50):
     * the row version reads its times and asks this, so a day's corrected times are measured exactly as its saved ones.
     */
    long minutesInShift(VacancyAssignmentSummary assignment, LocalDate date, Instant checkIn, Instant checkOut) {
        int graceMinutes = settingService.getEffective(assignment.companyId(), date).graceMinutes();
        return ShiftPresence.minutesInShift(checkIn, checkOut, date, assignment.shiftStartTime(),
                assignment.shiftEndTime(), graceMinutes, clock.getZone());
    }

    /**
     * Whether a day is final for pay and the trial clock (plan §18 AL-8, AJ-10): {@link DayPayStatus#creditable()} - a
     * {@code PRESENT} row, checked out, with no pending decision about the day itself (a manual entry, a forgotten
     * check-out, a late arrival or a normal day in Manual mode), and for Piece Rate its units decided. A pending
     * overtime or week-off decision doesn't hold the day: it holds only its own extra pay (AJ-16, AL-3). Since step 1h-3
     * the trial clock, the day-final event, the payroll walk and the crediting routine all read this one rule through
     * {@link DayPayStatus}, plan §18 AP-4 (an unworked {@code WEEK_OFF} row is never a worked day, whatever it pays).
     *
     * @param current the day's current decisions
     */
    static boolean isFinalWorkedDay(Attendance row, List<AttendanceApproval> current, boolean pieceRate) {
        return DayPayStatus.of(row, current, pieceRate, false).creditable();
    }

    /**
     * Publishes {@link AttendanceDayFinalizedEvent} for {@code day} when it is a worked day with a credit to make now
     * (payroll redesign step 1h-3, plan §18 AP-4): {@link DayPayStatus#creditable()} with the day's current decisions -
     * a worked day that nothing about the day itself still holds (a pending overtime or week-off decision holds only its
     * own extra pay, so the day still publishes; the extra is credited when its decision publishes again). Nothing for a
     * day still waiting, an absence or a paid leave day, or an unworked {@code WEEK_OFF} row (AP-3): a Salary one is a
     * paid day off, which the payroll walk pays exactly like a week-off with no row, with the same waits (for day 1, and
     * for an earlier working day that has no row yet).
     *
     * <p>Call it INSIDE the transaction that wrote the day, after the save and with the day's row still locked: the event
     * registry stores the event with that write and hands it to {@link AttendanceDayFinalizedListener} only after the
     * commit (nothing when it rolls back). Called by the check-out, manual entry, units and every decision - never by
     * check-in, the forgotten check-out flags, the close-out or the walk (the walk credits through
     * {@link AttendanceDayCreditor} itself). Package-private: the attendance services share it.</p>
     */
    void publishIfFinal(Attendance day, VacancyAssignmentSummary assignment) {
        boolean pieceRate = assignment.vacancyType() == VacancyType.PIECE_RATE;
        boolean salary = assignment.vacancyType() == VacancyType.SALARY;
        if (DayPayStatus.of(day, approvals.current(day.getId()), pieceRate, salary).creditable()) {
            events.publishEvent(AttendanceDayFinalizedEvent.of(day));
        }
    }

    /**
     * Moves the assignment's settled mark back to the day before {@code date}, so the walk and the close-out pass
     * {@code date} again (plan §18 AP-5): a manual entry on or before the mark makes that day unsettled. Nothing when the
     * mark is already before {@code date} or the assignment has none. Joins the caller's transaction. Package-private:
     * manual entry calls it.
     */
    void reopenPayProgress(UUID vacancyApplicationId, LocalDate date) {
        payProgress.moveBack(vacancyApplicationId, date.minusDays(1));
    }

    /** The vacancy's shift as payroll reads it (plan §18 AJ-7). Package-private: {@link AttendanceDayCreditor} sends it. */
    static PayrollIngestionRequest.Shift shiftOf(VacancyAssignmentSummary assignment) {
        return new PayrollIngestionRequest.Shift(assignment.shiftStartTime(), assignment.shiftEndTime(),
                assignment.lunchDurationMinutes(), assignment.lunchPaid());
    }

    /**
     * The newest shift date whose shift has ended: yesterday, or the day before while yesterday's shift (one crossing
     * midnight) still takes check-ins until its end today (AN-1). A shift isn't final before it ends, so the close-out
     * and the payroll sweep both stop there (step 1h-2, plan §18 AO-9). Static: the sweep calls it with its own clock.
     */
    static LocalDate lastEndedShiftDate(VacancyAssignmentSummary assignment, Clock clock) {
        LocalDate yesterday = LocalDate.now(clock).minusDays(1);
        Instant yesterdaysShiftEnd = ShiftWindow.endAt(yesterday, assignment.shiftStartTime(), assignment.shiftEndTime(),
                clock.getZone());
        return clock.instant().isBefore(yesterdaysShiftEnd) ? yesterday.minusDays(1) : yesterday;
    }

    /**
     * Refuses a shift date payroll never walks, which would be recorded but never paid (step 1h-2): a date outside the
     * employed days (day 1 to the vacancy's end date), a date after the assignment ended, any date of an assignment that
     * ended as a day-1 no-show (it earns nothing, AI-4), and any date of an application never accepted.
     *
     * <p>Day 1 ({@link VacancyAssignmentSummary#firstEmployedDay}, plan §18 AO-Q4) is the first shift whose check-in
     * window was still open when the worker was accepted, never dated before the acceptance date. When a date is before
     * day 1 only because the worker was accepted after that shift (not because the vacancy starts later), the refusal
     * says so; when the worker was accepted after the vacancy's last shift ended, the assignment has no working day at
     * all and every date is refused with that reason.</p>
     *
     * <p>Package-private: manual entry checks the same. The rule itself is {@link EmployedDays}, which a leave approval
     * also reads (no Earned Leave for a date that isn't an employed day).</p>
     */
    void requireEmployedOn(VacancyAssignmentSummary assignment, LocalDate date) {
        EmployedDays.notEmployedReason(assignment, date, clock.getZone()).ifPresent(reason -> {
            throw new BusinessRuleException(reason);
        });
    }

    /**
     * Whether {@code at} lies in the check-in window of the shift of {@code date} (from the earliest check-in before its
     * start up to its end, AN-1). Package-private: a manual entry's check-in must lie in its date's window too.
     */
    boolean inCheckInWindow(VacancyAssignmentSummary assignment, LocalDate date, Instant at) {
        Instant opens = ShiftWindow.opensAt(date, assignment.shiftStartTime(), clock.getZone(), earliestCheckInHours(date));
        return !at.isBefore(opens) && at.isBefore(shiftEndAt(date, assignment));
    }

    /** The shift of {@code date}'s check-in window as text, for refusal messages: "07:00 on 1 Dec 2026 to 18:00 on 1 Dec 2026". */
    String checkInWindowText(VacancyAssignmentSummary assignment, LocalDate date) {
        Instant opens = ShiftWindow.opensAt(date, assignment.shiftStartTime(), clock.getZone(), earliestCheckInHours(date));
        return timeText(opens) + " to " + timeText(shiftEndAt(date, assignment));
    }

    /**
     * When the shift of {@code date} stops taking its check-out ({@link ShiftWindow#checkOutClosesAt}, plan §18 AL-10,
     * AO-Q1): the earlier of its end plus the forgotten check-out cut-off in force on {@code date} and the opening of
     * the next date's check-in window (the earliest check-in in force on that next date, the value
     * {@link ShiftWindow#shiftDateFor} opens it with), never before its own end. The next calendar date counts even
     * when the worker can't work on it (after the vacancy's last day or the assignment's end; a week-off takes a
     * check-in anyway), so the closing depends on the vacancy's shift and the two settings alone. The one closing time
     * every caller asks: check-in ("check out first", or flag the open day), check-out ({@code CHECK_OUT_CLOSED}) and
     * manual entry (the check-out limit, leaving a day open), and the hourly job ({@link #flagForgottenCheckouts}).
     * Package-private: manual entry reads it.
     */
    Instant checkOutClosesAt(LocalDate date, VacancyAssignmentSummary assignment) {
        int cutOffHours = payrollSettingLookup.getNumber(PayrollSettingKey.FORGOTTEN_CHECKOUT_CUTOFF_HOURS, date)
                .intValue();
        return ShiftWindow.checkOutClosesAt(date, assignment.shiftStartTime(), assignment.shiftEndTime(),
                clock.getZone(), cutOffHours, earliestCheckInHours(date.plusDays(1)));
    }

    /** When the shift of {@code date} ends (the next day for a shift crossing midnight). */
    Instant shiftEndAt(LocalDate date, VacancyAssignmentSummary assignment) {
        return ShiftWindow.endAt(date, assignment.shiftStartTime(), assignment.shiftEndTime(), clock.getZone());
    }

    /**
     * The latest check-out the shift of {@code date} can have because the assignment ended (plan §18 AO-Q3), or
     * {@code null} while the assignment runs: the moment it ended - except after an extension clash
     * ({@link AssignmentEndedReason#EXTENSION_CONFLICT}: the worker keeps the old end date, so the shift already running
     * is worked to its end), where it is the later of the ending and the day's shift end. The one ending rule behind
     * {@link #forgottenCheckoutLimit} and manual entry's check-out limit on an ended assignment. Package-private: manual
     * entry reads it.
     */
    Instant endingCap(LocalDate date, VacancyAssignmentSummary assignment) {
        Instant endedAt = assignment.assignmentEndedAt();
        if (endedAt == null) {
            return null;
        }
        if (assignment.assignmentEndedReason() == AssignmentEndedReason.EXTENSION_CONFLICT) {
            Instant shiftEnd = shiftEndAt(date, assignment);
            return shiftEnd.isAfter(endedAt) ? shiftEnd : endedAt;
        }
        return endedAt;
    }

    /**
     * The latest check-out a forgotten check-out of the shift of {@code date} may have (plan §18 AJ-13, AO-Q3): the shift
     * end, or the ending cap ({@link #endingCap}) when that is earlier - the moment of a removal, auto-exit or day-1
     * no-show that came before the shift end (an ending exactly at the shift end counts as the shift end); after an
     * extension clash always the shift end. The flag pre-fills it, an approver may only move the check-out earlier, and a
     * manual entry over a flagged day is capped at it. Package-private: manual entry and the approvals read it.
     */
    ForgottenCheckoutLimit forgottenCheckoutLimit(LocalDate date, VacancyAssignmentSummary assignment) {
        Instant shiftEnd = shiftEndAt(date, assignment);
        Instant cap = endingCap(date, assignment);
        return cap != null && cap.isBefore(shiftEnd)
                ? new ForgottenCheckoutLimit(cap, true)
                : new ForgottenCheckoutLimit(shiftEnd, false);
    }

    /** A time as the app shows it in messages: "18:00 on 1 Dec 2026", in the clock's zone. */
    String timeText(Instant instant) {
        return TIME_ON_DATE.format(instant.atZone(clock.getZone()));
    }

    private int earliestCheckInHours(LocalDate shiftDate) {
        return payrollSettingLookup.getNumber(PayrollSettingKey.EARLIEST_CHECK_IN_HOURS, shiftDate).intValue();
    }

    private AttendanceTimeLimitException checkInClosed(Instant now, VacancyAssignmentSummary assignment) {
        // The hours in force on the next shift's own date (its window may open the evening before).
        LocalDate nextShift = ShiftWindow.nextOpeningShiftDate(now, assignment.shiftStartTime(), clock.getZone(),
                this::earliestCheckInHours);
        int hours = earliestCheckInHours(nextShift);
        Instant next = ShiftWindow.opensAt(nextShift, assignment.shiftStartTime(), clock.getZone(), hours);
        String opens = hours == 0 ? "at its start" : hours + (hours == 1 ? " hour" : " hours") + " before it starts";
        return AttendanceTimeLimitException.checkInClosed("Check-in is closed now: a shift's check-in opens " + opens
                + " and closes when it ends. The next check-in opens at " + timeText(next) + ".");
    }

    private static void requireActiveAssignment(VacancyAssignmentSummary assignment) {
        if (!assignment.active()) {
            throw new BusinessRuleException(NOT_ACTIVE);
        }
    }

    private Attendance findOrThrow(UUID id) {
        return attendances.findById(id).orElseThrow(() -> new ResourceNotFoundException("Attendance record not found"));
    }

    private boolean isLateArrival(Instant checkInAt, LocalDate attendanceDate, LocalTime shiftStart, int graceMinutes) {
        Instant scheduledStart = attendanceDate.atTime(shiftStart).atZone(clock.getZone()).toInstant();
        Instant graceDeadline = scheduledStart.plus(graceMinutes, ChronoUnit.MINUTES);
        return checkInAt.isAfter(graceDeadline);
    }

    /**
     * The overtime minutes a day's check-in and check-out record, or {@code null} for none - the worked-example
     * outcomes, exactly as specified: leaving before the scheduled end, or within the grace after it, or beyond the
     * grace without overtime applying, records none; beyond the grace WITH overtime applying records the full time
     * past the shift end (from the check-in when the worker only came after it), not just the configured minimum, once
     * that minimum is met. The minimum is Overtime Pay's "starts after" hours locked with the vacancy's pay terms on the
     * attendance date (payroll redesign step 1e, {@link VacancyPayTermsService#overtimeStartsAfterHours}); no locked
     * value (no Overtime Pay in the version, or no terms) means overtime never applies. Package-private: a manual entry
     * records its overtime the same way (plan answer 3).
     */
    Integer recordedOvertimeMinutes(Instant checkInAt, Instant checkOutAt, LocalDate attendanceDate,
                                    VacancyAssignmentSummary assignment) {
        return recordedOvertimeMinutes(checkInAt, checkOutAt, attendanceDate, assignment,
                settingService.getEffective(assignment.companyId(), attendanceDate));
    }

    private Integer recordedOvertimeMinutes(Instant checkInAt, Instant checkOutAt, LocalDate attendanceDate,
                                            VacancyAssignmentSummary assignment, AttendanceSettingView settings) {
        if (checkOutAt == null || !assignment.overtimeAllowed()) {
            return null;
        }
        Instant overtimeFrom = overtimeCountsFrom(checkInAt, attendanceDate, assignment, clock.getZone());
        long minutesPastShiftEnd = Duration.between(overtimeFrom, checkOutAt).toMinutes();
        if (minutesPastShiftEnd < 0 || minutesPastShiftEnd <= settings.graceMinutes()) {
            return null;
        }
        OptionalInt minimum = minimumOvertimeMinutes(assignment, attendanceDate, settings);
        boolean overtimeApplies = minimum.isPresent() && minutesPastShiftEnd >= minimum.getAsInt();
        return overtimeApplies ? Math.toIntExact(minutesPastShiftEnd) : null;
    }

    /**
     * The fewest minutes past the scheduled shift end that earn overtime on {@code attendanceDate}: more than the
     * attendance grace, and at least Overtime Pay's "starts after" hours from the vacancy's locked pay terms. Empty when
     * those terms have no "starts after" value (no overtime then). The one rule both check-out and the crediting routine
     * ({@link AttendanceDayCreditor}) use: the routine re-applies it to a check-out edited after the minutes were
     * recorded (plan §18 AI-29).
     */
    OptionalInt minimumOvertimeMinutes(VacancyAssignmentSummary assignment, LocalDate attendanceDate) {
        return minimumOvertimeMinutes(assignment, attendanceDate,
                settingService.getEffective(assignment.companyId(), attendanceDate));
    }

    private OptionalInt minimumOvertimeMinutes(VacancyAssignmentSummary assignment, LocalDate attendanceDate,
                                               AttendanceSettingView settings) {
        OptionalInt startsAfterHours = vacancyPayTerms.overtimeStartsAfterHours(assignment.vacancyId(), attendanceDate);
        if (startsAfterHours.isEmpty()) {
            return OptionalInt.empty();
        }
        return OptionalInt.of((int) Math.max(settings.graceMinutes() + 1L, startsAfterHours.getAsInt() * 60L));
    }

    /**
     * Where overtime starts counting: the scheduled shift end, or the check-in when the worker only came after it (time
     * before the check-in was never worked). Package-private: {@link AttendanceDayCreditor} re-checks paid overtime from
     * it.
     */
    static Instant overtimeCountsFrom(Instant checkInAt, LocalDate attendanceDate, VacancyAssignmentSummary assignment,
                                      ZoneId zone) {
        Instant scheduledEnd = ShiftWindow.endAt(attendanceDate, assignment.shiftStartTime(), assignment.shiftEndTime(), zone);
        return checkInAt != null && checkInAt.isAfter(scheduledEnd) ? checkInAt : scheduledEnd;
    }

    /**
     * The whole minutes from where overtime starts counting ({@link #overtimeCountsFrom}) to {@code checkOutAt}, 0 when
     * the check-out is earlier: the most overtime a day worked from {@code checkInAt} to {@code checkOutAt} can pay.
     * Package-private and static: {@link AttendanceDayCreditor} caps paid overtime with it, and a correction's overtime
     * minutes may be no more than it (payroll redesign step 2a-2, plan §18 AS-50).
     */
    static long minutesAfterShiftEnd(Instant checkInAt, Instant checkOutAt, LocalDate attendanceDate,
                                     VacancyAssignmentSummary assignment, ZoneId zone) {
        Instant overtimeFrom = overtimeCountsFrom(checkInAt, attendanceDate, assignment, zone);
        return Math.max(0, Duration.between(overtimeFrom, checkOutAt).toMinutes());
    }

    /**
     * The assignment's latest day when its check-out already closed ({@code now} is at or after its closing time) and the
     * day was flagged as a forgotten check-out that still waits for an approver (step 1h-4: the hourly job flags such
     * days, so they are no longer open): a late check-out for it is refused with {@code CHECK_OUT_CLOSED}, the same
     * answer it got before the flag, not "nothing open". Empty otherwise - also for a day an admin flagged before its
     * check-out closed, until it closes: nothing is open, but nothing closed yet either (review of step 1h-4).
     */
    private Optional<CheckOutOutcome> closedAndFlagged(UUID vacancyApplicationId, VacancyAssignmentSummary assignment,
                                                       Instant now) {
        return attendances.findFirstByVacancyApplicationIdOrderByAttendanceDateDesc(vacancyApplicationId)
                .filter(Attendance::isCheckOutPrefilled)
                .filter(day -> approvals.current(day.getId()).stream().anyMatch(decision ->
                        decision.getSubject() == ApprovalSubject.FORGOTTEN_CHECKOUT
                                && decision.getStatus() == ApprovalStatus.PENDING))
                .flatMap(day -> {
                    Instant closedAt = checkOutClosesAt(day.getAttendanceDate(), assignment);
                    return now.isBefore(closedAt) ? Optional.empty()
                            : Optional.of(CheckOutOutcome.closed(day.getAttendanceDate(), closedAt, day.getCheckOutAt(),
                            null));
                });
    }

    /**
     * What a check-out's transaction ended with: the recorded day, or (no view) no check-out was taken and the day
     * ({@code closedDate}, with its pre-filled check-out, for the message) was flagged as a forgotten check-out - because
     * its check-out had closed ({@code closedAt}), or because the assignment had ended ({@code assignmentEndedAt}, plan
     * §18 AO-Q3; {@code closedAt} is then null).
     */
    private record CheckOutOutcome(AttendanceFactView view, LocalDate closedDate, Instant closedAt,
                                   Instant prefilledCheckOut, Instant assignmentEndedAt) {

        static CheckOutOutcome recorded(AttendanceFactView view) {
            return new CheckOutOutcome(view, null, null, null, null);
        }

        static CheckOutOutcome closed(LocalDate date, Instant closedAt, Instant prefilledCheckOut,
                                      Instant assignmentEndedAt) {
            return new CheckOutOutcome(null, date, closedAt, prefilledCheckOut, assignmentEndedAt);
        }
    }

    private AttendanceFactView toView(Attendance f) {
        List<AttendanceApprovalView> decisions = approvals.views(approvals.current(f.getId()), clock.instant());
        return new AttendanceFactView(f.getId(), f.getVacancyApplicationId(), f.getAttendanceDate(), f.getStatus(), f.getEntryMethod(),
                f.getCheckInAt(), f.getCheckInLatitude(), f.getCheckInLongitude(), f.isCheckInMockLocation(), f.getCheckInDeviceId(),
                f.getCheckInFaceVerified(), f.getCheckInFaceScore(), f.getCheckOutAt(), f.getCheckOutLatitude(), f.getCheckOutLongitude(),
                f.isCheckOutMockLocation(), f.getCheckOutDeviceId(), f.getCheckOutFaceVerified(), f.getCheckOutFaceScore(),
                f.isCheckOutPrefilled(), f.getOvertimeMinutes(), f.getRecordedByAdminId(), decisions, f.getCreatedAt());
    }
}
