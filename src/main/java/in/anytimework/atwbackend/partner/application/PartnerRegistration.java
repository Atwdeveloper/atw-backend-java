package in.anytimework.atwbackend.partner.application;

import in.anytimework.atwbackend.partner.domain.PartnerGender;

import java.time.Instant;
import java.time.LocalDate;

/**
 * Everything {@code PartnerService.register} needs to create one partner - the meeting point of the two ways
 * of adding a partner, so the duplicate checks, the default rule and the first history row are written once:
 * <ul>
 *   <li>manual ({@code PartnerService.create}): every value typed by the admin; {@code mobileVerifiedAt} and
 *       {@code aadhaarEkyc} are null;</li>
 *   <li>Aadhaar e-KYC ({@code PartnerIntakeService.register}): name, date of birth and Aadhaar number come from
 *       the verification, the mobile number from the verified SMS code.</li>
 * </ul>
 * Package-private: an internal hand-over between this module's services, not an API.
 *
 * @param mobileVerifiedAt when an SMS OTP proved the mobile number, or null
 * @param aadhaarEkyc      the e-KYC check that confirmed the Aadhaar number, or null
 * @param historyReason    the reason on the first status-history row (how the partner was registered)
 */
record PartnerRegistration(
        String fullName,
        LocalDate dateOfBirth,
        PartnerGender gender,
        String fatherName,
        String mobileNumber,
        Instant mobileVerifiedAt,
        String email,
        Integer workExperienceYears,
        String aadhaarNumber,
        String panNumber,
        AadhaarEkycProof aadhaarEkyc,
        PartnerAddressInput permanentAddress,
        PartnerAddressInput currentAddress,
        String historyReason
) {

    /** A live e-KYC check that confirmed the Aadhaar number: when, and the provider's reference for it. */
    record AadhaarEkycProof(Instant verifiedAt, String providerReference) {
    }
}
