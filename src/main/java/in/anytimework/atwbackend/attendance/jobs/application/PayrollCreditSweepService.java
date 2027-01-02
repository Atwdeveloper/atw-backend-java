package in.anytimework.atwbackend.attendance.jobs.application;

import in.anytimework.atwbackend.attendance.application.AttendanceDayCreditor.AssignmentPayContext;
import in.anytimework.atwbackend.attendance.application.AttendanceDayCreditor.DayCredit;
import in.anytimework.atwbackend.attendance.jobs.application.PayrollSweepResult.Problem;
import in.anytimework.atwbackend.attendance.jobs.application.PayrollSweepResult.Waiting;
import in.anytimework.atwbackend.attendance.jobs.application.PayrollSweepResult.WaitingReason;
import in.anytimework.atwbackend.attendance.domain.Attendance;
import in.anytimework.atwbackend.attendance.domain.AttendanceApproval;
import in.anytimework.atwbackend.attendance.domain.AttendancePayProgressRepository;
import in.anytimework.atwbackend.attendance.domain.AttendanceRepository;
import in.anytimework.atwbackend.payroll.application.lookup.CancellationCompensationService;
import in.anytimework.atwbackend.payroll.application.lookup.MonthEndAdjustmentTrigger;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCreditIngestionService;
import in.anytimework.atwbackend.shared.exception.ApplicationException;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentEndingService;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentLookupService;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentSummary;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import in.anytimework.atwbackend.attendance.application.AttendanceApprovals;
import in.anytimework.atwbackend.attendance.application.AttendanceDayCreditor;
import in.anytimework.atwbackend.attendance.application.AttendanceService;
import in.anytimework.atwbackend.attendance.application.DayPayStatus;
import in.anytimework.atwbackend.attendance.application.FestivalCalendar;
import in.anytimework.atwbackend.attendance.application.SalaryMonthPoster;

