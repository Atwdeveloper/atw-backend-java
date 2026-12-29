package in.anytimework.atwbackend.payroll.domain;

/**
 * One {@link PayrollAnomaly}'s kind - governing spec Sec 9.5: "Anomalies (missing UAN, ESIC breach,
 * negative net) go to a live worklist with inline fixes and ageing; payroll never stops."
 *
 * <ul>
 *   <li>{@link #MISSING_UAN}/{@link #MISSING_ESIC} - the worker has no UAN/ESIC number on file
 *       ({@code worker.application.lookup.WorkerLookupService#payrollProfile}) at the time a credit was
 *       computed for them. Worker-level, not credit-level - {@link PayrollAnomaly#getPayrollCreditId()} is
 *       null for these two and for {@link #MISSING_DOB} (see that field's own Javadoc).</li>
 *   <li>{@link #NEGATIVE_NET} - this specific credit's own {@code netAmount} computed below zero. Never
 *       raised for a correction credit: its amounts are changes, and a negative change is how a correction
 *       takes money back (plan §18 AS).</li>
 *   <li>{@link #DEDUCTION_CAPPED} - this specific credit's requested facility deductions exceeded the
 *       minimum-wage wall or the 50%-of-wages wall (Sec 9.1 step 3), so less than the full requested
 *       amount was actually applied.</li>
 *   <li>{@link #CORRECTION_LIMITED} - a correction credit's statutory increase was cut because the worker's
 *       month had already reached the row's monthly wage ceiling (plan §18 AS), so less was deducted than the
 *       corrected day alone would take. The correction's statutory line says how much and why.</li>
 *   <li>{@link #DEDUCTION_OVER_WALL} - after a correction lowered a day's pay, the deductions already taken
 *       on that day no longer fit the minimum-wage wall or the 50%-of-wages wall (plan §18 AS). Deductions are
 *       never refunded automatically: an admin decides.</li>
 *   <li>{@link #MONTH_NET_NEGATIVE} - the worker's payable net for one payroll month (the sum of the net of
 *       their PENDING and RELEASED credits of that month, across companies) is below zero (plan §18 AS-62).
 *       One is open per worker and month ({@link PayrollAnomaly#getPeriodMonth()} names the month); it names
 *       the credit whose posting took the month below zero and resolves by itself, with no admin, once the
 *       month's net is back at zero or more. An admin can't resolve it by hand.</li>
 *   <li>{@link #RELEASE_SHORTFALL} - a trial release couldn't take part of the released lines off a month's
 *       running totals, which stay at zero (plan §18 AS-63, the lasting record of AS-39). Raised on the first
 *       credit released into that month, naming the components and amounts; an admin checks that month's
 *       PF/ESIC figures and resolves it by hand.</li>
 *   <li>{@link #ARREARS_NOT_AUTOMATIC} - a late government notice changed rates for this credit's dates, but
 *       payroll couldn't work out this credit's arrears automatically (plan §18 AS-22, AT-2): a statutory line
 *       wasn't simply base × rate (capped at a ceiling, moved at an age, or cut by an earlier correction), the
 *       law the credit was last priced under differs from the notice in more than rates, or what the credit saved
 *       can't be read. Raised on the original credit naming the notice (its own column) and the rows, at most once per
 *       notice and credit, resolved or not; the credit then gets no automatic arrears on any row. Staff settle the
 *       arrears of that credit by hand and resolve it, like {@link #DEDUCTION_OVER_WALL}; it never resolves by
 *       itself.</li>
 * </ul>
 * Every kind but the three worker-level ones names its credit: the table's
 * {@code chk_payroll_anomaly_credit_required_for_type} refuses one without.
 *
 * <p>The spec's own second named example, "ESIC breach", is not a distinct detectable condition this
 * phase: ESIC is modeled as UNCAPPED per this codebase's own already-reviewed precedent (see
 * {@code PayrollCreditService}'s own Javadoc) - there is no ceiling to "breach". Purely internal to the
 * payroll module - no {@code @NamedInterface}. Stored as text in {@code payroll_anomaly.anomaly_type}
 * (VARCHAR(30) since V85, no list of values in the database), so a name is at most 30 characters.</p>
 */
public enum PayrollAnomalyType {
    MISSING_UAN,
    MISSING_ESIC,
    /** Worker-level (no credit): no date of birth on file, so the statutory age rules (e.g. EPS stops at 58) used 0. */
    MISSING_DOB,
    NEGATIVE_NET,
    DEDUCTION_CAPPED,
    /** A correction credit's statutory increase was cut by the month's wage ceiling (see the class Javadoc). */
    CORRECTION_LIMITED,
    /** After a correction, a day's deductions no longer fit the walls; nothing is refunded automatically. */
    DEDUCTION_OVER_WALL,
    /** The worker's payable net for a payroll month is below zero; resolves by itself (see the class Javadoc). */
    MONTH_NET_NEGATIVE,
    /** A trial release couldn't take part of its lines off a month's running totals (see the class Javadoc). */
    RELEASE_SHORTFALL,
    /** A late notice's arrears for this credit couldn't be worked out automatically; staff settle them by hand. */
    ARREARS_NOT_AUTOMATIC,
    /**
     * Step 2f (plan §18 AY-3): the day's festival multiplier is outside the Festival Pay limits of the vacancy's pay
     * terms that day (a vacancy published or moved after the festival was saved), so no Festival Pay was credited. Raised
     * once on the day's own credit.
     */
    FESTIVAL_OUTSIDE_LIMITS
}
