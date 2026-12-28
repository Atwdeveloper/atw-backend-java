package in.anytimework.atwbackend.partner.api.admin.dto;

import in.anytimework.atwbackend.partner.domain.PartnerBankVerificationMethod;
import in.anytimework.atwbackend.shared.kernel.ActorRef;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;

/** {@code accountNumber} is masked (last 4 visible) unless the caller holds {@code partner.view_sensitive}. */
public record PartnerBankDetailResponse(
        @Schema(example = "RAVI KUMAR PATEL") String accountHolderName,
        @Schema(example = "State Bank of India") String bankName,
        @Schema(example = "*******5678") String accountNumber,
        @Schema(example = "SBIN0001234") String ifscCode,
        @Schema(example = "true") boolean verified,
        @Schema(nullable = true, example = "PENNY_DROP") PartnerBankVerificationMethod verificationMethod,
        @Schema(description = "Provider reference of a PENNY_DROP check.", nullable = true) String verificationRef,
        @Schema(nullable = true) Instant verifiedAt,
        @Schema(description = "Null while unverified.", nullable = true) ActorRef verifiedBy,
        @Schema(description = "No payout before this moment (24h after the last change).") Instant payoutHoldUntil
) {
}