/**
 * The payroll walk (plan §8.2 flow 3), since payroll redesign step 1h-3 the "retry now" behind the days credited on
 * events (plan §18 AP-4, AP-8). A day is credited when it becomes final, by the day-final event's listener
 * ({@code attendance.application.AttendanceDayFinalizedListener}); this walk goes over each assignment's employed days
 * again through the same
 * routine ({@link AttendanceDayCreditor}). It credits what the events left behind (a day whose event failed, a Salary
 * week-off with no row, which no event announces), checks each Salary month's month-end adjustment at the month's last
 * employed day (step 2b), reports the days still waiting, releases the Pending pay of a Salary worker who has left,
 * releases or forfeits the held trial credits, and settles the assignments whose payroll is finished. The nightly job
 * runs it every night ({@code AttendanceJobs#runNightly}, step 1h-4); an admin may also run it on demand ("retry
 * now").
 *
 * <p><b>Why it lives in attendance, not payroll.</b> Vacancy and attendance call payroll, never the other way round
 * (Spring Modulith's {@code ModularityTests} fail on a cycle). This module may read both the vacancy module (through
 * {@link VacancyAssignmentLookupService}) and payroll's public API, so it is the one place that can walk an
 * assignment's attendance and hand each day to payroll. All the money is worked out in payroll
 * ({@link PayrollCreditIngestionService}); attendance only decides which days are final and what their facts are.</p>
 *
 * <p><b>A run</b> ({@link #runSweep}) first runs the attendance close-out (an absence row for every past working day
 * nobody checked in for; it can also end assignments: day-1 no-show, auto-exit), then walks every accepted assignment
 * whose payroll isn't settled yet. One assignment failing never stops the others; it is reported as a problem.</p>
 *
 * <p><b>One assignment</b> ({@link #sweepOne}), all dates in the clock's zone (IST):</p>
 * <ol>
 *   <li><b>Employed window</b> ({@link AttendanceDayCreditor#contextFor}): from day 1 (plan §18 AO-Q4) to the vacancy's
 *       end date, or earlier to the leaving day of an ended assignment; a day-1 no-show has no employed day at all
 *       (plan §18 AI-4).</li>
 *   <li><b>Release at exit</b> (payroll redesign step 1i, plan §18 AJ-21): a Salary worker who has left has their
 *       Pending pay released before anything else is done, by {@link PayrollCreditIngestionService#releaseAtExit}:
 *       every day of an ended assignment, or, on one still running, the days up to the vacancy's end date once that
 *       date is before today (an extension makes the later days Pending again until the new end date passes). The
 *       exit listener ({@code attendance.application.ReleasePayAtExitListener}) does the same for an ended assignment;
 *       this is the catch-up
 *       when its event failed, and the only release for a vacancy that simply reached its end date. Payroll records
 *       the exit, so the held credits released next and the days credited by this walk start Released too. A failure
 *       here fails the assignment's walk like a day's failure, so an assignment is never settled before its pay is
 *       released.</li>
 *   <li><b>Days walked.</b> From the day after the assignment's settled mark (plan §18 AP-5; day 1 while it has none)
 *       to the last shift that has ended or the end of the window, whichever comes first: today may still be going on,
 *       and a shift crossing midnight still takes yesterday's check-in until its end today (the close-out's boundary,
 *       plan §18 AO-9). The days are read {@value #PAGE_DAYS} at a time, each page's rows and their current decisions
 *       from one snapshot.</li>
 *   <li><b>Each day</b> is classified from that snapshot with {@link DayPayStatus}, the rule the events use too:
 *     <ul>
 *       <li>a day with a credit to make (a worked day that nothing about the day itself still holds, or a Salary
 *           {@code WEEK_OFF} row, plan §18 AP-3) goes to {@link AttendanceDayCreditor#creditDay}, which locks the row,
 *           reads it again and credits what it says then: its answer counts, not the snapshot's;</li>
 *       <li>a week-off with no row is a paid day off on a Salary vacancy, so a full month pays the whole salary
 *           ({@link AttendanceDayCreditor#creditPaidDayOff}, under the assignment's day lock, plan §18 AP-6), and
 *           nothing on any other. It waits while the worker has never come ({@code FIRST_DAY_PENDING}: a day-1 no-show
 *           gets nothing), and while an earlier working day of the pass is still open as a whole - no row yet, or a
 *           row still waiting on something that holds the day (a pending manual entry, no check-out): that day may
 *           yet turn into an absence that ends the assignment before the week-off (auto-exit, plan §18 AI-4; a
 *           rejected manual entry makes a working day an absence, AN-2), and a paid day off is never taken back. A
 *           day credited while only its overtime or week-off work waits is locked (plan §18 AP-6), so it holds
 *           nothing. A Salary {@code WEEK_OFF} row (an unworked week-off, plan §18 AP-3) is paid and waits the same
 *           way: only this walk pays it, never the day-final event;</li>
 *       <li>a working day with no row waits ({@code ATTENDANCE_MISSING}) on an active assignment - the close-out
 *           records absences up to the same last ended shift, so the row is genuinely missing - and is an unpaid
 *           absence on an ended one (the close-out never visits ended assignments);</li>
 *       <li>a day still waiting (a pending decision about the day itself, no check-out, Piece Rate units not decided)
 *           is reported; absences and leave earn nothing (an EL leave day is paid later from the EL fund, Phase
 *           2).</li>
 *     </ul>
 *     A waiting day doesn't stop the walk (plan §18 AP-8): a day's own credit never depends on another day, so the
 *     final days after it are still credited, and the first waiting day is reported ({@link Waiting}). A day credited
 *     while its overtime or week-off work still waits for a decision counts as waiting too: that extra is credited once
 *     it is decided.</li>
 *   <li><b>The month-end adjustment</b> (payroll redesign step 2b, plan §18 AU-8, R7a): on a Salary assignment, right
 *       after each pass walks a month's last employed day (the month's end, or the last employed day when that comes
 *       first), the month's Fixed-mode month-end adjustment is checked ({@link SalaryMonthPoster}; payroll posts only
 *       the difference from what it already posted, and nothing in Calendar mode). It runs even while that day or an
 *       earlier one still waits, so the line is normally in place before the month is released; a waiting day decided
 *       later is checked again when the walk passes the month's end once more (the mark stays before it) or by its own
 *       event. The check runs before the day can count as settled: when it fails, the walk fails like a failing day and
 *       the mark stays before the month's last employed day, so the month can never be skipped, even when a later day
 *       of the same walk fails too, and the next walk checks again.</li>
 *   <li><b>The settled mark</b> moves forward over the unbroken run of settled days the walk began with (credited in
 *       full, or paying nothing) and stops before the first day that isn't, so the next walk starts there. It is moved
 *       also when a day fails, before the failure goes on. A manual entry on or before the mark moves it back
 *       ({@link AttendanceService#reopenPayProgress}).</li>
 *   <li><b>Trial.</b> An unpaid trial that isn't passed yet makes payroll save the credits HELD. Passed: the held
 *       credits are released before the walk, and checked again after a walk that made credits (the trial may have
 *       been passed while it ran). Not passed when the assignment finishes: they are forfeited (the approved rule,
 *       also applied to a vacancy that simply reached its end date). The trial rule itself is
 *       {@link AttendanceService#isTrialPassed}.</li>
 *   <li><b>Settling.</b> An assignment is finished once its window has ended (its last day's shift is over) and every
 *       day of it is settled. A walk that began after the mark first walks the whole window again from day 1 with the
 *       same rules (the check before settling, plan §18 AP-5): a day the mark passed while it wasn't settled is found
 *       there - credited when it can be, otherwise reported with the mark moved back to the day before it, and the
 *       assignment isn't settled. Then the trial is checked again, and with no HELD credit left the assignment is
 *       marked settled and the walk stops visiting it.</li>
 * </ol>
 *
 * <p><b>Known limit</b> (plan §18 AP-5): a day that changes after the walk read its page - a manual entry, for
 * example, which moves the mark back - can still be passed by that walk's move of the mark. The day's own event credits
 * it once it is final, and the check before settling finds it.</p>
 *
 * <p><b>Transactions.</b> This class writes nothing in a transaction of its own: each day is credited in its own READ
 * COMMITTED transaction by {@link AttendanceDayCreditor}, each month-end adjustment is checked in its own by
 * {@link SalaryMonthPoster}, payroll's releases (at exit, and of the held trial credits) and forfeit and the settled
 * flag are written by the modules that own them, and each move of the mark is one statement in its own transaction.
 * Its own transactions only read: each page of days and their decisions in one read-only REPEATABLE READ snapshot,
 * finished before any day of the page is credited (payroll refuses to pick a payroll month inside an older snapshot,
 * plan §18 AP-2). So run it outside any transaction. A failing day keeps the days before it (and the months checked
 * before it), and calling the walk again is always safe: payroll never credits a day twice, and never posts a month's
 * adjustment twice.</p>
 */
