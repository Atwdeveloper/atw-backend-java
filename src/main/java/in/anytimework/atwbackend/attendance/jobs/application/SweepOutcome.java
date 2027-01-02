package in.anytimework.atwbackend.attendance.jobs.application;

import java.util.UUID;

/**
 * What the payroll sweep did for one assignment ({@link PayrollCreditSweepService#sweepOne}).
 *
 * @param daysProcessed  employed days handed to the crediting routine from the day after the settled mark: worked
 *                       days, and Salary week-offs paid as days off (a day credited already counts too and adds no
 *                       credit; the check before settling counts none)
 * @param creditsCreated payroll credits saved for those days
 * @param settled        whether the assignment was finished for payroll in this call (the sweep stops visiting it)
 * @param waiting        the first day that isn't final yet and why (the walk carried on past it); {@code null} when
 *                       every walked day is settled
 */
public record SweepOutcome(UUID vacancyApplicationId, int daysProcessed, int creditsCreated, boolean settled,
                           PayrollSweepResult.Waiting waiting) {
}
