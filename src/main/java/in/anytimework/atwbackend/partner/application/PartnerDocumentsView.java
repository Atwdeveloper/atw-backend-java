// S4-PARKED-NOTE: Partner documents (slice 4) - built on 2026-12-28 and parked the same day at the developer's
// S4-PARKED-NOTE: request. Every line of this file is commented out, so it is not compiled or tested.
// S4-PARKED-NOTE: To re-enable slice 4, follow docs/partner-module-guide.md section 7.
// S4-PARKED package in.anytimework.atwbackend.partner.application;
// S4-PARKED
// S4-PARKED import in.anytimework.atwbackend.partner.domain.PartnerDocumentType;
// S4-PARKED
// S4-PARKED import java.util.List;
// S4-PARKED import java.util.UUID;
// S4-PARKED
// S4-PARKED /**
// S4-PARKED  * Everything the documents screen needs in one answer: the files on record (in document-type order) and the
// S4-PARKED  * checklist of what is still missing.
// S4-PARKED  *
// S4-PARKED  * @param missingForKycVerification the documents "Verify KYC" still needs (empty = ready)
// S4-PARKED  * @param passbookUploaded          whether "Verify bank by PASSBOOK" is possible
// S4-PARKED  */
// S4-PARKED public record PartnerDocumentsView(
// S4-PARKED         UUID partnerId,
// S4-PARKED         List<PartnerDocumentView> documents,
// S4-PARKED         List<PartnerDocumentType> missingForKycVerification,
// S4-PARKED         boolean passbookUploaded
// S4-PARKED ) {
// S4-PARKED }
