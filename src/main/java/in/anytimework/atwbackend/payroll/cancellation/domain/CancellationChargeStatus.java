package in.anytimework.atwbackend.payroll.cancellation.domain;

/**
 * Where a Cancellation Compensation stands (step 2h):
 * <ul>
 *   <li>{@link #AWAITING_PAYMENT} - something to pay: the company is billed it, and its workers are paid once it pays
 *       (both wait for billing and the wallet).</li>
 *   <li>{@link #NO_CHARGE} - nothing to pay (a 0% window, nobody booked, or no working day removed): kept as the record
 *       of who asked, when and how.</li>
 *   <li>{@link #VOIDED} - a Super Admin cancelled the charge (ATW's mistake), with a reason; never billed or paid.</li>
 * </ul>
 */
public enum CancellationChargeStatus {
    AWAITING_PAYMENT,
    NO_CHARGE,
    VOIDED
}
