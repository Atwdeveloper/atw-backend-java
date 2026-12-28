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
}
