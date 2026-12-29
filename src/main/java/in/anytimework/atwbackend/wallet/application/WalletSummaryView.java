package in.anytimework.atwbackend.wallet.application;

import in.anytimework.atwbackend.wallet.domain.WithdrawalStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * One worker's wallet as the admin screen shows it (the Earnings summary): the balance figures, the open withdrawal,
 * this month's free withdrawals and charge, and whether the bank account can be paid. Every amount has 2 decimals.
 *
 * @param available      what can be withdrawn now: {@code released − onTheWay − withdrawn}; may be below 0
 * @param released       pay credited to the worker (payroll's Released)
 * @param pending        Salary pay waiting for its month's release or the worker's exit
 * @param trialPay       unpaid trial pay, paid if the trial passes
 * @param onTheWay       the amounts of the REQUESTED and PROCESSING withdrawals
 * @param withdrawn      the amounts of the PAID withdrawals
 * @param belowZero      {@code available} is below 0, so no withdrawal can be requested
 * @param openWithdrawal the worker's REQUESTED or PROCESSING withdrawal; {@code null} when there is none
 * @param asOf           when the figures were read
 */
public record WalletSummaryView(UUID workerId, BigDecimal available, BigDecimal released, BigDecimal pending,
                                BigDecimal trialPay, BigDecimal onTheWay, BigDecimal withdrawn, boolean belowZero,
                                OpenWithdrawal openWithdrawal, ThisMonth thisMonth, BankAccount bankAccount,
                                Instant asOf) {

    /**
     * The worker's open withdrawal: at most one at a time.
     *
     * @param version send it back with the next action on this withdrawal
     */
    public record OpenWithdrawal(UUID id, String referenceNumber, WithdrawalStatus status, BigDecimal amount,
                                 Instant requestedAt, long version) {
    }

    /**
     * This India month's withdrawals and the settings in force today.
     *
     * @param freePerMonth     the free withdrawals a month allows
     * @param countedThisMonth the REQUESTED, PROCESSING and PAID withdrawals asked for this month
     * @param freeLeft         the free withdrawals left this month, never below 0
     * @param extraCharge      the charge for each withdrawal past the free ones
     * @param minimumAmount    the smallest amount a withdrawal may be
     */
    public record ThisMonth(int freePerMonth, int countedThisMonth, int freeLeft, BigDecimal extraCharge,
                            BigDecimal minimumAmount) {
    }

    /**
     * The worker's bank account, without its number.
     *
     * @param hasBankAccount whether bank details are saved for the worker
     * @param verified       whether a withdrawal can be paid to it: verified, with an account number, an IFSC code and
     *                       the holder's name
     * @param accountLast4   the account number's last 4 characters; {@code null} when there is no number
     */
    public record BankAccount(boolean hasBankAccount, boolean verified, String accountLast4) {
    }
}