@Service
public class PayrollCreditSweepService {

    private static final Logger log = LoggerFactory.getLogger(PayrollCreditSweepService.class);

    /** The problem text for a failure this class didn't expect; the details go to the server log only. */
    static final String UNEXPECTED_ERROR = "Unexpected error; see the server logs.";

    /** How many days the walk reads at a time; each page's rows and decisions come from one snapshot. */
    static final int PAGE_DAYS = 31;

    private final AttendanceRepository attendances;
    private final AttendanceApprovals approvals;
    private final AttendanceService attendanceService;
    private final VacancyAssignmentLookupService assignmentLookup;
    private final VacancyAssignmentEndingService assignmentEnding;
    private final PayrollCreditIngestionService payroll;
    private final AttendanceDayCreditor creditor;
    /** Checks a Salary month's month-end adjustment at its last employed day (payroll redesign step 2b, R7a). */
    private final SalaryMonthPoster salaryMonthPoster;
    private final AttendancePayProgressRepository payProgress;
    /** The company festivals (step 2f): a festival is a day off like a week-off. */
    private final FestivalCalendar festivalCalendar;
    /** When a confirmed cancel or shorten cut a vacancy short (step 2h): an unpaid trial it stopped is paid. */
    private final CancellationCompensationService cancellations;
    private final Clock clock;
    /**
     * Reads one page of walked days and their decisions from ONE snapshot (read-only, REPEATABLE READ): approve and
     * reject change a day and its decision together, and two separate reads could see the old day with the new
     * decision. Each read is finished before any day of its page is credited.
     */
    private final TransactionTemplate snapshotRead;

