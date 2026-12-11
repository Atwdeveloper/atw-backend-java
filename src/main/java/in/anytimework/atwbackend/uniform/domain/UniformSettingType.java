package in.anytimework.atwbackend.uniform.domain;

/**
 * Which admin-adjustable uniform-program threshold a {@link UniformSetting} row represents. Both values
 * are plain positive whole-number counts (days, units) - see {@link UniformSetting}'s own Javadoc for why
 * {@code setting_value} is a single {@code INTEGER} column rather than one per interpretation. Not a
 * {@code @NamedInterface} - unlike {@code PayrollRateType}, nothing outside this module reads a
 * {@code UniformSetting} row directly (see {@code UniformOrderService}, the sole reader).
 */
public enum UniformSettingType {

    /** Cumulative distinct days worked (status PRESENT, lifetime across all assignments) before a worker's first free uniform unlocks - requirement #1. Admin-adjustable. */
    MIN_DAYS_WORKED_FOR_FIRST_FREE,

    /** How many uniform units (pieces, any mix of dress types/sizes) a worker may order free of charge per calendar year - requirement #1. Admin-adjustable. */
    FREE_UNITS_PER_YEAR
}
