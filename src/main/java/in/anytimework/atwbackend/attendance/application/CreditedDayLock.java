package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.attendance.domain.ApprovalSubject;
import in.anytimework.atwbackend.attendance.domain.AttendanceRepository;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCreditIngestionService;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentSummary;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import in.anytimework.atwbackend.attendance.correction.application.AttendanceCorrectionService;

/**
 * The credited-day lock (payroll redesign step 1h-3, plan §18 AJ-16, AO-1, AO-6, AP-1, AP-6): the ONE place attendance
 * asks payroll whether a day is credited. An entry, units or a day-level decision on a credited day stay refused here;
 * since step 2a-2 a credited day is changed only by a correction request ({@code AttendanceCorrectionService}, AS-44),
 * which a second admin approves and which posts CORRECTION credits (AJ-22). Each refusal says so.
 *
 * <p><b>The rule.</b> A day is (assignment, attendance date). It is CREDITED as soon as payroll holds ANY credit for that
 * pair: any type (DAY, SALARY_DAY - a paid day off included -, OVERTIME, WEEK_OFF_WORK, FESTIVAL_WORK, later CORRECTION)
 * in any status (HELD and FORFEITED count too). Credits are never deleted, so a credited day never unlocks. The answer
 * comes from PostgreSQL in the caller's transaction ({@code PayrollCreditIngestionService#hasCreditOn}), never from a
 * cache.</p>
 * <ul>
 *   <li><b>L1, the facts are frozen.</b> A manual entry or re-entry (single, or one bulk item) and recording units are
 *       refused with 422 {@value DayCreditedException#DAY_CREDITED} ({@link LockedEdit#ENTRY},
 *       {@link LockedEdit#ENTRY_PAID_DAY_OFF}, {@link LockedEdit#UNITS}).</li>
 *   <li><b>L2, decisions.</b> On a credited day only the {@link ApprovalSubject#decidableOnCreditedDay()} requests can
 *       still be decided. Overtime and week-off work can be approved (overtime with fewer minutes, AO-6), rejected, bulk
 *       approved or system-approved (AL-7): each pays only its own separate extra credit, or none, and changes no
 *       attendance fact. A correction request exists only for a credited day: approved one at a time with the
 *       fingerprint of the preview reviewed, or rejected, never in bulk or by the system (step 2a-2, AS-57). Any other
 *       request is refused ({@link LockedEdit#DECISION}). None can normally be pending on a credited day (a day's first
 *       credit needs every day-holding decision decided), so this is the backstop for requests opened before step 1h-3
 *       (V79 cancels those) and for future bugs.</li>
 *   <li><b>Unchecked</b>, because they never reach a credited day: check-in (its window ends at the shift end, and
 *       nothing is credited before the shift ends), check-out and the forgotten check-out flags (they touch only open
 *       rows, and an open row is never credited), the close-out (only dates with no row that aren't week-offs), leave
 *       decisions (they write no attendance and no credit), and every read.</li>
 * </ul>
 *
 * <p><b>Settled assignments</b> (plan §18 AP-1): {@link #requireNotSettled} refuses manual entries and units for any day
 * of an assignment whose pay is settled, right after the assignment is read and before every time rule. A settled
 * assignment stays settled: its vacancy's end date has passed, so it can't be extended (plan §18 BC-1). A correction of a day already credited never calls
 * it: corrections are allowed on a settled assignment (AS-14). Known and accepted race: the check reads the assignment
 * without any lock the settlement takes, so an entry racing the settlement by milliseconds can still be saved; its day
 * is then credited by its own event (on an unpaid trial that credit stays HELD, because the release or forfeit has
 * already run).</p>
 *
 * <p><b>Why it is race-free.</b> Every edit checks while holding a lock that every crediting path also takes - the day's
 * attendance row ({@code FOR UPDATE}), or {@link #lockDays} when the day may have no row - and in READ COMMITTED each
 * statement sees everything committed before it started. If the credit commits first, the edit waits for the lock and
 * its credit read (a new statement) sees the credit: 422, nothing saved. If the edit commits first, the crediting waits,
 * re-reads under the lock, and credits the new facts or holds the day for its new pending decisions.</p>
 *
 * <p><b>The ONE global lock order</b> (also written at {@code PayrollCreditService}'s lock Javadoc). A path may skip a
 * lock, never take one out of order:</p>
 * <ol>
 *   <li>the assignment's day lock ({@link #lockDays});</li>
 *   <li>the attendance row ({@code FOR UPDATE});</li>
 *   <li>its {@code attendance_approval} rows;</li>
 *   <li>payroll's assignment advisory lock;</li>
 *   <li>the assignment's exit marker ({@code payroll_exit_release}, read or written only under that lock);</li>
 *   <li>the payroll month shared lock(s), ascending;</li>
 *   <li>statutory eligibility rows;</li>
 *   <li>running-total rows;</li>
 *   <li>the worker deduction lock.</li>
 * </ol>
 * <p>Release and forfeit of held trial credits: the assignment lock, then the month locks, then the totals. A Salary
 * release at exit (payroll redesign step 1i): the assignment lock, then the exit marker, then the month shared locks
 * oldest first, then its Pending credits. A month's release and its full close: the month's exclusive lock, then its
 * {@code payroll_month_close} row, then that month's credits. Payroll never locks attendance. Never take the day lock
 * while holding a row lock or a payroll lock.</p>
 *
 * <p><b>Correction requests</b> (payroll redesign step 2a-2, plan §18 AS-44, AS-53). The submit takes the day lock
 * first (a credited Salary week-off may have no row yet, and the submit creates its {@code WEEK_OFF} row: the reason
 * C5 below takes it too), then the day's row, then its decisions; payroll's preview takes no lock. The approval takes no day lock (it inserts
 * no attendance row): the row, then the request, as every decision does, then the correction engine's own order inside
 * {@code PayrollCorrectionService#correctDay} (payroll's assignment lock, the exit marker, the month locks ascending,
 * the running totals). A self-approved correction runs that approval inside the submit, after the locks the submit
 * already holds.</p>
 *
 * <p><b>The contract every crediting path honours</b> (the day-final event's routine, the nightly retry and the hidden
 * "retry now" walk):</p>
 * <ul>
 *   <li><b>C1.</b> It credits in its own READ COMMITTED transaction (one REQUIRES_NEW transaction per day), never inside
 *       the walk's REPEATABLE READ snapshot: under a snapshot it couldn't see an edit that committed while it waited
 *       (payroll refuses to credit above READ COMMITTED).</li>
 *   <li><b>C2.</b> Its first statement is {@code AttendanceRepository#findByIdForUpdate(attendanceId)}, before any other
 *       read of that row: Hibernate doesn't refresh an entity it already holds.</li>
 *   <li><b>C3.</b> Under that lock it reads the day's current decisions and facts, builds the request and calls
 *       {@code PayrollCreditIngestionService#ingestDay} in the same transaction, which joins it.</li>
 *   <li><b>C4.</b> It credits only what {@link DayPayStatus} allows: nothing on a day still waiting (an open row, a
 *       pending day-holding decision, undecided units), extras included; the day credit once
 *       {@link DayPayStatus#creditable()}, each extra once its own decision is decided. So a day's first credit appears
 *       only once nothing that holds the day is pending.</li>
 *   <li><b>C5.</b> A Salary paid day off on a date with NO row: {@link #lockDays} first, then a fresh read that the date
 *       still has no row, then the ingest, all in one transaction. A {@code WEEK_OFF} row's paid day off (AP-3) is
 *       credited under that row's lock instead, with the row's attendance id.</li>
 *   <li><b>C6.</b> The nightly retry and "retry now" credit through the same routine; the walk never calls
 *       {@code ingestDay} itself.</li>
 *   <li><b>C7.</b> Every credit keeps {@code credit_date} equal to the attendance date it pays for, even when a late
 *       approval is paid in a later payroll month (AL-1, AJ-17, AL-9, AP-2): this lock and
 *       {@code uq_payroll_credit_app_date_type} both rely on it.</li>
 *   <li><b>C8.</b> The ending's forgotten check-out flag (AO-Q3) takes the row lock.</li>
 * </ul>
 *
 * <p><b>Where the checks run.</b> {@code ManualAttendanceService.recordOne}: {@link #requireNotSettled} right after the
 * assignment is read; then {@link #lockDays}, the day's row lock (when it has a row), and {@link #requireNotCredited}
 * with {@link LockedEdit#ENTRY_PAID_DAY_OFF} or {@link LockedEdit#ENTRY}, before the time rules; each bulk item takes and
 * releases its own locks in its own transaction. {@code recordUnitsCompleted}: {@link #requireNotSettled}, then
 * {@link LockedEdit#UNITS} under the row lock. {@code AttendanceApprovalService}: {@link LockedEdit#DECISION} for a
 * request that isn't {@link ApprovalSubject#decidableOnCreditedDay()}, after locking the day and then the request
 * (approve, reject and each bulk item alike). {@code AttendanceCorrectionService} checks the opposite: the day must be
 * credited, read under the same locks.</p>
 */
