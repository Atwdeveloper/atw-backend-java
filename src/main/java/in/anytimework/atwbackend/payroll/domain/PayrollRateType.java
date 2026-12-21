package in.anytimework.atwbackend.payroll.domain;

import org.springframework.modulith.NamedInterface;

/**
 * Which statutory/payroll numeric constant a {@link PayrollRate} row represents. Every value here is a
 * real, well-known Indian statutory payroll figure (EPF/EPS/EDLI/ESIC/Gratuity/Bonus/GST percentages,
 * plus the handful of plain counts payroll/attendance formulas need) - never invented by this codebase,
 * only named and stored so they are admin-editable, effective-dated data instead of hardcoded literals.
 *
 * <p>Explicitly annotated {@code @NamedInterface("api")} even though it lives in {@code payroll.domain}
 * (not the {@code payroll.application.lookup} named-interface package) - {@link
 * in.anytimework.atwbackend.payroll.application.lookup.PayrollRateLookupService#getRateValue} takes this
 * type as a parameter, so any other module calling it necessarily references this type too. Spring
 * Modulith's named interfaces support exactly this - a type-level {@code @NamedInterface} joins the SAME
 * {@code "api"} named interface as the lookup package's own package-level annotation, without moving this
 * enum out of {@code payroll.domain} or exposing {@link PayrollRate}/{@code PayrollRateRepository}
 * alongside it. Follows the same {@code @NamedInterface}-only-exposes-the-enum precedent this codebase
 * already uses for a module's internal rate/status enums. Without this, {@code ModularityTests} fails.</p>
 */
@NamedInterface("api")
public enum PayrollRateType {

    /** Employee's EPF contribution percent, deducted from wages - payroll deduction calculations. */
    EMPLOYEE_PF_PERCENT,

    /** Employer's EPF (provident fund) contribution percent - employer-side PF cost calculations. */
    EMPLOYER_EPF_PERCENT,

    /** Employer's EPS (pension scheme) contribution percent - employer-side PF cost calculations. */
    EMPLOYER_EPS_PERCENT,

    /** Employer's EDLI (insurance) contribution percent - employer-side PF cost calculations. */
    EMPLOYER_EDLI_PERCENT,

    /** Employer's PF administration charges percent - employer-side PF cost calculations. */
    EMPLOYER_PF_ADMIN_PERCENT,

    /** Statutory wage ceiling PF contributions are capped against - PF base-wage calculations. */
    PF_WAGE_CEILING,

    /** Employee's ESIC contribution percent, deducted from wages - payroll deduction calculations. */
    EMPLOYEE_ESIC_PERCENT,

    /** Employer's ESIC contribution percent - employer-side ESIC cost calculations. */
    EMPLOYER_ESIC_PERCENT,

    /** Gratuity accrual percent of wages - gratuity provisioning calculations. */
    GRATUITY_PERCENT,

    /** Statutory minimum bonus percent - bonus-eligibility and bonus-amount checks. */
    STATUTORY_MIN_BONUS_PERCENT,

    /** Wage ceiling the statutory bonus calculation base is capped against - bonus-amount calculations. */
    BONUS_BASE_CEILING,

    /** GST percent applied to billing/invoicing calculations. */
    GST_PERCENT,

    /** Standard working days per month - derives a per-day rate from a monthly salary. */
    STANDARD_MONTH_DAYS,

    /** Normal working hours per day - the threshold overtime calculations compare attendance against. */
    NORMAL_WORKING_DAY_HOURS,

    /** Max trial-period days for salary-basis workers - read by trial-period attendance/exit checks. */
    TRIAL_MAX_DAYS_SALARY,

    /** Max trial-period hours for hourly/other-basis workers - read by trial-period attendance/exit checks. */
    TRIAL_MAX_HOURS_OTHER,

    /** Consecutive absence days after which a worker is auto-exited - attendance auto-exit checks. */
    AUTO_EXIT_ABSENCE_DAYS,

    /** Admin-configured default company-level check-in grace window, in minutes - seeds a company's {@code attendance_setting} before it customizes its own value. */
    GRACE_PERIOD_DEFAULT_MINUTES,

