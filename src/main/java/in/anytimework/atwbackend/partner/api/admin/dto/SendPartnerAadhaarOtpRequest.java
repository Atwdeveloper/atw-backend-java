package in.anytimework.atwbackend.partner.api.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/**
 * Step 3: the partner's Aadhaar number and their consent to the e-KYC check. Consent is never assumed: a
 * missing or false {@code consentGiven} is a 400.
 */
public record SendPartnerAadhaarOtpRequest(
        @Schema(description = "12 digits (spaces allowed). UIDAI sends the OTP to the mobile number linked to "
                + "this Aadhaar.", example = "234567890123")
        @NotBlank @Pattern(regexp = PartnerFieldRules.AADHAAR_REGEX, message = PartnerFieldRules.AADHAAR_MESSAGE)
        String aadhaarNumber,
        @Schema(description = "Must be true: the partner agreed to the Aadhaar e-KYC check.", example = "true")
        @AssertTrue(message = "must be true - the partner's consent is required") boolean consentGiven
) {
    public SendPartnerAadhaarOtpRequest {
        aadhaarNumber = PartnerFieldRules.normalizeAadhaar(aadhaarNumber);
    }
}
