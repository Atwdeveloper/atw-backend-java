package in.anytimework.atwbackend.partner.application;

import in.anytimework.atwbackend.partner.domain.PartnerGender;
import in.anytimework.atwbackend.partner.domain.PartnerStatus;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * The admin partner detail page: the partner plus every satellite in one response. Built by
 * {@link PartnerViewAssembler} - single-record paths only, never per list row.
 *
 * @param fatherName       null when not given
 * @param mobileVerified   true when an SMS OTP proved the current mobile number (Aadhaar e-KYC registration)
 * @param mobileVerifiedAt when that happened, or null
 * @param email            null when not given
 * @param bankDetail       null until the admin adds bank details
 * @param currentRule      the commission rule in effect today (never null for a partner registered through the API)
 * @param currentCompanyLinks how many companies the partner holds today
 * @param currentWorkerLinks  how many workers the partner holds today
 */
public record PartnerView(
        UUID id,
        String partnerCode,
        String fullName,
        LocalDate dateOfBirth,
        PartnerGender gender,
        String fatherName,
        String mobileNumber,
        boolean mobileVerified,
        Instant mobileVerifiedAt,
        String email,
        Integer workExperienceYears,
        PartnerStatus status,
        String statusReason,
        Instant approvedAt,
        PartnerKycView kyc,
        PartnerBankDetailView bankDetail,
        List<PartnerAddressView> addresses,
        PartnerCurrentRuleView currentRule,
        long currentCompanyLinks,
        long currentWorkerLinks,
        Instant createdAt,
        Instant updatedAt
) {
}
