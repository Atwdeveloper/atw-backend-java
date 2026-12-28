package in.anytimework.atwbackend.partner.application;

import in.anytimework.atwbackend.partner.domain.PartnerGender;

import java.util.UUID;

/**
 * The last step of the Aadhaar e-KYC way of adding a partner. Deliberately has NO name, date of birth, mobile
 * number or Aadhaar number: the server takes them from the two proofs - the verified SMS code
 * ({@code mobileOtpId}) and the verified Aadhaar e-KYC ({@code aadhaarVerificationId}). That is what "locked"
 * means. Values arrive normalized by the API layer (email lowercase or null, PAN uppercase).
 */
public record RegisterPartnerFromEkycCommand(
        UUID mobileOtpId,
        UUID aadhaarVerificationId,
        PartnerGender gender,
        String fatherName,
        String email,
        Integer workExperienceYears,
        String panNumber,
        PartnerAddressInput permanentAddress,
        PartnerAddressInput currentAddress
) {
}
