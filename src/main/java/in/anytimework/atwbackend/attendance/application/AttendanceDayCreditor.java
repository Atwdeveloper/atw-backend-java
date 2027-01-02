package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.attendance.jobs.application.PayrollSweepResult.WaitingReason;
import in.anytimework.atwbackend.attendance.domain.ApprovalSubject;
import in.anytimework.atwbackend.attendance.domain.Attendance;
import in.anytimework.atwbackend.attendance.domain.AttendanceApproval;
import in.anytimework.atwbackend.attendance.domain.AttendanceRepository;
import in.anytimework.atwbackend.attendance.domain.AttendanceStatus;
import in.anytimework.atwbackend.payroll.application.lookup.FestivalLookup.FestivalDay;
import in.anytimework.atwbackend.payroll.application.lookup.MonthEndAdjustmentTrigger;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCreditIngestionService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest.Day;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest.DayKind;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest.Shift;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest.Trial;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentLookupService;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentSummary;
import in.anytimework.atwbackend.vacancy.domain.AssignmentEndedReason;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.function.Supplier;
import in.anytimework.atwbackend.attendance.jobs.application.PayrollCreditSweepService;

/**
 * The ONE routine that turns an attendance day into payroll credits (payroll redesign step 1h-3, plan §18 AP-4, AJ-10,
 * AL-3, AO-1). The day-final event's listener ({@link AttendanceDayFinalizedListener}) and the payroll walk
 * ({@link PayrollCreditSweepService}: the nightly job and "retry now") both credit through it, so a
 * day is paid by the same rule whichever path gets there first. Safe to repeat: payroll makes only the credits a day
 * doesn't have yet ({@code PayrollCreditIngestionService#ingestDay}), so a second call for a credited day adds nothing,
 * and a day sent while its overtime or week-off work waited for a decision gets only that extra credit once it is
 * decided; the day's own credit is never worked out again (spec §3.3).
 *
 * <p><b>What a day pays</b> is {@link DayPayStatus}, the rule the trial clock, the publisher and the walk share: a
 * worked day once nothing that holds the day is pending (and, for Piece Rate, its units are decided); its overtime and
 * week-off work each once their own decision is made (pending: sent without them; rejected: never); a Salary paid day
 * off for an unworked week-off ({@code WEEK_OFF} row, AP-3, or no row at all; only the walk pays one, with its waits,
 * never the day-final event); nothing for absences and leave (the EL
 * fund pays leave in Phase 2) and nothing outside the employed days (before day 1, after the leaving day, a day-1
 * no-show: AI-4).</p>
 *
 * <p><b>Corrections</b> (payroll redesign step 2a-2, plan §18 AS-44): a correction of a credited day hands payroll's
 * correction engine the day as it should have been ({@link #correctedRequest}), built by the same {@link #workedDay} a
 * day's credit is built by, so a corrected day and a credited day can never be read differently. Its context
 * ({@link #correctionContextFor}) never reads the trial clock, so it is safe inside the correction's own transaction.</p>
 *
 * <p><b>The month-end adjustment</b> (payroll redesign step 2b, plan §18 AU-8, rule R7d): after the day-final event's
 * day is handled, the routine also checks the Fixed-mode month-end adjustment of the day's month on a Salary assignment
 * ({@link SalaryMonthPoster}; nothing until that month's employed days have ended). A day of an ended month credited
 * late - a late approval, or a correction's newly planned Salary day credited after the correction commits (AS-33) -
 * changes what the month paid, and a settled assignment's month is never walked again. The walk checks each month
 * itself, at its last employed day.</p>
 *
 * <p><b>Transactions and locks</b> (the contract C1-C6 in {@link CreditedDayLock}'s Javadoc, and its global lock
 * order):</p>
 * <ul>
 *   <li>{@link #creditDay} runs in its own REQUIRES_NEW transaction at the default isolation, READ COMMITTED
 *       ({@link #dayTransaction}). Its first statement locks the attendance row ({@code FOR UPDATE}); the day's decisions
 *       are read under that lock (every writer locks the row before its decisions), and payroll's {@code ingestDay}
 *       joins the same transaction, so the row stays locked until the credits commit. Order: the row, its decisions,
 *       then payroll's own locks. A failure rolls back that one day and propagates.</li>
 *   <li>{@link #creditPaidDayOff} (a Salary week-off with no row) takes the assignment's day lock FIRST, then reads the
 *       date's row fresh under its lock: a manual entry that creates the row runs wholly before (the row is then
 *       credited for what it says) or wholly after (it finds the paid day off and is refused, AJ-16).</li>
 *   <li>{@link #contextFor} and {@link #releaseHeldCreditsIfTrialPassed} run outside any transaction: the trial clock
 *       ({@link AttendanceService#isTrialPassed}) reads one REPEATABLE READ snapshot of its own, which a surrounding
 *       transaction would silently replace, and payroll's release runs in its own READ COMMITTED transaction (payroll
 *       refuses to pick a payroll month inside an older snapshot, AP-2). So none of these may run inside the walk's
 *       snapshot read.</li>
 *   <li>The event's month check ({@link SalaryMonthPoster#post}) runs last, outside any transaction, after the day's
 *       credit and the release have committed: the poster opens its own READ COMMITTED transaction (REQUIRES_NEW),
 *       which payroll joins, so the check reads the day just credited.</li>
 * </ul>
 *
 * <p><b>Why a held credit is never left behind.</b> Let X be the day whose commit passes an unpaid trial. X's event
 * runs after that commit, and its release check releases every HELD credit committed by then (payroll's release takes
 * the assignment's lock first, so it waits for a credit in flight). A HELD credit committed later was made by a routine
 * that read the trial clock before X committed; that routine's own release check runs after its credit commits, sees
 * the trial passed, and releases it. Settlement releases or forfeits whatever is left. A month-end adjustment (step 2b)
 * is saved HELD only while one of its month's Salary day credits is HELD when it is posted (payroll decides under the
 * assignment's lock), so it is released or forfeited together with them.</p>
 *
 * <p><b>Why a release never passes the PF ceiling.</b> A HELD credit is added to its month's running totals only when it
 * is released, as saved (plan §18 AI-14). So a day of a trial that is already passed is credited after the trial's held
 * credits are released (the walk releases them before it walks, the event before its day), and payroll caps a payable
 * credit against the trial's credits still HELD in its payroll month as well (one saved by a routine racing the pass,
 * plan §18 AP-2).</p>
 */
