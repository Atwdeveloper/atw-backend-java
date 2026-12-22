package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.attendance.application.PayrollSweepResult.Problem;
import in.anytimework.atwbackend.attendance.application.PayrollSweepResult.Waiting;
import in.anytimework.atwbackend.attendance.application.PayrollSweepResult.WaitingReason;
import in.anytimework.atwbackend.attendance.domain.ApprovalStatus;
import in.anytimework.atwbackend.attendance.domain.ApprovalSubject;
import in.anytimework.atwbackend.attendance.domain.Attendance;
import in.anytimework.atwbackend.attendance.domain.AttendanceApproval;
import in.anytimework.atwbackend.attendance.domain.AttendanceRepository;
import in.anytimework.atwbackend.attendance.domain.AttendanceStatus;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCreditIngestionService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest.Day;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest.DayKind;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest.Shift;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest.Trial;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.shared.exception.ApplicationException;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentEndingService;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentLookupService;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentSummary;
import in.anytimework.atwbackend.vacancy.domain.AssignmentEndedReason;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The payroll sweep (plan §8.2 flow 3, step 1f): turns attendance into payroll credits, one assignment and one day at
 * a time, and settles the assignments whose payroll is finished.
 *
 * <p><b>Why it lives in attendance, not payroll.</b> Vacancy and attendance call payroll, never the other way round
 * (Spring Modulith's {@code ModularityTests} fail on a cycle). This module may read both the vacancy module (through
 * {@link VacancyAssignmentLookupService}) and payroll's public API, so it is the one place that can walk an
 * assignment's attendance and hand each day to payroll. All the money is worked out in payroll
 * ({@link PayrollCreditIngestionService}); this class only decides which days are final and what their facts are.</p>
 *
 * <p><b>A run</b> ({@link #runSweep}) first runs the attendance close-out (an absence row for every past working day
 * nobody checked in for; it can also end assignments: day-1 no-show, auto-exit), then sweeps every accepted assignment
 * whose payroll isn't settled yet. One assignment failing never stops the others; it is reported as a problem.</p>
 *
 * <p><b>One assignment</b> ({@link #sweepOne}), all dates in the clock's zone (IST):</p>
 * <ol>
 *   <li><b>Employed window.</b> It starts on the first employed day: the later of the day the worker was assigned and
 *       the vacancy's start date. It ends on the vacancy's end date, or earlier on the leaving day of an ended
 *       assignment: a day-1 no-show has no employed day at all; an auto-exit ends on the absence that triggered it
 *       (the latest attendance row on or before the ending); any other ending ends on the day it happened when the
 *       worker has an attendance row that day, else on the day before. The leaving day never depends on when a
 *       background job happened to run (plan §18 AI-4).</li>
 *   <li><b>Days walked.</b> From the day after the latest credit (or the first employed day) to the last shift that has
 *       ended or the end of the window, whichever comes first: today may still be going on, and a shift crossing
 *       midnight still takes yesterday's check-in until its end today (the close-out's boundary, plan §18 AO-9). The
 *       days' attendance rows and their decisions are read from one snapshot.</li>
 *   <li><b>Each day.</b> A worked day (present, checked out, every decision on it made, Piece Rate units decided) is
 *       handed to payroll with its facts: the overtime an approver allowed (or the recorded minutes when the company
 *       doesn't approve overtime), the units allowed (0 when rejected), and whether its week-off extra was rejected
 *       (step 1h-2). Any pending decision holds the day, a pending overtime or week-off one too: a day's credits are
 *       made once. A week-off without a row is a paid day off on a Salary vacancy (so a full month pays the whole
 *       salary) and nothing otherwise. Absences and leave earn no credit (an EL leave day is paid later from the EL
 *       fund, Phase 2). A day that isn't final yet stops the walk and is reported as {@link Waiting}: the next run
 *       picks up from there. A working day with no row at all stops an active assignment's walk (the close-out
 *       records absences up to the same last ended shift, so the row is genuinely missing) but is an unpaid absence
 *       on an ended one (the close-out never visits ended assignments).</li>
 *   <li><b>Trial.</b> An unpaid trial that isn't passed yet makes payroll save the credits HELD. Passed: the held
 *       credits are released before the walk. Not passed when the assignment finishes: they are forfeited (the
 *       approved rule, also applied to a vacancy that simply reached its end date). The trial rule itself is
 *       {@link AttendanceService#isTrialPassed}.</li>
 *   <li><b>Settling.</b> An assignment is finished once its window has ended (its last day's shift is over) and
 *       every day of it was walked; with no HELD credit left it is marked settled, and the sweep stops visiting
 *       it.</li>
 * </ol>
 *
 * <p><b>Transactions.</b> This class writes nothing in a transaction of its own: each payroll call (a day's credits, a
 * release, a forfeit) and the settle mark is its own transaction in the module that owns the data. Its only
 * transaction is the read-only REPEATABLE READ one that reads the walked days and their decisions together. A
 * failing day keeps the days before it, and calling the sweep again is always safe: payroll never credits a day
 * twice.</p>
 */
@Service
public class PayrollCreditSweepService {

    private static final Logger log = LoggerFactory.getLogger(PayrollCreditSweepService.class);

    /** The problem text for a failure this class didn't expect; the details go to the server log only. */
    static final String UNEXPECTED_ERROR = "Unexpected error; see the server logs.";

    private final AttendanceRepository attendances;
    private final AttendanceApprovals approvals;
    private final AttendanceService attendanceService;
    private final VacancyAssignmentLookupService assignmentLookup;
    private final VacancyAssignmentEndingService assignmentEnding;
    private final PayrollCreditIngestionService payroll;
    private final Clock clock;
    /**
     * Reads the walked days and their decisions from ONE snapshot (read-only, REPEATABLE READ): approve and reject
     * change a day and its decision together, and two separate reads could see the old day with the new decision.
     */
    private final TransactionTemplate snapshotRead;

    public PayrollCreditSweepService(AttendanceRepository attendances, AttendanceApprovals approvals,
                                     AttendanceService attendanceService,
                                     VacancyAssignmentLookupService assignmentLookup,
                                     VacancyAssignmentEndingService assignmentEnding,
                                     PayrollCreditIngestionService payroll, Clock clock,
                                     PlatformTransactionManager transactionManager) {
        this.attendances = attendances;
        this.approvals = approvals;
        this.attendanceService = attendanceService;
        this.assignmentLookup = assignmentLookup;
        this.assignmentEnding = assignmentEnding;
        this.payroll = payroll;
        this.clock = clock;
        this.snapshotRead = new TransactionTemplate(transactionManager);
        this.snapshotRead.setReadOnly(true);
        this.snapshotRead.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }

    /**
     * One full run: the attendance close-out first ({@link AttendanceService#closeOutMissedDays}), then
     * {@link #sweepOne} for every accepted assignment whose payroll isn't settled. Callable on demand (no scheduled
     * trigger exists yet).
     *
     * <p>An assignment that fails is reported in {@link PayrollSweepResult#problems} and the run goes on with the
     * others. A business failure (for example a missing Payroll Setting or minimum wage) keeps its own message, which
     * tells the admin what to set up; anything else is logged with its stack trace and reported as "Unexpected error;
     * see the server logs.", so database or constraint details never reach the response. The credits an assignment
     * got before it failed are still counted.</p>
     */
    public PayrollSweepResult runSweep() {
        int absencesRecorded = attendanceService.closeOutMissedDays();
        int visited = 0;
        int daysProcessed = 0;
        int creditsCreated = 0;
        int settled = 0;
        int problemCount = 0;
        int waitingCount = 0;
        List<Problem> problems = new ArrayList<>();
        List<Waiting> waiting = new ArrayList<>();
        for (UUID vacancyApplicationId : assignmentLookup.findAssignmentIdsToSweep()) {
            visited++;
            Progress progress = new Progress();
            try {
                SweepOutcome outcome = sweep(vacancyApplicationId, progress);
                if (outcome.settled()) {
                    settled++;
                }
                if (outcome.waiting() != null) {
                    waitingCount++;
                    if (waiting.size() < PayrollSweepResult.MAX_LISTED) {
                        waiting.add(outcome.waiting());
                    }
                }
            } catch (ApplicationException e) {
                log.warn("Payroll sweep stopped for assignment {}: {}", vacancyApplicationId, e.getMessage());
                problemCount++;
                if (problems.size() < PayrollSweepResult.MAX_LISTED) {
                    problems.add(new Problem(vacancyApplicationId,
                            e.getMessage() != null ? e.getMessage() : UNEXPECTED_ERROR));
                }
            } catch (RuntimeException e) {
                log.error("Payroll sweep failed for assignment {}", vacancyApplicationId, e);
                problemCount++;
                if (problems.size() < PayrollSweepResult.MAX_LISTED) {
                    problems.add(new Problem(vacancyApplicationId, UNEXPECTED_ERROR));
                }
            }
            daysProcessed += progress.daysProcessed;
            creditsCreated += progress.creditsCreated;
        }
        return new PayrollSweepResult(absencesRecorded, visited, daysProcessed, creditsCreated, settled, problemCount,
                problems, waitingCount, waiting);
    }

    /**
     * Sweeps one assignment (see the class Javadoc for the rules): credits its final employed days up to the last
     * ended shift, releases or forfeits its held trial credits, and settles it when it is finished. Public so
     * integration tests can sweep just their own assignment.
     *
     * @throws in.anytimework.atwbackend.shared.exception.ResourceNotFoundException when the application doesn't exist
     * @throws BusinessRuleException when it was never accepted, or payroll can't credit a day as set up (the days
     *                               before that day stay credited)
     */
    public SweepOutcome sweepOne(UUID vacancyApplicationId) {
        return sweep(vacancyApplicationId, new Progress());
    }

    private SweepOutcome sweep(UUID vacancyApplicationId, Progress progress) {
        VacancyAssignmentSummary assignment = assignmentLookup.get(vacancyApplicationId);
        boolean ended = assignment.assignmentEndedAt() != null;
        if (!assignment.active() && !ended) {
            throw new BusinessRuleException("This application was never accepted, so it has no payroll to sweep.");
        }
        ZoneId zone = clock.getZone();
        LocalDate start = AttendanceService.firstEmployedDay(assignment, zone);
        LocalDate employedEnd = lastEmployedDay(vacancyApplicationId, assignment, start, zone);
        // A shift is walked once it has ended, like the close-out: one crossing midnight still takes yesterday's
        // check-in until its end today (AO-9).
        LocalDate lastEnded = AttendanceService.lastEndedShiftDate(assignment, clock);
        LocalDate walkEnd = employedEnd != null && employedEnd.isBefore(lastEnded) ? employedEnd : lastEnded;

        boolean trialOn = trialOn(assignment);
        boolean trialPassed = !trialOn || attendanceService.isTrialPassed(vacancyApplicationId);
        if (trialOn && trialPassed && payroll.hasHeldCredits(vacancyApplicationId)) {
            payroll.releaseHeldCredits(vacancyApplicationId);
        }

        LocalDate from = payroll.latestCreditDate(vacancyApplicationId).map(d -> d.plusDays(1))
                .filter(d -> d.isAfter(start)).orElse(start);
        Waiting waiting = null;
        if (!from.isAfter(walkEnd)) {
            PayStructureType type = PayStructureType.valueOf(assignment.vacancyType().name());
            Shift shift = AttendanceService.shiftOf(assignment);
            // A day-1 no-show gets nothing at all (AI-4; once ended, leavingDay walks nothing), so a Salary week-off
            // before the worker's first attendance waits for day 1 instead of being paid now: day 1 may still turn out
            // a no-show (step 1f review). Today's check-in counts as attendance.
            boolean beforeDayOne = type == PayStructureType.SALARY && !ended
                    && hasWorkingDay(assignment, start, employedEnd)
                    && attendances.findLatestAttendanceDate(vacancyApplicationId).isEmpty();
            Walk walk = new Walk(vacancyApplicationId, assignment, type, shift, ended, trialOn, trialPassed,
                    trialOn ? trialWindowEnd(assignment, start) : null, beforeDayOne);
            waiting = walkDays(walk, from, walkEnd, progress);
        }

        boolean finished = waiting == null && employedEnd != null && !employedEnd.isAfter(walkEnd);
        boolean settled = finished && settle(vacancyApplicationId, trialOn, assignment.vacancyEndDate());
        return new SweepOutcome(vacancyApplicationId, progress.daysProcessed, progress.creditsCreated, settled,
                waiting);
    }

    /**
     * Walks {@code from..to}, handing each final employed day to payroll.
     *
     * @return the first day that isn't final, or {@code null} when every day was walked
     */
    private Waiting walkDays(Walk walk, LocalDate from, LocalDate to, Progress progress) {
        UUID id = walk.vacancyApplicationId();
        DaysRead read = snapshotRead.execute(status -> {
            Map<LocalDate, Attendance> days = attendances
                    .findByVacancyApplicationIdInAndAttendanceDateBetweenOrderByAttendanceDateAsc(List.of(id), from, to)
                    .stream()
                    .collect(Collectors.toMap(Attendance::getAttendanceDate, Function.identity()));
            return new DaysRead(days, approvals.currentByDay(days.values().stream().map(Attendance::getId).toList()));
        });
        Map<LocalDate, Attendance> rows = read.rows();
        Map<UUID, List<AttendanceApproval>> decisions = read.decisions();
        for (LocalDate date = from; !date.isAfter(to); date = date.plusDays(1)) {
            Attendance row = rows.get(date);
            boolean weekOff = walk.assignment().weekOffDays().contains(date.getDayOfWeek());
            if (row == null) {
                if (weekOff) {
                    if (walk.type() == PayStructureType.SALARY) {
                        if (walk.beforeDayOne()) {
                            return new Waiting(id, date, WaitingReason.FIRST_DAY_PENDING);
                        }
                        ingest(walk, Day.paidDayOff(date), progress); // Salary pays every employed day (AI-3)
                    }
                    continue;
                }
                if (walk.ended()) {
                    continue; // an ended assignment's missing working day is an unpaid absence (AI-19)
                }
                return new Waiting(id, date, WaitingReason.ATTENDANCE_MISSING);
            }
            List<AttendanceApproval> current = decisions.getOrDefault(row.getId(), List.of());
            if (current.stream().anyMatch(a -> a.isPending() && a.getSubject() != ApprovalSubject.UNITS)) {
                return new Waiting(id, date, WaitingReason.APPROVAL_PENDING);
            }
            if (row.getStatus() != AttendanceStatus.PRESENT) {
                continue; // ABSENT_EXCUSED / ABSENT_UNEXCUSED / ON_LEAVE_PAID: no credit (EL: the fund pays, Phase 2)
            }
            if (row.getCheckOutAt() == null) {
                return new Waiting(id, date, WaitingReason.CHECKOUT_MISSING);
            }
            boolean pieceRate = walk.type() == PayStructureType.PIECE_RATE;
            if (pieceRate && !AttendanceApprovals.unitsDecided(current)) {
                return new Waiting(id, date, WaitingReason.UNITS_PENDING); // not recorded yet, or waiting for approval
            }
            boolean weekOffWorkRejected = weekOff
                    && AttendanceApprovals.currentOf(current, ApprovalSubject.WEEK_OFF_WORK)
                            .filter(a -> a.getStatus() == ApprovalStatus.REJECTED).isPresent();
            Day worked = new Day(date, DayKind.WORKED, weekOff, row.getId(), row.getCheckInAt(), row.getCheckOutAt(),
                    paidOvertimeMinutes(walk.assignment(), row, current),
                    pieceRate ? AttendanceApprovals.paidUnits(current) : null,
                    Math.toIntExact(attendanceService.minutesInShift(walk.assignment(), row)), weekOffWorkRejected);
            ingest(walk, worked, progress);
        }
        return null;
    }

    private void ingest(Walk walk, Day day, Progress progress) {
        int created = payroll.ingestDay(walk.request(day));
        progress.daysProcessed++;
        progress.creditsCreated += created;
    }

    /**
     * The overtime minutes payroll pays for a worked day: what its decided {@code OVERTIME} decision allows (the
     * approved minutes, perhaps fewer than recorded; none when rejected), or the recorded minutes when the day has no
     * overtime decision (the company's overtime mode was Auto) - but never more than the time from the scheduled shift
     * end (on the next day for a shift that crosses midnight; the check-in when the worker only came after it) to the
     * check-out, and nothing when that time doesn't pass the check-out rule (beyond the grace, at least the "starts
     * after" hours). Plan §18 AI-29: a manual edit of the check-out doesn't recompute the recorded minutes, so the
     * sweep re-checks them against the check-out on file. {@code null} when the vacancy doesn't allow overtime or
     * nothing is left to pay.
     *
     * @param current the day's current decisions (none of them pending: the walk waits for those)
     */
    Integer paidOvertimeMinutes(VacancyAssignmentSummary assignment, Attendance row, List<AttendanceApproval> current) {
        Optional<AttendanceApproval> decision = AttendanceApprovals.currentOf(current, ApprovalSubject.OVERTIME);
        Integer recorded;
        if (decision.isEmpty()) {
            recorded = row.getOvertimeMinutes(); // Auto mode: no decision, the recorded minutes are paid
        } else {
            // Approved: the minutes the approver allowed; rejected: none.
            recorded = decision.get().getStatus().approved() ? decision.get().getApprovedMinutes() : null;
        }
        if (!assignment.overtimeAllowed() || recorded == null || recorded <= 0) {
            return null;
        }
        Instant overtimeFrom = AttendanceService.overtimeCountsFrom(row.getCheckInAt(), row.getAttendanceDate(),
                assignment, clock.getZone());
        long afterShiftEnd = Math.max(0, Duration.between(overtimeFrom, row.getCheckOutAt()).toMinutes());
        OptionalInt minimum = attendanceService.minimumOvertimeMinutes(assignment, row.getAttendanceDate());
        if (minimum.isEmpty() || afterShiftEnd < minimum.getAsInt()) {
            return null; // e.g. the check-out was edited back inside the grace or below the "starts after" hours
        }
        long paid = Math.min(recorded, afterShiftEnd);
        return paid > 0 ? Integer.valueOf((int) paid) : null;
    }

    /**
     * Whether the employed window from {@code start} to {@code end} ({@code null} = open) has a working day (not a
     * week-off). Looks at most one week ahead, so a week of nothing but week-offs can't loop.
     */
    private static boolean hasWorkingDay(VacancyAssignmentSummary assignment, LocalDate start, LocalDate end) {
        LocalDate last = start.plusDays(6);
        if (end != null && end.isBefore(last)) {
            last = end;
        }
        for (LocalDate date = start; !date.isAfter(last); date = date.plusDays(1)) {
            if (!assignment.weekOffDays().contains(date.getDayOfWeek())) {
                return true;
            }
        }
        return false;
    }

    /**
     * The last employed day, or {@code null} while there is none yet (not ended and no vacancy end date): the vacancy's
     * end date, or the leaving day of an ended assignment when that comes first.
     */
    private LocalDate lastEmployedDay(UUID vacancyApplicationId, VacancyAssignmentSummary assignment, LocalDate start,
                                      ZoneId zone) {
        LocalDate end = assignment.vacancyEndDate();
        if (assignment.assignmentEndedAt() != null) {
            LocalDate leavingDay = leavingDay(vacancyApplicationId, assignment, start, zone);
            if (end == null || leavingDay.isBefore(end)) {
                end = leavingDay;
            }
        }
        return end;
    }

    /**
     * An ended assignment's last employed day (plan §18 AI-4). A day-1 no-show has none: the day before the first
     * employed day, so nothing is credited (a build choice for the PO to confirm). An auto-exit ends on the absence
     * that triggered it, the latest attendance row on or before the ending. Any other ending (company removal, ...)
     * ends on the day it happened when the worker has an attendance row that day (removed after the shift), else on
     * the day before.
     */
    private LocalDate leavingDay(UUID vacancyApplicationId, VacancyAssignmentSummary assignment, LocalDate start,
                                 ZoneId zone) {
        LocalDate endedOn = assignment.assignmentEndedAt().atZone(zone).toLocalDate();
        AssignmentEndedReason reason = assignment.assignmentEndedReason();
        if (reason == AssignmentEndedReason.DAY1_NO_SHOW) {
            return start.minusDays(1);
        }
        Optional<LocalDate> latestRowByThen =
                attendances.findLatestAttendanceDateOnOrBefore(vacancyApplicationId, endedOn);
        if (reason == AssignmentEndedReason.AUTO_EXIT_ABSENCE) {
            return latestRowByThen.orElse(start.minusDays(1));
        }
        return latestRowByThen.filter(endedOn::equals).isPresent() ? endedOn : endedOn.minusDays(1);
    }

    /**
     * Finishes a finished assignment: its trial is checked again (fresh attendance may have passed it) and the held
     * credits released or forfeited, then it is marked settled when no HELD credit is left. The vacancy end date the
     * walk used goes along: if an admin changed it meanwhile, nothing is settled and the next sweep walks again.
     *
     * @return whether it was settled
     */
    private boolean settle(UUID vacancyApplicationId, boolean trialOn, LocalDate walkedThroughVacancyEndDate) {
        if (trialOn) {
            if (attendanceService.isTrialPassed(vacancyApplicationId)) {
                payroll.releaseHeldCredits(vacancyApplicationId);
            } else {
                payroll.forfeitHeldCredits(vacancyApplicationId);
            }
        }
        if (payroll.hasHeldCredits(vacancyApplicationId)) {
            return false;
        }
        return assignmentEnding.markPayrollSettled(vacancyApplicationId, walkedThroughVacancyEndDate);
    }

    /** Whether the vacancy has a trial: a Salary trial is set in days, every other type's in hours. */
    private static boolean trialOn(VacancyAssignmentSummary assignment) {
        Integer length = assignment.vacancyType() == VacancyType.SALARY
                ? assignment.trialPeriodDays() : assignment.trialPeriodHours();
        return length != null && length > 0;
    }

    /**
     * The last day of the trial window, a label payroll saves on each credit ({@code trial}). Salary: the trial's days
     * counted from the first employed day. Other types: the days whole shifts take to pass the trial's hours, counted
     * in the shift's paid minutes (plan §18 AL-8) and strictly, as the trial clock and the publish fit check count them
     * (a 4-hour trial on 4 paid hours a day passes on day 2). Only called when the vacancy has a trial.
     */
    private static LocalDate trialWindowEnd(VacancyAssignmentSummary assignment, LocalDate start) {
        long days;
        if (assignment.vacancyType() == VacancyType.SALARY) {
            days = assignment.trialPeriodDays();
        } else {
            long paidMinutes = Math.max(1, AttendanceService.shiftOf(assignment).paidMinutes());
            days = assignment.trialPeriodHours() * 60L / paidMinutes + 1;
        }
        return start.plusDays(days - 1);
    }

    /** The walked days' rows by date and their current decisions by attendance id, read from one snapshot. */
    private record DaysRead(Map<LocalDate, Attendance> rows, Map<UUID, List<AttendanceApproval>> decisions) {
    }

    /**
     * What the walk needs about one assignment, worked out once before it starts. {@code beforeDayOne}: a Salary
     * assignment whose worker has no attendance row yet, so its week-offs wait for day 1 (a day-1 no-show gets nothing).
     *
     * @param trialWindowEnd the last day of the trial window; {@code null} without a trial
     */
    private record Walk(UUID vacancyApplicationId, VacancyAssignmentSummary assignment, PayStructureType type,
                        Shift shift, boolean ended, boolean trialOn, boolean trialPassed, LocalDate trialWindowEnd,
                        boolean beforeDayOne) {

        /** The request handing one day to payroll. */
        PayrollIngestionRequest request(Day day) {
            Trial trial = trialOn
                    ? new Trial(!day.date().isAfter(trialWindowEnd), assignment.trialPeriodPaid(), trialPassed)
                    : Trial.NONE;
            return new PayrollIngestionRequest(vacancyApplicationId, assignment.vacancyId(), assignment.workerId(),
                    assignment.companyId(), assignment.designationId(), assignment.companyAddressId(), type,
                    assignment.payRate(), shift, assignment.overtimeAllowed(), trial, day);
        }
    }

    /** What one assignment's sweep did so far; the run keeps the counts even when the assignment fails midway. */
    private static final class Progress {
        private int daysProcessed;
        private int creditsCreated;
    }
}