@Component
public class CreditedDayLock {

    /** Mixed into {@link #dayLockKey} ("ATTDAY"), so the day lock never shares a key with payroll's locks of the same id. */
    private static final long DAY_LOCK_SALT = 0x415454444159L;

    /** {@link #requireNotSettled}'s refusal (plan §18 AP-1, AS-14). */
    static final String SETTLED = "This assignment's pay is settled, so attendance can't be entered or changed here any "
            + "more. A day already credited to payroll can still be corrected with a correction request.";

    private final PayrollCreditIngestionService payroll;
    private final AttendanceRepository attendances;

    public CreditedDayLock(PayrollCreditIngestionService payroll, AttendanceRepository attendances) {
        this.payroll = payroll;
        this.attendances = attendances;
    }

    /**
     * Takes the assignment's day lock until the transaction ends (first in the global lock order; never while holding a
     * row lock or a payroll lock). Call it inside a transaction: outside one it would be released at once.
     */
    public void lockDays(UUID vacancyApplicationId) {
        attendances.lockAssignmentDays(dayLockKey(vacancyApplicationId));
    }

    /**
     * The day lock's advisory-lock key for an assignment. The salt keeps it different from payroll's assignment key
     * ({@code PayrollCreditService#lockKey}: the id's two halves XOR-ed) and worker key ({@code #workerLockKey}) for the
     * same id: equal keys would deadlock a manual entry (day lock, then row) against the crediting routine (row, then
     * payroll lock).
     */
    static long dayLockKey(UUID vacancyApplicationId) {
        return vacancyApplicationId.getMostSignificantBits() ^ vacancyApplicationId.getLeastSignificantBits()
                ^ DAY_LOCK_SALT;
    }

