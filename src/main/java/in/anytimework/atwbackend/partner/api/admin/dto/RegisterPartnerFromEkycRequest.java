package in.anytimework.atwbackend.partner.api.admin.dto;

import in.anytimework.atwbackend.partner.domain.PartnerGender;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.UUID;

/**
 * Step 5: the remaining fields. There is deliberately no name, date of birth, mobile number or Aadhaar number
 * here - the server takes them from the two proofs, which is what "locked" means.
 */
public record RegisterPartnerFromEkycRequest(
        @Schema(description = "The otpId from step 1, verified in step 2.") @NotNull UUID mobileOtpId,
        @Schema(description = "The verificationId from step 3, verified in step 4.") @NotNull UUID aadhaarVerificationId,
        @Schema(description = "Pre-filled from step 4 when it could be mapped; the admin may change it.", example = "MALE")
        @NotNull PartnerGender gender,
        @Schema(description = "Optional. Pre-filled from step 4 (UIDAI's \"care of\" text); the admin may edit it.",
                example = "Ramesh Patel", nullable = true)
        @Size(max = 150) String fatherName,
        @Schema(description = "Optional. Stored lowercase; unique among partners who are not TERMINATED.",
                example = "ravi.patel@example.com", nullable = true)
        @Email @Size(max = 320) String email,
        @Schema(description = "Whole years, 0-70.", example = "5", nullable = true) @Min(0) @Max(70)
        Integer workExperienceYears,
        @Schema(description = "An individual's PAN (4th letter P). The admin checks it with Verify KYC before "
                + "approval.", example = "ABCPE1234F")
        @NotBlank @Pattern(regexp = PartnerFieldRules.PAN_REGEX, message = PartnerFieldRules.PAN_MESSAGE)
        String panNumber,
        @Schema(description = "Optional - can be pre-filled from step 4's address.", nullable = true) @Valid
        PartnerAddressRequest permanentAddress,
        @Schema(description = "Optional.", nullable = true) @Valid
        PartnerAddressRequest currentAddress
) {
    public RegisterPartnerFromEkycRequest {
        fatherName = PartnerFieldRules.normalizeOptionalText(fatherName);
        email = PartnerFieldRules.normalizeEmail(email);
        panNumber = PartnerFieldRules.normalizeUpper(panNumber);
    }
}
