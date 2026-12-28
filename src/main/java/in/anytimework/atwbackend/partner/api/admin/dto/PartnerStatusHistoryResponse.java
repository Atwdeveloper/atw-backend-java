package in.anytimework.atwbackend.partner.api.admin.dto;

import in.anytimework.atwbackend.partner.domain.PartnerStatus;
import in.anytimework.atwbackend.shared.kernel.ActorRef;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.util.UUID;

/** One row of the status audit trail - same shape as {@code CompanyStatusHistoryResponse}. */
public record PartnerStatusHistoryResponse(
        UUID id,
        @Schema(description = "Null for the registration row.", nullable = true) PartnerStatus fromStatus,
        PartnerStatus toStatus,
        @Schema(nullable = true) String reason,
        ActorRef changedBy,
        Instant changedAt
) {
}
