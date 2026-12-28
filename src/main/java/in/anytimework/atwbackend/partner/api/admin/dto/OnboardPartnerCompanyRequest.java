package in.anytimework.atwbackend.partner.api.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.UUID;

public record OnboardPartnerCompanyRequest(
        @Schema(description = "A company still PENDING_VERIFICATION that was never onboarded.") @NotNull UUID companyId,
        @Schema(example = "Met at the Surat trade fair", nullable = true) @Size(max = 500) String note
) {
}
