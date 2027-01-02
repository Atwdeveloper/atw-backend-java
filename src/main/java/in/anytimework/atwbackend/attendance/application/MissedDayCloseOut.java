package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.attendance.domain.Attendance;
import in.anytimework.atwbackend.attendance.domain.AttendancePayProgressRepository;
import in.anytimework.atwbackend.attendance.domain.AttendanceRepository;
import in.anytimework.atwbackend.attendance.domain.AttendanceStatus;
import in.anytimework.atwbackend.attendance.jobs.application.PayrollCreditSweepService;
import in.anytimework.atwbackend.attendance.leave.application.LeaveLookup;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollSettingLookup;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentEndingService;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentLookupService;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentSummary;
import in.anytimework.atwbackend.vacancy.domain.AssignmentEndedReason;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * The close-out of missed days (plan §18 AP-5, AP-6): the absences (excused or unexcused) of the working days nobody
 * punched in for, each assignment in its own {@code REQUIRES_NEW} transaction, and the rules they feed: the
 * consecutive-absence auto-exit and the day-1 no-show. Split out of {@link AttendanceService} as a pure move (plan
 * {@code docs/payroll-redesign-plan.md} §18 BC-10): the service builds one in its constructor over its own
 * collaborators and its own {@code REQUIRES_NEW} template, and its public methods delegate here.
 *
 * <p>Not a bean, and it never calls back into the service: a call through the service's Spring proxy could start or
 * join a transaction differently from the plain calls the service made before the split.</p>
 */
final class MissedDayCloseOut {

    /** Still {@code AttendanceService}'s logger: the log category stays what it was before the split. */
    private static final Logger log = LoggerFactory.getLogger(AttendanceService.class);

    private final AttendanceRepository attendances;
    private final VacancyAssignmentLookupService scheduleLookup;
    private final VacancyAssignmentEndingService assignmentEnding;
    private final LeaveLookup leaveLookup;
    private final PayrollSettingLookup payrollSettingLookup;
    private final AttendancePayProgressRepository payProgress;
    private final CreditedDayLock creditedDayLock;
    /** The company festivals (step 2f): a festival is a day off like a week-off. */
    private final FestivalCalendar festivalCalendar;
    private final Clock clock;
    /** {@link AttendanceService}'s own {@code REQUIRES_NEW} template (the same instance its check-out uses). */
    private final TransactionTemplate requiresNewTransaction;

    MissedDayCloseOut(AttendanceRepository attendances, VacancyAssignmentLookupService scheduleLookup,
                      VacancyAssignmentEndingService assignmentEnding, LeaveLookup leaveLookup,
                      PayrollSettingLookup payrollSettingLookup, AttendancePayProgressRepository payProgress,
                      CreditedDayLock creditedDayLock, FestivalCalendar festivalCalendar, Clock clock,
                      TransactionTemplate requiresNewTransaction) {
        this.attendances = attendances;
        this.scheduleLookup = scheduleLookup;
        this.assignmentEnding = assignmentEnding;
        this.leaveLookup = leaveLookup;
        this.payrollSettingLookup = payrollSettingLookup;
        this.payProgress = payProgress;
        this.creditedDayLock = creditedDayLock;
        this.festivalCalendar = festivalCalendar;
        this.clock = clock;
        this.requiresNewTransaction = requiresNewTransaction;
    }

    /**
     * On-demand "close out missed days" - for every currently-active assignment, walks forward from the day
     * after its settled mark (plan §18 AP-5: every employed day up to the mark is credited in full or pays nothing),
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
    int closeOutMissedDays() {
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
     * ({@link CreditedDayLock#lockDays}, plan §18 AP-6: the first lock of the global lock order), so a manual entry or
     * a row-less paid day off of the same assignment runs wholly before or wholly after it. Nothing for an assignment
     * that is no longer active.
     *
     * @return how many new {@code SYSTEM_DERIVED} rows were created
     * @throws ResourceNotFoundException if the assignment doesn't exist
     */
    int closeOutMissedDays(UUID vacancyApplicationId) {
        Integer processed = requiresNewTransaction.execute(
                status -> closeOutMissedDaysForAssignment(vacancyApplicationId));
        return processed != null ? processed : 0;
    }

    private int closeOutMissedDaysForAssignment(UUID vacancyApplicationId) {
        creditedDayLock.lockDays(vacancyApplicationId); // first, before any row (plan §18 AP-6)
        VacancyAssignmentSummary assignment = scheduleLookup.get(vacancyApplicationId);
        if (!assignment.active()) {
            return 0;
        }
        LocalDate firstEmployedDay = assignment.firstEmployedDay(clock.getZone());
        LocalDate boundary = AttendanceService.lastEndedShiftDate(assignment, clock);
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
        // A festival is a day off like a week-off (step 2f, plan §18 AY-5, AY-7): no absence is recorded for it, and
        // the day-1 check waits for the first day that is neither.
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
    private boolean closeOutOneDay(UUID vacancyApplicationId, LocalDate date, VacancyAssignmentSummary assignment,
                                   boolean isFirstExpectedDay) {
        if (attendances.findByVacancyApplicationIdAndAttendanceDate(vacancyApplicationId, date).isPresent()) {
            return true; // already covered (e.g. a punch recorded after all) - nothing to derive
        }
        // ON_LEAVE_PAID (SALARY-type, EL-balance-covered) is NOT produced here - see AttendanceService's own
        // Javadoc and LeaveLookup's: distinguishing it from ABSENT_EXCUSED requires EL-balance data this
        // phase does not compute. Every leave-covered day is conservatively ABSENT_EXCUSED for now (still
        // correctly never counts toward auto-exit either way).
        AttendanceStatus status = absenceStatus(vacancyApplicationId, date);
        attendances.save(new Attendance(vacancyApplicationId, date, status));

        if (status == AttendanceStatus.ABSENT_EXCUSED) {
            return true;
        }

        if (isFirstExpectedDay) {
            assignmentEnding.endAssignment(assignment.vacancyId(), assignment.workerId(),
                    AssignmentEndedReason.DAY1_NO_SHOW);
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
     * row is skipped exactly like a week-off with no row, so it neither breaks nor extends a run (plan §18 AP-3). Run
     * by the close-out after each absence it records, and after a manual entry on a working day is rejected (it becomes
     * an absence, plan §18 AN-2; one rejected on a week-off becomes {@code WEEK_OFF}, never an absence, AP-3).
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
            assignmentEnding.endAssignment(assignment.vacancyId(), assignment.workerId(),
                    AssignmentEndedReason.AUTO_EXIT_ABSENCE);
            return true;
        }
        return false;
    }
}
