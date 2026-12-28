package in.anytimework.atwbackend.partner.api.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;
import java.util.UUID;

public record AssignPartnerRuleRequest(
        @Schema(description = "An ACTIVE commission rule.") @NotNull UUID commissionRuleId,
        @Schema(description = "First day the rule applies. Must be tomorrow or later.", example = "2027-01-01")
        @NotNull LocalDate effectiveFrom,
        @Schema(description = "Why - kept as the audit trail of this money decision.", example = "Top performer upgrade")
        @NotBlank @Size(max = 500) String reason
) {
}