    PayrollCreditSweepService(AttendanceRepository attendances, AttendanceApprovals approvals,
                              AttendanceService attendanceService, VacancyAssignmentLookupService assignmentLookup,
                              VacancyAssignmentEndingService assignmentEnding, PayrollCreditIngestionService payroll,
                              AttendanceDayCreditor creditor, SalaryMonthPoster salaryMonthPoster,
                              AttendancePayProgressRepository payProgress, FestivalCalendar festivalCalendar,
                              CancellationCompensationService cancellations, Clock clock,
                              PlatformTransactionManager transactionManager) {
        this.attendances = attendances;
        this.approvals = approvals;
        this.attendanceService = attendanceService;
        this.assignmentLookup = assignmentLookup;
        this.assignmentEnding = assignmentEnding;
        this.payroll = payroll;
        this.creditor = creditor;
        this.salaryMonthPoster = salaryMonthPoster;
        this.payProgress = payProgress;
        this.festivalCalendar = festivalCalendar;
        this.cancellations = cancellations;
        this.clock = clock;
        this.snapshotRead = new TransactionTemplate(transactionManager);
        this.snapshotRead.setReadOnly(true);
        this.snapshotRead.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }

    /**
     * One full run: the attendance close-out first ({@link AttendanceService#closeOutMissedDays}), then
     * {@link #sweepOne} for every accepted assignment whose payroll isn't settled. Run every night by the nightly job
     * (step 1h-4) and on demand ("retry now").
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
     * Walks one assignment (see the class Javadoc for the rules): releases a departed Salary worker's Pending pay,
     * credits what its events left behind up to the last ended shift, checks a Salary month's month-end adjustment at
     * the month's last employed day, reports its first day still waiting, moves its settled mark, releases or forfeits
     * its held trial credits, and settles it when it is finished. Public so integration tests can walk just their own
     * assignment.
     *
     * @throws in.anytimework.atwbackend.shared.exception.ResourceNotFoundException when the application doesn't exist
     * @throws BusinessRuleException when it was never accepted, payroll can't credit a day as set up, or payroll
     *                               refuses a month's month-end adjustment (its safety check); the days before that day
     *                               stay credited, and the mark is moved over the settled ones first
     */
    public SweepOutcome sweepOne(UUID vacancyApplicationId) {
        return sweep(vacancyApplicationId, new Progress());
    }

    private SweepOutcome sweep(UUID vacancyApplicationId, Progress progress) {
        VacancyAssignmentSummary assignment = assignmentLookup.get(vacancyApplicationId);
        if (!assignment.active() && assignment.assignmentEndedAt() == null) {
            throw new BusinessRuleException("This application was never accepted, so it has no payroll to sweep.");
        }
        AssignmentPayContext ctx = creditor.contextFor(assignment);
        releasePayIfLeft(assignment, ctx);
        LocalDate start = ctx.firstEmployedDay();
        LocalDate employedEnd = ctx.lastEmployedDay();
        // A shift is walked once it has ended, like the close-out: one crossing midnight still takes yesterday's
        // check-in until its end today (AO-9).
        LocalDate lastEnded = AttendanceService.lastEndedShiftDate(assignment, clock);
        LocalDate walkEnd = employedEnd != null && employedEnd.isBefore(lastEnded) ? employedEnd : lastEnded;

        if (ctx.trialOn() && ctx.trialPassed() && payroll.hasHeldCredits(vacancyApplicationId)) {
            payroll.releaseHeldCredits(vacancyApplicationId);
        }

        // The walk resumes after the settled mark (plan §18 AP-5), or starts on day 1 while there is none.
        LocalDate from = payProgress.findSettledThrough(vacancyApplicationId).map(d -> d.plusDays(1))
                .filter(d -> d.isAfter(start)).orElse(start);
        // A day-1 no-show gets nothing at all (AI-4; once ended, its window has no day), so a Salary week-off before
        // the worker's first attendance waits for day 1 instead of being paid now: day 1 may still turn out a no-show
        // (step 1f review). Today's check-in counts as attendance; an unworked WEEK_OFF row doesn't (plan §18 AP-3:
        // the query leaves it out). Without a working day in the window (every day a week-off, or none before the
        // vacancy's end) there is no day-1 no-show to wait for.
        boolean beforeDayOne = ctx.salary() && !ctx.ended()
                && festivalCalendar.firstWorkingDay(assignment) != null
                && attendances.findLatestAttendanceDate(vacancyApplicationId).isEmpty();

        Waiting waiting = from.isAfter(walkEnd) ? null
                : walk(Pass.WALK, ctx, from, walkEnd, beforeDayOne, progress);
        boolean finished = waiting == null && employedEnd != null && !employedEnd.isAfter(walkEnd);
        if (finished && from.isAfter(start) && !start.isAfter(walkEnd)) {
            // The check before settling (plan §18 AP-5): this walk began after the mark, so the whole window is walked
            // again from day 1 - a day the mark passed while it wasn't settled is never settled over.
            waiting = walk(Pass.CHECK, ctx, start, walkEnd, beforeDayOne, progress);
            finished = waiting == null;
        }
        boolean settled = false;
        if (finished) {
            settled = settle(assignment, ctx.trialOn());
        } else if (progress.creditsCreated > 0) {
            // The trial may have been passed while the walk ran, after its context was made: what the walk saved HELD
            // is released now (settling checks the trial itself).
            creditor.releaseHeldCreditsIfTrialPassed(ctx);
        }
        return new SweepOutcome(vacancyApplicationId, progress.daysProcessed, progress.creditsCreated, settled,
                waiting);
    }

