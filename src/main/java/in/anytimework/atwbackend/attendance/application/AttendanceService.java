package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.attendance.domain.ApprovalMode;
import in.anytimework.atwbackend.attendance.domain.ApprovalReason;
import in.anytimework.atwbackend.attendance.domain.ApprovalStatus;
import in.anytimework.atwbackend.attendance.domain.Attendance;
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
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.OptionalInt;
import java.util.UUID;

/**
 * Core of the attendance module: online check-in/check-out capture (with 1:1 face verification),
 * grace-window late-arrival/overtime computation, absence derivation for days nobody punched in for
 * ({@link #closeOutMissedDays}, feeding the 3-consecutive-absence auto-exit and day-1-no-show rules), and
 * trial-period pass/fail determination ({@link #isTrialPassed}). Zero permission checks (the controller's
 * job, same precedent as {@code VacancyService}/{@code VacancyApplicationService}).
 *
 * <p>Depends on the vacancy module ONLY through {@link VacancyAssignmentLookupService} (reads) and
 * {@link VacancyAssignmentEndingService} (the one write, ending an assignment for an attendance-driven
 * reason) - never a direct repository/entity reference, this codebase's standing cross-module-reference
 * convention. Depends on the leave module ONLY through {@link LeaveLookup} - see that interface's own
 * Javadoc for why it is currently a no-op placeholder.</p>
 *
 * <p><strong>What this class deliberately does NOT do</strong> (explicitly out of scope per the governing
 * spec): compute or store any "paid-from"/"paid-to" time, or any wage amount at all - the shared
 * {@code attendance} table schema has no such columns; a future payroll engine re-derives them on demand
 * from the raw {@code check_in_at}/{@code check_out_at} facts this class persists, this vacancy's shift
 * configuration, and the {@link AttendanceSettingService}'s own effective-dated grace value for that
 * historical date. This class only ever persists {@code overtime_minutes} (a duration, not an amount) and
 * the {@link AttendanceStatus}/{@link ApprovalStatus} facts a payroll engine will later consume.</p>
 */
@Service
public class AttendanceService {

    private static final Logger log = LoggerFactory.getLogger(AttendanceService.class);

    /** How many present days the trial clock reads at a time; it stops at the page where the trial is passed. */
    private static final int TRIAL_CLOCK_PAGE_SIZE = 31;

    private final AttendanceRepository attendances;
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

