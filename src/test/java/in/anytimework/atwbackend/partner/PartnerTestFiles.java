// S4-PARKED-NOTE: Partner documents (slice 4) - built on 2026-12-28 and parked the same day at the developer's
// S4-PARKED-NOTE: request. Every line of this file is commented out, so it is not compiled or tested.
// S4-PARKED-NOTE: To re-enable slice 4, follow docs/partner-module-guide.md section 7.
// S4-PARKED package in.anytimework.atwbackend.partner;
// S4-PARKED
// S4-PARKED import in.anytimework.atwbackend.partner.application.PartnerDocumentService;
// S4-PARKED import in.anytimework.atwbackend.partner.domain.PartnerDocumentType;
// S4-PARKED import org.springframework.mock.web.MockMultipartFile;
// S4-PARKED
// S4-PARKED import java.nio.charset.StandardCharsets;
// S4-PARKED import java.util.UUID;
// S4-PARKED
// S4-PARKED /**
// S4-PARKED  * Tiny but valid test files for the partner integration tests (their first bytes pass the upload's type check),
// S4-PARKED  * and the "upload the KYC documents" step that Verify KYC needs since slice 4. Tests using it import
// S4-PARKED  * {@code FileStorageTestConfig}, so nothing goes to Azurite.
// S4-PARKED  */
// S4-PARKED final class PartnerTestFiles {
// S4-PARKED
// S4-PARKED     static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0x00, 0x10, 0x4A, 0x46, 0x49, 0x46};
// S4-PARKED     static final byte[] PDF = "%PDF-1.7\n%partner integration test\n".getBytes(StandardCharsets.US_ASCII);
// S4-PARKED
// S4-PARKED     private PartnerTestFiles() {
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     /** PAN card and both Aadhaar sides - enough for Verify KYC on any partner. */
// S4-PARKED     static void uploadKycDocuments(PartnerDocumentService documents, UUID partnerId) {
// S4-PARKED         for (PartnerDocumentType type : new PartnerDocumentType[] {PartnerDocumentType.PAN_CARD,
// S4-PARKED                 PartnerDocumentType.AADHAAR_FRONT, PartnerDocumentType.AADHAAR_BACK}) {
// S4-PARKED             documents.upload(partnerId, type, type.name().toLowerCase() + ".jpg", "image/jpeg", JPEG);
// S4-PARKED         }
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     static MockMultipartFile jpegPart(String fileName) {
// S4-PARKED         return new MockMultipartFile("file", fileName, "image/jpeg", JPEG);
// S4-PARKED     }
// S4-PARKED }
