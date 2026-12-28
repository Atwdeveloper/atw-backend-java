package in.anytimework.atwbackend.partner.api.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.UUID;

/** The e-KYC provider sent the Aadhaar OTP. */
public record PartnerAadhaarOtpChallengeResponse(
        @Schema(description = "Pass to step 4 and to the registration (aadhaarVerificationId).") UUID verificationId,
        @Schema(example = "600") int expiresInSeconds
) {
}
