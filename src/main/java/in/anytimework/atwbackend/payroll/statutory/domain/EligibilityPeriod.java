package in.anytimework.atwbackend.payroll.statutory.domain;

/** How long an eligibility decision lasts once it is made (plan §4.2). */
public enum EligibilityPeriod {
    /** Decided again every month. */
    MONTH,
    /** Decided per half-year (Apr-Sep, Oct-Mar); contributions continue to the period end - ESIC (spec §3.2). */
    HALF_YEAR
}
