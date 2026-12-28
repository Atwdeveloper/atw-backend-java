package in.anytimework.atwbackend.partner.domain;

/**
 * Life of one {@link PartnerAadhaarVerification}. Expiry is not a status: it is computed from
 * {@code expiresAt}, so no background job is needed to move rows along.
 *
 * <pre>
 * OTP_SENT ──correct OTP, 18+, usable name──► VERIFIED ──registration──► (consumed)
 *     └──3rd wrong OTP / under 18 / unusable name──► FAILED (final - send a new OTP)
 * </pre>
 */
public enum PartnerAadhaarVerificationStatus {
    OTP_SENT,
    VERIFIED,
    FAILED
}
