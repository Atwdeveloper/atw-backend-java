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
    GRACE_PERIOD_MAX_MINUTES
}
