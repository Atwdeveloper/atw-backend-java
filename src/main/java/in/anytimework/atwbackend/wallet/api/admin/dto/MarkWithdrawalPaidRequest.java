package in.anytimework.atwbackend.wallet.api.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

/**
 * Marks a withdrawal paid ({@code POST /api/v1/admin/wallet/withdrawals/{withdrawalId}/paid}). The UTR has no length
 * check here: the service checks it once cleaned (build spec D13), so a bad UTR is a 422 on the field {@code utr},
 * never a 400.
 */
public record MarkWithdrawalPaidRequest(
        @Schema(description = "The withdrawal's `version` as the screen shows it. When someone else changed it since, "
                + "the answer is 409 CONFLICT: refresh and try again.", example = "1")
        @NotNull Long version,
        @Schema(description = "The bank's reference for the payment (UTR). Spaces are removed and letters made upper "
                + "case; it must then be 6 to 30 letters or digits (422, field `utr`) and not recorded on another "
                + "withdrawal (409 DUPLICATE_UTR).", example = "SBIN426512345678")
        String utr
) {
}
