package in.anytimework.atwbackend.wallet.api.admin.dto;

import in.anytimework.atwbackend.shared.kernel.ActorRef;
import in.anytimework.atwbackend.wallet.application.WithdrawalView;
import in.anytimework.atwbackend.wallet.domain.PayoutMethod;
import in.anytimework.atwbackend.wallet.domain.WithdrawalRequestedVia;
import in.anytimework.atwbackend.wallet.domain.WithdrawalStatus;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * One withdrawal in full: the detail ({@code GET /api/v1/admin/wallet/withdrawals/{withdrawalId}}) and the answer to
 * every action on it. Every amount is in rupees with 2 decimals.
 */
public record WithdrawalResponse(
        UUID id,
        @Schema(description = "The withdrawal's reference; put it in the bank remark.", example = "WDR0000012")
        String referenceNumber,
        UUID workerId,
        @Schema(description = "The worker's full name; \"Deleted worker\" for a deleted worker (still payable).",
                example = "Ramesh Kumar")
        String workerName,
        @Schema(nullable = true, description = "The worker's code; left out for a deleted worker.",
                example = "WRK0000042")
        String workerCode,
        @Schema(description = "What left the worker's Available, the charge included.", example = "1500.00")
        BigDecimal amount,
        @Schema(description = "The charge inside amount; 0.00 for a free withdrawal.", example = "10.00")
        BigDecimal chargeAmount,
        @Schema(description = "What the bank sends: amount − chargeAmount. Pay exactly this.", example = "1490.00")
        BigDecimal bankAmount,
        @Schema(description = "REQUESTED, PROCESSING (taken to the bank), PAID, FAILED, RETURNED (the bank sent it "
                + "back), REJECTED or CANCELLED.")
        WithdrawalStatus status,
        Instant requestedAt,
        @Schema(description = "The admin who asked for it.") ActorRef requestedBy,
        @Schema(description = "The last 4 characters of the account number it is paid to.", example = "5678")
        String bankAccountLast4,
        @Schema(nullable = true, description = "The bank's reference for the payment; left out until it is paid.",
                example = "SBIN426512345678")
        String utr,
        @Schema(nullable = true, description = "When it was marked paid.") Instant paidAt,
        @Schema(nullable = true, description = "When it failed, was returned, rejected or cancelled.") Instant closedAt,
        @Schema(description = "Send it back with the next action on this withdrawal.") long version,
        @Schema(description = "Which withdrawal of its India month it was when asked for, from 1.", example = "5")
        int monthSequence,
        @Schema(description = "The free withdrawals a month allowed on the request day.", example = "4")
        int freeCountAtRequest,
        @Schema(description = "Who asked for it: ADMIN (an admin for the worker).") WithdrawalRequestedVia requestedVia,
        @Schema(description = "How it is paid: MANUAL (finance pays it in the bank portal).") PayoutMethod payoutMethod,
        @Schema(description = "The bank account it is paid to, as saved when it was asked for.") Bank bank,
        @Schema(nullable = true, description = "Who took it to the bank.") ActorRef processingBy,
        @Schema(nullable = true) Instant processingAt,
        @Schema(nullable = true, description = "Who marked it paid.") ActorRef paidBy,
        @Schema(nullable = true, description = "Who marked it failed or returned, rejected or cancelled it.")
        ActorRef closedBy,
        @Schema(nullable = true, description = "Why it failed, was returned, rejected or cancelled (a cancel may have "
                + "none).")
        String closeReason
) {

    public static WithdrawalResponse from(WithdrawalView v) {
        WithdrawalView.Bank b = v.bank();
        return new WithdrawalResponse(v.id(), v.referenceNumber(), v.workerId(), v.workerName(), v.workerCode(),
                v.amount(), v.chargeAmount(), v.bankAmount(), v.status(), v.requestedAt(), v.requestedBy(),
                v.bankAccountLast4(), v.utr(), v.paidAt(), v.closedAt(), v.version(), v.monthSequence(),
                v.freeCountAtRequest(), v.requestedVia(), v.payoutMethod(),
                new Bank(b.accountHolderName(), b.bankName(), b.accountNumber(), b.ifscCode(), b.accountLast4(),
                        b.unmasked()),
                v.processingBy(), v.processingAt(), v.paidBy(), v.closedBy(), v.closeReason());
    }

    /**
     * The bank account a withdrawal is paid to. Without {@code workers.view_bank_details} the holder name, bank name
     * and account number show only their last 4 characters, and the IFSC only its first 2 and last 2.
     */
    @Schema(description = "The bank account a withdrawal is paid to. Masked unless the admin holds "
            + "`workers.view_bank_details`: the holder name, bank name and account number show only their last 4 "
            + "characters, the IFSC only its first 2 and last 2.")
    public record Bank(
            @Schema(example = "Ramesh Kumar Sharma") String accountHolderName,
            @Schema(nullable = true, example = "State Bank of India") String bankName,
            @Schema(example = "33412345678") String accountNumber,
            @Schema(example = "SBIN0001234") String ifscCode,
            @Schema(description = "The account number's last 4 characters, never masked.", example = "5678")
            String accountLast4,
            @Schema(description = "Whether the other fields are shown in full.") boolean unmasked
    ) {

        /** Only the last 4 characters, so this never puts an account number or a name in a log. */
        @Override
        public String toString() {
            return "Bank[accountLast4=" + accountLast4 + ", unmasked=" + unmasked + "]";
        }
    }
}
