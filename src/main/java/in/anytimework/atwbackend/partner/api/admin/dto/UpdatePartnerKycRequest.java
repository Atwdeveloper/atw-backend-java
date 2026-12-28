package in.anytimework.atwbackend.partner.api.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/** Replaces both numbers (send both). A real change clears the KYC verification. */
public record UpdatePartnerKycRequest(
        @Schema(description = "12 digits (spaces allowed).", example = "234567890123")
        @NotBlank @Pattern(regexp = PartnerFieldRules.AADHAAR_REGEX, message = PartnerFieldRules.AADHAAR_MESSAGE)
        String aadhaarNumber,
        @Schema(description = "An individual's PAN (4th letter P); lowercase accepted.", example = "ABCPE1234F")
        @NotBlank @Pattern(regexp = PartnerFieldRules.PAN_REGEX, message = PartnerFieldRules.PAN_MESSAGE)
        String panNumber
) {
    public UpdatePartnerKycRequest {
        aadhaarNumber = PartnerFieldRules.normalizeAadhaar(aadhaarNumber);
        panNumber = PartnerFieldRules.normalizeUpper(panNumber);
    }
}
