package in.anytimework.atwbackend.payroll.application.lookup;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Payroll's entry point for attendance (plan §8.2 flow 3): the attendance module credits each day of an assignment
 * once it is final, and its payroll sweep ({@code attendance.application.PayrollCreditSweepService}) walks the
 * employed days, both through these methods, one day at a time. Payroll never reaches into vacancy or attendance
 * itself (they depend on payroll, not the reverse).
 *
 * <p><b>Transactions.</b> The writes ({@link #ingestDay}, {@link #releaseHeldCredits}, {@link #forfeitHeldCredits},
 * {@link #releaseAtExit}) join the caller's transaction or start their own; either way it must cover only that one
 * day or that one release, so a day that fails rolls back alone and the days before it stay credited. It must also be
 * a READ COMMITTED transaction (the database default), never a REPEATABLE READ snapshot: the month a credit counts in
 * is picked under a lock that a month's release and its full close also take, and an older snapshot can't see a
 * release or close that committed while the credit waited for that lock (payroll refuses such a call). The reads
 * ({@link #hasCreditOn}, {@link #creditedDates}) run in the caller's transaction, so a caller that holds a lock reads
 * what is committed once it has the lock. The month-end adjustment ({@link #postMonthEndAdjustment}) only ever joins
 * the caller's transaction, which must be a READ COMMITTED one covering that one assignment and month.</p>
 *
 * <p><b>Payroll month</b> (plan §18 AJ-17, AL-9). Every credit keeps its work date and counts in a payroll month: the
 * work month, or, when the company's work month was already fully closed when the credit was made (or released from
 * HELD), the first later month that isn't. A credit made in a month that was already released (its earnings closed,
 * not fully closed yet) still counts in it, and a Salary one starts RELEASED there instead of PENDING.</p>
 *
 * <p><b>Money state</b> (plan §18 AJ-19 to AJ-21). Daily, Hourly and Piece Rate pay is RELEASED as soon as it is
 * credited. Salary pay is PENDING until its payroll month is released (by an admin, or by the nightly job on billing
 * day) or the worker leaves ({@link #releaseAtExit}); an unpaid trial's pay is HELD until the trial's outcome is
 * known.</p>
 *
 * <p><b>Month-end adjustment</b> (step 2b). Once a Salary month's last employed day has ended, attendance asks payroll
 * to post what Fixed Month days changes in that month ({@link #postMonthEndAdjustment}): at the walk, after an
 * approved correction or an EL draw for a past day, and when a day of an ended month is credited by its event.</p>
 */
public interface PayrollCreditIngestionService {

    /**
     * Whether the assignment has any credit on {@code date}: any type, in any status (HELD and FORFEITED included).
     * Such a day is credited, and its attendance is locked (plan §18 AJ-16). A month-end adjustment doesn't count: it is
     * a month line dated on the month's last employed day, never a credit of that day (step 2b). Read in the caller's
     * transaction.
     */
    boolean hasCreditOn(UUID vacancyApplicationId, LocalDate date);

    /**
     * The dates from {@code from} to {@code to} (both included) on which each of these assignments has any credit
     * (any type but the month-end adjustment, any status), by assignment; an assignment without one is left out. One
     * query for a page of days; none for an empty collection (an empty map). Read in the caller's transaction.
     */
    Map<UUID, Set<LocalDate>> creditedDates(Collection<UUID> vacancyApplicationIds, LocalDate from, LocalDate to);

    /**
     * Works out and saves the credits of one employed day with the engine: the day's own credit (DAY, or SALARY_DAY on
     * a Salary assignment) and, for a worked day, the Extra Pay credits (WEEK_OFF_WORK on a week-off whose Week-off
     * Work is payable, OVERTIME for approved overtime when the vacancy allows it). Each counts in its payroll month.
     *
     * <p>Safe to call again for the same day: only the credits the day doesn't have yet are made, and a credit that
     * exists is never worked out again. So a day sent while its overtime or week-off work still waited for a decision
     * is sent again once that is decided, and only the extra credit is added (spec §3.3).</p>
     *
     * @return how many credits were created
     * @throws in.anytimework.atwbackend.shared.exception.BusinessRuleException when the day can't be paid as set up
     *         (no locked pay terms, a missing setting or minimum wage, no worked time); nothing is saved then
     * @throws IllegalStateException when called inside a REPEATABLE READ or SERIALIZABLE transaction (see the class
     *         Javadoc); nothing is saved then
     */
    int ingestDay(PayrollIngestionRequest request);

    /**
     * Whether a worked festival on a week-off pays more as Week-off Work than as Festival Work (payroll redesign step 2f,
     * plan §18 AY-8): attendance asks it before opening a Week-off Work decision in the Manual week-off mode, and opens
     * one only when this is true (a tie goes to the festival, as crediting pays). {@code request}'s day is the worked
     * festival on a week-off as one whole shift (Piece Rate: one unit), both extras payable. Read-only, in its own
     * transaction, so nothing it reads or fails on touches the caller's check-in; any failure (a missing rule, the
     * festival no longer the date's) answers {@code true}, so the decision is asked as before.
     */
    boolean weekOffWorkPaysMoreThanFestival(PayrollIngestionRequest request);

    /**
     * Releases the assignment's HELD credits (its unpaid trial passed): they become payable and are added to the
     * worker's running totals, month by month (plan §18 N). Each moves into the first month from its payroll month on
     * that isn't fully closed (plan §18 AJ-17). A Daily, Hourly or Piece Rate credit becomes RELEASED; a Salary one
     * becomes RELEASED when that month is already released or the worker's exit already covers its day, else PENDING.
     * Does nothing when none is held. Runs in a READ COMMITTED transaction, like {@link #ingestDay}.
     */
    void releaseHeldCredits(UUID vacancyApplicationId);

    /** Forfeits the assignment's HELD credits (it ended before its unpaid trial passed). Does nothing when none is held. */
    void forfeitHeldCredits(UUID vacancyApplicationId);

    /**
     * Releases a Salary assignment's PENDING pay at the worker's exit (plan §18 AJ-21; spec §9.3 "pending money released
     * immediately"), and records the exit so a credit written later for a covered day starts RELEASED instead of
     * PENDING. Only this assignment's pay is released, never the worker's other assignments' (plan §18 AR-22).
     *
     * <p>Two callers in the attendance module: its exit listener, when the assignment ended for any reason
     * ({@code releasedThrough} {@code null}: everything it has earned or ever earns), and the payroll walk, for an
     * assignment that hasn't ended but whose vacancy's end date has passed ({@code releasedThrough} = that end date:
     * the days up to it; an extension later makes the days after it Pending again until the new date passes).</p>
     *
     * <p>Runs in its own READ COMMITTED transaction (or joins the caller's, which must be one and cover only this
     * call). Safe to repeat: a call the recorded exit already covers changes nothing and returns 0, so the listener,
     * an outbox retry and the walk may all call it. A recorded exit only widens: an ended assignment stays released
     * for every day, and a later end date replaces an earlier one, never the reverse.</p>
     *
     * @param releasedThrough {@code null} when the assignment ended, else the vacancy's end date that has passed
     * @return how many credits were released now (0 for a repeat, or when nothing covered was Pending)
     * @throws IllegalStateException when called inside a REPEATABLE READ or SERIALIZABLE transaction; nothing is
     *         changed then
     */
    int releaseAtExit(UUID vacancyApplicationId, LocalDate releasedThrough);

    /** Whether the assignment still has HELD credits (the sweep settles an ended assignment only when none is left). */
    boolean hasHeldCredits(UUID vacancyApplicationId);

    /**
     * Posts what a Salary month's month-end adjustment still owes (payroll redesign step 2b): in Fixed Month days mode
     * an unpaid absence costs salary ÷ N instead of the salary ÷ days in month its Salary day credit was cut by, and
     * one MONTH_END_ADJUSTMENT credit carries the difference for the month. Calendar mode works out to 0: with nothing
     * posted for the month it answers {@code NO_CHANGE} without reading the facts or running any check (so Calendar
     * mode can never refuse), and otherwise it reverses what was posted.
     *
     * <p><b>One-time posting.</b> The month's figure is worked out again from scratch each time (salary, Month days
     * and the facts), and only its difference from what is already posted for the month is saved, as a new credit: a
     * repeat, or a check after nothing changed, posts nothing ({@code NO_CHANGE}). The salary is the one saved with the
     * month's first adjustment once there is one (corrections fix facts, never prices); before that, the one saved
     * with the month's latest Salary day credit. A month with no Salary day credit that isn't forfeited has nothing to
     * adjust ({@code NOT_APPLICABLE}).</p>
     *
     * <p><b>Transactions.</b> It must run inside the caller's READ COMMITTED transaction, which should cover only this
     * one assignment and month and should not have read this assignment's payroll credits before. It refuses to run
     * outside a transaction (unlike the other writers it never starts its own: the facts must be read in the same
     * transaction as the posting) and, like them, inside a REPEATABLE READ or SERIALIZABLE one. It takes the
     * assignment's payroll lock first, then calls {@code facts} (once), so the facts are read after every earlier
     * writer of the assignment has committed. A refusal leaves nothing saved, and the caller's transaction should be
     * rolled back.</p>
     *
     * <p><b>The credit</b> is dated on the window's last day (a month line, never a day of its own: no day read counts
     * it) and counts in the work month while that isn't released, else in the first later month that isn't. It is HELD
     * when one of the month's Salary day credits is (an undecided unpaid trial), else PENDING, or RELEASED at the exit
     * when the worker's exit already covers its date. It carries no statutory, fund, deduction or minimum-wage top-up
     * (interim, until the CA confirms), so its net is its gross, either sign.</p>
     *
     * @param vacancyApplicationId the Salary assignment
     * @param workMonth            the month whose days are adjusted
     * @param trigger              what asked for the check (saved in the credit's snapshot)
     * @param facts                reads the month's attendance facts; called at most once, after the lock (never in
     *                             Calendar mode with nothing posted), and its window must be in {@code workMonth}
     * @return what happened: NOT_APPLICABLE, NO_CHANGE, or POSTED with the new credit and its amount
     * @throws in.anytimework.atwbackend.shared.exception.BusinessRuleException when the month can't be worked out: a
     *         day attendance counts as an unpaid absence still has a paying Salary day, or a Salary day credit saved no
     *         usable salary or Month days; nothing is saved then
     * @throws IllegalStateException when called inside a REPEATABLE READ or SERIALIZABLE transaction; nothing is
     *         saved then
     * @throws org.springframework.transaction.IllegalTransactionStateException when called outside a transaction
     */
    MonthEndAdjustmentResult postMonthEndAdjustment(UUID vacancyApplicationId, YearMonth workMonth,
                                                    MonthEndAdjustmentTrigger trigger, SalaryMonthFactsSource facts);
}
