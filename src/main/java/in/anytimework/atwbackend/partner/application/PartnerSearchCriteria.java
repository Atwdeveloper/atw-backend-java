package in.anytimework.atwbackend.partner.application;

import in.anytimework.atwbackend.partner.domain.PartnerStatus;

import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;

/**
 * Filters for the admin partner list and export. Every field is optional; a non-empty set matches ANY of its
 * values, and all given fields are ANDed together.
 *
 * @param search      case-insensitive substring of name, partner code, mobile number or email
 * @param kycVerified true = KYC verified only, false = not verified only, null = both
 * @param stateId     partners with an address (either type) in any of these states
 * @param cityId      partners with an address (either type) in any of these cities
 */
public record PartnerSearchCriteria(
        Set<PartnerStatus> status,
        String search,
        Boolean kycVerified,
        LocalDate createdFrom,
        LocalDate createdTo,
        Set<UUID> stateId,
        Set<UUID> cityId
) {
}
