package in.anytimework.atwbackend.payroll.domain;

/**
 * One company+calendar-month's own position in the governing spec's Sec 9.2 "two-step month close":
 *
 * <ul>
 *   <li>{@link #OPEN} - the ordinary, ongoing state (also a month with no row at all). New
 *       {@code PayrollCredit} rows keep being created for this company+month as its days become final.</li>
 *   <li>{@link #EARNINGS_CLOSED} - "1st, 10:00: Earnings close - no new attendance for the month. Salary
 *       workers' approved pending earnings become withdrawable." Companies may still approve last month's
 *       items through the 1st-3rd; each approval still credits the wallet at once (Sec 9.2): a credit made
 *       now still counts in this month and starts {@code EARNINGS_CLOSED} with this close (plan §18 AJ-17).</li>
 *   <li>{@link #FULLY_CLOSED} - "3rd, billing: Full close - remaining items system-approved at billing;
 *       then salary sheets, Form 12 equivalent register, pay slips, ECR, ESIC file and invoice are
 *       generated together from one data set." Terminal - this codebase has no "re-open a closed month"
 *       operation. Nothing more counts in the month: a credit made later for one of its days (a late
 *       approval, a release from HELD) counts in the next month that isn't fully closed (plan §18 AJ-17),
 *       and a correction after this point is always a NEW credit in a LATER month (Sec 9.5, not wired this
 *       phase - see {@code CreditType.CORRECTION}'s own Javadoc).</li>
 * </ul>
 *
 * <p>Advanced by {@code payroll.application.PayrollMonthCloseService}, callable on demand (no
 * {@code @Scheduled} trigger this round - same "a developer/ops decision, not silently wired" precedent as
 * {@code AttendanceService#closeOutMissedDays}/{@code LeaveApplicationService#resolveSilentApprovals}).</p>
 */
public enum PayrollMonthCloseState {
    OPEN,
    EARNINGS_CLOSED,
    FULLY_CLOSED
}
