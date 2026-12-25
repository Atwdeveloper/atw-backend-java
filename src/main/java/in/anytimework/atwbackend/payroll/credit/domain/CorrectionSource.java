package in.anytimework.atwbackend.payroll.credit.domain;

/**
 * What asked for a {@link PayrollCorrection} (plan §18 AS). Stored as text in {@code payroll_correction.source}, whose
 * CHECK lists the same values.
 *
 * <ul>
 *   <li>{@link #ATTENDANCE} - an approved change of a credited day's attendance facts (its times, the day set to
 *       Absent, its units or its approved overtime minutes). The header names the attendance decision that approved
 *       it, and that decision can be posted only once.</li>
 * </ul>
 * Late-notice arrears (step 2a-3) are planned to add a source of their own.
 */
public enum CorrectionSource {
    ATTENDANCE
}
