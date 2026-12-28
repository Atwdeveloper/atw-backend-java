package in.anytimework.atwbackend.partner.application;

import in.anytimework.atwbackend.partner.domain.PartnerStatus;

import java.time.Instant;
import java.util.UUID;

/** One row of the admin partner list - no KYC numbers or bank details, so nothing here needs decrypting. */
public record PartnerSummaryView(
        UUID id,
        String partnerCode,
        String fullName,
        String mobileNumber,
        String email,
        Integer workExperienceYears,
        PartnerStatus status,
        boolean kycVerified,
        long currentCompanyLinks,
        long currentWorkerLinks,
        Instant createdAt
) {
}
