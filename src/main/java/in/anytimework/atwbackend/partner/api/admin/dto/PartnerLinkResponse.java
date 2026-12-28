package in.anytimework.atwbackend.partner.api.admin.dto;

import in.anytimework.atwbackend.partner.domain.PartnerLinkEndType;
import in.anytimework.atwbackend.partner.domain.PartnerLinkOrigin;
import in.anytimework.atwbackend.shared.kernel.ActorRef;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * One partner-company or partner-worker link. Exactly one of {@code company} / {@code worker} is present. The
 * closing fields ({@code effectiveTo} ... {@code endedAt}) are present only on a closed link.
 */
public record PartnerLinkResponse(
        UUID id,
        PartnerRef partner,
        @Schema(nullable = true, description = "Present on a company link.") CompanyRef company,
        @Schema(nullable = true, description = "Present on a worker link.") WorkerRef worker,
        @Schema(description = "ONBOARDING = brought to ATW by this partner; TRANSFER = taken over from another link.",
                example = "ONBOARDING") PartnerLinkOrigin origin,
        @Schema(nullable = true, description = "For a TRANSFER: the link it replaced.") UUID previousLinkId,
        @Schema(example = "2026-12-28") LocalDate effectiveFrom,
        @Schema(nullable = true, description = "Exclusive: the link covers up to the day before. Absent while current.",
                example = "2027-03-10") LocalDate effectiveTo,
        @Schema(example = "true") boolean current,
        @Schema(nullable = true, description = "Onboarding note, or the transfer reason for a TRANSFER link.",
                example = "Met at the Surat trade fair") String note,
        @Schema(nullable = true, example = "TRANSFERRED") PartnerLinkEndType endType,
        @Schema(nullable = true, example = "Partner is leaving ATW") String endReason,
        ActorRef linkedBy,
        Instant linkedAt,
        @Schema(nullable = true) ActorRef endedBy,
        @Schema(nullable = true) Instant endedAt
) {

    public record PartnerRef(UUID id, @Schema(example = "PRT0000001") String partnerCode,
                             @Schema(example = "Ravi Kumar Patel") String fullName) {
    }

    /** {@code companyCode} and {@code name} are absent when the company was deleted later. */
    public record CompanyRef(UUID id, @Schema(example = "CMP0000012") String companyCode,
                             @Schema(example = "Shree Textiles") String name) {
    }

    /** {@code workerCode} and {@code fullName} are absent when the worker was deleted later. */
    public record WorkerRef(UUID id, @Schema(example = "WRK0000045") String workerCode,
                            @Schema(example = "Suresh Yadav") String fullName) {
    }
}
