package in.anytimework.atwbackend.payroll.paystructure.application;

/**
 * Every {@link RuleProblem#code()} the Pay Structure rule checker can emit, in one place so the services, the tests
 * and the API docs never spell a code differently (design D25 and cross-check §4.4).
 *
 * <p>Codes are part of the API contract: the frontend keys on them, so a code is never renamed once released. The
 * human text lives in the problem's message; the code only says which rule fired.</p>
 *
 * <p>Codes marked "new in 1b (proposed)" are not in the design's D25 list. They exist because the design asks for
 * a rule (D8, D11, D23, the reorder exact-list rule, the "not offered" warning) without naming its code; they are
 * reported to the developer as interpretations.</p>
 */
public final class RuleCodes {

    // ---- names (V1-V3, rule 8)
    /** V1: the name is empty after cleaning. */
    public static final String NAME_REQUIRED = "NAME_REQUIRED";
    /** D11: the cleaned name is longer than 100 characters. New in 1b (proposed). */
    public static final String NAME_TOO_LONG = "NAME_TOO_LONG";
    /** D11: the cleaned payslip name is longer than 100 characters. New in 1b (proposed). */
    public static final String PAYSLIP_NAME_TOO_LONG = "PAYSLIP_NAME_TOO_LONG";
    /** V2: another component of this version has the same name (D1 comparison). */
    public static final String NAME_TAKEN_HERE = "NAME_TAKEN_HERE";
    /** V3: a different component had this name in an ACTIVE version. */
    public static final String NAME_TAKEN_OTHER_VERSION = "NAME_TAKEN_OTHER_VERSION";

    // ---- method and value (V4-V6, rule 2, rule 6, D11)
    /** V4: no method picked. */
    public static final String METHOD_REQUIRED = "METHOD_REQUIRED";
    /** V5 and the checker's method group: the method is not allowed for this kind / position. */
    public static final String METHOD_NOT_ALLOWED = "METHOD_NOT_ALLOWED";
    /** V6: the value is missing or below 0. */
    public static final String VALUE_INVALID = "VALUE_INVALID";
    /** D11: the value is above the method's bound or has more than 4 decimals. */
    public static final String VALUE_OUT_OF_RANGE = "VALUE_OUT_OF_RANGE";
    /** D11 / R1: a company limit is below 0. */
    public static final String COMPANY_MIN_NEGATIVE = "COMPANY_MIN_NEGATIVE";
    /** D11: a company limit is above the method's bound or has more than 4 decimals. New in 1b (proposed). */
    public static final String LIMITS_OUT_OF_RANGE = "LIMITS_OUT_OF_RANGE";
    /** V8 and activation item 12: not lower ≤ default ≤ upper. */
    public static final String LIMITS_ORDER = "LIMITS_ORDER";
    /** V9: an Other Extra Pay has no pickable "Paid when" event. */
    public static final String PAID_WHEN_INVALID = "PAID_WHEN_INVALID";
    /** Rule 2: the government-ceiling tick on anything but Statutory Bonus. */
    public static final String CEILING_NOT_BONUS = "CEILING_NOT_BONUS";
    /** V10: "starts after" hours not lower ≤ default ≤ upper. */
    public static final String STARTS_AFTER_ORDER = "STARTS_AFTER_ORDER";
    /** D11 / R23: "starts after" hours not whole hours from 0 to 24. */
    public static final String STARTS_AFTER_NOT_WHOLE = "STARTS_AFTER_NOT_WHOLE";
    /** D11: an Overtime save without all three "starts after" hours. */
    public static final String STARTS_AFTER_REQUIRED = "STARTS_AFTER_REQUIRED";
    /** D11: a tick for a statutory category that does not exist. */
    public static final String CATEGORY_UNKNOWN = "CATEGORY_UNKNOWN";
    /** D17 / R22: a method, value, limits or base sent for the balance or Cancellation Compensation. */
    public static final String NOT_APPLICABLE = "NOT_APPLICABLE";
    /** D17 / R22: a tick or "counts as wages" sent for Cancellation Compensation. */
    public static final String NOT_WAGES = "NOT_WAGES";

