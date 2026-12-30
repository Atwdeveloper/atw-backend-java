package in.anytimework.atwbackend.wallet.api.admin.dto;

import in.anytimework.atwbackend.wallet.application.NegativeBalanceView;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** A worker whose wallet Available is below zero (wallet v1, slice 3). */
public record NegativeBalanceResponse(
        UUID workerId,
        @Schema(nullable = true, description = "The worker's code; left out for a deleted worker.",
                example = "WRK0000042")
        String workerCode,
        @Schema(description = "The worker's full name; \"Deleted worker\" for a deleted worker (still payable).",
                example = "Ramesh Kumar")
        String workerName,
        @Schema(description = "What the worker can withdraw, read when the list was read: below zero. New "
                + "withdrawals are refused until pay covers it.", example = "-250.00")
        BigDecimal available,
        @Schema(description = "When the worker was first found below zero.") Instant firstSeenAt,
        @Schema(description = "What last took or found the worker below zero: a payroll credit type (for example "
                + "CORRECTION, MONTH_END_ADJUSTMENT or ROUNDING), MONTH_RELEASE, EXIT_RELEASE, or WALLET_CHECK (found "
                + "when the worker's wallet was opened).", example = "MONTH_END_ADJUSTMENT")
        String lastSource,
        @Schema(description = "When the amount or the source last changed.") Instant updatedAt
) {

    public static NegativeBalanceResponse from(NegativeBalanceView v) {
        return new NegativeBalanceResponse(v.workerId(), v.workerCode(), v.workerName(), v.available(),
                v.firstSeenAt(), v.lastSource(), v.updatedAt());
    }
}