    /**
     * Refuses {@code edit} on a credited day ({@link DayCreditedException}, 422 {@value DayCreditedException#DAY_CREDITED},
     * with {@code edit}'s message). Call it only while holding the day's row lock, or the day lock when the day has no
     * row: that is what makes the answer still true when the edit commits.
     */
    void requireNotCredited(UUID vacancyApplicationId, LocalDate date, LockedEdit edit) {
        if (payroll.hasCreditOn(vacancyApplicationId, date)) {
            throw new DayCreditedException(edit.message(date));
        }
    }

    /** Whether payroll holds any credit for the day: the read side, for views (no lock needed to show it). */
    public boolean isCredited(UUID vacancyApplicationId, LocalDate date) {
        return payroll.hasCreditOn(vacancyApplicationId, date);
    }

    /**
     * The credited days of several assignments from {@code from} to {@code to} (both included), in one query: a page of
     * rows learns which are locked without a query per row. An assignment with no credited day is missing from the map.
     */
    Map<UUID, Set<LocalDate>> creditedDates(Collection<UUID> vacancyApplicationIds, LocalDate from, LocalDate to) {
        return payroll.creditedDates(vacancyApplicationIds, from, to);
    }

    /**
     * Refuses a manual entry or units on an assignment whose pay is settled (plan §18 AP-1), with {@link #SETTLED}
     * ({@link BusinessRuleException}, 422). No decision check is needed: a settled assignment has nothing pending but
     * correction requests, and a correction of a credited day never calls this (AS-14).
     */
    void requireNotSettled(VacancyAssignmentSummary assignment) {
        if (assignment.payrollSettledAt() != null) {
            throw new BusinessRuleException(SETTLED);
        }
    }

    /** The change refused on a credited day; each has its own message (the date is the attendance date). */
    enum LockedEdit {

        /** A manual entry or re-entry of a day. */
        ENTRY("The shift of %s is already credited to payroll, so its attendance is locked and can't be entered again. "
                + "Overtime or week-off work still waiting for a decision can be approved (overtime with fewer minutes) "
                + "or rejected; to change anything else, send a correction request for the day."),

        /**
         * A manual entry on one of the assignment's week-off days that has no row, or only a {@code WEEK_OFF} row
         * (AP-3): its credit is a Salary paid day off.
         */
        ENTRY_PAID_DAY_OFF("The week-off of %s is already credited to payroll as a paid day off, so attendance can't be "
                + "entered for it. To record work on it, send a correction request for the day."),

        /** Recording a Piece Rate day's units again. */
        UNITS("The shift of %s is already credited to payroll with its approved units, so units can't be recorded "
                + "again. To change the count, send a correction request for the day."),

        /** Deciding a request that isn't {@link ApprovalSubject#decidableOnCreditedDay()}. */
        DECISION("The shift of %s is already credited to payroll, so this request can't be decided any more: on a "
                + "credited day only overtime, week-off work and correction requests can still be approved or rejected. "
                + "To change anything else, send a correction request for the day.");

        private final String template;

        LockedEdit(String template) {
            this.template = template;
        }

        /** The refusal for the day of {@code date}, written "d MMM yyyy" like every attendance message. */
        String message(LocalDate date) {
            return template.formatted(AttendanceService.DATE.format(date));
        }
    }
}
