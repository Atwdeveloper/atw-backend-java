package in.anytimework.atwbackend.partner.application;

import in.anytimework.atwbackend.partner.domain.PartnerAddressType;

import java.util.UUID;

/** A partner address. State/city are ids, resolved to names by the client from the masterdata endpoints (same as company addresses). */
public record PartnerAddressView(
        UUID id,
        PartnerAddressType addressType,
        String line1,
        String line2,
        UUID stateId,
        UUID cityId,
        String pincode
) {
}
