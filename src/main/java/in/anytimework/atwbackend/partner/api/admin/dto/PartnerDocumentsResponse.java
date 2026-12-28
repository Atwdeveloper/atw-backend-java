// S4-PARKED-NOTE: Partner documents (slice 4) - built on 2026-12-28 and parked the same day at the developer's
// S4-PARKED-NOTE: request. Every line of this file is commented out, so it is not compiled or tested.
// S4-PARKED-NOTE: To re-enable slice 4, follow docs/partner-module-guide.md section 7.
// S4-PARKED package in.anytimework.atwbackend.partner.api.admin.dto;
// S4-PARKED
// S4-PARKED import in.anytimework.atwbackend.partner.domain.PartnerDocumentType;
// S4-PARKED import io.swagger.v3.oas.annotations.media.Schema;
// S4-PARKED
// S4-PARKED import java.util.List;
// S4-PARKED import java.util.UUID;
// S4-PARKED
// S4-PARKED /** A partner's documents plus the checklist - returned by list, upload and remove, so the screen refreshes at once. */
// S4-PARKED public record PartnerDocumentsResponse(
// S4-PARKED         UUID partnerId,
// S4-PARKED         @Schema(description = "The files on record, one per type at most, in type order.")
// S4-PARKED         List<PartnerDocumentResponse> documents,
// S4-PARKED         @Schema(description = "What \"Verify KYC\" still needs; empty = ready. PAN_CARD always; AADHAAR_FRONT and "
// S4-PARKED                 + "AADHAAR_BACK only when the Aadhaar was not confirmed by e-KYC.",
// S4-PARKED                 example = "[\"AADHAAR_FRONT\", \"AADHAAR_BACK\"]")
// S4-PARKED         List<PartnerDocumentType> missingForKycVerification,
// S4-PARKED         @Schema(description = "Whether the bank account can be verified by PASSBOOK.", example = "false")
// S4-PARKED         boolean passbookUploaded
// S4-PARKED ) {
// S4-PARKED }
