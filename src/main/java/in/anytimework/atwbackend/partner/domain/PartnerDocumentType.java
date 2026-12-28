// S4-PARKED-NOTE: Partner documents (slice 4) - built on 2026-12-28 and parked the same day at the developer's
// S4-PARKED-NOTE: request. Every line of this file is commented out, so it is not compiled or tested.
// S4-PARKED-NOTE: To re-enable slice 4, follow docs/partner-module-guide.md section 7.
// S4-PARKED package in.anytimework.atwbackend.partner.domain;
// S4-PARKED
// S4-PARKED /**
// S4-PARKED  * The kinds of file an admin can keep for a partner (V95 {@code chk_partner_document_type}). Adding a value
// S4-PARKED  * needs a migration that widens that CHECK.
// S4-PARKED  */
// S4-PARKED public enum PartnerDocumentType {
// S4-PARKED
// S4-PARKED     /** PAN card - always needed before "Verify KYC". */
// S4-PARKED     PAN_CARD,
// S4-PARKED     /** Aadhaar front side - needed before "Verify KYC" unless a live e-KYC check already confirmed the Aadhaar. */
// S4-PARKED     AADHAAR_FRONT,
// S4-PARKED     /** Aadhaar back side - same rule as the front. */
// S4-PARKED     AADHAAR_BACK,
// S4-PARKED     /** Passbook first page or a cancelled cheque - needed before verifying the bank account by PASSBOOK. */
// S4-PARKED     BANK_PASSBOOK;
// S4-PARKED
// S4-PARKED     /** True for the three identity documents whose change resets the KYC verification. */
// S4-PARKED     public boolean isKycDocument() {
// S4-PARKED         return this != BANK_PASSBOOK;
// S4-PARKED     }
// S4-PARKED }
