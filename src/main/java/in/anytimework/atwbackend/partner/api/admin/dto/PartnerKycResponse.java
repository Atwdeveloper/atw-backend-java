package in.anytimework.atwbackend.partner.api.admin.dto;

import in.anytimework.atwbackend.shared.kernel.ActorRef;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;

/** Numbers are masked (last 4 visible) unless the caller holds {@code partner.view_sensitive}. */
public record PartnerKycResponse(
        @Schema(example = "********0123") String aadhaarNumber,
        @Schema(example = "******234F") String panNumber,
        @Schema(description = "An admin pressed Verify KYC. Approval needs this.", example = "false") boolean verified,
        @Schema(nullable = true) Instant verifiedAt,
        @Schema(description = "Null while unverified.", nullable = true) ActorRef verifiedBy,
        @Schema(description = "The Aadhaar number, name and date of birth were confirmed by a live Aadhaar e-KYC "
                + "check at registration. Helps the admin; does not replace Verify KYC (the PAN still needs "
                + "checking). Removed when the Aadhaar number, name or date of birth is edited.", example = "true")
        boolean aadhaarVerifiedByEkyc,
        @Schema(nullable = true) Instant aadhaarEkycVerifiedAt,
        @Schema(description = "The e-KYC provider's reference for that check.", nullable = true)
        String aadhaarEkycReference
) {
}
