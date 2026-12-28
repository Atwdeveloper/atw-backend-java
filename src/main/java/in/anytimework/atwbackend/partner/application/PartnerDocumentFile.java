// S4-PARKED-NOTE: Partner documents (slice 4) - built on 2026-12-28 and parked the same day at the developer's
// S4-PARKED-NOTE: request. Every line of this file is commented out, so it is not compiled or tested.
// S4-PARKED-NOTE: To re-enable slice 4, follow docs/partner-module-guide.md section 7.
// S4-PARKED package in.anytimework.atwbackend.partner.application;
// S4-PARKED
// S4-PARKED /**
// S4-PARKED  * A partner document's bytes, ready to send to the browser.
// S4-PARKED  *
// S4-PARKED  * @param fileName    built by the server (e.g. {@code PRT0000001-PAN_CARD.jpg}), never the uploader's own name
// S4-PARKED  * @param contentType one of the allowed types, already checked against the bytes at upload
// S4-PARKED  */
// S4-PARKED public record PartnerDocumentFile(String fileName, String contentType, byte[] content) {
// S4-PARKED }
