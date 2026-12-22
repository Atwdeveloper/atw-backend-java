package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.attendance.domain.ApprovalMode;
import in.anytimework.atwbackend.attendance.domain.ApprovalSubject;
import in.anytimework.atwbackend.attendance.domain.Attendance;
import in.anytimework.atwbackend.attendance.domain.AttendanceApproval;
import in.anytimework.atwbackend.attendance.domain.AttendanceRepository;
import in.anytimework.atwbackend.attendance.domain.AttendanceStatus;
import in.anytimework.atwbackend.faceauth.application.FaceAuthService;
import in.anytimework.atwbackend.faceauth.application.dto.FaceVerificationResult;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCreditIngestionService;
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
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.OptionalInt;
import java.util.UUID;

/**
 * Core of the attendance module: online check-in/check-out capture (with 1:1 face verification), the shift's punch
 * windows (step 1h-2: the earliest check-in and the forgotten check-out cut-off, {@link ShiftWindow}), grace-window
 * late-arrival/overtime computation, absence derivation for days nobody punched in for ({@link #closeOutMissedDays},
 * feeding the 3-consecutive-absence auto-exit and day-1-no-show rules), and trial-period pass/fail determination
 * ({@link #isTrialPassed}). Zero permission checks (the controller's job, same precedent as {@code VacancyService}/
 * {@code VacancyApplicationService}).
 *
 * <p>Depends on the vacancy module ONLY through {@link VacancyAssignmentLookupService} (reads) and
 * {@link VacancyAssignmentEndingService} (the one write, ending an assignment for an attendance-driven
 * reason) - never a direct repository/entity reference, this codebase's standing cross-module-reference
 * convention. Depends on the leave module ONLY through {@link LeaveLookup} - see that interface's own
 * Javadoc for why it is currently a no-op placeholder.</p>
 *
 * <p><b>Decisions</b> (payroll redesign step 1h-2, plan §18 AL-2): what a day needs approved is a set of
 * {@code AttendanceApproval} rows ({@link AttendanceApprovals}), one per subject: a late arrival or a normal day in
 * Manual mode and week-off work are opened at check-in, overtime at check-out, a forgotten check-out when the day is
 * flagged. Each is decided on its own, so an approved late arrival never lets the day's overtime through (the 22 Dec
 * bug).</p>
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

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);
    private static final DateTimeFormatter TIME_ON_DATE = DateTimeFormatter.ofPattern("HH:mm 'on' d MMM yyyy", Locale.ENGLISH);

    private final AttendanceRepository attendances;
    private final AttendanceApprovals approvals;
    private final VacancyAssignmentLookupService scheduleLookup;
    private final VacancyAssignmentEndingService assignmentEnding;
    private final AttendanceSettingService settingService;
    private final FaceAuthService faceAuthService;
    private final LeaveLookup leaveLookup;
    private final PayrollSettingLookup payrollSettingLookup;
    private final VacancyPayTermsService vacancyPayTerms;
    private final PayrollCreditIngestionService payroll;
    private final Clock clock;
    private final TransactionTemplate requiresNewTransaction;

    public AttendanceService(AttendanceRepository attendances, AttendanceApprovals approvals,
                             VacancyAssignmentLookupService scheduleLookup,
                             VacancyAssignmentEndingService assignmentEnding, AttendanceSettingService settingService,
                             FaceAuthService faceAuthService, LeaveLookup leaveLookup,
                             PayrollSettingLookup payrollSettingLookup, VacancyPayTermsService vacancyPayTerms,
                             PayrollCreditIngestionService payroll, Clock clock,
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
        this.payroll = payroll;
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
     *   <li>Its open days (checked in, never checked out) are locked: one still before its forgotten check-out cut-off
     *       refuses the check-in ("check out first"); one past it is flagged as a forgotten check-out (pre-filled at the
     *       shift end, waiting for an approver) and the check-in goes on. Until step 1h-4's hourly job, this and a late
     *       check-out are what flag a forgotten check-out; the flag rolls back if this check-in is refused later on.</li>
     *   <li>The shift the check-in belongs to ({@link ShiftWindow#shiftDateFor}): the one whose check-in window, from
     *       the earliest check-in (a Payroll Setting) before its start up to its end, holds the time; the next shift
     *       wins an overlap. Outside every window: {@link AttendanceTimeLimitException} {@code CHECK_IN_CLOSED}.</li>
     *   <li>That date is one of the assignment's employed days (from its first employed day to the vacancy's end).</li>
     *   <li>No attendance row exists for that date yet (one calendar day = one attendance record).</li>
     *   <li>1:1 face verification against the assigned worker - last, so a request refused above never costs a
     *       face-auth call.</li>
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
            Instant cutOff = cutOffAt(open.getAttendanceDate(), assignment);
            if (now.isBefore(cutOff)) {
                throw new BusinessRuleException("Still checked in for the shift of " + DATE.format(open.getAttendanceDate())
                        + ": check out first (check-out is taken until " + timeText(cutOff) + ").");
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

        Attendance fact = attendances.save(new Attendance(vacancyApplicationId, attendanceDate, now, latitude, longitude,
                mockLocation, deviceId, true, verification.score()));

        AttendanceSettingView settings = settingService.getEffective(assignment.companyId(), attendanceDate);
        boolean late = isLateArrival(now, attendanceDate, assignment.shiftStartTime(), settings.graceMinutes());
        if (late && settings.lateArrivalApprovalMode() == ApprovalMode.MANUAL) {
            approvals.open(AttendanceApproval.request(fact.getId(), ApprovalSubject.LATE_ARRIVAL, null, now));
        } else if (settings.normalDayApprovalMode() == ApprovalMode.MANUAL) {
            approvals.open(AttendanceApproval.request(fact.getId(), ApprovalSubject.NORMAL_DAY, null, now));
        }
        if (assignment.weekOffDays().contains(attendanceDate.getDayOfWeek())
                && settings.weekOffWorkApprovalMode() == ApprovalMode.MANUAL) {
            approvals.open(AttendanceApproval.request(fact.getId(), ApprovalSubject.WEEK_OFF_WORK, null, now));
        }
        return toView(fact);
    }

    /**
     * Completes the assignment's open day (resolved automatically - see
     * {@link AttendanceRepository#findOpenCheckInsForUpdate}; the caller never supplies an attendance id or date).
     *
     * <p><b>The cut-off</b> (step 1h-2, plan §18 AL-10, AJ-13): a check-out at or after the shift end plus the forgotten
     * check-out cut-off (a Payroll Setting) is refused with {@link AttendanceTimeLimitException}
     * {@code CHECK_OUT_CLOSED}, and the day is flagged as a forgotten check-out at once (pre-filled at the shift end,
     * waiting for an approver, who may move it earlier). The flag must survive the refusal, so this method has no
     * transaction of its own: the work runs in one ({@link #requiresNewTransaction}) that commits, and the refusal is
     * thrown after it. The cut-off is checked before the face check (it needs no outside call). Before this rule a
     * next-morning check-out recorded every hour since the shift end as overtime.</p>
     *
     * <p>Otherwise the face is verified like at check-in, and the grace-window paid-to rules decide the overtime (see
     * {@link #recordedOvertimeMinutes}). Recorded overtime opens an {@code OVERTIME} decision when the company's
     * overtime mode is Manual (the default, AJ-11) - always, whatever else the day waits for.</p>
     */
    public AttendanceFactView checkOut(UUID vacancyApplicationId, byte[] imageBytes, String contentType, Double latitude,
                                       Double longitude, boolean mockLocation, String deviceId) {
        VacancyAssignmentSummary assignment = scheduleLookup.get(vacancyApplicationId);
        CheckOutOutcome outcome = requiresNewTransaction.execute(status -> checkOutInTransaction(assignment, imageBytes,
                contentType, latitude, longitude, mockLocation, deviceId));
        if (outcome == null) {
            throw new IllegalStateException("The check-out transaction returned nothing");
        }
        if (outcome.view() == null) {
            throw AttendanceTimeLimitException.checkOutClosed("Check-out for the shift of "
                    + DATE.format(outcome.closedDate()) + " closed at " + timeText(outcome.closedAt())
                    + ". The day is flagged as a forgotten check-out with the check-out at the shift end ("
                    + timeText(outcome.prefilledCheckOut()) + "); an approver may move it earlier.");
        }
        return outcome.view();
    }

    private CheckOutOutcome checkOutInTransaction(VacancyAssignmentSummary assignment, byte[] imageBytes,
                                                  String contentType, Double latitude, Double longitude,
                                                  boolean mockLocation, String deviceId) {
        List<Attendance> open = attendances.findOpenCheckInsForUpdate(assignment.vacancyApplicationId());
        if (open.isEmpty()) {
            throw new BusinessRuleException("No open check-in to check out of on this assignment.");
        }
        Instant now = clock.instant();
        Attendance target = null;
        Attendance flagged = null;
        Instant flaggedCutOff = null;
        for (Attendance row : open) {
            Instant cutOff = cutOffAt(row.getAttendanceDate(), assignment);
            if (now.isBefore(cutOff)) {
                target = row; // the latest open day still taking its check-out
            } else {
                flagForgottenCheckout(row, assignment, null, now);
                flagged = row;
                flaggedCutOff = cutOff;
            }
        }
        if (target == null) {
            return CheckOutOutcome.closed(flagged.getAttendanceDate(), flaggedCutOff, flagged.getCheckOutAt());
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
        return CheckOutOutcome.recorded(toView(target));
    }

    /**
     * Flags an open day as a forgotten check-out (plan §18 AJ-13, AL-10): the check-out is pre-filled with the shift end
     * (never earlier than the check-in), no overtime is recorded (a forgotten check-out stays capped at the shift end),
     * and a {@code FORGOTTEN_CHECKOUT} decision is opened - always for a person to approve, never self-approved
     * (MS §7.5). Shared by check-in, check-out, the admin's "flag as forgotten" action and step 1h-4's hourly job; the
     * caller holds the day's row lock and has checked the day is open.
     *
     * @param flaggedByAdminId the admin who flagged it by hand; null when the system did (a late punch, the job)
     */
    void flagForgottenCheckout(Attendance row, VacancyAssignmentSummary assignment, UUID flaggedByAdminId, Instant now) {
        Instant shiftEnd = shiftEndAt(row.getAttendanceDate(), assignment);
        Instant prefill = row.getCheckInAt() != null && row.getCheckInAt().isAfter(shiftEnd) ? row.getCheckInAt() : shiftEnd;
        row.markForgottenCheckout(prefill);
        attendances.save(row);
        approvals.open(AttendanceApproval.request(row.getId(), ApprovalSubject.FORGOTTEN_CHECKOUT, flaggedByAdminId, now));
    }

    /**
     * On-demand "close out missed days" - for every currently-active assignment, walks forward from the
     * day after its latest payroll credit (or its first employed day, if it has none yet; step 1f review: NOT from the
     * newest attendance row, so a day missed before a later check-in is filled too) through the last shift that has
     * ended (yesterday's, or the day before while a shift crossing midnight is still going on - step 1h-2: a shift
     * takes its check-in until it ends) or the vacancy's own end date, whichever is earlier, creating a
     * {@code SYSTEM_DERIVED} row for every non-week-off day with no punch. The walk never starts before the
     * assignment's first employed day: the later of the day the worker was assigned and the vacancy's start date
     * (payroll redesign step 1f - a worker assigned a week before the vacancy starts is not absent, or a day-1
     * no-show, before it starts). No HTTP endpoint exposes this on its own; the payroll sweep
     * ({@link PayrollCreditSweepService#runSweep}) runs it first, and it is callable on-demand (e.g. by step 1h-4's
     * nightly job).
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
     * absences of its missed working days from the day after payroll's latest credit up to the last ended shift (or the
     * vacancy's end). Nothing for an assignment that is no longer active.
     *
     * @return how many new {@code SYSTEM_DERIVED} rows were created
     * @throws ResourceNotFoundException if the assignment doesn't exist
     */
    public int closeOutMissedDays(UUID vacancyApplicationId) {
        Integer processed = requiresNewTransaction.execute(status -> closeOutMissedDaysForAssignment(vacancyApplicationId));
        return processed != null ? processed : 0;
    }

    private int closeOutMissedDaysForAssignment(UUID vacancyApplicationId) {
        VacancyAssignmentSummary assignment = scheduleLookup.get(vacancyApplicationId);
        if (!assignment.active()) {
            return 0;
        }
        LocalDate firstEmployedDay = firstEmployedDay(assignment, clock.getZone());
        LocalDate boundary = lastEndedShiftDate(assignment, clock);
        if (assignment.vacancyEndDate() != null && assignment.vacancyEndDate().isBefore(boundary)) {
            boundary = assignment.vacancyEndDate();
        }
        // The scan starts where payroll stands - the day after its latest credit, or the first employed day - and NOT
        // after the newest attendance row: a working day missed before a later check-in must still get its absence,
        // or the payroll walk would wait at it for ever (step 1f review). Nothing before the latest credit can be
        // missing: the walk never passes a missing working day of an active assignment.
        LocalDate resumeFrom = payroll.latestCreditDate(vacancyApplicationId).map(d -> d.plusDays(1))
                .filter(d -> d.isAfter(firstEmployedDay)).orElse(firstEmployedDay);
        if (resumeFrom.isAfter(boundary)) {
            return 0;
        }
        Set<LocalDate> recorded = new HashSet<>(
                attendances.findAttendanceDatesBetween(vacancyApplicationId, resumeFrom, boundary));
        // A day-1 no-show only while the worker has no row at all (today's check-in included): a later row proves the
        // worker came, so a missed first day is then an ordinary absence. Auto-exit reads the newest rows, so filling
        // a day behind a later check-in never ends the assignment either.
        boolean hadNoRowsAtAll = attendances.findLatestAttendanceDate(vacancyApplicationId).isEmpty();
        LocalDate firstExpectedWorkingDay = hadNoRowsAtAll
                ? firstNonWeekOffDayOnOrAfter(firstEmployedDay, assignment) : null;

        int created = 0;
        for (LocalDate cursor = resumeFrom; !cursor.isAfter(boundary); cursor = cursor.plusDays(1)) {
            if (assignment.weekOffDays().contains(cursor.getDayOfWeek()) || recorded.contains(cursor)) {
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
     * are all unexcused absences. Run by the close-out after each absence it records, and after a manual entry is
     * rejected (it becomes an absence, plan §18 AN-2).
     *
     * @return whether it ended the assignment
     */
    boolean endIfAbsenceStreak(VacancyAssignmentSummary assignment, LocalDate date) {
        if (!assignment.active()) {
            return false;
        }
        int threshold = payrollSettingLookup.getNumber(PayrollSettingKey.AUTO_EXIT_ABSENCE_DAYS, date).intValue();
        List<Attendance> recent = attendances.findByVacancyApplicationIdOrderByAttendanceDateDesc(
                assignment.vacancyApplicationId(), PageRequest.of(0, threshold));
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
     * Package-private: the payroll sweep hands it to payroll with each worked day.
     */
    long minutesInShift(VacancyAssignmentSummary assignment, Attendance row) {
        int graceMinutes = settingService.getEffective(assignment.companyId(), row.getAttendanceDate()).graceMinutes();
        return ShiftPresence.minutesInShift(row.getCheckInAt(), row.getCheckOutAt(), row.getAttendanceDate(),
                assignment.shiftStartTime(), assignment.shiftEndTime(), graceMinutes, clock.getZone());
    }

    /**
     * Whether a day is final for pay and the trial clock (plan §18 AL-8, AJ-10): a {@code PRESENT} row, checked out,
     * with no pending decision about the day itself (a manual entry, a forgotten check-out, a late arrival or a normal
     * day in Manual mode), and for Piece Rate its units decided. A pending overtime or week-off decision doesn't hold
     * the day: it gates only its own extra credit. Package-private: the payroll sweep reads the same rules.
     *
     * @param current the day's current decisions
     */
    static boolean isFinalWorkedDay(Attendance row, List<AttendanceApproval> current, boolean pieceRate) {
        return row.getStatus() == AttendanceStatus.PRESENT
                && row.getCheckOutAt() != null
                && !AttendanceApprovals.dayHeld(current)
                && (!pieceRate || AttendanceApprovals.unitsDecided(current));
    }

    /** The vacancy's shift as payroll reads it (plan §18 AJ-7). Package-private: the payroll sweep sends it too. */
    static PayrollIngestionRequest.Shift shiftOf(VacancyAssignmentSummary assignment) {
        return new PayrollIngestionRequest.Shift(assignment.shiftStartTime(), assignment.shiftEndTime(),
                assignment.lunchDurationMinutes(), assignment.lunchPaid());
    }

    /**
     * An assignment's first employed day: the later of the day the worker was assigned (in the clock's zone) and the
     * vacancy's start date. Package-private: the close-out and the payroll sweep both start from it.
     */
    static LocalDate firstEmployedDay(VacancyAssignmentSummary assignment, ZoneId zone) {
        LocalDate assignedOn = assignment.assignmentStartedAt().atZone(zone).toLocalDate();
        LocalDate vacancyStart = assignment.vacancyStartDate();
        return vacancyStart != null && vacancyStart.isAfter(assignedOn) ? vacancyStart : assignedOn;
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
     * employed days (the first employed day to the vacancy's end date), a date after the assignment ended, any date of an
     * assignment that ended as a day-1 no-show (it earns nothing, AI-4), and any date of an application never accepted.
     * Package-private: manual entry checks the same.
     */
    void requireEmployedOn(VacancyAssignmentSummary assignment, LocalDate date) {
        Instant endedAt = assignment.assignmentEndedAt();
        if (!assignment.active() && endedAt == null) {
            throw new BusinessRuleException("This application was never accepted, so it has no working days to record.");
        }
        LocalDate endedOn = endedAt == null ? null : endedAt.atZone(clock.getZone()).toLocalDate();
        if (assignment.assignmentEndedReason() == AssignmentEndedReason.DAY1_NO_SHOW) {
            throw new BusinessRuleException("This assignment ended as a day-1 no-show on " + DATE.format(endedOn)
                    + ", so payroll pays none of its days; no day can be recorded for it.");
        }
        LocalDate first = firstEmployedDay(assignment, clock.getZone());
        LocalDate last = assignment.vacancyEndDate();
        if (date.isBefore(first) || (last != null && date.isAfter(last))) {
            throw new BusinessRuleException("The shift of " + DATE.format(date) + " is outside this assignment's working days ("
                    + DATE.format(first) + (last != null ? " to " + DATE.format(last) : " onwards") + ").");
        }
        if (endedOn != null && date.isAfter(endedOn)) {
            throw new BusinessRuleException("The assignment ended on " + DATE.format(endedOn) + ", so the shift of "
                    + DATE.format(date) + " can't be recorded: payroll pays no day after the ending.");
        }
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

    /** When the shift of {@code date} stops taking its check-out: its end plus the forgotten check-out cut-off (AL-10). */
    Instant cutOffAt(LocalDate date, VacancyAssignmentSummary assignment) {
        int hours = payrollSettingLookup.getNumber(PayrollSettingKey.FORGOTTEN_CHECKOUT_CUTOFF_HOURS, date).intValue();
        return ShiftWindow.cutOffAt(date, assignment.shiftStartTime(), assignment.shiftEndTime(), clock.getZone(), hours);
    }

    /** When the shift of {@code date} ends (the next day for a shift crossing midnight). */
    Instant shiftEndAt(LocalDate date, VacancyAssignmentSummary assignment) {
        return ShiftWindow.endAt(date, assignment.shiftStartTime(), assignment.shiftEndTime(), clock.getZone());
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

    /** The first day on/after {@code assignmentStartDate} that is NOT one of the vacancy's own week-off days - the day-1-no-show check's own "day 1" (never literally the start date if that happens to be a week-off day). */
    private static LocalDate firstNonWeekOffDayOnOrAfter(LocalDate assignmentStartDate, VacancyAssignmentSummary assignment) {
        LocalDate candidate = assignmentStartDate;
        while (assignment.weekOffDays().contains(candidate.getDayOfWeek())) {
            candidate = candidate.plusDays(1);
        }
        return candidate;
    }

    private static void requireActiveAssignment(VacancyAssignmentSummary assignment) {
        if (!assignment.active()) {
            throw new BusinessRuleException("This assignment is not currently active (already ended, or never accepted).");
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
     * those terms have no "starts after" value (no overtime then). The one rule both check-out and the payroll sweep
     * use: the sweep re-applies it to a check-out edited after the minutes were recorded (plan §18 AI-29).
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
     * before the check-in was never worked). Package-private: the payroll sweep re-checks paid overtime from it.
     */
    static Instant overtimeCountsFrom(Instant checkInAt, LocalDate attendanceDate, VacancyAssignmentSummary assignment,
                                      ZoneId zone) {
        Instant scheduledEnd = scheduledEndDateTime(attendanceDate, assignment.shiftStartTime(), assignment.shiftEndTime())
                .atZone(zone).toInstant();
        return checkInAt != null && checkInAt.isAfter(scheduledEnd) ? checkInAt : scheduledEnd;
    }

    /**
     * When the shift that starts on {@code attendanceDate} is scheduled to end (on the next day when the end is at or
     * before the start, so an end equal to the start is a 24-hour shift). The one shift-end formula: {@link ShiftWindow},
     * the payroll sweep's overtime cap and the forgotten check-out pre-fill all use it.
     */
    static LocalDateTime scheduledEndDateTime(LocalDate attendanceDate, LocalTime shiftStart, LocalTime shiftEnd) {
        boolean crossesMidnight = !shiftEnd.isAfter(shiftStart);
        LocalDate endDate = crossesMidnight ? attendanceDate.plusDays(1) : attendanceDate;
        return endDate.atTime(shiftEnd);
    }

    /**
     * What a check-out's transaction ended with: the recorded day, or (no view) the cut-off had passed and the day was
     * flagged as a forgotten check-out ({@code closedDate}, its cut-off and its pre-filled check-out, for the message).
     */
    private record CheckOutOutcome(AttendanceFactView view, LocalDate closedDate, Instant closedAt,
                                   Instant prefilledCheckOut) {

        static CheckOutOutcome recorded(AttendanceFactView view) {
            return new CheckOutOutcome(view, null, null, null);
        }

        static CheckOutOutcome closed(LocalDate date, Instant cutOff, Instant prefilledCheckOut) {
            return new CheckOutOutcome(null, date, cutOff, prefilledCheckOut);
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
