package in.anytimework.atwbackend.wallet.api.admin.dto;

import in.anytimework.atwbackend.wallet.application.WithdrawalQuoteView;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * What a withdrawal would cost now ({@code POST /api/v1/admin/wallet/workers/{workerId}/withdrawals/quote}), to show
 * before the admin confirms it. Every amount is in rupees with 2 decimals.
 */
public record WithdrawalQuoteResponse(
        UUID workerId,
        @Schema(description = "What would leave the worker's Available, the charge included.", example = "1500.00")
        BigDecimal amount,
        @Schema(description = "The charge inside amount; 0.00 while free withdrawals are left this month.",
                example = "10.00")
        BigDecimal chargeAmount,
        @Schema(description = "What the bank would send: amount − chargeAmount.", example = "1490.00")
        BigDecimal bankAmount,
        @Schema(description = "What can be withdrawn now.", example = "2350.50") BigDecimal available,
        @Schema(description = "available − amount.", example = "850.50") BigDecimal availableAfter,
        @Schema(description = "Which withdrawal of this India month it would be, from 1.", example = "5")
        int monthSequence,
        @Schema(description = "The free withdrawals a month allows.", example = "4") int freePerMonth,
        @Schema(description = "The free withdrawals left this month before this one.", example = "0") int freeLeft,
        @Schema(description = "Whether this withdrawal would pay a charge.") boolean chargeApplies,
        @Schema(description = "The smallest amount a withdrawal may be.", example = "100.00") BigDecimal minimumAmount
) {

    public static WithdrawalQuoteResponse from(WithdrawalQuoteView v) {
        return new WithdrawalQuoteResponse(v.workerId(), v.amount(), v.chargeAmount(), v.bankAmount(), v.available(),
                v.availableAfter(), v.monthSequence(), v.freePerMonth(), v.freeLeft(), v.chargeApplies(),
                v.minimumAmount());
    }
}
