package in.anytimework.atwbackend.partner.api.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.util.UUID;

/** The commission rule in effect today. */
public record PartnerCurrentRuleResponse(
        UUID assignmentId,
        UUID commissionRuleId,
        @Schema(example = "Standard 2027") String commissionRuleName,
        @Schema(example = "2026-12-23") LocalDate effectiveFrom
) {
}