    /**
     * Releases the Pending pay of a Salary worker who has left (payroll redesign step 1i, plan §18 AJ-21; see the class
     * Javadoc): every day of an ended assignment, or the days up to the vacancy's end date once that date is before
     * today on one still running. Daily, Hourly and Piece Rate pay is released when it is credited, so nothing happens
     * for those. Payroll's call is safe to repeat (an exit it has already recorded changes nothing); a failure goes on
     * to the caller like a day's failure, so the assignment isn't settled without its release.
     */
    private void releasePayIfLeft(VacancyAssignmentSummary assignment, AssignmentPayContext ctx) {
        if (!ctx.salary()) {
            return;
        }
        if (ctx.ended()) {
            payroll.releaseAtExit(assignment.vacancyApplicationId(), null);
            return;
        }
        LocalDate vacancyEndDate = assignment.vacancyEndDate();
        if (vacancyEndDate != null && vacancyEndDate.isBefore(LocalDate.now(clock))) {
            payroll.releaseAtExit(assignment.vacancyApplicationId(), vacancyEndDate);
        }
    }

    /**
     * One pass over {@code from..to}, {@value #PAGE_DAYS} days at a time: each page is read from one snapshot, then
     * each of its days is classified ({@link #walkDay}). Right after a Salary month's last employed day (the month's
     * end, or the last employed day when that comes first) the month's month-end adjustment is checked
     * ({@link SalaryMonthPoster#post}, with the pass's trigger; payroll redesign step 2b, R7a), whether or not that day
     * or an earlier one still waits, and before the day can join the run of settled days. The pass carries on past the
     * days still waiting and returns the first one. However it ends - a failing day or month check included, before the
     * failure goes on - it leaves the settled mark at the end of its unbroken run of settled days ({@link #moveMark}),
     * so a failed month check leaves it before the month's last employed day, and the next walk checks again.
     *
     * @return the pass's first day that isn't settled, with what it waits for; {@code null} when every day is settled
     */
    private Waiting walk(Pass pass, AssignmentPayContext ctx, LocalDate from, LocalDate to, boolean beforeDayOne,
                         Progress progress) {
        UUID id = ctx.vacancyApplicationId();
        LocalDate settledThrough = null; // the last day of the unbroken run of settled days that starts at `from`
        Waiting firstWaiting = null;
        // What the first earlier working day of this pass that is still open as a whole waits for (see the class
        // Javadoc): a Salary paid day off after it waits too, as it might fall after the assignment's end.
        WaitingReason openWorkingDay = null;
        try {
            for (LocalDate pageStart = from; !pageStart.isAfter(to); pageStart = pageStart.plusDays(PAGE_DAYS)) {
                LocalDate pageEnd = pageStart.plusDays(PAGE_DAYS - 1L);
                if (pageEnd.isAfter(to)) {
                    pageEnd = to;
                }
                DaysPage page = readPage(id, pageStart, pageEnd);
                for (LocalDate date = pageStart; !date.isAfter(pageEnd); date = date.plusDays(1)) {
                    // What a Salary paid day off waits for: day 1, or an earlier working day of this pass that is still
                    // open (it may yet become an absence that ends the assignment before the week-off: auto-exit, AI-4).
                    WaitingReason paidDayOffWaitsFor = beforeDayOne ? WaitingReason.FIRST_DAY_PENDING : openWorkingDay;
                    DayCredit day = walkDay(pass, ctx, date, page, paidDayOffWaitsFor, progress);
                    if (endsSalaryMonth(ctx, date)) {
                        // The month check (R7a), before this day can extend the settled run: a failure leaves the
                        // mark before the month's last employed day, so neither it nor a later day's failure skips
                        // the month.
                        salaryMonthPoster.post(ctx, YearMonth.from(date), pass.monthCheck());
                    }
                    if (openWorkingDay == null && day.holdsTheDay() && !ctx.dayOff(date)) {
                        openWorkingDay = day.waiting();
                    }
                    if (firstWaiting == null) {
                        if (day.settled()) {
                            settledThrough = date; // the unbroken run of settled days goes on
                        } else {
                            firstWaiting = new Waiting(id, date, day.waiting()); // the run ends; the pass carries on
                        }
                    }
                }
            }
        } catch (RuntimeException e) {
            try {
                moveMark(pass, id, from, to, settledThrough);
            } catch (RuntimeException markFailure) {
                e.addSuppressed(markFailure); // the day's failure is the one to report
            }
            throw e;
        }
        moveMark(pass, id, from, to, settledThrough);
        return firstWaiting;
    }