    // ---- base lists (V7, B1-B10, D18, rule 4)
    /** V7 / B1: the method needs a base and nothing is ticked. */
    public static final String BASE_EMPTY = "BASE_EMPTY";
    /** B2: a base item is not a component of this version. */
    public static final String BASE_MISSING = "BASE_MISSING";
    /** B3 (WARN in the checker) and D18 (BLOCK on the saved component): the base item is inactive. */
    public static final String BASE_INACTIVE = "BASE_INACTIVE";
    /** B4: the base item is Cancellation Compensation. */
    public static final String BASE_NOT_WAGES = "BASE_NOT_WAGES";
    /** B5 / B10: the base item is not in the Pay Rate Breakup. */
    public static final String BASE_NOT_BREAKUP = "BASE_NOT_BREAKUP";
    /** B6 / B9: the base item is the Balance of Pay Rate. */
    public static final String BASE_IS_BALANCE = "BASE_IS_BALANCE";
    /** B7: the base item is worked out after the component. */
    public static final String BASE_LATER = "BASE_LATER";
    /** B8: a benefit uses a benefit. */
    public static final String BASE_OTHER_BENEFIT = "BASE_OTHER_BENEFIT";
    /**
     * C4a: a base item from another structure. Listed for completeness; this checker never emits it, because it sees
     * one version only (such an id is reported as {@link #BASE_MISSING}). Copy drops and reports those items itself.
     */
    public static final String BASE_OTHER_STRUCTURE = "BASE_OTHER_STRUCTURE";
    /**
     * WARN in a save response: stored base items the form no longer offers, which the save removes ("Not offered
     * here …"). Also the defensive BLOCK for a sent base item that is not offered for a reason no B-rule names.
     * New in 1b (proposed).
     */
    public static final String BASE_NOT_OFFERED = "BASE_NOT_OFFERED";

    // ---- whole-version rules
    /** Rule 3 / V11: the inside of the pay rate is over 100%. */
    public static final String PCT_OVER_100 = "PCT_OVER_100";
    /** Rule 12: an allowance is missing from a base that holds the balance (WARN). */
    public static final String GAP = "GAP";
    /** §18 Q: an Other Extra Pay on the same event as an active built-in (WARN). */
    public static final String TWIN = "TWIN";
    /** Rule 1 / D27: a built-in is missing (or Basic / the balance is inactive). */
    public static final String BUILT_IN_MISSING = "BUILT_IN_MISSING";
    /** Rule 1: a built-in kind appears more than once. */
    public static final String BUILT_IN_DUPLICATE = "BUILT_IN_DUPLICATE";

    // ---- activation only (rules 5-7, 10; D2, D3, D5, D9)
    /** Rule 5 / D10: the engine sample gives a line below 0. */
    public static final String NEGATIVE_LINE = "NEGATIVE_LINE";
    /** Rule 6: the Bonus lower limit is below the legal minimum. */
    public static final String BONUS_BELOW_MIN = "BONUS_BELOW_MIN";
    /** Rule 6: the Salary Earned Leave lower limit (Days of Pay) is below the EL floor. */
    public static final String EL_BELOW_FLOOR = "EL_BELOW_FLOOR";
    /** Rule 6: the Overtime lower limit is below the legal minimum multiplier (WARN). */
    public static final String OT_BELOW_MIN = "OT_BELOW_MIN";
    /** No active Statutory Bonus (BLOCK since step 1g, plan §18 AJ-4: Bonus can't be made inactive; only an old version's Copy can bring it). */
    public static final String BONUS_INACTIVE = "BONUS_INACTIVE";
    /** No active Earned Leave (BLOCK since step 1g, plan §18 AJ-4: as {@link #BONUS_INACTIVE}). */
    public static final String EL_INACTIVE = "EL_INACTIVE";
    /** D2: a legal limit the activation compares with has no value on the effective date. */
    public static final String LEGAL_LIMIT_MISSING = "LEGAL_LIMIT_MISSING";
    /** D3: an engine setting has no value on the effective date, so the rule-5 sample can't run. */
    public static final String SETTING_MISSING = "SETTING_MISSING";
    /** Rule 7: the effective date is missing or before today. */
    public static final String DATE_PAST = "DATE_PAST";
    /** D5: the effective date is not after the latest ACTIVE version's date. */
    public static final String DATE_NOT_AFTER_LATEST = "DATE_NOT_AFTER_LATEST";
    /** Rule 10 / D9: a switched-on category is inactive in law (Activate), or can't be switched on (Save). */
    public static final String CATEGORY_INACTIVE_IN_LAW = "CATEGORY_INACTIVE_IN_LAW";

    // ---- other actions (D8, D23, reorder)
    /** D23 / rules §7.7: Basic Pay and the balance can't be made inactive; since step 1g (plan §18 AJ-4) neither can Bonus and Earned Leave. */
    public static final String ALWAYS_ACTIVE = "ALWAYS_ACTIVE";
    /** Reorder: the list is not exactly the draft's allowances. New in 1b (proposed). */
    public static final String ORDER_INVALID = "ORDER_INVALID";
    /** D8: a built-in can't be deleted. New in 1b (proposed). */
    public static final String DELETE_BUILT_IN = "DELETE_BUILT_IN";
    /** D8: a component that is in an activated version can't be deleted. New in 1b (proposed). */
    public static final String DELETE_IN_ACTIVE_VERSION = "DELETE_IN_ACTIVE_VERSION";
    /** D8: a component that another component's base holds can't be deleted. New in 1b (proposed). */
    public static final String DELETE_IN_BASE = "DELETE_IN_BASE";

    private RuleCodes() {
    }
}
