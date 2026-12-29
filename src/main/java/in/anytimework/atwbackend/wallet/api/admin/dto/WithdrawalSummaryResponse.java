package in.anytimework.atwbackend.wallet.api.admin.dto;

import in.anytimework.atwbackend.shared.kernel.ActorRef;
import in.anytimework.atwbackend.wallet.application.WithdrawalSummaryView;
import in.anytimework.atwbackend.wallet.domain.WithdrawalStatus;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * One withdrawal in a list: a worker's withdrawals and the finance queue. It shows only the last 4 characters of the
 * account number; the detail ({@code GET /api/v1/admin/wallet/withdrawals/{withdrawalId}}) has the rest.
 */
public record WithdrawalSummaryResponse(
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
        @Schema(description = "What the bank sends: amount − chargeAmount.", example = "1490.00")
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
        @Schema(description = "Send it back with the next action on this withdrawal.") long version
) {

    public static WithdrawalSummaryResponse from(WithdrawalSummaryView v) {
        return new WithdrawalSummaryResponse(v.id(), v.referenceNumber(), v.workerId(), v.workerName(),
                v.workerCode(), v.amount(), v.chargeAmount(), v.bankAmount(), v.status(), v.requestedAt(),
                v.requestedBy(), v.bankAccountLast4(), v.utr(), v.paidAt(), v.closedAt(), v.version());
    }
}
