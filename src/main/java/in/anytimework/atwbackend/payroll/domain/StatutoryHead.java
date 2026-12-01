package in.anytimework.atwbackend.payroll.domain;

/**
 * Which statutory test a {@link PayComponentStatutoryMapping} row's {@code excluded} flag applies to.
 * Only one head exists this phase - {@link #WAGE_BASE_TEST}, the "rate minus bonus minus EL" minimum-wage
 * comparison base (see {@link PayComponentStatutoryMapping}'s Javadoc). Internal to the {@code payroll}
 * module - unlike {@link PayrollRateType}/{@link PayrollSettingKey}, nothing outside this module needs to
 * name a specific head: {@code PayComponentLookupService.wageBaseExcludedComponentCodes} already resolves
 * {@link #WAGE_BASE_TEST} internally, so this type never crosses the module boundary.
 */
public enum StatutoryHead {

    /** The minimum-wage comparison base: "pay rate minus every component excluded=true here". */
    WAGE_BASE_TEST
}
