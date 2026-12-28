// S4-PARKED-NOTE: Partner documents (slice 4) - built on 2026-12-28 and parked the same day at the developer's
// S4-PARKED-NOTE: request. Every line of this file is commented out, so it is not compiled or tested.
// S4-PARKED-NOTE: To re-enable slice 4, follow docs/partner-module-guide.md section 7.
// S4-PARKED package in.anytimework.atwbackend.partner.application;
// S4-PARKED
// S4-PARKED import in.anytimework.atwbackend.partner.domain.PartnerDocumentType;
// S4-PARKED import in.anytimework.atwbackend.shared.exception.ValidationException;
// S4-PARKED import org.junit.jupiter.api.Test;
// S4-PARKED import org.junit.jupiter.params.ParameterizedTest;
// S4-PARKED import org.junit.jupiter.params.provider.ValueSource;
// S4-PARKED
// S4-PARKED import java.nio.charset.StandardCharsets;
// S4-PARKED import java.util.Arrays;
// S4-PARKED import java.util.List;
// S4-PARKED import java.util.Set;
// S4-PARKED
// S4-PARKED import static org.assertj.core.api.Assertions.assertThat;
// S4-PARKED import static org.assertj.core.api.Assertions.assertThatThrownBy;
// S4-PARKED
// S4-PARKED /** Unit tests for {@link PartnerDocumentRules}: the file checks and the "what does Verify KYC need" rule. */
// S4-PARKED class PartnerDocumentRulesTest {
// S4-PARKED
// S4-PARKED     static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0x00, 0x10, 0x4A, 0x46};
// S4-PARKED     static final byte[] PNG = {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};
// S4-PARKED     static final byte[] WEBP = {0x52, 0x49, 0x46, 0x46, 0x24, 0x00, 0x00, 0x00, 0x57, 0x45, 0x42, 0x50, 0x56, 0x50};
// S4-PARKED     static final byte[] PDF = "%PDF-1.7\n%test document\n".getBytes(StandardCharsets.US_ASCII);
// S4-PARKED
// S4-PARKED     // ---- checkFile ----------------------------------------------------------------------------------------
// S4-PARKED
// S4-PARKED     @Test
// S4-PARKED     void realFilesOfEachAllowedType_areAccepted() {
// S4-PARKED         assertThat(PartnerDocumentRules.checkFile("image/jpeg", JPEG)).isEqualTo("image/jpeg");
// S4-PARKED         assertThat(PartnerDocumentRules.checkFile("image/png", PNG)).isEqualTo("image/png");
// S4-PARKED         assertThat(PartnerDocumentRules.checkFile("image/webp", WEBP)).isEqualTo("image/webp");
// S4-PARKED         assertThat(PartnerDocumentRules.checkFile("application/pdf", PDF)).isEqualTo("application/pdf");
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     @Test
// S4-PARKED     void contentType_isStoredInItsNormalForm() {
// S4-PARKED         assertThat(PartnerDocumentRules.checkFile(" IMAGE/JPEG ; charset=binary", JPEG)).isEqualTo("image/jpeg");
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     @Test
// S4-PARKED     void emptyFile_isRefused() {
// S4-PARKED         assertThatThrownBy(() -> PartnerDocumentRules.checkFile("image/png", new byte[0]))
// S4-PARKED                 .isInstanceOf(ValidationException.class).hasMessage("File content must not be empty");
// S4-PARKED         assertThatThrownBy(() -> PartnerDocumentRules.checkFile("image/png", null))
// S4-PARKED                 .isInstanceOf(ValidationException.class);
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     @Test
// S4-PARKED     void fileOver5Mb_isRefused_andExactly5Mb_isAccepted() {
// S4-PARKED         byte[] exactly5Mb = Arrays.copyOf(PDF, (int) PartnerDocumentRules.MAX_FILE_BYTES);
// S4-PARKED         byte[] over5Mb = Arrays.copyOf(PDF, (int) PartnerDocumentRules.MAX_FILE_BYTES + 1);
// S4-PARKED
// S4-PARKED         assertThat(PartnerDocumentRules.checkFile("application/pdf", exactly5Mb)).isEqualTo("application/pdf");
// S4-PARKED         assertThatThrownBy(() -> PartnerDocumentRules.checkFile("application/pdf", over5Mb))
// S4-PARKED                 .isInstanceOf(ValidationException.class).hasMessageContaining("5 MB");
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     @ParameterizedTest
// S4-PARKED     @ValueSource(strings = {"image/gif", "image/jpg", "image/svg+xml", "text/html", "application/octet-stream", " "})
// S4-PARKED     void typesOutsideTheAllowList_areRefused(String contentType) {
// S4-PARKED         assertThatThrownBy(() -> PartnerDocumentRules.checkFile(contentType, JPEG))
// S4-PARKED                 .isInstanceOf(ValidationException.class).hasMessageContaining("Unsupported file type");
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     @Test
// S4-PARKED     void missingContentType_isRefused() {
// S4-PARKED         assertThatThrownBy(() -> PartnerDocumentRules.checkFile(null, JPEG))
// S4-PARKED                 .isInstanceOf(ValidationException.class).hasMessageContaining("Unsupported file type");
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     /** E.g. an HTML page renamed to pan.png - it must never be stored and later served as an image. */
// S4-PARKED     @Test
// S4-PARKED     void bytesThatDoNotMatchTheDeclaredType_areRefused() {
// S4-PARKED         byte[] html = "<html><script>alert(1)</script></html>".getBytes(StandardCharsets.US_ASCII);
// S4-PARKED
// S4-PARKED         assertThatThrownBy(() -> PartnerDocumentRules.checkFile("image/png", html))
// S4-PARKED                 .isInstanceOf(ValidationException.class).hasMessageContaining("does not match");
// S4-PARKED         assertThatThrownBy(() -> PartnerDocumentRules.checkFile("image/png", JPEG))
// S4-PARKED                 .isInstanceOf(ValidationException.class).hasMessageContaining("does not match");
// S4-PARKED         assertThatThrownBy(() -> PartnerDocumentRules.checkFile("application/pdf", html))
// S4-PARKED                 .isInstanceOf(ValidationException.class).hasMessageContaining("application/pdf");
// S4-PARKED         assertThatThrownBy(() -> PartnerDocumentRules.checkFile("application/pdf", new byte[] {0x25, 0x50}))
// S4-PARKED                 .isInstanceOf(ValidationException.class);
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     // ---- file names ---------------------------------------------------------------------------------------
// S4-PARKED
// S4-PARKED     @Test
// S4-PARKED     void displayFileName_dropsFolderParts_andControlCharacters() {
// S4-PARKED         assertThat(PartnerDocumentRules.displayFileName("C:\\fakepath\\pan card.jpg", PartnerDocumentType.PAN_CARD,
// S4-PARKED                 "image/jpeg")).isEqualTo("pan card.jpg");
// S4-PARKED         assertThat(PartnerDocumentRules.displayFileName("../../etc/pan.pdf", PartnerDocumentType.PAN_CARD,
// S4-PARKED                 "application/pdf")).isEqualTo("pan.pdf");
// S4-PARKED         assertThat(PartnerDocumentRules.displayFileName("pa\u0000n\n.png", PartnerDocumentType.PAN_CARD,
// S4-PARKED                 "image/png")).isEqualTo("pan.png");
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     @Test
// S4-PARKED     void displayFileName_missingName_isBuiltFromTheType_andALongName_keepsItsEnd() {
// S4-PARKED         assertThat(PartnerDocumentRules.displayFileName(null, PartnerDocumentType.BANK_PASSBOOK, "application/pdf"))
// S4-PARKED                 .isEqualTo("bank_passbook.pdf");
// S4-PARKED         assertThat(PartnerDocumentRules.displayFileName("   ", PartnerDocumentType.AADHAAR_FRONT, "image/webp"))
// S4-PARKED                 .isEqualTo("aadhaar_front.webp");
// S4-PARKED         String longName = "x".repeat(150) + ".jpg";
// S4-PARKED         String kept = PartnerDocumentRules.displayFileName(longName, PartnerDocumentType.PAN_CARD, "image/jpeg");
// S4-PARKED         assertThat(kept).hasSize(100).endsWith(".jpg");
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     @Test
// S4-PARKED     void downloadFileName_isBuiltByTheServer() {
// S4-PARKED         assertThat(PartnerDocumentRules.downloadFileName("PRT0000001", PartnerDocumentType.PAN_CARD, "image/jpeg"))
// S4-PARKED                 .isEqualTo("PRT0000001-PAN_CARD.jpg");
// S4-PARKED         assertThat(PartnerDocumentRules.downloadFileName("PRT0000001", PartnerDocumentType.BANK_PASSBOOK,
// S4-PARKED                 "application/pdf")).isEqualTo("PRT0000001-BANK_PASSBOOK.pdf");
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     // ---- what Verify KYC needs ----------------------------------------------------------------------------
// S4-PARKED
// S4-PARKED     @Test
// S4-PARKED     void manualPartner_needsPanAndBothAadhaarSides_inAFixedOrder() {
// S4-PARKED         assertThat(PartnerDocumentRules.missingForKyc(List.of(), false)).containsExactly(
// S4-PARKED                 PartnerDocumentType.PAN_CARD, PartnerDocumentType.AADHAAR_FRONT, PartnerDocumentType.AADHAAR_BACK);
// S4-PARKED         assertThat(PartnerDocumentRules.missingForKyc(Set.of(PartnerDocumentType.AADHAAR_BACK,
// S4-PARKED                 PartnerDocumentType.BANK_PASSBOOK), false))
// S4-PARKED                 .containsExactly(PartnerDocumentType.PAN_CARD, PartnerDocumentType.AADHAAR_FRONT);
// S4-PARKED         assertThat(PartnerDocumentRules.missingForKyc(List.of(PartnerDocumentType.PAN_CARD,
// S4-PARKED                 PartnerDocumentType.AADHAAR_FRONT, PartnerDocumentType.AADHAAR_BACK), false)).isEmpty();
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     @Test
// S4-PARKED     void ekycPartner_needsOnlyThePanCard() {
// S4-PARKED         assertThat(PartnerDocumentRules.missingForKyc(List.of(), true)).containsExactly(PartnerDocumentType.PAN_CARD);
// S4-PARKED         assertThat(PartnerDocumentRules.missingForKyc(List.of(PartnerDocumentType.PAN_CARD), true)).isEmpty();
// S4-PARKED     }
// S4-PARKED }
