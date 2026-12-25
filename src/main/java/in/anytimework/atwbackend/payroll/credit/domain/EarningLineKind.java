package in.anytimework.atwbackend.payroll.credit.domain;

/**
 * What an earning line of a credit is (plan §9.5). An original credit has {@link #COMPONENT} lines only; a
 * {@link CreditType#CORRECTION} credit has {@link #ARREARS} lines (step 2a, plan §18 AS).
 */
public enum EarningLineKind {
    /** A Pay Structure component the engine paid on this credit; never negative (a CHECK holds it). */
    COMPONENT,
    /** The Fixed month-days adjustment at month end (Phase 2). */
    MONTH_END_ADJUSTMENT,
    /**
     * A correction's change on one component (step 2a, plan §18 AS): what the component should pay on the corrected day
     * minus what is already posted for it, so positive or negative. It always names its component (a CHECK holds it).
     */
    ARREARS
}
