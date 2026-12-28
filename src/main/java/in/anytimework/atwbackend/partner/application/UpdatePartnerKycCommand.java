package in.anytimework.atwbackend.partner.application;

/** Replaces both identity numbers. Values arrive normalized (Aadhaar digits only, PAN uppercase). */
public record UpdatePartnerKycCommand(String aadhaarNumber, String panNumber) {
}
