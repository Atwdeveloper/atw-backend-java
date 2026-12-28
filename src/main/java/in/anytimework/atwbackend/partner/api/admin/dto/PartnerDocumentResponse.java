// S4-PARKED-NOTE: Partner documents (slice 4) - built on 2026-12-28 and parked the same day at the developer's
// S4-PARKED-NOTE: request. Every line of this file is commented out, so it is not compiled or tested.
// S4-PARKED-NOTE: To re-enable slice 4, follow docs/partner-module-guide.md section 7.
// S4-PARKED package in.anytimework.atwbackend.partner.api.admin.dto;
// S4-PARKED
// S4-PARKED import in.anytimework.atwbackend.partner.domain.PartnerDocumentType;
// S4-PARKED import in.anytimework.atwbackend.shared.kernel.ActorRef;
// S4-PARKED import io.swagger.v3.oas.annotations.media.Schema;
// S4-PARKED
// S4-PARKED import java.time.Instant;
// S4-PARKED
// S4-PARKED /** One uploaded partner document - metadata only. The file itself needs partner.view_sensitive (Open endpoint). */
// S4-PARKED public record PartnerDocumentResponse(
// S4-PARKED         @Schema(example = "PAN_CARD") PartnerDocumentType documentType,
// S4-PARKED         @Schema(description = "The uploader's file name (display only).", example = "pan-card.jpg") String fileName,
// S4-PARKED         @Schema(example = "image/jpeg") String contentType,
// S4-PARKED         @Schema(example = "245120") Long sizeBytes,
// S4-PARKED         ActorRef uploadedBy,
// S4-PARKED         Instant uploadedAt
// S4-PARKED ) {
// S4-PARKED }
