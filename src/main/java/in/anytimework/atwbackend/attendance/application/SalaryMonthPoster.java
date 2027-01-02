package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.attendance.application.AttendanceDayCreditor.AssignmentPayContext;
import in.anytimework.atwbackend.attendance.domain.Attendance;
import in.anytimework.atwbackend.attendance.domain.AttendanceApproval;
import in.anytimework.atwbackend.attendance.domain.AttendanceRepository;
import in.anytimework.atwbackend.attendance.leave.domain.LeaveApplication;
import in.anytimework.atwbackend.attendance.leave.domain.LeaveApplicationRepository;
import in.anytimework.atwbackend.payroll.application.lookup.MonthEndAdjustmentResult;
import in.anytimework.atwbackend.payroll.application.lookup.MonthEndAdjustmentTrigger;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCreditIngestionService;
import in.anytimework.atwbackend.payroll.application.lookup.SalaryMonthFacts;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import in.anytimework.atwbackend.attendance.jobs.application.PayrollCreditSweepService;

/**
 * Checks the Fixed-mode month-end adjustment of one Salary assignment-month (payroll redesign step 2b, plan §18 AU-8,
 * rule R7): works out the month's employed window, and once its last day has ended hands payroll the month and a way to
 * read its facts ({@link PayrollCreditIngestionService#postMonthEndAdjustment}). Payroll owns the money: it works out
 * the target from the facts and the month's Salary day credits, and posts only the difference from what it already
 * posted (nothing in Calendar mode, nothing twice), so every check is safe to repeat.
 *
 * <p><b>Who calls it</b>, each with its {@link MonthEndAdjustmentTrigger}:</p>
 * <ul>
 *   <li>the payroll walk ({@link PayrollCreditSweepService}), right after it walks the month's last employed day, in
 *       both of its passes ({@code WALK}, {@code CHECK}): before that day can count as settled, so a failing check
 *       keeps the settled mark before it and the next walk checks again;</li>
 *   <li>the day-final event's routine ({@link AttendanceDayCreditor#creditFromEvent}, {@code DAY_CREDITED}): a day
 *       of a month whose employed days have ended was credited late (a late approval, a correction's newly planned
 *       Salary day, AS-33);</li>
 *   <li>{@link SalaryMonthChangedListener} ({@code CORRECTION}, {@code EL_DRAW}): an approved correction or an Earned
 *       Leave draw changed a past day of the month. It builds the assignment's context itself: this class never
 *       depends on {@link AttendanceDayCreditor} (the creditor depends on it, and Spring refuses a constructor
 *       cycle).</li>
 * </ul>
 *
 * <p><b>The window</b> is the assignment's employed days in the month: from the later of the month's 1st and day 1 to
 * the earlier of the month's end and the last employed day (the month's end while there is none yet). Nothing is
 * checked for an assignment not paid by Salary, a month with no employed day, or a month whose window's last day has
 * not ended yet ({@link AttendanceService#lastEndedShiftDate}: its shift may still take a check-out, so its facts can
 * still change; the walk checks it once it has ended).</p>
 *
 * <p><b>The facts</b> ({@link #readFacts}) are the window's attendance rows, their current decisions and the dates
 * whose leave drew Earned Leave, classified by {@link SalaryMonthDays}. Payroll reads them through the callback only
 * after it has taken the assignment's payroll lock, inside this transaction: a correction committing meanwhile either
 * waits for the lock (and its own check then sees this posting) or committed first (and these facts see it), so a stale
 * target is never posted last. The rows and their decisions are read by two READ COMMITTED statements, not one
 * snapshot: a decision written between them is caught by the next check (the day's own event, or the next walk).</p>
 *
 * <p><b>Transactions.</b> Each check runs in a new READ COMMITTED transaction of its own (REQUIRES_NEW at the default
 * isolation, like a day's credit), which payroll joins: it commits or rolls back that one assignment-month. So call it
 * outside any snapshot - never inside the walk's page read or the trial clock - and outside a transaction that writes
 * (it doesn't join one). A failure, a refusal included (payroll's safety check, R12), rolls back the month alone and
 * propagates: the walk then fails like a failing day, and an event's listener rethrows it for the outbox to resend.</p>
 */
@Component
public class SalaryMonthPoster {

    private static final Logger log = LoggerFactory.getLogger(SalaryMonthPoster.class);

    /**
     * The answer when nothing was checked: the assignment isn't paid by Salary, the month has no employed day, or its
     * window hasn't ended yet. The same answer payroll gives when the adjustment doesn't apply to the month.
     */
    static final MonthEndAdjustmentResult NOT_CHECKED = MonthEndAdjustmentResult.notApplicable();

