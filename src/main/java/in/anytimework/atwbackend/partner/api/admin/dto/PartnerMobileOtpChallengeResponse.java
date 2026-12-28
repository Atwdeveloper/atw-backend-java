package in.anytimework.atwbackend.partner.api.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.UUID;

/** The SMS code was sent. The code itself is never in a response. */
public record PartnerMobileOtpChallengeResponse(
        @Schema(description = "Pass to step 2 and to the registration (mobileOtpId).") UUID otpId,
        @Schema(example = "600") int expiresInSeconds
) {
}
