package in.anytimework.atwbackend.partner.domain;

/**
 * How a partner's bank account was verified (spec 12.1 allows both).
 *
 * <ul>
 *   <li>{@link #PENNY_DROP} - the system really ran the check through the bank-verification provider
 *       ({@code BankVerificationPort}, the same one worker bank verification uses). The provider's reference
 *       is kept in {@code verification_ref}.</li>
 *   <li>{@link #PASSBOOK} - an admin checked the passbook/cancelled cheque by eye. From slice 4 the passbook
 *       image must be uploaded first.</li>
 * </ul>
 */
public enum PartnerBankVerificationMethod {
    PENNY_DROP,
    PASSBOOK
}
