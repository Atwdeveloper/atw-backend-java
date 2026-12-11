package in.anytimework.atwbackend.payroll.domain;

/**
 * The kind of earning one {@link PayrollCredit} row represents - governing spec Sec 9.1 step 1
 * ("Earning for the credit (day, overtime, week-off, festival, trial, correction)"). Purely internal to
 * the payroll module (no {@code @NamedInterface} - nothing outside this module needs to see this type).
 *
 * <p><strong>Only {@link #DAY}, {@link #OVERTIME}, {@link #WEEK_OFF_WORK}, and {@link #TRIAL} are
 * actually produced this phase</strong> by {@code PayrollCreditService}'s attendance-driven sweep -
 * {@link #FESTIVAL} and {@link #CORRECTION} are seeded now, unwired, for the identical "define the name
 * now, wire the caller later" reason {@code vacancy.domain.AssignmentEndedReason}'s own Javadoc documents
 * for its own not-yet-wired values:
 * <ul>
 *   <li>{@link #FESTIVAL} - no company holiday/festival-calendar concept exists anywhere in this codebase
 *       yet (confirmed by investigation before this phase); every attendance-driven working day is
 *       classified {@link #DAY} or {@link #WEEK_OFF_WORK} only, never this, until one exists.</li>
 *   <li>{@link #CORRECTION} - Sec 9.5's "after full close, corrections are new rows in the next month"
 *       rule is not implemented this phase; the sweep's own idempotency (skip a (vacancyApplicationId,
 *       creditDate, creditType) that already exists) is the only cross-month-safety behavior built so far.</li>
 * </ul>
 * {@link #TRIAL} is a LABEL ONLY, not a different payment rule this phase: a trial-window credit is split
 * and taxed exactly like {@link #DAY} (see {@code PayrollCreditService}'s own Javadoc for the full,
 * deliberately-deferred Sec 5.5 hold/release gap this simplification leaves open).</p>
 */
public enum CreditType {
    DAY,
    OVERTIME,
    WEEK_OFF_WORK,
    TRIAL,
    FESTIVAL,
    CORRECTION
}