@Component
public class AttendanceDayCreditor {

    private static final Logger log = LoggerFactory.getLogger(AttendanceDayCreditor.class);

    private final AttendanceRepository attendances;
    private final AttendanceApprovals approvals;
    private final AttendanceService attendanceService;
    private final VacancyAssignmentLookupService assignmentLookup;
    private final PayrollCreditIngestionService payroll;
    private final CreditedDayLock creditedDayLock;
    /** The month-end adjustment check (step 2b, R7d); it never depends on this class, so there is no cycle. */
    private final SalaryMonthPoster salaryMonthPoster;
    /** The company festivals (step 2f): a festival is a day off like a week-off. */
    private final FestivalCalendar festivalCalendar;
    private final Clock clock;
    /**
     * One day's transaction: REQUIRES_NEW at the default isolation (READ COMMITTED), so a day commits or rolls back on
     * its own and is never part of a caller's snapshot.
     */
    private final TransactionTemplate dayTransaction;

    public AttendanceDayCreditor(AttendanceRepository attendances, AttendanceApprovals approvals,
                          AttendanceService attendanceService, VacancyAssignmentLookupService assignmentLookup,
                          PayrollCreditIngestionService payroll, CreditedDayLock creditedDayLock,
                          SalaryMonthPoster salaryMonthPoster, FestivalCalendar festivalCalendar, Clock clock,
                          PlatformTransactionManager transactionManager) {
        this.attendances = attendances;
        this.approvals = approvals;
        this.attendanceService = attendanceService;
        this.assignmentLookup = assignmentLookup;
        this.payroll = payroll;
        this.creditedDayLock = creditedDayLock;
        this.salaryMonthPoster = salaryMonthPoster;
        this.festivalCalendar = festivalCalendar;
        this.clock = clock;
        this.dayTransaction = new TransactionTemplate(transactionManager);
        this.dayTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /**
     * Handles one {@link AttendanceDayFinalizedEvent}: reads the assignment, works out its context, releases the unpaid
     * trial's held credits first when the context says the trial is passed (as the walk does before it walks), credits
     * the day ({@link #creditDay}), then releases the held credits if the trial is passed now
     * ({@link #releaseHeldCreditsIfTrialPassed}). Last, on a Salary assignment, it checks the month-end adjustment of
     * the day's month ({@link SalaryMonthPoster#post}, {@code DAY_CREDITED}; step 2b, R7d), which does nothing until
     * that month's employed days have ended. The check runs whether or not a credit was made now, so a resent event
     * checks too; the month is the event's date's (a row's date never changes). An application that no longer exists,
     * or was never accepted, has nothing to credit: the event is done. Run outside any transaction (the listener has
     * none).
     *
     * @throws RuntimeException whatever crediting the day or checking its month threw (nothing was saved for that
     *                          step; a day credited before its month's check failed stays credited, and a resend only
     *                          checks again); the listener rethrows it
     */
    void creditFromEvent(AttendanceDayFinalizedEvent event) {
        VacancyAssignmentSummary assignment;
        try {
            assignment = assignmentLookup.get(event.vacancyApplicationId());
        } catch (ResourceNotFoundException e) {
            log.debug("Attendance {} on {}: assignment {} no longer exists, nothing to credit", event.attendanceId(),
                    event.attendanceDate(), event.vacancyApplicationId());
            return;
        }
        if (!assignment.active() && assignment.assignmentEndedAt() == null) {
            return; // never accepted: it has no employed day (check-in and manual entry refuse its days anyway)
        }
        AssignmentPayContext ctx = contextFor(assignment);
        // A trial already passed: its held credits are released before this day is credited, so the day's capped items
        // (the PF ceiling) are worked out against a running total that holds them (plan §18 AI-14, AP-2).
        releaseHeldCreditsOfPassedTrial(ctx);
        // A worked day only. An unworked WEEK_OFF row is the walk's to pay, with a week-off's waits (AP-3); a stale
        // event can still meet one (a worked week-off entered again and rejected before its event came).
        DayCredit credit = credit(event.attendanceId(), ctx, false);
        log.debug("Attendance {} on {} for assignment {}: {} credit(s) made, waiting for {}", event.attendanceId(),
                event.attendanceDate(), event.vacancyApplicationId(), credit.creditsCreated(), credit.waiting());
        releaseHeldCreditsIfTrialPassed(ctx);
        if (ctx.salary()) {
            // R7d: a late credit (or a correction's newly planned Salary day, AS-33) changes an ended month's facts,
            // and a settled assignment is never walked again. Nothing happens while the month's employed days go on.
            salaryMonthPoster.post(ctx, YearMonth.from(event.attendanceDate()), MonthEndAdjustmentTrigger.DAY_CREDITED);
        }
    }

    /**
     * What crediting needs about {@code assignment}, worked out once and reused for each of its days: the employed
     * window, the pay type, the shift and the trial. Run it OUTSIDE any transaction: with a trial it reads the trial
     * clock ({@link AttendanceService#isTrialPassed}), whose REPEATABLE READ snapshot a surrounding transaction would
     * silently replace. The caller has checked that the assignment was accepted.
     */
    public AssignmentPayContext contextFor(VacancyAssignmentSummary assignment) {
        return context(assignment, true);
    }

    /**
     * {@link #contextFor} for a correction of a credited day (payroll redesign step 2a-2, plan §18 AS-44), with no trial:
     * {@code trialOn} false and {@code trialPassed} true, and the trial clock never read. The correction engine reads
     * neither the trial nor the pay rate of the request it is handed: it pins both from the snapshot of the credit it
     * corrects (step 2a-1). So this context is safe inside the transaction that previews, submits or approves a
     * correction, where {@link #contextFor} is not (it would read the trial clock inside that transaction).
     */
    public AssignmentPayContext correctionContextFor(VacancyAssignmentSummary assignment) {
        return context(assignment, false);
    }

    private AssignmentPayContext context(VacancyAssignmentSummary assignment, boolean withTrial) {
        ZoneId zone = clock.getZone();
        UUID id = assignment.vacancyApplicationId();
        LocalDate first = assignment.firstEmployedDay(zone);
        LocalDate last = lastEmployedDay(id, assignment, first, zone);
        boolean trialOn = withTrial && trialOn(assignment);
        boolean trialPassed = !trialOn || attendanceService.isTrialPassed(id);
        return new AssignmentPayContext(assignment, PayStructureType.valueOf(assignment.vacancyType().name()),
                AttendanceService.shiftOf(assignment), first, last, assignment.assignmentEndedAt() != null, trialOn,
                trialPassed, trialOn ? trialWindowEnd(assignment, first) : null,
                festivalCalendar.forCrediting(assignment, first, last));
    }

    /**
     * Whether a day that a correction makes worked on a week-off needs its Week-off Work decision opened (step 2f, plan
     * §18 AY-8): on a festival only when the week-off extra pays more ({@link FestivalCalendar#weekOffWorkNeedsApproval}).
     */
    public boolean weekOffWorkNeedsApproval(AssignmentPayContext ctx, LocalDate date, UUID attendanceId,
                                            Instant checkInAt) {
        return ctx.festivalId(date) == null
                || festivalCalendar.weekOffWorkNeedsApproval(ctx.assignment(), date, attendanceId, checkInAt);
    }

    /**
     * Credits one day in its own READ COMMITTED transaction (REQUIRES_NEW): locks the row first
     * ({@code AttendanceRepository#findByIdForUpdate}), reads its current decisions under that lock, and hands payroll
     * what {@link DayPayStatus} allows now, in the same transaction:
     * <ul>
     *   <li>a missing row (deleted, for example by a test's clean-up), or a day outside the employed window: nothing,
     *       settled;</li>
     *   <li>a day still waiting (a pending decision about the day, no check-out, undecided units): nothing, and why;</li>
     *   <li>a Salary {@code WEEK_OFF} row (a manual entry rejected on a week-off, AP-3): a paid day off with the row's
     *       attendance id;</li>
     *   <li>an absence, a paid leave day, any other type's {@code WEEK_OFF} row: nothing, settled;</li>
     *   <li>a worked day: its facts - the overtime its decision allows ({@code null} while that decision is pending), the
     *       Piece Rate units allowed, its minutes inside the shift, and whether its Week-off Work pays now (a worked
     *       week-off whose week-off decision is approved, or that needs none). Still waiting
     *       ({@code APPROVAL_PENDING}) while its overtime or week-off work waits for a decision: the day is sent again
     *       once that is made, and payroll adds only the extra credit.</li>
     * </ul>
     *
     * @return the credits made and what the day still waits for ({@code null} when it is settled)
     * @throws IllegalStateException when the row belongs to another assignment than {@code ctx}'s
     * @throws in.anytimework.atwbackend.shared.exception.BusinessRuleException when payroll can't credit the day as set
     *         up (for example a missing Payroll Setting); nothing is saved for the day then
     */
    public DayCredit creditDay(UUID attendanceId, AssignmentPayContext ctx) {
        return credit(attendanceId, ctx, true);
    }

    /**
     * {@link #creditDay}, which pays a Salary {@code WEEK_OFF} row ({@code payDayOff}, the walk's call); the event's
     * call leaves that row to the walk and returns {@link DayCredit#NOTHING} for it.
     */
    private DayCredit credit(UUID attendanceId, AssignmentPayContext ctx, boolean payDayOff) {
        return inDayTransaction(() -> {
            Optional<Attendance> row = attendances.findByIdForUpdate(attendanceId); // C2: the first read of the row
            return row.isEmpty() ? DayCredit.NOTHING : creditLockedRow(row.get(), ctx, payDayOff);
        });
    }

    /**
     * Credits a Salary week-off that may have no attendance row, as a paid day off (AI-3: Salary pays every employed
     * day), in its own READ COMMITTED transaction (REQUIRES_NEW; contract C5): takes the assignment's day lock
     * ({@link CreditedDayLock#lockDays}) FIRST, then reads the date's row fresh under its lock. A row that exists now (a
     * manual entry, a check-in, a rejected entry's {@code WEEK_OFF} row) is credited for what it says, exactly like
     * {@link #creditDay} - never a row-less paid day off next to it. With no row: nothing outside the employed window,
     * else the paid day off. The walk decides beforehand whether the week-off must wait for day 1
     * ({@code FIRST_DAY_PENDING}: a day-1 no-show gets nothing).
     *
     * @return the credits made and what the day still waits for ({@code null} when it is settled)
     * @throws IllegalArgumentException when the assignment isn't paid by Salary or {@code date} isn't one of its week-off
     *                                  days: only those are paid days off
     */
    public DayCredit creditPaidDayOff(LocalDate date, AssignmentPayContext ctx) {
        if (!ctx.salary() || !ctx.dayOff(date)) {
            throw new IllegalArgumentException("Only a Salary assignment's week-off or festival is a paid day off, not "
                    + date + " (" + date.getDayOfWeek() + ") of a " + ctx.type() + " assignment");
        }
        return inDayTransaction(() -> {
            UUID id = ctx.vacancyApplicationId();
            creditedDayLock.lockDays(id); // first in the global lock order, before any row lock
            Optional<Attendance> row = attendances.findByVacancyApplicationIdAndAttendanceDateForUpdate(id, date);
            if (row.isPresent()) {
                return creditLockedRow(row.get(), ctx, true); // a row appeared: credit what it says
            }
            if (!ctx.employs(date)) {
                return DayCredit.NOTHING;
            }
            return new DayCredit(payroll.ingestDay(ctx.request(ctx.paidDayOff(date, null))), null);
        });
    }

    /**
     * Releases the unpaid trial's HELD credits when {@code ctx} already says the trial is passed (no fresh read of the
     * trial clock): the event does it before it credits its day, as the walk does before it walks, and
     * {@link SalaryMonthChangedListener} before it checks a month (package-private for it). Run it outside any
     * transaction (payroll's release runs in its own).
     */
    void releaseHeldCreditsOfPassedTrial(AssignmentPayContext ctx) {
        UUID id = ctx.vacancyApplicationId();
        if (ctx.trialOn() && ctx.trialPassed() && !ctx.assignment().trialPeriodPaid() && payroll.hasHeldCredits(id)) {
            payroll.releaseHeldCredits(id);
        }
    }

    /**
     * Releases the assignment's HELD credits when its unpaid trial is passed now, reading the trial clock afresh. Run it
     * after a day's credit (or a month's adjustment, {@link SalaryMonthChangedListener}) has committed, outside any
     * transaction (payroll's release runs in its own): a credit saved HELD a moment before the trial was passed is
     * released by the check that follows it (see the class Javadoc). Nothing to do without an unpaid trial, or with
     * nothing held.
     */
    public void releaseHeldCreditsIfTrialPassed(AssignmentPayContext ctx) {
        if (!ctx.trialOn() || ctx.assignment().trialPeriodPaid()) {
            return; // only an unpaid trial ever holds a credit
        }
        UUID id = ctx.vacancyApplicationId();
        if (payroll.hasHeldCredits(id) && attendanceService.isTrialPassed(id)) {
            payroll.releaseHeldCredits(id);
        }
    }

    /**
     * The shared core of {@link #creditDay} and {@link #creditPaidDayOff}, for a row whose lock this transaction holds
     * (contract C2-C4): the employed window, then {@link DayPayStatus}, then payroll.
     *
     * @param payDayOff whether a Salary {@code WEEK_OFF} row is paid here (the walk), or left to the walk (the event)
     */
    private DayCredit creditLockedRow(Attendance row, AssignmentPayContext ctx, boolean payDayOff) {
        if (!row.getVacancyApplicationId().equals(ctx.vacancyApplicationId())) {
            throw new IllegalStateException("Attendance " + row.getId() + " belongs to assignment "
                    + row.getVacancyApplicationId() + ", not " + ctx.vacancyApplicationId());
        }
        LocalDate date = row.getAttendanceDate();
        if (!ctx.employs(date)) {
            return DayCredit.NOTHING; // before day 1, after the leaving day, or a day-1 no-show: never paid (AI-4)
        }
        List<AttendanceApproval> current = approvals.current(row.getId());
        DayPayStatus status = DayPayStatus.of(row, current, ctx.pieceRate(), ctx.salary());
        if (status.waiting() != null) {
            return new DayCredit(0, status.waiting());
        }
        if (status.paidDayOff()) {
            if (!payDayOff) {
                return DayCredit.NOTHING; // the walk pays it, after its waits (day 1, an earlier missing working day)
            }
            // An unworked week-off with a row (AP-3) pays like one without: a Salary paid day off, keeping the row.
            return new DayCredit(payroll.ingestDay(ctx.request(ctx.paidDayOff(date, row.getId()))), null);
        }
        if (!status.creditable()) {
            return DayCredit.NOTHING; // an absence, a paid leave day, another type's unworked week-off: no credit
        }
        int created = payroll.ingestDay(ctx.request(workedDay(ctx, row, current, status)));
        return status.extraPending() ? DayCredit.extraPending(created) : new DayCredit(created, null);
    }

    /**
     * The worked day payroll is handed for {@code row} (a creditable day, {@code status} from {@link DayPayStatus#of}
     * with {@code current}): its times, the overtime its decision allows ({@code null} while that decision is pending,
     * {@link #paidOvertimeMinutes}), the Piece Rate units allowed, its minutes inside the shift, and whether its
     * Week-off Work pays now (a worked week-off whose week-off decision is approved, or that needs none). The ONE
     * "facts to day" path: the crediting of a day and a correction of it (payroll redesign step 2a-2, plan §18 AS-44,
     * {@link #correctedRequest}) both build their worked day here.
     */
    Day workedDay(AssignmentPayContext ctx, Attendance row, List<AttendanceApproval> current, DayPayStatus status) {
        return workedDay(ctx, row.getId(), row, current, status);
    }

    /**
     * {@link #workedDay(AssignmentPayContext, Attendance, List, DayPayStatus)} for {@code facts} that may be an unsaved
     * copy of the day ({@link Attendance#unsavedCopy}, which has no id): the day's {@code attendanceId} is given apart.
     */
    Day workedDay(AssignmentPayContext ctx, UUID attendanceId, Attendance facts, List<AttendanceApproval> current,
                  DayPayStatus status) {
        LocalDate date = facts.getAttendanceDate();
        boolean weekOff = ctx.weekOff(date);
        UUID festivalId = ctx.festivalId(date);
        boolean weekOffWorkPayable = weekOff && !status.weekOffWorkPending() && !status.weekOffWorkRejected();
        // Manual week-off mode on a festival with no Week-off Work decision: none was opened because Festival Work pays
        // at least as much on a whole shift (AY-8, AY-21), and that choice stands whatever share is worked, so only
        // Festival Work is planned (AY-26). An approved decision makes both payable: payroll pays the higher.
        if (weekOffWorkPayable && festivalId != null
                && AttendanceApprovals.currentOf(current, ApprovalSubject.WEEK_OFF_WORK).isEmpty()
                && attendanceService.weekOffWorkManual(ctx.assignment().companyId(), date)) {
            weekOffWorkPayable = false;
        }
        // A worked festival's Festival Work pays unless a week-off decision on the day still waits (AY-8): once that is
        // decided the day is sent again, and payroll pays the higher of the payable extras, never both.
        return new Day(date, DayKind.WORKED, weekOff, attendanceId, facts.getCheckInAt(), facts.getCheckOutAt(),
                status.overtimePending() ? null : paidOvertimeMinutes(ctx.assignment(), facts, current),
                ctx.pieceRate() ? AttendanceApprovals.paidUnits(current) : null,
                Math.toIntExact(attendanceService.minutesInShift(ctx.assignment(), facts)),
                weekOffWorkPayable, festivalId, festivalId != null && !status.weekOffWorkPending());
    }

    /**
     * The day as it should have been, for payroll's correction engine (payroll redesign step 2a-2, plan §18 AS-38,
     * AS-44, AS-52): {@code row}'s facts and {@code current} decisions as they stand once a correction is written. A
     * day not worked is a Salary paid day off on a Salary week-off (never an absence there: a Salary week-off is paid
     * whether or not the worker came, AI-3), else an absence; a worked day is {@link #workedDay}, with the
     * {@link DayPayStatus} of these facts and decisions. Use it with {@link #correctionContextFor}.
     *
     * @throws IllegalStateException for a worked day that isn't creditable as it stands (a decision about the day still
     *                               pending, Piece Rate units not decided): the correction service refuses those first
     */
    public PayrollIngestionRequest correctedRequest(AssignmentPayContext ctx, Attendance row,
                                                    List<AttendanceApproval> current) {
        return correctedRequest(ctx, row.getId(), row, current);
    }

    /**
     * {@link #correctedRequest(AssignmentPayContext, Attendance, List)} for {@code facts} that may be an unsaved copy of
     * the day, with the corrected facts written to it, and {@code current} the decisions the approval would leave: a
     * correction's preview, which writes nothing, hands payroll exactly the day its approval will (plan §18 AS-44).
     */
    public PayrollIngestionRequest correctedRequest(AssignmentPayContext ctx, UUID attendanceId, Attendance facts,
                                             List<AttendanceApproval> current) {
        LocalDate date = facts.getAttendanceDate();
        if (facts.getStatus() != AttendanceStatus.PRESENT) {
            // A Salary week-off or festival is paid whether or not the worker came (AI-3, AY-5).
            return ctx.request(ctx.salary() && ctx.dayOff(date)
                    ? ctx.paidDayOff(date, attendanceId)
                    : ctx.absent(date, attendanceId));
        }
        DayPayStatus status = DayPayStatus.of(facts, current, ctx.pieceRate(), ctx.salary());
        if (!status.creditable()) {
            throw new IllegalStateException("The corrected day " + date + " of assignment " + ctx.vacancyApplicationId()
                    + " isn't creditable as it stands: it waits for " + status.waiting());
        }
        return ctx.request(workedDay(ctx, attendanceId, facts, current, status));
    }

    private DayCredit inDayTransaction(Supplier<DayCredit> work) {
        DayCredit credit = dayTransaction.execute(status -> work.get());
        if (credit == null) {
            throw new IllegalStateException("The day's transaction returned nothing");
        }
        return credit;
    }

    /**
     * The overtime minutes payroll pays for a worked day: what its decided {@code OVERTIME} decision allows (the
     * approved minutes, perhaps fewer than recorded; none when rejected), or the recorded minutes when the day has no
     * overtime decision (the company's overtime mode was Auto) - but never more than the time from the scheduled shift
     * end (on the next day for a shift that crosses midnight; the check-in when the worker only came after it) to the
     * check-out, and nothing when that time doesn't pass the check-out rule (beyond the grace, at least the "starts
     * after" hours). Plan §18 AI-29: a manual edit of the check-out doesn't recompute the recorded minutes, so they are
     * re-checked here against the check-out on file. {@code null} when the vacancy doesn't allow overtime or nothing is
     * left to pay.
     *
     * <p>A decision still pending pays nothing. Since step 1h-3 a day is credited while its overtime still waits (plan
     * §18 AP-4, AJ-16): {@link #creditDay} then sends the day without overtime and doesn't ask here at all, and sends it
     * again once the decision is made, when payroll adds only the OVERTIME credit. Package-private for its tests.</p>
     *
     * @param current the day's current decisions
     */
    public Integer paidOvertimeMinutes(VacancyAssignmentSummary assignment, Attendance row,
                                       List<AttendanceApproval> current) {
        Optional<AttendanceApproval> decision = AttendanceApprovals.currentOf(current, ApprovalSubject.OVERTIME);
        Integer recorded;
        if (decision.isEmpty()) {
            recorded = row.getOvertimeMinutes(); // Auto mode: no decision, the recorded minutes are paid
        } else {
            // Approved: the minutes the approver allowed; rejected, or still pending: none.
            recorded = decision.get().getStatus().approved() ? decision.get().getApprovedMinutes() : null;
        }
        if (!assignment.overtimeAllowed() || recorded == null || recorded <= 0) {
            return null;
        }
        long afterShiftEnd = AttendanceService.minutesAfterShiftEnd(row.getCheckInAt(), row.getCheckOutAt(),
                row.getAttendanceDate(), assignment, clock.getZone());
        OptionalInt minimum = attendanceService.minimumOvertimeMinutes(assignment, row.getAttendanceDate());
        if (minimum.isEmpty() || afterShiftEnd < minimum.getAsInt()) {
            return null; // e.g. the check-out was edited back inside the grace or below the "starts after" hours
        }
        long paid = Math.min(recorded, afterShiftEnd);
        return paid > 0 ? Integer.valueOf((int) paid) : null;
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
     * the day before. It never depends on when a background job happened to run.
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

    /** Whether the vacancy has a trial: a Salary trial is set in days, every other type's in hours. */
    private static boolean trialOn(VacancyAssignmentSummary assignment) {
        Integer length = assignment.vacancyType() == VacancyType.SALARY
                ? assignment.trialPeriodDays() : assignment.trialPeriodHours();
        return length != null && length > 0;
    }

    /**
     * The last day of the trial window, a label payroll saves on each credit ({@code trial}). Salary: the trial's days
     * counted from day 1. Other types: the days whole shifts take to pass the trial's hours, counted in the shift's paid
     * minutes (plan §18 AL-8) and strictly, as the trial clock and the publish fit check count them (a 4-hour trial on 4
     * paid hours a day passes on day 2). Only called when the vacancy has a trial.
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

    /**
     * What crediting needs about one assignment, worked out once by {@link #contextFor} and reused for each of its days
     * (the walk credits many days with one context; an event credits one).
     *
     * @param type             the vacancy's pay type, as payroll names it
     * @param shift            the vacancy's shift as payroll reads it ({@link AttendanceService#shiftOf})
     * @param firstEmployedDay day 1 ({@link VacancyAssignmentSummary#firstEmployedDay}, plan §18 AO-Q4)
     * @param lastEmployedDay  the last employed day: the vacancy's end date, or an ended assignment's leaving day when
     *                         that comes first (before day 1 for a day-1 no-show, so it employs no day at all);
     *                         {@code null} while there is none (not ended, no end date)
     * @param ended            whether the assignment has ended, for any reason
     * @param trialOn          whether the vacancy has a trial
     * @param trialPassed      whether the trial was passed when the context was made ({@code true} without a trial);
     *                         an unpaid trial not passed yet makes payroll save the credits HELD
     * @param trialWindowEnd   the last day of the trial window, a label on each credit; {@code null} without a trial
     * @param festivals        the company festivals that cover the vacancy, by date (step 2f), from day 1 to the last
     *                         employed day or tomorrow ({@link FestivalCalendar#forCrediting})
     */
    public record AssignmentPayContext(VacancyAssignmentSummary assignment, PayStructureType type, Shift shift,
                                LocalDate firstEmployedDay, LocalDate lastEmployedDay, boolean ended, boolean trialOn,
                                boolean trialPassed, LocalDate trialWindowEnd, Map<LocalDate, FestivalDay> festivals) {

        public AssignmentPayContext {
            Objects.requireNonNull(assignment, "assignment");
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(shift, "shift");
            Objects.requireNonNull(firstEmployedDay, "firstEmployedDay");
            if (trialOn && trialWindowEnd == null) {
                throw new IllegalArgumentException("A trial needs the last day of its window");
            }
            festivals = festivals == null ? Map.of() : Map.copyOf(festivals);
        }

        /** A context with no festival. */
        public AssignmentPayContext(VacancyAssignmentSummary assignment, PayStructureType type, Shift shift,
                             LocalDate firstEmployedDay, LocalDate lastEmployedDay, boolean ended, boolean trialOn,
                             boolean trialPassed, LocalDate trialWindowEnd) {
            this(assignment, type, shift, firstEmployedDay, lastEmployedDay, ended, trialOn, trialPassed,
                    trialWindowEnd, Map.of());
        }

        /** The festival that covers the vacancy on {@code date} (step 2f), or {@code null}. */
        UUID festivalId(LocalDate date) {
            FestivalDay festival = festivals.get(date);
            return festival == null ? null : festival.festivalId();
        }

        /** Whether {@code date} is a day off: one of the vacancy's week-off days, or a festival (step 2f). */
        public boolean dayOff(LocalDate date) {
            return weekOff(date) || festivals.containsKey(date);
        }

        /** A Salary day off the worker didn't work: a week-off, a festival or both, with its row if it has one. */
        Day paidDayOff(LocalDate date, UUID attendanceId) {
            return Day.paidDayOff(date, attendanceId, weekOff(date), festivalId(date));
        }

        /** An absence (only a correction sends one), naming the date's festival if it has one. */
        Day absent(LocalDate date, UUID attendanceId) {
            return Day.absent(date, weekOff(date), festivalId(date), attendanceId);
        }

        public UUID vacancyApplicationId() {
            return assignment.vacancyApplicationId();
        }

        public boolean pieceRate() {
            return type == PayStructureType.PIECE_RATE;
        }

        public boolean salary() {
            return type == PayStructureType.SALARY;
        }

        /** Whether {@code date} is one of the employed days: from day 1 to the last employed day, both included. */
        boolean employs(LocalDate date) {
            return !date.isBefore(firstEmployedDay) && (lastEmployedDay == null || !date.isAfter(lastEmployedDay));
        }

        /** Whether {@code date} falls on one of the vacancy's week-off days. */
        boolean weekOff(LocalDate date) {
            return assignment.weekOffDays().contains(date.getDayOfWeek());
        }

        /** The request handing one day to payroll, with the trial as it stood when this context was made. */
        PayrollIngestionRequest request(Day day) {
            Trial trial = trialOn
                    ? new Trial(!day.date().isAfter(trialWindowEnd), assignment.trialPeriodPaid(), trialPassed)
                    : Trial.NONE;
            return new PayrollIngestionRequest(assignment.vacancyApplicationId(), assignment.vacancyId(),
                    assignment.workerId(), assignment.companyId(), assignment.designationId(),
                    assignment.companyAddressId(), type, assignment.payRate(), shift, assignment.overtimeAllowed(),
                    trial, day);
        }
    }

    /**
     * What crediting one day did (the walk also uses it for what one walked day came to).
     *
     * @param creditsCreated the credits payroll saved for it now (0 when it had them all already, or pays nothing)
     * @param waiting        what the day still waits for; {@code null} when it is settled (credited in full, or it pays
     *                       nothing)
     * @param onlyExtraWaits whether only an extra (overtime, week-off work) still waits for its decision, the day's own
     *                       credit being made ({@code waiting} is then {@code APPROVAL_PENDING}): the day is credited,
     *                       so it is locked (plan §18 AP-6) and can no longer turn into an absence
     */
    public record DayCredit(int creditsCreated, WaitingReason waiting, boolean onlyExtraWaits) {

        /** Nothing made and nothing to wait for: the day pays nothing, or it isn't there any more. */
        public static final DayCredit NOTHING = new DayCredit(0, null);

        public DayCredit {
            if (creditsCreated < 0) {
                throw new IllegalArgumentException("creditsCreated must not be negative, not " + creditsCreated);
            }
            if (onlyExtraWaits && waiting != WaitingReason.APPROVAL_PENDING) {
                throw new IllegalArgumentException("Only an extra's decision waits on a credited day, not " + waiting);
            }
        }

        /** A day that is settled ({@code waiting} empty), or that still waits as a whole for {@code waiting}. */
        public DayCredit(int creditsCreated, WaitingReason waiting) {
            this(creditsCreated, waiting, false);
        }

        /** A day whose own credit is made while its overtime or week-off work still waits for a decision. */
        static DayCredit extraPending(int creditsCreated) {
            return new DayCredit(creditsCreated, WaitingReason.APPROVAL_PENDING, true);
        }

        /** Whether the day is settled: nothing on it waits any more. */
        public boolean settled() {
            return waiting == null;
        }

        /**
         * Whether the day still waits as a whole (not only for an extra): what it waits for may still change what the
         * day is - a working day whose manual entry is rejected becomes an absence (plan §18 AN-2).
         */
        public boolean holdsTheDay() {
            return waiting != null && !onlyExtraWaits;
        }
    }
}
