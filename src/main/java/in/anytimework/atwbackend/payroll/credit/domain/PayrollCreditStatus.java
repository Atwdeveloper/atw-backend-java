package in.anytimework.atwbackend.payroll.credit.domain;

/**
 * Where one {@link PayrollCredit} stands (spec §9.2). Advanced by the company's month close
 * ({@code PayrollMonthCloseService}) of the credit's payroll month and, for an unpaid trial, by attendance (the release
 * once the trial passes) and the payroll sweep.
 *
 * <ul>
 *   <li>{@link #HELD} - saved with its real amounts but not payable yet: it belongs to an unpaid trial whose outcome is
 *       not known (spec §5.5). It is released once the trial passes, or forfeited if the assignment ends first. A held
 *       credit is worked out against the running totals of its provisional payroll month as they stand but is not
 *       added to them until it is released (plan §18 N); the release moves it into the first month from there on that
 *       isn't fully closed (plan §18 AJ-17). Month close and the reports leave it out.</li>
 *   <li>{@link #OPEN} - payable; the company's payroll month of the credit is still open.</li>
 *   <li>{@link #EARNINGS_CLOSED} - the credit's payroll month reached the first close (earnings close). A credit made
 *       or released while its payroll month's earnings are closed (between the 1st and the billing day) starts here,
 *       with that month's close: it still counts in the month (plan §18 AJ-17).</li>
 *   <li>{@link #PENDING_WALLET_CREDIT} - the credit's payroll month reached the full (billing) close; the net waits
 *       for the wallet (not built yet). Nothing more counts in a fully closed month: a later credit goes to the next
 *       month that isn't fully closed.</li>
 *   <li>{@link #FORFEITED} - the unpaid trial failed: the worker never receives it. Kept for the history.</li>
 * </ul>
 */
public enum PayrollCreditStatus {
    HELD,
    OPEN,
    EARNINGS_CLOSED,
    PENDING_WALLET_CREDIT,
    FORFEITED
}
