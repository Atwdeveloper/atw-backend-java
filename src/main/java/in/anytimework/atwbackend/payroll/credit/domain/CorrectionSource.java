package in.anytimework.atwbackend.payroll.credit.domain;

/**
 * What asked for a {@link PayrollCorrection} (plan §18 AS). Stored as text in {@code payroll_correction.source}, whose
 * CHECK lists the same values.
 *
 * <ul>
 *   <li>{@link #ATTENDANCE} - an approved change of a credited day's attendance facts (its times, the day set to
 *       Absent, its units or its approved overtime minutes). The header names the attendance decision that approved
 *       it, and that decision can be posted only once.</li>
 *   <li>{@link #LATE_NOTICE} - arrears for a late government notice (plan §18 AS-22, AT-6): a statutory change saved
 *       for a date that had already started, whose new rates payroll posts on the credits already made for those
 *       dates. The header names the notice (its statutory category version) and no maker or checker: the system posts
 *       it, once per notice, assignment and day.</li>
 * </ul>
 */
public enum CorrectionSource {
    ATTENDANCE,
    LATE_NOTICE
}
