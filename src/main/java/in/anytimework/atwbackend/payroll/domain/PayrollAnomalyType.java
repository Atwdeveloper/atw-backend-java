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
 *   <li>{@link #NEGATIVE_NET} - this specific credit's own {@code netAmount} computed below zero.</li>
 *   <li>{@link #DEDUCTION_CAPPED} - this specific credit's requested facility deductions exceeded the
 *       minimum-wage wall or the 50%-of-wages wall (Sec 9.1 step 3), so less than the full requested
 *       amount was actually applied.</li>
 * </ul>
 *
 * <p>The spec's own second named example, "ESIC breach", is not a distinct detectable condition this
 * phase: ESIC is modeled as UNCAPPED per this codebase's own already-reviewed precedent (see
 * {@code PayrollCreditService}'s own Javadoc) - there is no ceiling to "breach". Purely internal to the
 * payroll module - no {@code @NamedInterface}.</p>
 */
public enum PayrollAnomalyType {
    MISSING_UAN,
    MISSING_ESIC,
    /** Worker-level (no credit): no date of birth on file, so the statutory age rules (e.g. EPS stops at 58) used 0. */
    MISSING_DOB,
    NEGATIVE_NET,
    DEDUCTION_CAPPED
}