    /**
     * One day of a pass, classified from its page's snapshot (see the class Javadoc). A day with a credit to make goes
     * to the creditor, which reads it again under its lock: the creditor's answer counts, not the snapshot's.
     *
     * @param paidDayOffWaitsFor what a Salary paid day off (a week-off with no row, or a {@code WEEK_OFF} row) waits
     *                           for; {@code null} when it is paid now
     * @return what the day came to: the credits made now, what it still waits for ({@code null} when it is settled:
     *         credited in full, or it pays nothing), and whether only its overtime or week-off work waits
     */
    private DayCredit walkDay(Pass pass, AssignmentPayContext ctx, LocalDate date, DaysPage page,
                              WaitingReason paidDayOffWaitsFor, Progress progress) {
        Attendance row = page.rows().get(date);
        if (row == null) {
            if (!ctx.dayOff(date)) {
                // An active assignment's missing working day is genuinely missing (the close-out records absences up
                // to the same last ended shift); an ended one's is an unpaid absence (AI-19).
                return ctx.ended() ? DayCredit.NOTHING : new DayCredit(0, WaitingReason.ATTENDANCE_MISSING);
            }
            if (!ctx.salary()) {
                return DayCredit.NOTHING; // only a Salary vacancy pays a week-off or festival nobody worked (AY-7)
            }
            if (paidDayOffWaitsFor != null) {
                return new DayCredit(0, paidDayOffWaitsFor);
            }
            // Salary pays every employed day (AI-3); under the day lock, a row created meanwhile is credited instead.
            return handedOver(pass, creditor.creditPaidDayOff(date, ctx), progress);
        }
        DayPayStatus status = DayPayStatus.of(row, page.decisions().getOrDefault(row.getId(), List.of()),
                ctx.pieceRate(), ctx.salary());
        if (status.waiting() != null) {
            return new DayCredit(0, status.waiting());
        }
        if (!status.hasCredit()) {
            return DayCredit.NOTHING; // an absence, a paid leave day, another type's unworked week-off: nothing to credit
        }
        if (status.paidDayOff() && paidDayOffWaitsFor != null) {
            // A Salary WEEK_OFF row pays like a week-off with no row, so it waits alike (AP-3).
            return new DayCredit(0, paidDayOffWaitsFor);
        }
        return handedOver(pass, creditor.creditDay(row.getId(), ctx), progress);
    }

    /**
     * Counts a day the creditor handled - in {@code daysProcessed} on the walk, never on the check; the credits it made
     * always - and returns the creditor's answer.
     */
    private static DayCredit handedOver(Pass pass, DayCredit credit, Progress progress) {
        if (pass == Pass.WALK) {
            progress.daysProcessed++;
        }
        progress.creditsCreated += credit.creditsCreated();
        return credit;
    }

    /**
     * Whether walked {@code date} is the last employed day of its month on a Salary assignment (payroll redesign step
     * 2b, R7a): the month's end, or the last employed day when that comes first (a leaving day, the vacancy's end
     * date). A walked date is always an employed day, so it is then the last day of its month's window.
     */
    private static boolean endsSalaryMonth(AssignmentPayContext ctx, LocalDate date) {
        return ctx.salary() && (date.getDayOfMonth() == date.lengthOfMonth() || date.equals(ctx.lastEmployedDay()));
    }

