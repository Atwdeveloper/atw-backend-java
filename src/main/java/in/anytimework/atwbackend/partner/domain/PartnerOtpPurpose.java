package in.anytimework.atwbackend.partner.domain;

/**
 * What a {@link PartnerMobileOtp} was sent for. A code sent for one purpose can never be used for another.
 *
 * <ul>
 *   <li>{@link #INTAKE} - an admin registering a partner through Aadhaar e-KYC proves the mobile number.</li>
 * </ul>
 * Slice 5 (partner portal login with mobile number + SMS OTP) will add {@code LOGIN} - together with a
 * migration that widens the {@code chk_partner_mobile_otp_purpose} CHECK constraint.
 */
public enum PartnerOtpPurpose {
    INTAKE
}
