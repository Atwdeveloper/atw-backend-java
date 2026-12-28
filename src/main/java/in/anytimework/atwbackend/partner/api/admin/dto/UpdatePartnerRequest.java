package in.anytimework.atwbackend.partner.api.admin.dto;

import in.anytimework.atwbackend.partner.domain.PartnerGender;
import io.swagger.v3.oas.annotations.media.Schema;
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
 * Full replace of the profile fields (send them all; father's name and email may be left out to clear them).
 * KYC, bank details and addresses have their own endpoints.
 */
public record UpdatePartnerRequest(
        @Schema(example = "Ravi Kumar Patel") @NotBlank @Size(max = 150) String fullName,
        @Schema(description = "Must be in the past; at least 18 years old (422 otherwise).", example = "1990-05-15")
        @NotNull @Past LocalDate dateOfBirth,
        @Schema(example = "MALE") @NotNull PartnerGender gender,
        @Schema(example = "Ramesh Patel", nullable = true) @Size(max = 150) String fatherName,
        @Schema(example = "9876543210")
        @NotBlank @Pattern(regexp = PartnerFieldRules.MOBILE_REGEX, message = PartnerFieldRules.MOBILE_MESSAGE)
        String mobileNumber,
        @Schema(example = "ravi.patel@example.com", nullable = true) @Email @Size(max = 320) String email,
        @Schema(example = "6", nullable = true) @Min(0) @Max(70) Integer workExperienceYears
) {
    public UpdatePartnerRequest {
        fatherName = PartnerFieldRules.normalizeOptionalText(fatherName);
        mobileNumber = PartnerFieldRules.normalizeMobile(mobileNumber);
        email = PartnerFieldRules.normalizeEmail(email);
    }
}
