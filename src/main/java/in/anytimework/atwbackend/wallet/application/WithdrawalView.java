package in.anytimework.atwbackend.wallet.application;

import in.anytimework.atwbackend.shared.kernel.ActorRef;
import in.anytimework.atwbackend.shared.security.PiiMasking;
import in.anytimework.atwbackend.wallet.domain.PayoutMethod;
import in.anytimework.atwbackend.wallet.domain.WithdrawalRequestedVia;
import in.anytimework.atwbackend.wallet.domain.WithdrawalStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * One withdrawal in full (the detail screen, and the answer to every action): the list row's fields, the frozen
 * figures, the bank account it is paid to, and who did each step, when and why.
 *
 * @param workerName         the worker's full name; "Deleted worker" for a deleted worker (still payable)
 * @param workerCode         the worker's code; {@code null} for a deleted worker
 * @param amount             what left Available, the charge included
 * @param chargeAmount       the charge inside {@code amount}; 0.00 for a free withdrawal
 * @param bankAmount         what the bank sends: {@code amount − chargeAmount}
 * @param requestedBy        the admin who asked for it; {@code null} if none is recorded
 * @param bankAccountLast4   the last 4 characters of the account number
 * @param utr                the bank's reference; {@code null} until it is paid
 * @param paidAt             when it was marked paid; {@code null} until then
 * @param closedAt           when it failed, was returned, rejected or cancelled; {@code null} otherwise
 * @param version            send it back with the next action on this withdrawal
 * @param monthSequence      which withdrawal of its India month it was when it was asked for
 * @param freeCountAtRequest the free withdrawals a month allowed on the request day
 * @param processingBy       who took it to the bank; {@code null} until then
 * @param paidBy             who marked it paid; {@code null} until then
 * @param closedBy           who failed, returned, rejected or cancelled it; {@code null} otherwise
 * @param closeReason        why it failed, was returned, rejected or cancelled; {@code null} otherwise (a cancel may
 *                           have none)
 */
public record WithdrawalView(UUID id, String referenceNumber, UUID workerId, String workerName, String workerCode,
                             BigDecimal amount, BigDecimal chargeAmount, BigDecimal bankAmount,
                             WithdrawalStatus status, Instant requestedAt, ActorRef requestedBy,
                             String bankAccountLast4, String utr, Instant paidAt, Instant closedAt, long version,
                             int monthSequence, int freeCountAtRequest, WithdrawalRequestedVia requestedVia,
                             PayoutMethod payoutMethod, Bank bank, ActorRef processingBy, Instant processingAt,
                             ActorRef paidBy, ActorRef closedBy, String closeReason) {

    /**
     * The bank account the withdrawal is paid to, as copied when it was asked for. Masked like the worker's bank
     * screen unless the viewer holds {@code workers.view_bank_details}: the holder name, bank name and account number
     * show only their last 4 characters, the IFSC only its first 2 and last 2.
     *
     * @param bankName     {@code null} when none was on file
     * @param accountLast4 the last 4 characters of the account number, never masked
     * @param unmasked     whether the other fields are shown in full
     */
    public record Bank(String accountHolderName, String bankName, String accountNumber, String ifscCode,
                       String accountLast4, boolean unmasked) {

        /** Every field masked, so this never puts an account number in a log. */
        @Override
        public String toString() {
            return "Bank[accountHolderName=" + PiiMasking.maskTail(accountHolderName)
                    + ", bankName=" + PiiMasking.maskTail(bankName)
                    + ", accountNumber=" + PiiMasking.maskTail(accountNumber)
                    + ", ifscCode=" + PiiMasking.maskMiddle(ifscCode, 2, 2)
                    + ", accountLast4=" + accountLast4 + ", unmasked=" + unmasked + "]";
        }
    }
}
