package in.anytimework.atwbackend.partner.api.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.UUID;

public record OnboardPartnerWorkerRequest(
        @Schema(description = "A worker still REGISTERED or KYC_PENDING that was never onboarded.") @NotNull UUID workerId,
        @Schema(example = "Referred at the Naroda labour camp", nullable = true) @Size(max = 500) String note
) {
}
