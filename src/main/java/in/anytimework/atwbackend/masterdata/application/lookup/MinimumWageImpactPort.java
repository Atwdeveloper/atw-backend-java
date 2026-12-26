package in.anytimework.atwbackend.masterdata.application.lookup;

/**
 * Who a minimum wage change touches, for the admin preview before saving it (payroll redesign step 2d): the running
 * vacancies, workers and companies of the state and skill category, what their bills and wages change by per day,
 * and, for a late government notice, the credits already made from its date.
 *
 * <p>A separated interface: masterdata declares it and the payroll module implements it, because payroll may call
 * masterdata but masterdata may not call payroll (payroll already depends on masterdata, and Spring Modulith refuses a
 * cycle). Same pattern as payroll's {@code PublishedOvertimeVacancyLookup}, implemented by the vacancy module.
 * {@code MinimumWageRateService} asks for it through an {@code ObjectProvider}, so the preview still works, without an
 * impact, when no implementation is present.</p>
 */
public interface MinimumWageImpactPort {

    /** The impact of the change described by {@code request}. Reads only; saves nothing. */
    MinimumWageImpact impact(MinimumWageImpactRequest request);
}