    private final PayrollCreditIngestionService payroll;
    private final AttendanceRepository attendances;
    private final AttendanceApprovals approvals;
    private final LeaveApplicationRepository leaveApplications;
    private final Clock clock;
    /**
     * One assignment-month's transaction: REQUIRES_NEW at the default isolation (READ COMMITTED), so a check commits
     * or rolls back on its own and is never part of a caller's snapshot (payroll refuses a stricter one).
     */
    private final TransactionTemplate monthTransaction;

    SalaryMonthPoster(PayrollCreditIngestionService payroll, AttendanceRepository attendances,
                      AttendanceApprovals approvals, LeaveApplicationRepository leaveApplications, Clock clock,
                      PlatformTransactionManager transactionManager) {
        this.payroll = payroll;
        this.attendances = attendances;
        this.approvals = approvals;
        this.leaveApplications = leaveApplications;
        this.clock = clock;
        this.monthTransaction = new TransactionTemplate(transactionManager);
        this.monthTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /**
     * Checks the month-end adjustment of {@code ctx}'s assignment for {@code month} (see the class Javadoc): nothing
     * ({@link #NOT_CHECKED}) unless the assignment is paid by Salary and the month's window is not empty and has
     * ended; otherwise payroll's answer, from one new READ COMMITTED transaction.
     *
     * @param ctx     the assignment's context ({@link AttendanceDayCreditor#contextFor}, made outside any transaction):
     *                its pay type, employed window and week-off days
     * @param month   the work month to check
     * @param trigger what asked for the check, saved on a posted row
     * @return what payroll did: posted a difference, found nothing to change, or found the adjustment doesn't apply
     *         (also {@link #NOT_CHECKED} when nothing was checked)
     * @throws in.anytimework.atwbackend.shared.exception.BusinessRuleException when payroll refuses to post (its
     *         safety check: a date counted as an unpaid absence still has a paying Salary day); nothing is saved then
     */
    public MonthEndAdjustmentResult post(AssignmentPayContext ctx, YearMonth month, MonthEndAdjustmentTrigger trigger) {
        Objects.requireNonNull(ctx, "ctx");
        Objects.requireNonNull(month, "month");
        Objects.requireNonNull(trigger, "trigger");
        if (!ctx.salary()) {
            return NOT_CHECKED; // only a Salary month has an adjustment (R2)
        }
        LocalDate monthStart = month.atDay(1);
        LocalDate monthEnd = month.atEndOfMonth();
        LocalDate firstDay = ctx.firstEmployedDay().isAfter(monthStart) ? ctx.firstEmployedDay() : monthStart;
        LocalDate lastEmployedDay = ctx.lastEmployedDay();
        LocalDate lastDay = lastEmployedDay == null || lastEmployedDay.isAfter(monthEnd) ? monthEnd : lastEmployedDay;
        if (firstDay.isAfter(lastDay)) {
            return NOT_CHECKED; // no employed day in the month (a day-1 no-show has none at all)
        }
        if (lastDay.isAfter(AttendanceService.lastEndedShiftDate(ctx.assignment(), clock))) {
            return NOT_CHECKED; // the window's last shift hasn't ended: the walk checks the month once it has
        }
        UUID id = ctx.vacancyApplicationId();
        MonthEndAdjustmentResult result = monthTransaction.execute(status ->
                payroll.postMonthEndAdjustment(id, month, trigger, () -> readFacts(ctx, firstDay, lastDay)));
        log.debug("Month-end adjustment of assignment {} for {} ({}): {}", id, month, trigger, result);
        return result;
    }

    /**
     * The window's facts, read inside the check's transaction after payroll took the assignment's lock: the rows (the
     * query the walk's page read uses), their current decisions, and the dates whose leave drew Earned Leave,
     * classified by {@link SalaryMonthDays#classify}.
     */
    private SalaryMonthFacts readFacts(AssignmentPayContext ctx, LocalDate firstDay, LocalDate lastDay) {
        UUID id = ctx.vacancyApplicationId();
        Map<LocalDate, Attendance> rows = attendances
                .findByVacancyApplicationIdInAndAttendanceDateBetweenOrderByAttendanceDateAsc(List.of(id), firstDay,
                        lastDay)
                .stream()
                .collect(Collectors.toMap(Attendance::getAttendanceDate, Function.identity()));
        Map<UUID, List<AttendanceApproval>> decisions =
                approvals.currentByDay(rows.values().stream().map(Attendance::getId).toList());
        Set<LocalDate> elLeaveDates = leaveApplications
                .findByVacancyApplicationIdAndLeaveDateBetweenAndElAppliedTrue(id, firstDay, lastDay)
                .stream()
                .map(LeaveApplication::getLeaveDate)
                .collect(Collectors.toSet());
        // A festival is a paid day off like a week-off (step 2f, plan §18 AY-5): never an absence, never cut.
        return SalaryMonthDays.classify(firstDay, lastDay, rows, decisions, elLeaveDates, ctx::dayOff, ctx.ended());
    }
}
