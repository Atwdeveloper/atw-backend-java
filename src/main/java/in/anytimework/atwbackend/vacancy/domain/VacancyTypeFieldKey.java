package in.anytimework.atwbackend.vacancy.domain;

/**
 * One configurable, per-{@link VacancyType} form field that {@link VacancyTypeFieldConfig} governs the
 * frontend's visibility/default for. Each maps to one or more real {@link Vacancy} columns:
 * <ul>
 *   <li>{@code OVERTIME_TERMS} - {@code overtimeAllowed}/{@code overtimeRateMultiplier}/
 *       {@code overtimeMinimumHours}/{@code overtimeBase}</li>
 *   <li>{@code BONUS_PERCENT} - {@code bonusPercent}</li>
 *   <li>{@code EL_AMOUNT} - {@code elAmount}</li>
 *   <li>{@code PAYOUT_FREQUENCY} - {@code payoutFrequency}</li>
 *   <li>{@code NIGHT_ALLOWANCE} - {@code nightAllowanceAmount}</li>
 *   <li>{@code TRIAL_PERIOD} - {@code trialPeriodDays}/{@code trialPeriodPaid}/{@code trialPeriodHours}</li>
 *   <li>{@code WEEK_OFF_DAYS} - {@code weekOffDays}</li>
 *   <li>{@code LUNCH_TERMS} - {@code lunchDurationMinutes}/{@code lunchPaid}</li>
 * </ul>
 * Purely descriptive of the frontend form - the backend never enforces visibility as a validation
 * rule; a hidden field's submitted value is still accepted (see {@link VacancyTypeFieldConfig}'s
 * class Javadoc).
 */
public enum VacancyTypeFieldKey {
    OVERTIME_TERMS,
    BONUS_PERCENT,
    EL_AMOUNT,
    PAYOUT_FREQUENCY,
    NIGHT_ALLOWANCE,
    TRIAL_PERIOD,
    WEEK_OFF_DAYS,
    LUNCH_TERMS
}
