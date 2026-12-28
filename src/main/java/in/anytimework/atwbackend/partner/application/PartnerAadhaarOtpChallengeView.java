package in.anytimework.atwbackend.partner.application;

import java.util.UUID;

/** An Aadhaar OTP was sent by the e-KYC provider: the id to verify it with, and how long it stays valid. */
public record PartnerAadhaarOtpChallengeView(UUID verificationId, int expiresInSeconds) {
}