    public AttendanceService(AttendanceRepository attendances, VacancyAssignmentLookupService scheduleLookup,
                             VacancyAssignmentEndingService assignmentEnding, AttendanceSettingService settingService,
                             FaceAuthService faceAuthService, LeaveLookup leaveLookup,
                             PayrollSettingLookup payrollSettingLookup, VacancyPayTermsService vacancyPayTerms,
                             PayrollCreditIngestionService payroll, Clock clock,
                             PlatformTransactionManager transactionManager) {
        this.attendances = attendances;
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
     * Records an online check-in. Validates, in order:
     * <ol>
     *   <li>{@code vacancyApplicationId} exists and is currently an ACTIVE assignment (status ACCEPTED,
     *       not yet ended) - otherwise {@link ResourceNotFoundException}/{@link BusinessRuleException}.</li>
     *   <li>No already-open punch exists for this assignment (checked in without checking out) - a worker
     *       cannot check in twice in a row - otherwise {@link BusinessRuleException}.</li>
     *   <li>1:1 face verification against the claimed worker - rejected ({@link BusinessRuleException}) if
     *       not matched. Runs AFTER the open-punch check so a mis-pointed/duplicate request fails fast
     *       without an unnecessary face-auth call.</li>
     *   <li>No attendance row already exists for the resolved {@code attendanceDate} (one calendar day =
     *       one attendance record) - otherwise {@link BusinessRuleException}.</li>
     * </ol>
     * The calendar date this check-in belongs to is resolved via {@link #resolveAttendanceDate} (the
     * night-shift-belongs-to-the-start-date rule). GPS/mock-location/device-id are stored verbatim as raw
     * facts - never validated or used to block the check-in (the spec is explicit: real geofencing doesn't
     * exist yet, so there is nothing to compare the GPS against; see this method's own "future TODO" note
     * below). Routes to {@link ApprovalStatus#PENDING_APPROVAL} if this day is a late arrival (beyond the
     * company's grace window) and the company's {@code lateArrivalApprovalMode} is
     * {@link ApprovalMode#MANUAL}, or if this day falls on one of the vacancy's own {@code weekOffDays} and
     * {@code weekOffWorkApprovalMode} is {@code MANUAL} (late-arrival takes precedence if, unusually, both
     * conditions apply the same day - the single {@code approval_reason} column can only hold one value;
     * see this class's own Javadoc on that constraint).
     *
     * <p><strong>Future TODO, explicitly left undone per the spec</strong>: a real in/out-of-geofence
     * boolean is never computed here (geocoding doesn't exist yet, so there is nothing to compare the raw
     * GPS against) - only the raw coordinates and the device-reported mock-location flag are stored.</p>
     */
    @Transactional
    public AttendanceFactView checkIn(UUID vacancyApplicationId, byte[] imageBytes, String contentType, Double latitude,
                                  Double longitude, boolean mockLocation, String deviceId) {
        VacancyAssignmentSummary assignment = scheduleLookup.get(vacancyApplicationId);
        requireActiveAssignment(assignment);
        if (attendances.existsByVacancyApplicationIdAndCheckOutAtIsNull(vacancyApplicationId)) {
            throw new BusinessRuleException("This assignment already has an open check-in awaiting check-out.");
        }

        FaceVerificationResult verification = faceAuthService.verify(assignment.workerId(), imageBytes, contentType);
        if (!verification.matched()) {
            throw new BusinessRuleException("Face verification failed - the photo does not match the assigned worker.");
        }

        Instant now = clock.instant();
        LocalDate attendanceDate = resolveAttendanceDate(now, assignment.shiftStartTime(), assignment.shiftEndTime());
        if (attendances.findByVacancyApplicationIdAndAttendanceDate(vacancyApplicationId, attendanceDate).isPresent()) {
            throw new BusinessRuleException("An attendance record for " + attendanceDate + " already exists on this assignment.");
        }

        Attendance fact = new Attendance(vacancyApplicationId, attendanceDate, now, latitude, longitude,
                mockLocation, deviceId, true, verification.score());

        AttendanceSettingView settings = settingService.getEffective(assignment.companyId(), attendanceDate);
        boolean isLate = isLateArrival(now, attendanceDate, assignment.shiftStartTime(), settings.graceMinutes());
        boolean isWeekOffWork = assignment.weekOffDays().contains(attendanceDate.getDayOfWeek());
        if (isLate && settings.lateArrivalApprovalMode() == ApprovalMode.MANUAL) {
            fact.routeToApproval(ApprovalReason.LATE_ARRIVAL_MANUAL_MODE);
        } else if (isWeekOffWork && settings.weekOffWorkApprovalMode() == ApprovalMode.MANUAL) {
            fact.routeToApproval(ApprovalReason.WEEK_OFF_WORK_MANUAL_MODE);
        }

        fact = attendances.save(fact);
        return toView(fact);
    }

    /**
     * Completes the one currently-open punch for this assignment (resolved automatically - see
     * {@link AttendanceRepository#findOpenPunchForUpdate}'s own Javadoc for why the caller never
     * supplies an attendance id or date). Re-verifies the claimed worker's face the same way {@link #checkIn}
     * does. Applies the grace-window paid-to rules exactly as specified (see {@link #computeCheckOut}):
     * leaving before scheduled end, within grace after it, beyond grace without overtime, and beyond grace
     * WITH overtime are the four distinct outcomes. Routes to {@link ApprovalStatus#PENDING_APPROVAL} with
     * {@link ApprovalReason#OVERTIME_MANUAL_MODE} only if overtime applies AND the company's
     * {@code overtimeApprovalMode} is {@code MANUAL} AND this row is not ALREADY pending for a different
     * reason set at check-in (first-set-reason-wins - see {@link Attendance#routeToApproval}'s own
     * Javadoc).
     */
    @Transactional
    public AttendanceFactView checkOut(UUID vacancyApplicationId, byte[] imageBytes, String contentType, Double latitude,
                                   Double longitude, boolean mockLocation, String deviceId) {
        VacancyAssignmentSummary assignment = scheduleLookup.get(vacancyApplicationId);
        Attendance fact = attendances.findOpenPunchForUpdate(vacancyApplicationId)
                .orElseThrow(() -> new BusinessRuleException("No open check-in to check out of on this assignment."));

        FaceVerificationResult verification = faceAuthService.verify(assignment.workerId(), imageBytes, contentType);
        if (!verification.matched()) {
            throw new BusinessRuleException("Face verification failed - the photo does not match the assigned worker.");
        }

        Instant now = clock.instant();
        AttendanceSettingView settings = settingService.getEffective(assignment.companyId(), fact.getAttendanceDate());
        CheckOutComputation computation = computeCheckOut(fact.getCheckInAt(), now, fact.getAttendanceDate(), assignment,
                settings);

        fact.recordCheckOut(now, latitude, longitude, mockLocation, deviceId, true, verification.score(), computation.overtimeMinutes());
        if (computation.routeReason() != null && fact.getApprovalStatus() == ApprovalStatus.NOT_REQUIRED) {
            fact.routeToApproval(computation.routeReason());
        }

        fact = attendances.save(fact);
        return toView(fact);
    }

    /**
     * On-demand "close out missed days" - for every currently-active assignment, walks forward from the
     * day after its latest payroll credit (or its first employed day, if it has none yet; step 1f review: NOT from the
     * newest attendance row, so a day missed before a later check-in is filled too) through yesterday (today's shift
     * may still be ongoing, so today is never "missed" yet) or the
     * vacancy's own end date, whichever is earlier, creating a {@code SYSTEM_DERIVED} row for every
     * non-week-off day with no punch. The walk never starts before the assignment's first employed day: the
     * later of the day the worker was assigned and the vacancy's start date (payroll redesign step 1f - a worker
     * assigned a week before the vacancy starts is not absent, or a day-1 no-show, before it starts). No HTTP
     * endpoint exposes this on its own; the payroll sweep ({@link PayrollCreditSweepService#runSweep}) runs it
     * first, and it is callable on-demand (e.g. by a future scheduled job, or a developer/ops tool) - see this
     * project's deviations for why wiring an actual {@code @Scheduled} cron was deliberately not done
     * (no existing scheduling infrastructure confirmed in this codebase; an infra decision left for
     * explicit approval rather than silently added).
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
     * absences of its missed working days from the day after payroll's latest credit up to yesterday (or the vacancy's
     * end). Nothing for an assignment that is no longer active.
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
        LocalDate today = LocalDate.now(clock);
        LocalDate firstEmployedDay = firstEmployedDay(assignment, clock.getZone());
        LocalDate boundary = today.minusDays(1);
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
        boolean leaveCovers = leaveLookup.hasApprovedOrPendingLeave(vacancyApplicationId, date);
        // ON_LEAVE_PAID (SALARY-type, EL-balance-covered) is NOT produced here - see this class's own
        // Javadoc and LeaveLookup's: distinguishing it from ABSENT_EXCUSED requires EL-balance data this
        // phase does not compute. Every leave-covered day is conservatively ABSENT_EXCUSED for now (still
        // correctly never counts toward auto-exit either way).
        AttendanceStatus status = leaveCovers ? AttendanceStatus.ABSENT_EXCUSED : AttendanceStatus.ABSENT_UNEXCUSED;
        attendances.save(new Attendance(vacancyApplicationId, date, status));

        if (status == AttendanceStatus.ABSENT_EXCUSED) {
            return true;
        }

        if (isFirstExpectedDay) {
            assignmentEnding.endAssignment(assignment.vacancyId(), assignment.workerId(), AssignmentEndedReason.DAY1_NO_SHOW);
            return false;
        }

        int threshold = payrollSettingLookup.getNumber(PayrollSettingKey.AUTO_EXIT_ABSENCE_DAYS, date).intValue();
        List<Attendance> recent = attendances.findByVacancyApplicationIdOrderByAttendanceDateDesc(
                vacancyApplicationId, PageRequest.of(0, threshold));
        boolean allUnexcused = recent.size() == threshold
                && recent.stream().allMatch(a -> a.getStatus() == AttendanceStatus.ABSENT_UNEXCUSED);
        if (allUnexcused) {
            assignmentEnding.endAssignment(assignment.vacancyId(), assignment.workerId(), AssignmentEndedReason.AUTO_EXIT_ABSENCE);
            return false;
        }
        return true;
    }

    /**
     * Trial-period pass/fail, determined purely by cumulative PAID WORKED TIME (never wall-clock
     * calendar time) - see this method's own threshold derivation in {@link #trialThresholdMinutes}.
     * {@code true} when no trial is configured at all (trivially satisfied - there is nothing to pass).
     *
     * <p>Plan §18 AL-8 (fixes a 22 Dec bug): each final day ({@link #isFinalWorkedDay}) counts its share of the
     * shift's paid minutes (the paid minutes × the minutes present inside the shift ÷ the shift's minutes: time before
     * the shift, after it and an unpaid lunch never count), the same measure payroll pays by and the publish fit check
     * uses. A day still waiting for approval counts nothing yet, and overtime never counts. Each paid-leave day counts
     * one shift's paid minutes. Both sides are compared multiplied by the shift's minutes, in whole numbers, so a part
     * day's share is never rounded and an exact tie is never pushed over the line. The present days are read in date
     * order, a page at a time, and the reading stops as soon as the trial is passed.</p>
     * A query, not an action: this never pays anyone or mutates anything (the actual financial
     * consequence is explicitly a later payroll phase's job) - callers re-evaluate it whenever they need
     * the current answer (e.g. at the same point the 3-consecutive-absence auto-exit fires, per the
     * governing spec's "trial outcome is only ever finally settled at that point" rule - this method
     * itself does not special-case that moment, it simply always reports the true current state).
     */
    @Transactional(readOnly = true)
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
            for (Attendance row : rows) {
                if (isFinalWorkedDay(row, pieceRate)) {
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
     * Whether a day is final for pay: a {@code PRESENT} row with nothing pending approval, checked out, and for Piece
     * Rate its units approved - the days the payroll sweep credits. The trial clock counts only these (plan §18 AL-8),
     * so a day still waiting for approval never passes a trial. Package-private: the sweep shares the units rule.
     */
    static boolean isFinalWorkedDay(Attendance row, boolean pieceRate) {
        return row.getStatus() == AttendanceStatus.PRESENT
                && row.getApprovalStatus() != ApprovalStatus.PENDING_APPROVAL
                && row.getCheckOutAt() != null
                && (!pieceRate || unitsApproved(row));
    }

    /** Whether a Piece Rate day's units are approved (by a second admin, or self-approved when no other admin can). */
    static boolean unitsApproved(Attendance row) {
        return row.getUnitsApprovalStatus() == ApprovalStatus.APPROVED
                || row.getUnitsApprovalStatus() == ApprovalStatus.SELF_APPROVED;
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

    /**
     * Which calendar date a check-in happening right now belongs to - the night-shift-belongs-to-the-
     * start-date rule. For a shift that does not cross midnight, this is always simply today. For one that
     * does (shiftEnd at/before shiftStart), a check-in occurring before today's own {@code shiftEnd}
     * time-of-day belongs to YESTERDAY's shift (still ongoing into these early-morning hours); everything
     * else - including the "dead window" between yesterday's shiftEnd and today's shiftStart, an unusual
     * early check-in - defaults to TODAY's upcoming/just-started shift, the more sensible fallback since
     * there is no "ongoing" shift to attribute it to instead.
     */
    private LocalDate resolveAttendanceDate(Instant checkInAt, LocalTime shiftStart, LocalTime shiftEnd) {
        ZonedDateTime nowZoned = checkInAt.atZone(clock.getZone());
        LocalDate today = nowZoned.toLocalDate();
        if (shiftEnd.isAfter(shiftStart)) {
            return today; // does not cross midnight
        }
        return nowZoned.toLocalTime().isBefore(shiftEnd) ? today.minusDays(1) : today;
    }

    private boolean isLateArrival(Instant checkInAt, LocalDate attendanceDate, LocalTime shiftStart, int graceMinutes) {
        Instant scheduledStart = attendanceDate.atTime(shiftStart).atZone(clock.getZone()).toInstant();
        Instant graceDeadline = scheduledStart.plus(graceMinutes, ChronoUnit.MINUTES);
        return checkInAt.isAfter(graceDeadline);
    }

    /**
     * The four worked-example outcomes, exactly as specified: leaving before scheduled end (actual time,
     * no grace at all); within grace after it (paid to scheduled end, same as {@code <=} the grace
     * boundary); beyond grace without overtime applying (STILL paid to scheduled end - "unless overtime
     * applies" is the only escape); beyond grace WITH overtime applying (the full actual time past shift
     * end is paid/recorded, not just the configured minimum, once that minimum is actually met).
     *
     * <p>The minimum is Overtime Pay's "starts after" hours locked with the vacancy's pay terms on the attendance
     * date (payroll redesign step 1e, {@link VacancyPayTermsService#overtimeStartsAfterHours}); no locked value
     * (no Overtime Pay in the version, or no terms) means overtime never applies.</p>
     */
    private CheckOutComputation computeCheckOut(Instant checkInAt, Instant checkOutAt, LocalDate attendanceDate,
                                                VacancyAssignmentSummary assignment, AttendanceSettingView settings) {
        Instant overtimeFrom = overtimeCountsFrom(checkInAt, attendanceDate, assignment, clock.getZone());
        long minutesPastShiftEnd = Duration.between(overtimeFrom, checkOutAt).toMinutes();

        if (minutesPastShiftEnd < 0 || minutesPastShiftEnd <= settings.graceMinutes()) {
            return new CheckOutComputation(null, null);
        }
        if (!assignment.overtimeAllowed()) {
            return new CheckOutComputation(null, null);
        }
        OptionalInt minimum = minimumOvertimeMinutes(assignment, attendanceDate, settings);
        boolean overtimeApplies = minimum.isPresent() && minutesPastShiftEnd >= minimum.getAsInt();
        if (!overtimeApplies) {
            return new CheckOutComputation(null, null);
        }
        ApprovalReason reason = settings.overtimeApprovalMode() == ApprovalMode.MANUAL ? ApprovalReason.OVERTIME_MANUAL_MODE : null;
        return new CheckOutComputation((int) minutesPastShiftEnd, reason);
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
     * before the start). Package-private: the payroll sweep caps paid overtime at the time from this to the check-out.
     */
    static LocalDateTime scheduledEndDateTime(LocalDate attendanceDate, LocalTime shiftStart, LocalTime shiftEnd) {
        boolean crossesMidnight = !shiftEnd.isAfter(shiftStart);
        LocalDate endDate = crossesMidnight ? attendanceDate.plusDays(1) : attendanceDate;
        return endDate.atTime(shiftEnd);
    }

    /** {@code overtimeMinutes} null means "none recorded"; {@code routeReason} null means "no new approval routing triggered by checkout" (either condition didn't apply, or overtime applies but the company's mode is AUTO). */
    private record CheckOutComputation(Integer overtimeMinutes, ApprovalReason routeReason) {
    }

    private static AttendanceFactView toView(Attendance f) {
        return new AttendanceFactView(f.getId(), f.getVacancyApplicationId(), f.getAttendanceDate(), f.getStatus(), f.getEntryMethod(),
                f.getCheckInAt(), f.getCheckInLatitude(), f.getCheckInLongitude(), f.isCheckInMockLocation(), f.getCheckInDeviceId(),
                f.getCheckInFaceVerified(), f.getCheckInFaceScore(), f.getCheckOutAt(), f.getCheckOutLatitude(), f.getCheckOutLongitude(),
                f.isCheckOutMockLocation(), f.getCheckOutDeviceId(), f.getCheckOutFaceVerified(), f.getCheckOutFaceScore(),
                f.getOvertimeMinutes(), f.getApprovalStatus(), f.getApprovalReason(), f.getApprovedByAdminId(), f.getApprovedAt(),
                f.getRecordedByAdminId(), f.getCreatedAt());
    }
}
