package in.anytimework.atwbackend.payroll.credit.domain;

/**
 * The money state of one {@link PayrollCredit} (plan §18 AJ-19, AR-1): whether its net is payable yet. A month's own
 * stage (open, released, fully closed) is not a credit status: it lives only on {@code payroll_month_close}.
 *
 * <p>A credit starts by one rule ({@link PayrollCredit#releaseKindFor}), worked out by the credit writer under the
 * locks it already holds: an unpaid trial's credit is {@link #HELD}; a Daily, Hourly or Piece Rate credit is
 * {@link #RELEASED} at once; a Salary credit is {@link #RELEASED} when its payroll month is already released or the
 * worker's exit already covers its day, and otherwise {@link #PENDING}. So a PENDING credit only ever sits in a month
 * that hasn't been released (plan §18 AR-3). A correction credit starts by the same rule, HELD exactly when the credit
 * it corrects is; it is only ever written into a month that isn't released yet (plan §18 AS).</p>
 *
 * <ul>
 *   <li>{@link #HELD} - saved with its real amounts but not payable yet: it belongs to an unpaid trial whose outcome is
 *       not known (spec §5.5). It is released once the trial passes (then it follows the start rule above), or
 *       forfeited if the assignment ends first. A held credit is worked out against the running totals of its
 *       provisional payroll month as they stand but is not added to them until it is released (plan §18 N); the
 *       release moves it into the first month from there on that isn't fully closed (plan §18 AJ-17). The month
 *       reports leave it out.</li>
 *   <li>{@link #PENDING} - Salary pay waiting (AJ-19): earned and shown to the worker as Pending, but not credited
 *       yet. It is released with its payroll month ("Release last month", or the nightly job on billing day, AJ-20) or
 *       at the worker's exit (AJ-21), whichever comes first.</li>
 *   <li>{@link #RELEASED} - officially credited: the worker's wallet counts these. {@link PayrollCredit#getReleaseKind()}
 *       says why and {@link PayrollCredit#getReleasedAt()} when. Released pay never goes back to Pending.</li>
 *   <li>{@link #FORFEITED} - the unpaid trial failed: the worker never receives it. Kept for the history.</li>
 * </ul>
 */
public enum PayrollCreditStatus {
    HELD,
    PENDING,
    RELEASED,
    FORFEITED
}
