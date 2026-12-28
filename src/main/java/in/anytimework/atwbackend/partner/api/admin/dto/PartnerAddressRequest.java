package in.anytimework.atwbackend.partner.api.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.UUID;

/** A complete address. The city must belong to the state (checked by the service: 400 otherwise). */
public record PartnerAddressRequest(
        @Schema(example = "Flat 12, Shanti Apartments") @NotBlank @Size(max = 255) String line1,
        @Schema(example = "Near City Mall, Ring Road", nullable = true) @Size(max = 255) String line2,
        @Schema(description = "State id (masterdata).") @NotNull UUID stateId,
        @Schema(description = "City id (masterdata); must be a city of stateId.") @NotNull UUID cityId,
        @Schema(description = "6-digit PIN code.", example = "380015")
        @NotBlank @Pattern(regexp = "^[0-9]{6}$", message = "must be a 6-digit PIN code") String pincode
) {
    public PartnerAddressRequest {
        pincode = pincode == null ? null : pincode.strip();
    }
}
