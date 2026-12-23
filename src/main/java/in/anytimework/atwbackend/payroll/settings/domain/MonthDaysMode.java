package in.anytimework.atwbackend.payroll.settings.domain;

/** The Month days setting's two choices (plan §4.4). */
public enum MonthDaysMode {
    /** The real days in each month (28-31). */
    CALENDAR,
    /** A fixed N days (20-31) for every month. */
    FIXED
}
