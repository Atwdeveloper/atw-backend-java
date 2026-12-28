package in.anytimework.atwbackend.partner.application;

/** Creates or replaces the partner's payout bank account. Values arrive normalized (IFSC uppercase). */
public record UpdatePartnerBankDetailCommand(String accountHolderName, String bankName, String accountNumber,
                                             String ifscCode) {
}
