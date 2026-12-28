package in.anytimework.atwbackend.partner.api.admin.dto;

import in.anytimework.atwbackend.partner.domain.PartnerStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;

/**
 * Selects which partners the Excel export includes: exactly {@code ids} when given and non-empty, otherwise
 * every partner matching the other fields (the same filters as the list endpoint). {@code {}} exports everyone.
 */
public record PartnerExportRequest(
        @Schema(description = "Exact set of at most 500 partner ids; when non-empty, all filters below are ignored.",
                nullable = true)
        @Size(max = 500) Set<UUID> ids,
        @Schema(nullable = true) Set<PartnerStatus> status,
        @Schema(description = "Contains-match on name, partner code, mobile or email.", nullable = true) String search,
        @Schema(description = "true = KYC verified only, false = unverified only.", nullable = true) Boolean kycVerified,
        @Schema(description = "Created on or after this date (IST).", nullable = true, example = "2026-12-01") LocalDate createdFrom,
        @Schema(description = "Created on or before this date (IST).", nullable = true, example = "2026-12-31") LocalDate createdTo,
        @Schema(description = "Partners with an address in any of these states.", nullable = true) Set<UUID> stateId,
        @Schema(description = "Partners with an address in any of these cities.", nullable = true) Set<UUID> cityId
) {
}
