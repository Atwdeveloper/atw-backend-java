package in.anytimework.atwbackend.partner.api.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Relabels a rule - a full replace of both fields (sending no description clears it). There is
 * deliberately no way to change the percentages or the cap; create a new rule instead.
 */
public record UpdatePartnerCommissionRuleRequest(
        @Schema(description = "Unique rule name (case-insensitive).", example = "Standard 2027")
        @NotBlank @Size(max = 100) String name,
        @Schema(description = "Optional note shown to admins choosing a rule. Omit or null to clear it.",
                example = "Pilot terms from spec 12.3.")
        @Size(max = 500) String description
) {
}
