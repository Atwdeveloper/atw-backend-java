package in.anytimework.atwbackend.partner.api.admin.dto;

import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record PartnerCommissionRuleResponse(
        @Schema(description = "Rule id.", example = "9f8e7d6c-5b4a-4f3e-8d2c-1b0a9f8e7d6c") UUID id,
        @Schema(description = "Unique rule name.", example = "Standard 2027") String name,
        @Schema(description = "Optional admin note.", example = "Pilot terms from spec 12.3.") String description,
        @Schema(description = "Percent of the service fee earned on held companies.", example = "10.00")
        BigDecimal companySharePercent,
        @Schema(description = "Percent of the service fee earned on sourced workers.", example = "10.00")
        BigDecimal workerSharePercent,
        @Schema(description = "Rupee cap per company per month; null = no cap.", example = "25000.00")
        BigDecimal monthlyCapPerCompany,
        @Schema(description = "True for the one rule every newly registered partner is bound to.", example = "true")
        boolean defaultRule,
        @Schema(description = "ACTIVE (offered) or INACTIVE (retired - not assignable to new partners).", example = "ACTIVE")
        ActiveStatus status,
        @Schema(description = "When the rule was created.") Instant createdAt,
        @Schema(description = "When the rule's labels, default flag or status last changed.") Instant updatedAt
) {
}
