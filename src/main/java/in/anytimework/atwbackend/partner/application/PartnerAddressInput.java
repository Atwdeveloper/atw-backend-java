package in.anytimework.atwbackend.partner.application;

import java.util.UUID;

/** One complete address as the admin entered it (all of line1/state/city/pincode present - the API validates that). */
public record PartnerAddressInput(String line1, String line2, UUID stateId, UUID cityId, String pincode) {
}
