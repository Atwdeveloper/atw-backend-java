package in.anytimework.atwbackend.partner.api.admin.dto;

import in.anytimework.atwbackend.partner.domain.PartnerStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.Set;
import java.util.UUID;

/** Bulk counterpart of {@link UpdatePartnerStatusRequest}: the same rules, applied to each id on its own. */
public record BulkUpdatePartnerStatusRequest(
        @Schema(description = "1-500 partner ids.") @NotEmpty @Size(max = 500) Set<UUID> ids,
        @NotNull PartnerStatus status,
        @Schema(description = "Required for REJECTED, SUSPENDED and TERMINATED.", nullable = true) @Size(max = 500) String reason
) {
}
