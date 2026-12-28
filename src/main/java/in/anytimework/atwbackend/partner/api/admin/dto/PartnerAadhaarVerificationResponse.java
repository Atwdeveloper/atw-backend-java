package in.anytimework.atwbackend.partner.api.admin.dto;

import in.anytimework.atwbackend.partner.domain.PartnerGender;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.util.UUID;

/**
 * UIDAI's verified details, to pre-fill the registration form. {@code fullName} and {@code dateOfBirth} are
 * locked (show them read-only); everything else may be changed by the admin. No photo is kept: show the name.
 */
public record PartnerAadhaarVerificationResponse(
        UUID verificationId,
        @Schema(description = "Locked.", example = "Ravi Kumar Patel") String fullName,
        @Schema(description = "Locked.", example = "1990-05-15") LocalDate dateOfBirth,
        @Schema(description = "The provider's gender mapped to MALE/FEMALE/OTHER; null when it could not be "
                + "mapped (the admin picks).", example = "MALE", nullable = true) PartnerGender gender,
        @Schema(description = "The gender exactly as the provider returned it.", example = "M", nullable = true)
        String genderAsProvided,
        @Schema(description = "UIDAI's \"care of\" text exactly as returned - the admin may clean it up.",
                example = "S/O: Ramesh Patel", nullable = true) String fatherName,
        @Schema(example = "12 MG Road, Navrangpura", nullable = true) String addressLine1,
        @Schema(nullable = true) String addressLine2,
        @Schema(example = "380009", nullable = true) String pincode,
        @Schema(example = "Gujarat", nullable = true) String stateName,
        @Schema(description = "Masterdata state id when stateName matched exactly, else null.", nullable = true)
        UUID stateId,
        @Schema(example = "Ahmedabad", nullable = true) String districtName,
        @Schema(description = "Masterdata city id when districtName matched a city of the state exactly, else null.",
                nullable = true) UUID cityId
) {
}
