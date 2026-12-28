package in.anytimework.atwbackend.partner.api.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CancelPartnerRuleAssignmentRequest(
        @Schema(example = "Scheduled by mistake") @NotBlank @Size(max = 500) String reason
) {
}
