package in.anytimework.atwbackend.partner.application;

import java.util.UUID;

/** An SMS code was sent: the id to verify it with, and how long the code stays valid. Never contains the code. */
public record PartnerMobileOtpChallengeView(UUID otpId, int expiresInSeconds) {
}
