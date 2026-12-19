package in.anytimework.atwbackend.payroll.statutory.domain;

/** Who a statutory category applies to (plan §4.2 "category rules"). */
public enum EligibilityRule {
    /** Everyone, e.g. EPF ("everyone gets PF", spec §3.2) and Gratuity. */
    EVERYONE,
    /** Only workers whose wages are up to the version's {@code wageLimit}, e.g. ESIC (Rs 21,000 a month). */
    WAGE_LIMIT
}
