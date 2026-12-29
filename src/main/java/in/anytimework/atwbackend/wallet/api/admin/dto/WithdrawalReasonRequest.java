package in.anytimework.atwbackend.wallet.api.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

/**
 * Closes a withdrawal with a reason: failed, returned, rejected or cancelled
 * ({@code POST /api/v1/admin/wallet/withdrawals/{withdrawalId}/failed}, {@code /returned}, {@code /reject} and
 * {@code /cancel}). The reason has no length check here: the service checks it once trimmed (build spec D14), so a
 * missing or too long reason is a 422 on the field {@code reason}, never a 400.
 */
public record WithdrawalReasonRequest(
        @Schema(description = "The withdrawal's `version` as the screen shows it. When someone else changed it since, "
                + "the answer is 409 CONFLICT: refresh and try again.", example = "1")
        @NotNull Long version,
        @Schema(description = "Why, kept with the withdrawal: at most 500 characters once trimmed. Required to mark it "
                + "failed or returned or to reject it; optional to cancel it. Left out or too long: 422, field "
                + "`reason`.", example = "The bank says the account is closed")
        String reason
) {
}
