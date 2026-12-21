package in.anytimework.atwbackend.payroll.credit.domain;

/**
 * What an earning line of a credit is (plan §9.5). Step 1f writes {@link #COMPONENT} lines only.
 */
public enum EarningLineKind {
    /** A Pay Structure component the engine paid on this credit. */
    COMPONENT,
    /** The Fixed month-days adjustment at month end (Phase 2). */
    MONTH_END_ADJUSTMENT,
    /** Arrears from a correction (Phase 2). */
    ARREARS
}
