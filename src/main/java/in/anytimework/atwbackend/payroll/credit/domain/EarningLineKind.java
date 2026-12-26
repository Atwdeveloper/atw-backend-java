package in.anytimework.atwbackend.payroll.credit.domain;

/**
 * What an earning line of a credit is (plan §9.5). An original credit has {@link #COMPONENT} lines only; a
 * {@link CreditType#CORRECTION} credit has {@link #ARREARS} lines (step 2a, plan §18 AS); a
 * {@link CreditType#MONTH_END_ADJUSTMENT} credit has exactly one {@link #MONTH_END_ADJUSTMENT} line (step 2b).
 */
public enum EarningLineKind {
    /** A Pay Structure component the engine paid on this credit; never negative (a CHECK holds it). */
    COMPONENT,
    /**
     * The Fixed-mode month-end adjustment (step 2b, plan §18 AU): one per adjustment credit, no component, either sign,
     * never zero. It sits in the Pay Rate Breakup, inside the pay rate, and goes to the wallet (CHECKs hold it).
     */
    MONTH_END_ADJUSTMENT,
    /**
     * A correction's change on one component (step 2a, plan §18 AS): what the component should pay on the corrected day
     * minus what is already posted for it, so positive or negative. It always names its component (a CHECK holds it).
     */
    ARREARS
}
