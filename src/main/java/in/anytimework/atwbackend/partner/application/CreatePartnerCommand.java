package in.anytimework.atwbackend.partner.application;

import in.anytimework.atwbackend.partner.domain.PartnerGender;

import java.time.LocalDate;

/**
 * Registers a partner manually (the admin types everything - the other way is Aadhaar e-KYC, see
 * {@link RegisterPartnerFromEkycCommand}). Aadhaar and PAN are mandatory from day one (spec 12.1), as are the
 * date of birth (18+) and gender; father's name, email and both addresses are optional. Values arrive already
 * normalized by the API layer (email lowercase or null, PAN uppercase, no surrounding spaces).
 */
public record CreatePartnerCommand(
        String fullName,
        LocalDate dateOfBirth,
        PartnerGender gender,
        String fatherName,
        String mobileNumber,
        String email,
        Integer workExperienceYears,
        String aadhaarNumber,
        String panNumber,
        PartnerAddressInput permanentAddress,
        PartnerAddressInput currentAddress
) {
}
