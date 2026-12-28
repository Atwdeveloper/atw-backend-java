package in.anytimework.atwbackend.partner.api.admin.dto;

import in.anytimework.atwbackend.shared.api.BulkActionFailure;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;
import java.util.UUID;

public record PartnerLinkBulkResultResponse(
        UUID partnerId,
        @Schema(nullable = true, description = "The partner who took the links over (absent for end-all).")
        UUID toPartnerId,
        @Schema(description = "Current company links found when the run started.", example = "3") int companyLinks,
        @Schema(description = "Current worker links found when the run started.", example = "2") int workerLinks,
        @Schema(description = "Links transferred (or ended).", example = "5") int succeeded,
        @Schema(description = "Links that were not, each with the reason.") List<BulkActionFailure> failures
) {
}
