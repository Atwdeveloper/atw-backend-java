package in.anytimework.atwbackend.partner.application;

import in.anytimework.atwbackend.shared.kernel.ActorRef;

import java.time.Instant;

/**
 * A partner's KYC. {@code aadhaarNumber}/{@code panNumber} are masked (last 4 visible) unless the caller holds
 * {@code partner.view_sensitive}.
 *
 * @param verified              an admin pressed "Verify KYC" (approval needs this)
 * @param verifiedBy            that admin; null while unverified
 * @param aadhaarVerifiedByEkyc the Aadhaar number (with the name and date of birth) was confirmed by a live
 *                              Aadhaar e-KYC check at registration - a help for the admin, not a replacement
 *                              for "Verify KYC"
 * @param aadhaarEkycVerifiedAt when that check happened, or null
 * @param aadhaarEkycReference  the e-KYC provider's reference for that check, or null
 */
public record PartnerKycView(
        String aadhaarNumber,
        String panNumber,
        boolean verified,
        Instant verifiedAt,
        ActorRef verifiedBy,
        boolean aadhaarVerifiedByEkyc,
        Instant aadhaarEkycVerifiedAt,
        String aadhaarEkycReference
) {
}
