package in.anytimework.atwbackend.wallet.application;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * One worker's wallet figures at one moment (build spec D2, D3): payroll's totals and the worker's withdrawal sums. The
 * wallet keeps no copy of pay, so these are read fresh each time. Every amount has 2 decimals.
 *
 * @param released         pay credited to the worker: payroll's Released, each payroll month rounded the pay slip's way
 * @param pending          Salary pay waiting for its month's release or the worker's exit
 * @param trialPay         unpaid trial pay (payroll's HELD), paid if the trial passes
 * @param onTheWay         the amounts of the REQUESTED and PROCESSING withdrawals
 * @param withdrawn        the amounts of the PAID withdrawals
 * @param available        {@code released − onTheWay − withdrawn}: what can be withdrawn now. It may be below 0 when
 *                         payroll lowered Released pay after a withdrawal (a correction).
 * @param belowZero        {@code available} is below 0: every request is refused until new pay covers it
 * @param countedThisMonth the REQUESTED, PROCESSING and PAID withdrawals asked for in the India month of the read: the
 *                         ones that use up the month's free withdrawals
 */
public record WalletBalance(UUID workerId, BigDecimal released, BigDecimal pending, BigDecimal trialPay,
                            BigDecimal onTheWay, BigDecimal withdrawn, BigDecimal available, boolean belowZero,
                            int countedThisMonth) {
}
