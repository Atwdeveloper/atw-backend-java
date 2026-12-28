package in.anytimework.atwbackend.partner.api.admin.dto;

import in.anytimework.atwbackend.partner.domain.PartnerStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Explicit target status, never a toggle. */
@Schema(description = """
        Allowed moves: PENDING_APPROVAL -> ACTIVE (needs verified KYC) or REJECTED; REJECTED -> PENDING_APPROVAL; \
        ACTIVE -> SUSPENDED or TERMINATED; SUSPENDED -> ACTIVE or TERMINATED. TERMINATED is final. `reason` is \
        required for REJECTED, SUSPENDED and TERMINATED.""")
public record UpdatePartnerStatusRequest(
        @NotNull PartnerStatus status,
        @Schema(example = "Documents could not be verified", nullable = true) @Size(max = 500) String reason
) {
}
