package in.anytimework.atwbackend.partner.application;

import in.anytimework.atwbackend.partner.domain.Partner;
import in.anytimework.atwbackend.partner.domain.PartnerAddress;
import in.anytimework.atwbackend.partner.domain.PartnerKyc;
import in.anytimework.atwbackend.partner.domain.PartnerStatus;
import jakarta.persistence.criteria.Subquery;
import org.springframework.data.jpa.domain.Specification;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * One {@link Specification} per list filter - same pattern as {@code CompanySpecifications}. Filters on a
 * satellite table (KYC, addresses) use a subquery, because those entities hold a plain {@code partnerId} column
 * instead of a JPA association. Combined by {@code PartnerService} via {@code Specifications.allOf}.
 */
final class PartnerSpecifications {

    private PartnerSpecifications() {
    }

    static Specification<Partner> hasStatus(Set<PartnerStatus> statuses) {
        return (root, query, cb) -> root.get("status").in(statuses);
    }

    /** Case-insensitive "contains" over name, partner code, mobile number and email. */
    static Specification<Partner> matchesSearch(String term) {
        String pattern = "%" + term.trim().toLowerCase(Locale.ROOT) + "%";
        return (root, query, cb) -> cb.or(
                cb.like(cb.lower(root.get("fullName")), pattern),
                cb.like(cb.lower(root.get("partnerCode")), pattern),
                cb.like(root.get("mobileNumber"), pattern),
                cb.like(root.get("email"), pattern)
        );
    }

    /**
     * {@code true} = KYC verified, {@code false} = not verified. Every partner has exactly one KYC row (created
     * with the partner), so both cases are a simple {@code id IN (subquery)} - no {@code NOT IN}, which behaves
     * surprisingly with NULLs.
     */
    static Specification<Partner> isKycVerified(boolean verified) {
        return (root, query, cb) -> {
            Subquery<UUID> subquery = query.subquery(UUID.class);
            var kyc = subquery.from(PartnerKyc.class);
            subquery.select(kyc.get("partnerId"))
                    .where(verified ? cb.isNotNull(kyc.get("verifiedAt")) : cb.isNull(kyc.get("verifiedAt")));
            return root.get("id").in(subquery);
        };
    }

    /**
     * Whole calendar days in {@code zone} (the application's business zone, IST): {@code from} is inclusive
     * from midnight, {@code to} includes that entire day. Either bound may be null on its own.
     */
    static Specification<Partner> createdBetween(LocalDate from, LocalDate to, ZoneId zone) {
        Instant fromInstant = from != null ? from.atStartOfDay(zone).toInstant() : null;
        Instant toInstant = to != null ? to.plusDays(1).atStartOfDay(zone).toInstant() : null;
        return (root, query, cb) -> {
            if (fromInstant != null && toInstant != null) {
                return cb.and(cb.greaterThanOrEqualTo(root.get("createdAt"), fromInstant),
                        cb.lessThan(root.get("createdAt"), toInstant));
            }
            return fromInstant != null
                    ? cb.greaterThanOrEqualTo(root.get("createdAt"), fromInstant)
                    : cb.lessThan(root.get("createdAt"), toInstant);
        };
    }

    /** Partners with an address of EITHER type in any of the given states. */
    static Specification<Partner> hasState(Set<UUID> stateIds) {
        return (root, query, cb) -> {
            Subquery<UUID> subquery = query.subquery(UUID.class);
            var address = subquery.from(PartnerAddress.class);
            subquery.select(address.get("partnerId")).where(address.get("address").get("stateId").in(stateIds));
            return root.get("id").in(subquery);
        };
    }

    /** City counterpart of {@link #hasState}. */
    static Specification<Partner> hasCity(Set<UUID> cityIds) {
        return (root, query, cb) -> {
            Subquery<UUID> subquery = query.subquery(UUID.class);
            var address = subquery.from(PartnerAddress.class);
            subquery.select(address.get("partnerId")).where(address.get("address").get("cityId").in(cityIds));
            return root.get("id").in(subquery);
        };
    }
}
