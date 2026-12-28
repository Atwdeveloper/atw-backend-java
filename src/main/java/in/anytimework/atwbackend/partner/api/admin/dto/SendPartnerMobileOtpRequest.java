package in.anytimework.atwbackend.partner.api.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/** Step 1 of the Aadhaar e-KYC way: the partner's mobile number, which receives the SMS code. */
public record SendPartnerMobileOtpRequest(
        @Schema(description = "10-digit Indian mobile number, no +91. Becomes the partner's mobile number.",
                example = "9876543210")
        @NotBlank @Pattern(regexp = PartnerFieldRules.MOBILE_REGEX, message = PartnerFieldRules.MOBILE_MESSAGE)
        String mobileNumber
) {
    public SendPartnerMobileOtpRequest {
        mobileNumber = PartnerFieldRules.normalizeMobile(mobileNumber);
    }
}
