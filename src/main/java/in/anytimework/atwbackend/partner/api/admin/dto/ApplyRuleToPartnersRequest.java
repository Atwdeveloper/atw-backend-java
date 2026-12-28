package in.anytimework.atwbackend.partner.api.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

public record ApplyRuleToPartnersRequest(
        @Schema(description = "First day the rule applies to every existing partner. Tomorrow or later.",
                example = "2027-04-01") @NotNull LocalDate effectiveFrom,
        @Schema(description = "Stored on every assignment created.", example = "New FY 2027-28 terms")
        @NotBlank @Size(max = 500) String reason
) {
}
