package in.anytimework.atwbackend.vacancy.domain;

/**
 * One configurable, per-{@link VacancyType} form field that {@link VacancyTypeFieldConfig} governs the
 * frontend's visibility/default for. Each maps to one or more real {@link Vacancy} columns:
 * <ul>
 *   <li>{@code OVERTIME_TERMS} - {@code overtimeAllowed}. Overtime's multiplier, base and "starts after" hours come
 *       from the type's Pay Structure (step 1e), shown through payroll's pay options</li>
 *   <li>{@code PAYOUT_FREQUENCY} - {@code payoutFrequency}</li>
 *   <li>{@code TRIAL_PERIOD} - {@code trialPeriodDays}/{@code trialPeriodPaid}/{@code trialPeriodHours}</li>
 *   <li>{@code WEEK_OFF_DAYS} - {@code weekOffDays}</li>
 *   <li>{@code LUNCH_TERMS} - {@code lunchDurationMinutes}/{@code lunchPaid}</li>
 * </ul>
 * Bonus %, EL and night allowance were keys here until V73: they are Pay Structure components now, and the vacancy
 * form shows them from payroll's {@code GET /admin/payroll/pay-options}, which says which ones the company may set.
 * Purely descriptive of the frontend form - the backend never enforces visibility as a validation
 * rule; a hidden field's submitted value is still accepted (see {@link VacancyTypeFieldConfig}'s
 * class Javadoc).
 */
public enum VacancyTypeFieldKey {
    OVERTIME_TERMS,
    PAYOUT_FREQUENCY,
    TRIAL_PERIOD,
    WEEK_OFF_DAYS,
    LUNCH_TERMS
}
