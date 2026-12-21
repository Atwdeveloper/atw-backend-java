package in.anytimework.atwbackend.attendance.application;

import java.util.UUID;

/**
 * What the payroll sweep did for one assignment ({@link PayrollCreditSweepService#sweepOne}).
 *
 * @param daysProcessed  employed days handed to payroll: worked days, and Salary week-offs paid as days off
 * @param creditsCreated payroll credits saved for those days
 * @param settled        whether the assignment was finished for payroll in this call (the sweep stops visiting it)
 * @param waiting        the day the walk stopped at and why; {@code null} when it didn't stop
 */
public record SweepOutcome(UUID vacancyApplicationId, int daysProcessed, int creditsCreated, boolean settled,
                           PayrollSweepResult.Waiting waiting) {
}
