package in.anytimework.atwbackend.wallet.api.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

/** Takes a withdrawal to the bank ({@code POST /api/v1/admin/wallet/withdrawals/{withdrawalId}/processing}). */
public record WithdrawalVersionRequest(
        @Schema(description = "The withdrawal's `version` as the screen shows it. When someone else changed it since, "
                + "the answer is 409 CONFLICT: refresh and try again.", example = "0")
        @NotNull Long version
) {
}
