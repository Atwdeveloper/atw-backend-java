package in.anytimework.atwbackend.attendance.application;

import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * What one run of the payroll sweep did ({@link PayrollCreditSweepService#runSweep}), returned to the admin who
 * started it.
 *
 * <p>{@code problems} and {@code waiting} list at most {@link #MAX_LISTED} entries each (the first ones met), so a
 * bad day across thousands of assignments can't produce a huge response; {@code problemCount} and
 * {@code waitingCount} always give the full numbers.</p>
 *
 * @param absencesRecorded   absence rows the attendance close-out recorded first (past working days nobody checked
 *                           in for)
 * @param assignmentsVisited assignments the sweep looked at (every accepted assignment whose payroll isn't settled)
 * @param daysProcessed      employed days handed to payroll: worked days, and Salary week-offs paid as days off
 * @param creditsCreated     payroll credits saved (one day can have several: the day itself, week-off work,
 *                           overtime)
 * @param assignmentsSettled assignments finished for payroll in this run: every employed day credited and no
 *                           unpaid-trial (HELD) credit left, so the sweep stops visiting them
 * @param problemCount       assignments that failed in this run (all of them)
 * @param problems           the first {@link #MAX_LISTED} failures, each with a reason the admin can act on
 * @param waitingCount       assignments that stopped at a day that isn't final yet (all of them)
 * @param waiting            the first {@link #MAX_LISTED} of those, with the day and what it is waiting for
 */
public record PayrollSweepResult(int absencesRecorded, int assignmentsVisited, int daysProcessed, int creditsCreated,
                                 int assignmentsSettled, int problemCount, List<Problem> problems, int waitingCount,
                                 List<Waiting> waiting) {

    /** The most entries {@code problems} and {@code waiting} each list. */
    public static final int MAX_LISTED = 100;

    public PayrollSweepResult {
        problems = List.copyOf(problems);
        waiting = List.copyOf(waiting);
    }

    /**
     * An assignment the sweep couldn't finish in this run. The days credited before the failure are kept; the next run
     * tries again from the failing day.
     *
     * @param message a business reason the admin can act on (for example a missing Payroll Setting), or a generic text
     *                when the cause was unexpected (the details are in the server logs, never in the response)
     */
    public record Problem(UUID vacancyApplicationId, String message) {

        public Problem {
            Objects.requireNonNull(vacancyApplicationId, "vacancyApplicationId");
            Objects.requireNonNull(message, "message");
        }
    }

    /**
     * An assignment whose walk stopped at a day that isn't final yet. Nothing after that day is credited until it is
     * sorted out; the next run picks up from there.
     *
     * @param date   the first day that isn't final
     * @param reason what the day is waiting for
     */
    public record Waiting(UUID vacancyApplicationId, LocalDate date, WaitingReason reason) {

        public Waiting {
            Objects.requireNonNull(vacancyApplicationId, "vacancyApplicationId");
            Objects.requireNonNull(date, "date");
            Objects.requireNonNull(reason, "reason");
        }
    }

    /** Why a day isn't final yet. */
    public enum WaitingReason {
        /** A working day of an active assignment has no attendance row (close-out records absences to yesterday). */
        ATTENDANCE_MISSING,
        /** The day's attendance is waiting for an admin's approval (late arrival, manual entry, overtime, ...). */
        APPROVAL_PENDING,
        /** The worker checked in but there is no check-out yet (fix it with the forgotten check-out flow). */
        CHECKOUT_MISSING,
        /** A Piece Rate day whose units are not recorded and approved yet. */
        UNITS_PENDING,
        /**
         * A Salary week-off before the worker's first attendance: it is paid once the worker has attended (a day-1
         * no-show gets nothing at all), so the walk waits for day 1.
         */
        FIRST_DAY_PENDING
    }
}
