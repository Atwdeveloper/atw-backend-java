package in.anytimework.atwbackend.payroll.application.lookup;

import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

/**
 * Payroll's entry point for the sweep (plan §8.2 flow 3): the attendance module's
 * {@code attendance.application.PayrollCreditSweepService} walks each assignment's employed days and calls these, one
 * day at a time. Payroll never reaches into vacancy or attendance itself (they depend on payroll, not the reverse).
 *
 * <p>Each method runs in its own transaction, so a day that fails rolls back alone and the days before it stay
 * credited.</p>
 */
public interface PayrollCreditIngestionService {

    /** The last credit date of an assignment (any type), where the sweep resumes; empty before its first credit. */
    Optional<LocalDate> latestCreditDate(UUID vacancyApplicationId);

    /**
     * Works out and saves the credits of one employed day with the engine: the day's own credit (DAY, or SALARY_DAY on
     * a Salary assignment) and, for a worked day, the Extra Pay credits (WEEK_OFF_WORK on a week-off, OVERTIME for
     * approved overtime when the vacancy allows it). Idempotent: a credit type the day already has is skipped, so
     * calling again for the same day does nothing.
     *
     * @return how many credits were created
     * @throws in.anytimework.atwbackend.shared.exception.BusinessRuleException when the day can't be paid as set up
     *         (no locked pay terms, a missing setting or minimum wage, no worked time); nothing is saved then
     */
    int ingestDay(PayrollIngestionRequest request);

    /**
     * Releases the assignment's HELD credits (its unpaid trial passed): they become OPEN and are added to the worker's
     * running totals, month by month (plan §18 N). Does nothing when none is held.
     */
    void releaseHeldCredits(UUID vacancyApplicationId);

    /** Forfeits the assignment's HELD credits (it ended before its unpaid trial passed). Does nothing when none is held. */
    void forfeitHeldCredits(UUID vacancyApplicationId);

    /** Whether the assignment still has HELD credits (the sweep settles an ended assignment only when none is left). */
    boolean hasHeldCredits(UUID vacancyApplicationId);
}
