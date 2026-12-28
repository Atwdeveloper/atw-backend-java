// S4-PARKED-NOTE: Partner documents (slice 4) - built on 2026-12-28 and parked the same day at the developer's
// S4-PARKED-NOTE: request. Every line of this file is commented out, so it is not compiled or tested.
// S4-PARKED-NOTE: To re-enable slice 4, follow docs/partner-module-guide.md section 7.
// S4-PARKED package in.anytimework.atwbackend.partner.application;
// S4-PARKED
// S4-PARKED import in.anytimework.atwbackend.partner.domain.PartnerDocumentType;
// S4-PARKED import in.anytimework.atwbackend.shared.exception.ValidationException;
// S4-PARKED import in.anytimework.atwbackend.shared.security.ImageMagicBytes;
// S4-PARKED
// S4-PARKED import java.util.Collection;
// S4-PARKED import java.util.List;
// S4-PARKED import java.util.Locale;
// S4-PARKED import java.util.Map;
// S4-PARKED import java.util.Set;
// S4-PARKED
// S4-PARKED /**
// S4-PARKED  * The slice-4 document rules in one place, so the upload, "Verify KYC" and the document checklist can never
// S4-PARKED  * disagree about them.
// S4-PARKED  *
// S4-PARKED  * <ul>
// S4-PARKED  *   <li><b>Files:</b> PDF, JPEG, PNG or WEBP, at most 5 MB, and the file's first bytes must match its declared
// S4-PARKED  *       type (an HTML page renamed to {@code .png} is refused).</li>
// S4-PARKED  *   <li><b>Verify KYC</b> needs the PAN card, and both Aadhaar sides unless a live Aadhaar e-KYC check already
// S4-PARKED  *       confirmed the Aadhaar (developer's decision, 2026-12-28 - fewer Aadhaar copies stored, same choice the
// S4-PARKED  *       worker module made in V24).</li>
// S4-PARKED  * </ul>
// S4-PARKED  */
// S4-PARKED final class PartnerDocumentRules {
// S4-PARKED
// S4-PARKED     static final long MAX_FILE_BYTES = 5L * 1024 * 1024;
// S4-PARKED
// S4-PARKED     /** Allowed MIME type -> the file extension used for the download file name. */
// S4-PARKED     static final Map<String, String> EXTENSION_BY_CONTENT_TYPE = Map.of(
// S4-PARKED             "application/pdf", ".pdf",
// S4-PARKED             "image/jpeg", ".jpg",
// S4-PARKED             "image/png", ".png",
// S4-PARKED             "image/webp", ".webp");
// S4-PARKED
// S4-PARKED     private static final List<PartnerDocumentType> KYC_WITH_AADHAAR_IMAGES =
// S4-PARKED             List.of(PartnerDocumentType.PAN_CARD, PartnerDocumentType.AADHAAR_FRONT, PartnerDocumentType.AADHAAR_BACK);
// S4-PARKED     private static final List<PartnerDocumentType> KYC_AFTER_EKYC = List.of(PartnerDocumentType.PAN_CARD);
// S4-PARKED
// S4-PARKED     /** Every PDF starts with "%PDF-". The shared image check deliberately skips PDFs, so it is checked here. */
// S4-PARKED     private static final byte[] PDF_MAGIC = {0x25, 0x50, 0x44, 0x46, 0x2D};
// S4-PARKED     private static final int MAX_FILENAME_LENGTH = 100;
// S4-PARKED
// S4-PARKED     private PartnerDocumentRules() {
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     /** The documents "Verify KYC" needs, in a fixed order. */
// S4-PARKED     static List<PartnerDocumentType> requiredForKyc(boolean aadhaarVerifiedByEkyc) {
// S4-PARKED         return aadhaarVerifiedByEkyc ? KYC_AFTER_EKYC : KYC_WITH_AADHAAR_IMAGES;
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     /** The required KYC documents not yet uploaded, in a fixed order (empty = ready to verify). */
// S4-PARKED     static List<PartnerDocumentType> missingForKyc(Collection<PartnerDocumentType> uploaded,
// S4-PARKED                                                    boolean aadhaarVerifiedByEkyc) {
// S4-PARKED         Set<PartnerDocumentType> present = Set.copyOf(uploaded);
// S4-PARKED         return requiredForKyc(aadhaarVerifiedByEkyc).stream().filter(type -> !present.contains(type)).toList();
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     /**
// S4-PARKED      * Checks an uploaded file before anything is stored.
// S4-PARKED      *
// S4-PARKED      * @return the content type in its normal form (lower case, without parameters), which is what gets stored
// S4-PARKED      * @throws ValidationException (400) empty, over 5 MB, not an allowed type, or bytes that do not match the type
// S4-PARKED      */
// S4-PARKED     static String checkFile(String declaredContentType, byte[] content) {
// S4-PARKED         if (content == null || content.length == 0) {
// S4-PARKED             throw new ValidationException("File content must not be empty");
// S4-PARKED         }
// S4-PARKED         if (content.length > MAX_FILE_BYTES) {
// S4-PARKED             throw new ValidationException("File exceeds the maximum allowed size of " + MAX_FILE_BYTES + " bytes (5 MB)");
// S4-PARKED         }
// S4-PARKED         String contentType = normalize(declaredContentType);
// S4-PARKED         if (contentType == null || !EXTENSION_BY_CONTENT_TYPE.containsKey(contentType)) {
// S4-PARKED             throw new ValidationException("Unsupported file type: " + declaredContentType
// S4-PARKED                     + " (allowed: application/pdf, image/jpeg, image/png, image/webp)");
// S4-PARKED         }
// S4-PARKED         if (contentType.equals("application/pdf")) {
// S4-PARKED             if (!startsWith(content, PDF_MAGIC)) {
// S4-PARKED                 throw new ValidationException("File content does not match declared content type application/pdf");
// S4-PARKED             }
// S4-PARKED         } else {
// S4-PARKED             ImageMagicBytes.verifyIfRecognizedImageType(contentType, content);
// S4-PARKED         }
// S4-PARKED         return contentType;
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     /**
// S4-PARKED      * The uploaded file's name, safe to keep as display metadata: no folder part (some browsers send
// S4-PARKED      * {@code C:\fakepath\pan.jpg}), no control characters, at most 100 characters. A missing name becomes
// S4-PARKED      * e.g. {@code pan_card.jpg}.
// S4-PARKED      */
// S4-PARKED     static String displayFileName(String originalFilename, PartnerDocumentType type, String contentType) {
// S4-PARKED         String name = originalFilename == null ? "" : originalFilename;
// S4-PARKED         name = name.substring(Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\')) + 1);
// S4-PARKED         name = name.replaceAll("\\p{Cntrl}", "").strip();
// S4-PARKED         if (name.isEmpty()) {
// S4-PARKED             return type.name().toLowerCase(Locale.ROOT) + EXTENSION_BY_CONTENT_TYPE.get(contentType);
// S4-PARKED         }
// S4-PARKED         return name.length() > MAX_FILENAME_LENGTH ? name.substring(name.length() - MAX_FILENAME_LENGTH) : name;
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     /** The name the file is downloaded under - built by us, never the uploader's name (e.g. PRT0000001-PAN_CARD.jpg). */
// S4-PARKED     static String downloadFileName(String partnerCode, PartnerDocumentType type, String contentType) {
// S4-PARKED         return partnerCode + "-" + type.name() + EXTENSION_BY_CONTENT_TYPE.getOrDefault(contentType, "");
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     private static String normalize(String contentType) {
// S4-PARKED         if (contentType == null) {
// S4-PARKED             return null;
// S4-PARKED         }
// S4-PARKED         int parameters = contentType.indexOf(';');
// S4-PARKED         String bare = parameters >= 0 ? contentType.substring(0, parameters) : contentType;
// S4-PARKED         bare = bare.strip().toLowerCase(Locale.ROOT);
// S4-PARKED         return bare.isEmpty() ? null : bare;
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     private static boolean startsWith(byte[] content, byte[] prefix) {
// S4-PARKED         if (content.length < prefix.length) {
// S4-PARKED             return false;
// S4-PARKED         }
// S4-PARKED         for (int i = 0; i < prefix.length; i++) {
// S4-PARKED             if (content[i] != prefix[i]) {
// S4-PARKED                 return false;
// S4-PARKED             }
// S4-PARKED         }
// S4-PARKED         return true;
// S4-PARKED     }
// S4-PARKED }
