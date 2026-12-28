package in.anytimework.atwbackend.partner.application;

import in.anytimework.atwbackend.partner.domain.Partner;
import in.anytimework.atwbackend.partner.domain.PartnerGender;

import java.time.LocalDate;

/**
 * Builds test partners for the unit tests of this package. Most tests do not care about date of birth or gender
 * (both required since slice 2b), so this fills in an adult date of birth and a gender.
 */
final class PartnerTestData {

    /** An adult on every test clock used in this package (2026). */
    static final LocalDate ADULT_DATE_OF_BIRTH = LocalDate.of(1990, 5, 15);

    private PartnerTestData() {
    }

    static Partner partner(String partnerCode, String fullName, String mobileNumber, String email,
                           Integer workExperienceYears) {
        return new Partner(partnerCode, fullName, ADULT_DATE_OF_BIRTH, PartnerGender.MALE, null, mobileNumber, email,
                workExperienceYears);
    }

    /** A partner with this id, moved into {@code status} through the real lifecycle (ACTIVE first where needed). */
    static Partner partnerIn(java.util.UUID id, in.anytimework.atwbackend.partner.domain.PartnerStatus status,
                             String mobileNumber, String email, java.time.Instant now) {
        Partner partner = partner("PRT" + Math.abs(id.hashCode() % 10_000_000), "Partner " + id, mobileNumber, email, 3);
        org.springframework.test.util.ReflectionTestUtils.setField(partner, "id", id);
        switch (status) {
            case PENDING_APPROVAL -> { }
            case REJECTED -> partner.changeStatus(status, "r", now);
            case ACTIVE -> partner.changeStatus(status, null, now);
            case SUSPENDED, TERMINATED -> {
                partner.changeStatus(in.anytimework.atwbackend.partner.domain.PartnerStatus.ACTIVE, null, now);
                partner.changeStatus(status, "s", now);
            }
        }
        return partner;
    }

    /** Gives a freshly built entity an id, the way saving it would. */
    static <T extends in.anytimework.atwbackend.shared.persistence.BaseEntity> T withId(T entity) {
        if (entity.getId() == null) {
            org.springframework.test.util.ReflectionTestUtils.setField(entity, "id", java.util.UUID.randomUUID());
        }
        return entity;
    }
}
