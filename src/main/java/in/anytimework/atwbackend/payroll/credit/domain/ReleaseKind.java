package in.anytimework.atwbackend.payroll.credit.domain;

/**
 * Why a {@link PayrollCredit} is {@link PayrollCreditStatus#RELEASED} (plan §18 AJ-19 to AJ-21, AR-1). Set exactly
 * when the credit is released, together with its release time (a CHECK holds both), and never changed afterwards.
 *
 * <ul>
 *   <li>{@link #AT_ONCE} - Daily, Hourly and Piece Rate pay: released the moment it is credited (only Salary pay
 *       waits).</li>
 *   <li>{@link #MONTH_RELEASE} - Salary pay released with its payroll month: "Release last month" (the month close's
 *       first step, its earnings close) by an admin or by the nightly job on billing day, or a Salary credit made in a
 *       month that was already released (it starts released).</li>
 *   <li>{@link #EXIT} - Salary pay released at the worker's exit: the assignment ended, or its vacancy's end date
 *       passed (the assignment's {@link PayrollExitRelease} marker covers the day).</li>
 * </ul>
 */
public enum ReleaseKind {
    AT_ONCE,
    MONTH_RELEASE,
    EXIT
}
