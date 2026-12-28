// S4-PARKED-NOTE: Partner documents (slice 4) - built on 2026-12-28 and parked the same day at the developer's
// S4-PARKED-NOTE: request. Every line of this file is commented out, so it is not compiled or tested.
// S4-PARKED-NOTE: To re-enable slice 4, follow docs/partner-module-guide.md section 7.
// S4-PARKED package in.anytimework.atwbackend.partner.api.admin;
// S4-PARKED
// S4-PARKED import in.anytimework.atwbackend.partner.api.admin.dto.PartnerDocumentsResponse;
// S4-PARKED import in.anytimework.atwbackend.partner.application.PartnerDocumentFile;
// S4-PARKED import in.anytimework.atwbackend.partner.application.PartnerDocumentService;
// S4-PARKED import in.anytimework.atwbackend.partner.domain.PartnerDocumentType;
// S4-PARKED import in.anytimework.atwbackend.shared.api.ApiResponse;
// S4-PARKED import in.anytimework.atwbackend.shared.api.ApiVersions;
// S4-PARKED import in.anytimework.atwbackend.shared.exception.ValidationException;
// S4-PARKED import io.swagger.v3.oas.annotations.Operation;
// S4-PARKED import io.swagger.v3.oas.annotations.tags.Tag;
// S4-PARKED import org.springframework.http.CacheControl;
// S4-PARKED import org.springframework.http.ContentDisposition;
// S4-PARKED import org.springframework.http.HttpHeaders;
// S4-PARKED import org.springframework.http.MediaType;
// S4-PARKED import org.springframework.http.ResponseEntity;
// S4-PARKED import org.springframework.security.access.prepost.PreAuthorize;
// S4-PARKED import org.springframework.web.bind.annotation.DeleteMapping;
// S4-PARKED import org.springframework.web.bind.annotation.GetMapping;
// S4-PARKED import org.springframework.web.bind.annotation.PathVariable;
// S4-PARKED import org.springframework.web.bind.annotation.PutMapping;
// S4-PARKED import org.springframework.web.bind.annotation.RequestMapping;
// S4-PARKED import org.springframework.web.bind.annotation.RequestParam;
// S4-PARKED import org.springframework.web.bind.annotation.RestController;
// S4-PARKED import org.springframework.web.multipart.MultipartFile;
// S4-PARKED
// S4-PARKED import java.io.IOException;
// S4-PARKED import java.util.UUID;
// S4-PARKED
// S4-PARKED /**
// S4-PARKED  * A partner's KYC and bank document files (slice 4). Listing needs {@code partner.view}; uploading or removing
// S4-PARKED  * needs {@code partner.edit}; opening a file needs {@code partner.view_sensitive}, because the images show the
// S4-PARKED  * full Aadhaar / PAN number. A TERMINATED partner's documents can be listed and opened but not changed (422).
// S4-PARKED  *
// S4-PARKED  * <p>The file is returned by the backend itself, after the permission check, on every opening - there is no
// S4-PARKED  * shareable link. The admin panel therefore fetches it with the access token and shows it from memory (a plain
// S4-PARKED  * {@code <img src>} cannot send the token).</p>
// S4-PARKED  */
// S4-PARKED @RestController
// S4-PARKED @RequestMapping(ApiVersions.V1 + "/admin/partners/{partnerId}/documents")
// S4-PARKED @Tag(name = "Partner - Documents", description = "PAN card, Aadhaar front/back and bank passbook (or cancelled "
// S4-PARKED         + "cheque) files: one current file per type. Verify KYC needs the PAN card, plus both Aadhaar sides unless "
// S4-PARKED         + "e-KYC confirmed the Aadhaar; verifying the bank by PASSBOOK needs the passbook file.")
// S4-PARKED public class AdminPartnerDocumentController {
// S4-PARKED
// S4-PARKED     private final PartnerDocumentService documentService;
// S4-PARKED
// S4-PARKED     public AdminPartnerDocumentController(PartnerDocumentService documentService) {
// S4-PARKED         this.documentService = documentService;
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     @GetMapping
// S4-PARKED     @PreAuthorize("@authz.has('partner.view')")
// S4-PARKED     @Operation(summary = "List the partner's documents", description = """
// S4-PARKED             Permission: `partner.view`.
// S4-PARKED
// S4-PARKED             The files on record (type, file name, type, size, who uploaded it and when - never the file itself) and \
// S4-PARKED             the checklist: `missingForKycVerification` (what Verify KYC still needs) and `passbookUploaded` (whether \
// S4-PARKED             the bank can be verified by PASSBOOK).""")
// S4-PARKED     public ApiResponse<PartnerDocumentsResponse> list(@PathVariable UUID partnerId) {
// S4-PARKED         return ApiResponse.ok(PartnerResponses.toResponse(documentService.list(partnerId)));
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     @PutMapping(value = "/{type}", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
// S4-PARKED     @PreAuthorize("@authz.has('partner.edit')")
// S4-PARKED     @Operation(summary = "Upload or replace a document", description = """
// S4-PARKED             Permission: `partner.edit`.
// S4-PARKED
// S4-PARKED             Multipart form with one part named `file`: PDF, JPEG, PNG or WEBP, at most 5 MB; the file's real content \
// S4-PARKED             must match its type (400 otherwise). `type` is PAN_CARD, AADHAAR_FRONT, AADHAAR_BACK or BANK_PASSBOOK \
// S4-PARKED             (passbook first page or a cancelled cheque).
// S4-PARKED
// S4-PARKED             Replacing a file deletes the old one. Replacing a PAN / Aadhaar file makes a verified KYC unverified \
// S4-PARKED             again; replacing the passbook clears a bank verification done by PASSBOOK (penny drop stays). An ACTIVE \
// S4-PARKED             partner stays ACTIVE. Returns the whole document list.""")
// S4-PARKED     public ApiResponse<PartnerDocumentsResponse> upload(@PathVariable UUID partnerId,
// S4-PARKED                                                         @PathVariable PartnerDocumentType type,
// S4-PARKED                                                         @RequestParam(value = "file", required = false) MultipartFile file) {
// S4-PARKED         if (file == null) {
// S4-PARKED             throw new ValidationException("Missing file part 'file'");
// S4-PARKED         }
// S4-PARKED         return ApiResponse.ok(PartnerResponses.toResponse(documentService.upload(partnerId, type,
// S4-PARKED                 file.getOriginalFilename(), file.getContentType(), readBytes(file))));
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     @DeleteMapping("/{type}")
// S4-PARKED     @PreAuthorize("@authz.has('partner.edit')")
// S4-PARKED     @Operation(summary = "Remove a document", description = """
// S4-PARKED             Permission: `partner.edit`.
// S4-PARKED
// S4-PARKED             Deletes the file of this type. Not an error when there is none. Removing a PAN / Aadhaar file makes a \
// S4-PARKED             verified KYC unverified; removing the passbook clears a PASSBOOK bank verification. Returns the whole \
// S4-PARKED             document list.""")
// S4-PARKED     public ApiResponse<PartnerDocumentsResponse> remove(@PathVariable UUID partnerId,
// S4-PARKED                                                         @PathVariable PartnerDocumentType type) {
// S4-PARKED         return ApiResponse.ok(PartnerResponses.toResponse(documentService.remove(partnerId, type)));
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     @GetMapping("/{type}/file")
// S4-PARKED     @PreAuthorize("@authz.has('partner.view_sensitive')")
// S4-PARKED     @Operation(summary = "Open a document file", description = """
// S4-PARKED             Permission: `partner.view_sensitive` (the images show the full Aadhaar / PAN number).
// S4-PARKED
// S4-PARKED             Returns the file's bytes with its content type and a server-built file name such as \
// S4-PARKED             `PRT0000001-PAN_CARD.jpg`. Not cached by the browser. 404 if no file of this type is on record. Every \
// S4-PARKED             opening is written to the application log.""")
// S4-PARKED     public ResponseEntity<byte[]> open(@PathVariable UUID partnerId, @PathVariable PartnerDocumentType type) {
// S4-PARKED         PartnerDocumentFile file = documentService.download(partnerId, type);
// S4-PARKED         return ResponseEntity.ok()
// S4-PARKED                 .contentType(MediaType.parseMediaType(file.contentType()))
// S4-PARKED                 .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline().filename(file.fileName()).build().toString())
// S4-PARKED                 .header("X-Content-Type-Options", "nosniff")
// S4-PARKED                 .cacheControl(CacheControl.noStore())
// S4-PARKED                 .body(file.content());
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     private static byte[] readBytes(MultipartFile file) {
// S4-PARKED         try {
// S4-PARKED             return file.getBytes();
// S4-PARKED         } catch (IOException e) {
// S4-PARKED             throw new ValidationException("Could not read uploaded file");
// S4-PARKED         }
// S4-PARKED     }
// S4-PARKED }
