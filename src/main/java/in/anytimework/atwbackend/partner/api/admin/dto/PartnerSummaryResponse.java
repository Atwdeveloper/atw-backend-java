package in.anytimework.atwbackend.partner.api.admin.dto;

import in.anytimework.atwbackend.partner.domain.PartnerStatus;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.util.UUID;

/** One row of the partner list. */
public record PartnerSummaryResponse(
        UUID id,
        @Schema(example = "PRT0000001") String partnerCode,
        @Schema(example = "Ravi Kumar Patel") String fullName,
        @Schema(example = "9876543210") String mobileNumber,
        @Schema(example = "ravi.patel@example.com") String email,
        @Schema(example = "5", nullable = true) Integer workExperienceYears,
        @Schema(example = "PENDING_APPROVAL") PartnerStatus status,
        @Schema(example = "false") boolean kycVerified,
        @Schema(description = "Companies the partner holds today.", example = "3") long currentCompanyLinks,
        @Schema(description = "Workers the partner holds today.", example = "12") long currentWorkerLinks,
        Instant createdAt
) {
}