    /**
     * Leaves the settled mark at the end of a pass's unbroken run of settled days ({@code settledThrough}; {@code null}
     * when the pass's first day isn't settled). The walk began the day after the mark, so it only moves the mark
     * forward ({@code advance} never moves it back). The check began on day 1, so it only moves the mark back
     * ({@code moveBack} never moves it forward), and only when it found a day that isn't settled: to the day before it.
     */
    private void moveMark(Pass pass, UUID vacancyApplicationId, LocalDate from, LocalDate to,
                          LocalDate settledThrough) {
        if (pass == Pass.WALK) {
            if (settledThrough != null) {
                payProgress.advance(vacancyApplicationId, settledThrough);
            }
        } else if (!to.equals(settledThrough)) {
            payProgress.moveBack(vacancyApplicationId, settledThrough != null ? settledThrough : from.minusDays(1));
        }
    }

    /** One page of walked days: their rows by date and their current decisions by attendance id, from one snapshot. */
    private DaysPage readPage(UUID vacancyApplicationId, LocalDate from, LocalDate to) {
        return snapshotRead.execute(status -> {
            Map<LocalDate, Attendance> rows = attendances
                    .findByVacancyApplicationIdInAndAttendanceDateBetweenOrderByAttendanceDateAsc(
                            List.of(vacancyApplicationId), from, to)
                    .stream()
                    .collect(Collectors.toMap(Attendance::getAttendanceDate, Function.identity()));
            return new DaysPage(rows, approvals.currentByDay(rows.values().stream().map(Attendance::getId).toList()));
        });
    }

    /**
     * Finishes a finished assignment: its trial is checked again (fresh attendance may have passed it) and the held
     * credits released or forfeited, then it is marked settled when no HELD credit is left. The vacancy end date the
     * walk used goes along: if an admin changed it meanwhile, nothing is settled and the next sweep walks again.
     *
     * <p>An unpaid trial the company stopped is paid, not forfeited (step 2h, plan §18 BB-6): when a confirmed cancel
     * or shorten cut the vacancy short while this worker was booked, the held pay is released even though the trial
     * wasn't passed (the company ended the work, not the worker).</p>
     *
     * @return whether it was settled
     */
    private boolean settle(VacancyAssignmentSummary assignment, boolean trialOn) {
        UUID vacancyApplicationId = assignment.vacancyApplicationId();
        if (trialOn) {
            if (attendanceService.isTrialPassed(vacancyApplicationId) || cutShortWhileBooked(assignment)) {
                payroll.releaseHeldCredits(vacancyApplicationId);
            } else {
                payroll.forfeitHeldCredits(vacancyApplicationId);
            }
        }
        if (payroll.hasHeldCredits(vacancyApplicationId)) {
            return false;
        }
        return assignmentEnding.markPayrollSettled(vacancyApplicationId, assignment.vacancyEndDate());
    }

    /** Whether a confirmed cancel or shorten cut the vacancy short while this worker was booked (BB-6). */
    private boolean cutShortWhileBooked(VacancyAssignmentSummary assignment) {
        return cancellations.cutShortBetween(assignment.vacancyId(), assignment.assignmentStartedAt(),
                assignment.assignmentEndedAt());
    }

    /**
     * The two passes over an assignment's days (see the class Javadoc), each with the trigger its month-end adjustment
     * checks are saved with.
     */
    private enum Pass {
        /**
         * From the day after the settled mark (day 1 while there is none): its days count, and it moves the mark
         * forward.
         */
        WALK(MonthEndAdjustmentTrigger.WALK),
        /**
         * From day 1, before settling an assignment whose walk began after the mark: only its credits count, and it
         * moves the mark back to the day before the first day it finds not settled. It checks every month of the window
         * once more.
         */
        CHECK(MonthEndAdjustmentTrigger.CHECK);

        private final MonthEndAdjustmentTrigger monthCheck;

        Pass(MonthEndAdjustmentTrigger monthCheck) {
            this.monthCheck = monthCheck;
        }

        /** The trigger of a month-end adjustment check made in this pass. */
        MonthEndAdjustmentTrigger monthCheck() {
            return monthCheck;
        }
    }

    /** One page of walked days: their rows by date and their current decisions by attendance id. */
    private record DaysPage(Map<LocalDate, Attendance> rows, Map<UUID, List<AttendanceApproval>> decisions) {
    }

    /** What one assignment's sweep did so far; the run keeps the counts even when the assignment fails midway. */
    private static final class Progress {
        private int daysProcessed;
        private int creditsCreated;
    }
}