    /** The lowest grace-window value (minutes) any company is allowed to configure for itself. */
    GRACE_PERIOD_MIN_MINUTES,

    /** The highest grace-window value (minutes) any company is allowed to configure for itself. */
    GRACE_PERIOD_MAX_MINUTES,

    /**
     * Minimum number of days that must remain between today and a vacancy's {@code endDate} before an
     * auto-refill signal is worth raising when a worker's slot opens up - below this, the vacancy is
     * close enough to its own end that chasing a replacement is not worth it. Read by
     * {@code vacancy.application.VacancyRefillSignalService#triggerIfEligible}. A pilot default (see that
     * migration's own seed comment), not a statutory figure - admin-tunable like every other
     * {@link PayrollRateType} constant.
     */
    AUTO_REFILL_MIN_DAYS_REMAINING,

    /**
     * The bonus percentage (Sec 3.5 government-ceiling method, e.g. 8.33) a DAILY/HOURLY/PIECE_RATE
     * credit's split uses - read by {@code payroll.application.PayrollCreditService}. Confirmed against
     * {@code vacancy.application.VacancyService}/{@code CreateVacancyRequest}'s real, current validation
     * before adding this: {@code Vacancy.bonusPercent} is an optional, type-UNRESTRICTED column (no
     * vacancy-type-conditional check rejects or requires it for any type) - so it is structurally possible
     * for a DAILY/HOURLY vacancy to carry a non-null value there too. This constant exists anyway, and
     * {@code PayrollCreditService} reads THIS, never {@code Vacancy.bonusPercent}, for those three types -
     * the governing spec's own explicit prose draws the business-rule line the schema does not:
     * "Daily/hourly/piece: method and percentage set by ADMIN" vs "Salary: company enters only the
     * percentage in the vacancy" (Sec 3.5). {@code Vacancy.bonusPercent}/{@code elAmount} are read ONLY
     * for {@code SALARY} credits; see {@link #DEFAULT_EL_PERCENT}'s own Javadoc for the identical reasoning
     * applied to EL. Seeded at 8.33 (the same statutory default {@code STATUTORY_MIN_BONUS_PERCENT} already
     * uses) - admin-tunable, like every other {@link PayrollRateType} constant.
     */
    DEFAULT_BONUS_PERCENT,

    /**
     * The EL percentage (of basic) a DAILY/HOURLY/PIECE_RATE credit's split uses - the non-SALARY
     * counterpart of {@code Vacancy.elAmount} (which, for a {@code SALARY} vacancy, is instead a flat
     * MONTHLY rupee figure the company chose, per Sec 2.3's worked example, not a percentage at all). See
     * {@link #DEFAULT_BONUS_PERCENT}'s own Javadoc for why this reads from here, not {@code Vacancy}, for
     * those three types. Seeded at 5 (the governing spec's own Sec 2.1 worked-example percentage).
     */
    DEFAULT_EL_PERCENT,

    /**
     * The legal minimum overtime multiplier (plan §4.4 "Legal limits", spec §2.5), stored as a plain
     * multiplier: 2 means 2×. Read by the Pay Structure activation check (payroll redesign step 1b): an
     * Overtime Pay lower limit below it is allowed, but Activate warns that companies will see a warning.
     * Seeded at 2 from 01-Jan-2026 by V69. It is a dated row like every other constant here, so a change in
     * the law is a new row from a date, never an edit. Step 1c moves it into the new Payroll Settings as
     * "Overtime legal minimum multiplier".
     */
    STATUTORY_MIN_OVERTIME_MULTIPLIER,

    /**
     * The Salary Earned Leave floor, in days of pay a month (plan §4.4 "Legal limits", spec §2.3). Read by
     * the Pay Structure activation check (payroll redesign step 1b): a Salary Earned Leave on "Days of Pay"
     * whose company lower limit is below it blocks Activate. Seeded at 1.25 from 01-Jan-2026 by V69. Step 1c
     * moves it into the new Payroll Settings as "EL floor (Salary)".
     */
    STATUTORY_MIN_EL_DAYS_SALARY
}
