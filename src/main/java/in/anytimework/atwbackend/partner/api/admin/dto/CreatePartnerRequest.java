package in.anytimework.atwbackend.partner.api.admin.dto;

import in.anytimework.atwbackend.partner.domain.PartnerGender;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Past;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

/**
 * Registers a partner manually (an individual). The compact constructor normalizes input BEFORE validation
 * runs: email is lowercased (blank becomes "no email"), PAN uppercased, spaces are removed from the Aadhaar
 * number - so "abcpe1234f" or "1234 5678 9012" are accepted rather than rejected. "At least 18 years old" is
 * checked by the service (422), because it needs today's date.
 */
public record CreatePartnerRequest(
        @Schema(example = "Ravi Kumar Patel") @NotBlank @Size(max = 150) String fullName,
        @Schema(description = "Must be in the past; the partner must be at least 18 (422 otherwise).",
                example = "1990-05-15") @NotNull @Past LocalDate dateOfBirth,
        @Schema(example = "MALE") @NotNull PartnerGender gender,
        @Schema(description = "Optional.", example = "Ramesh Patel", nullable = true) @Size(max = 150) String fatherName,
        @Schema(description = "10-digit Indian mobile number, no +91.", example = "9876543210")
        @NotBlank @Pattern(regexp = PartnerFieldRules.MOBILE_REGEX, message = PartnerFieldRules.MOBILE_MESSAGE)
        String mobileNumber,
        @Schema(description = "Optional. Stored lowercase; unique among partners who are not TERMINATED.",
                example = "ravi.patel@example.com", nullable = true)
        @Email @Size(max = 320) String email,
        @Schema(description = "Whole years, 0-70.", example = "5", nullable = true) @Min(0) @Max(70)
        Integer workExperienceYears,
        @Schema(description = "12 digits (spaces allowed). Stored encrypted; shown masked.", example = "234567890123")
        @NotBlank @Pattern(regexp = PartnerFieldRules.AADHAAR_REGEX, message = PartnerFieldRules.AADHAAR_MESSAGE)
        String aadhaarNumber,
        @Schema(description = "An individual's PAN (4th letter P). Stored encrypted; shown masked.", example = "ABCPE1234F")
        @NotBlank @Pattern(regexp = PartnerFieldRules.PAN_REGEX, message = PartnerFieldRules.PAN_MESSAGE)
        String panNumber,
        @Schema(description = "Optional - can also be added later.", nullable = true) @Valid
        PartnerAddressRequest permanentAddress,
        @Schema(description = "Optional - can also be added later.", nullable = true) @Valid
        PartnerAddressRequest currentAddress
) {
    public CreatePartnerRequest {
        fatherName = PartnerFieldRules.normalizeOptionalText(fatherName);
        mobileNumber = PartnerFieldRules.normalizeMobile(mobileNumber);
        email = PartnerFieldRules.normalizeEmail(email);
        aadhaarNumber = PartnerFieldRules.normalizeAadhaar(aadhaarNumber);
        panNumber = PartnerFieldRules.normalizeUpper(panNumber);
    }
}
