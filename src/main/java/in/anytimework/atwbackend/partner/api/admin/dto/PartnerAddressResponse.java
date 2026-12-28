package in.anytimework.atwbackend.partner.api.admin.dto;

import in.anytimework.atwbackend.partner.domain.PartnerAddressType;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.UUID;

public record PartnerAddressResponse(
        UUID id,
        @Schema(example = "PERMANENT") PartnerAddressType addressType,
        @Schema(example = "Flat 12, Shanti Apartments") String line1,
        @Schema(nullable = true) String line2,
        @Schema(description = "State id (masterdata).") UUID stateId,
        @Schema(description = "City id (masterdata).") UUID cityId,
        @Schema(example = "380015") String pincode
) {
}
