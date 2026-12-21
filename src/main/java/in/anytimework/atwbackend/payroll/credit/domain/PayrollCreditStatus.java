package in.anytimework.atwbackend.payroll.credit.domain;

/**
 * Where one {@link PayrollCredit} stands (spec §9.2). Advanced by the company's month close
 * ({@code PayrollMonthCloseService}) and, for an unpaid trial, by the payroll sweep.
 *
 * <ul>
 *   <li>{@link #HELD} - saved with its real amounts but not payable yet: it belongs to an unpaid trial whose outcome is
 *       not known (spec §5.5). The sweep releases it to {@link #OPEN} once the trial passes, or forfeits it if the
 *       assignment ends first. A held credit is worked out against the worker's running totals as they stand but is
 *       not added to them until it is released (plan §18 N); month close and the reports leave it out.</li>
 *   <li>{@link #OPEN} - payable; its company and month are still open.</li>
 *   <li>{@link #EARNINGS_CLOSED} - the month reached the first close (earnings close).</li>
 *   <li>{@link #PENDING_WALLET_CREDIT} - the month reached the full (billing) close; the net waits for the wallet
 *       (not built yet).</li>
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
