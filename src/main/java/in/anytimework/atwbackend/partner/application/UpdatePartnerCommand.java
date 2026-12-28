package in.anytimework.atwbackend.partner.application;

import in.anytimework.atwbackend.partner.domain.PartnerGender;

import java.time.LocalDate;

/**
 * Full replace of the partner's own profile fields (email and father's name may be null). KYC, bank details
 * and addresses have their own endpoints.
 */
public record UpdatePartnerCommand(
        String fullName,
        LocalDate dateOfBirth,
        PartnerGender gender,
        String fatherName,
        String mobileNumber,
        String email,
        Integer workExperienceYears
) {
}
