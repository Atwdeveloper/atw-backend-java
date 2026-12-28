// S4-PARKED-NOTE: Partner documents (slice 4) - built on 2026-12-28 and parked the same day at the developer's
// S4-PARKED-NOTE: request. Every line of this file is commented out, so it is not compiled or tested.
// S4-PARKED-NOTE: To re-enable slice 4, follow docs/partner-module-guide.md section 7.
// S4-PARKED package in.anytimework.atwbackend.partner.application;
// S4-PARKED
// S4-PARKED import in.anytimework.atwbackend.partner.domain.PartnerDocumentType;
// S4-PARKED import in.anytimework.atwbackend.shared.kernel.ActorRef;
// S4-PARKED
// S4-PARKED import java.time.Instant;
// S4-PARKED
// S4-PARKED /** One uploaded partner document (its metadata only - never the file itself). */
// S4-PARKED public record PartnerDocumentView(
// S4-PARKED         PartnerDocumentType documentType,
// S4-PARKED         String fileName,
// S4-PARKED         String contentType,
// S4-PARKED         Long sizeBytes,
// S4-PARKED         ActorRef uploadedBy,
// S4-PARKED         Instant uploadedAt
// S4-PARKED ) {
// S4-PARKED }
