// S4-PARKED-NOTE: Partner documents (slice 4) - built on 2026-12-28 and parked the same day at the developer's
// S4-PARKED-NOTE: request. Every line of this file is commented out, so it is not compiled or tested.
// S4-PARKED-NOTE: To re-enable slice 4, follow docs/partner-module-guide.md section 7.
// S4-PARKED package in.anytimework.atwbackend.partner.application;
// S4-PARKED
// S4-PARKED import in.anytimework.atwbackend.document.application.DocumentService;
// S4-PARKED import in.anytimework.atwbackend.document.application.dto.DocumentContent;
// S4-PARKED import in.anytimework.atwbackend.document.application.dto.DocumentDto;
// S4-PARKED import in.anytimework.atwbackend.document.application.dto.UploadDocumentCommand;
// S4-PARKED import in.anytimework.atwbackend.identity.application.lookup.AdminActorLookupService;
// S4-PARKED import in.anytimework.atwbackend.partner.domain.Partner;
// S4-PARKED import in.anytimework.atwbackend.partner.domain.PartnerBankDetail;
// S4-PARKED import in.anytimework.atwbackend.partner.domain.PartnerBankDetailRepository;
// S4-PARKED import in.anytimework.atwbackend.partner.domain.PartnerDocument;
// S4-PARKED import in.anytimework.atwbackend.partner.domain.PartnerDocumentRepository;
// S4-PARKED import in.anytimework.atwbackend.partner.domain.PartnerDocumentType;
// S4-PARKED import in.anytimework.atwbackend.partner.domain.PartnerKyc;
// S4-PARKED import in.anytimework.atwbackend.partner.domain.PartnerKycRepository;
// S4-PARKED import in.anytimework.atwbackend.partner.domain.PartnerRepository;
// S4-PARKED import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
// S4-PARKED import in.anytimework.atwbackend.shared.kernel.ActorRefs;
// S4-PARKED import in.anytimework.atwbackend.shared.security.jwt.CurrentAdmin;
// S4-PARKED import org.slf4j.Logger;
// S4-PARKED import org.slf4j.LoggerFactory;
// S4-PARKED import org.springframework.stereotype.Service;
// S4-PARKED import org.springframework.transaction.PlatformTransactionManager;
// S4-PARKED import org.springframework.transaction.TransactionDefinition;
// S4-PARKED import org.springframework.transaction.support.TransactionTemplate;
// S4-PARKED
// S4-PARKED import java.time.Clock;
// S4-PARKED import java.time.Instant;
// S4-PARKED import java.util.Comparator;
// S4-PARKED import java.util.List;
// S4-PARKED import java.util.Map;
// S4-PARKED import java.util.Objects;
// S4-PARKED import java.util.Set;
// S4-PARKED import java.util.UUID;
// S4-PARKED import java.util.function.Function;
// S4-PARKED import java.util.stream.Collectors;
// S4-PARKED
// S4-PARKED /**
// S4-PARKED  * A partner's KYC and bank document files (slice 4): list them, upload or replace one, remove one, open one.
// S4-PARKED  *
// S4-PARKED  * <p><b>Why the upload is NOT one big transaction.</b> Sending a 5 MB file to blob storage can take seconds; a
// S4-PARKED  * database transaction holding the partner's row lock must never wait for that. So an upload runs in steps:</p>
// S4-PARKED  * <ol>
// S4-PARKED  *   <li>check the file and that the partner can be changed - nothing stored yet;</li>
// S4-PARKED  *   <li>store the file through the document module, which commits its own record;</li>
// S4-PARKED  *   <li>a short transaction locks the partner row, points {@code partner_document} at the new file and resets
// S4-PARKED  *       the verification the old file supported;</li>
// S4-PARKED  *   <li>after that commit, delete the old file. If step 3 fails, the NEW file is deleted instead, so no unused
// S4-PARKED  *       file is left behind.</li>
// S4-PARKED  * </ol>
// S4-PARKED  * Step 3 locks the same partner row as "Verify KYC", "Verify bank" and approval, so a replace and a verify of
// S4-PARKED  * the same partner run one after the other, never interleaved.
// S4-PARKED  *
// S4-PARKED  * <p><b>What a change resets</b> (only when an existing file is replaced or removed - a first upload changes
// S4-PARKED  * nothing that was checked): a PAN / Aadhaar file clears the KYC verification; the passbook file clears a bank
// S4-PARKED  * verification done by PASSBOOK (a PENNY_DROP verification never relied on it). The partner's status never
// S4-PARKED  * changes.</p>
// S4-PARKED  */
// S4-PARKED @Service
// S4-PARKED public class PartnerDocumentService {
// S4-PARKED
// S4-PARKED     private static final Logger log = LoggerFactory.getLogger(PartnerDocumentService.class);
// S4-PARKED
// S4-PARKED     /** The document module's category for these files (also the first folder of their storage key). */
// S4-PARKED     static final String DOCUMENT_CATEGORY = "PARTNER_DOCUMENT";
// S4-PARKED
// S4-PARKED     private final PartnerRepository partners;
// S4-PARKED     private final PartnerDocumentRepository partnerDocuments;
// S4-PARKED     private final PartnerKycRepository kycs;
// S4-PARKED     private final PartnerBankDetailRepository bankDetails;
// S4-PARKED     private final DocumentService documents;
// S4-PARKED     private final AdminActorLookupService adminActorLookup;
// S4-PARKED     private final CurrentAdmin currentAdmin;
// S4-PARKED     private final Clock clock;
// S4-PARKED     private final TransactionTemplate requiresNewTransaction;
// S4-PARKED
// S4-PARKED     PartnerDocumentService(PartnerRepository partners, PartnerDocumentRepository partnerDocuments,
// S4-PARKED                            PartnerKycRepository kycs, PartnerBankDetailRepository bankDetails,
// S4-PARKED                            DocumentService documents, AdminActorLookupService adminActorLookup,
// S4-PARKED                            CurrentAdmin currentAdmin, Clock clock, PlatformTransactionManager transactionManager) {
// S4-PARKED         this.partners = partners;
// S4-PARKED         this.partnerDocuments = partnerDocuments;
// S4-PARKED         this.kycs = kycs;
// S4-PARKED         this.bankDetails = bankDetails;
// S4-PARKED         this.documents = documents;
// S4-PARKED         this.adminActorLookup = adminActorLookup;
// S4-PARKED         this.currentAdmin = currentAdmin;
// S4-PARKED         this.clock = clock;
// S4-PARKED         this.requiresNewTransaction = new TransactionTemplate(transactionManager);
// S4-PARKED         this.requiresNewTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     /** The files on record plus the checklist. Works for a partner in any status. */
// S4-PARKED     public PartnerDocumentsView list(UUID partnerId) {
// S4-PARKED         PartnerChecks.requireExists(partners, partnerId);
// S4-PARKED         return view(partnerId);
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     /**
// S4-PARKED      * Uploads the file of this type, or replaces the one on record. See the class comment for the steps.
// S4-PARKED      *
// S4-PARKED      * @throws in.anytimework.atwbackend.shared.exception.ValidationException   (400) bad file
// S4-PARKED      * @throws ResourceNotFoundException                                         (404) unknown partner
// S4-PARKED      * @throws in.anytimework.atwbackend.shared.exception.BusinessRuleException (422) partner TERMINATED
// S4-PARKED      */
// S4-PARKED     public PartnerDocumentsView upload(UUID partnerId, PartnerDocumentType type, String originalFilename,
// S4-PARKED                                        String declaredContentType, byte[] content) {
// S4-PARKED         // Step 1 - nothing is stored for a bad file or a partner that cannot be changed.
// S4-PARKED         String contentType = PartnerDocumentRules.checkFile(declaredContentType, content);
// S4-PARKED         PartnerChecks.requireNotTerminated(PartnerChecks.find(partners, partnerId));
// S4-PARKED
// S4-PARKED         // Step 2 - the file goes to storage (the document module commits its own record).
// S4-PARKED         DocumentDto stored = documents.upload(new UploadDocumentCommand(DOCUMENT_CATEGORY, partnerId,
// S4-PARKED                 PartnerDocumentRules.displayFileName(originalFilename, type, contentType), contentType, content));
// S4-PARKED
// S4-PARKED         // Step 3 - short locked transaction that records it.
// S4-PARKED         UUID previousDocumentId;
// S4-PARKED         try {
// S4-PARKED             previousDocumentId = requiresNewTransaction.execute(status -> attach(partnerId, type, stored.id()));
// S4-PARKED         } catch (RuntimeException e) {
// S4-PARKED             deleteQuietly(stored.id(), partnerId, type);
// S4-PARKED             throw e;
// S4-PARKED         }
// S4-PARKED
// S4-PARKED         // Step 4 - the replaced file is no longer referenced by anything.
// S4-PARKED         if (previousDocumentId != null) {
// S4-PARKED             deleteQuietly(previousDocumentId, partnerId, type);
// S4-PARKED         }
// S4-PARKED         return view(partnerId);
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     /**
// S4-PARKED      * Removes the file of this type. Not an error when there is none - this is "make sure there is no such
// S4-PARKED      * file", like removing a worker's photo.
// S4-PARKED      *
// S4-PARKED      * @throws ResourceNotFoundException                                         (404) unknown partner
// S4-PARKED      * @throws in.anytimework.atwbackend.shared.exception.BusinessRuleException (422) partner TERMINATED
// S4-PARKED      */
// S4-PARKED     public PartnerDocumentsView remove(UUID partnerId, PartnerDocumentType type) {
// S4-PARKED         UUID removedDocumentId = requiresNewTransaction.execute(status -> {
// S4-PARKED             PartnerChecks.lockEditable(partners, partnerId);
// S4-PARKED             PartnerDocument row = partnerDocuments.findByPartnerIdAndDocumentType(partnerId, type).orElse(null);
// S4-PARKED             if (row == null) {
// S4-PARKED                 return null;
// S4-PARKED             }
// S4-PARKED             partnerDocuments.delete(row);
// S4-PARKED             partnerDocuments.flush();
// S4-PARKED             resetVerification(partnerId, type);
// S4-PARKED             return row.getDocumentId();
// S4-PARKED         });
// S4-PARKED         if (removedDocumentId != null) {
// S4-PARKED             deleteQuietly(removedDocumentId, partnerId, type);
// S4-PARKED         }
// S4-PARKED         return view(partnerId);
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     /**
// S4-PARKED      * The file itself, for an admin allowed to see full Aadhaar / PAN numbers (checked by the controller).
// S4-PARKED      * Each opening is written to the application log (ids only, no personal data).
// S4-PARKED      *
// S4-PARKED      * @throws ResourceNotFoundException (404) unknown partner, or no file of this type
// S4-PARKED      */
// S4-PARKED     public PartnerDocumentFile download(UUID partnerId, PartnerDocumentType type) {
// S4-PARKED         Partner partner = PartnerChecks.find(partners, partnerId);
// S4-PARKED         PartnerDocument row = partnerDocuments.findByPartnerIdAndDocumentType(partnerId, type)
// S4-PARKED                 .orElseThrow(() -> new ResourceNotFoundException("No " + type + " document has been uploaded for this partner"));
// S4-PARKED         DocumentContent content = documents.download(row.getDocumentId());
// S4-PARKED         log.info("Partner document opened: partnerId={} documentType={} adminId={}",
// S4-PARKED                 partnerId, type, currentAdmin.id().orElse(null));
// S4-PARKED         return new PartnerDocumentFile(PartnerDocumentRules.downloadFileName(partner.getPartnerCode(), type,
// S4-PARKED                 content.contentType()), content.contentType(), content.data());
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     // ---- inside the step-3 transaction -------------------------------------------------------------------
// S4-PARKED
// S4-PARKED     /** @return the id of the file this replaced (to delete after the commit), or null for a first upload */
// S4-PARKED     private UUID attach(UUID partnerId, PartnerDocumentType type, UUID newDocumentId) {
// S4-PARKED         PartnerChecks.lockEditable(partners, partnerId);
// S4-PARKED         UUID adminId = currentAdmin.id().orElse(null);
// S4-PARKED         Instant now = clock.instant();
// S4-PARKED         PartnerDocument row = partnerDocuments.findByPartnerIdAndDocumentType(partnerId, type).orElse(null);
// S4-PARKED         if (row == null) {
// S4-PARKED             partnerDocuments.saveAndFlush(new PartnerDocument(partnerId, type, newDocumentId, adminId, now));
// S4-PARKED             return null;
// S4-PARKED         }
// S4-PARKED         UUID previousDocumentId = row.replaceFile(newDocumentId, adminId, now);
// S4-PARKED         partnerDocuments.saveAndFlush(row);
// S4-PARKED         resetVerification(partnerId, type);
// S4-PARKED         return previousDocumentId;
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     /** The checked file is gone, so the check that relied on it no longer counts. */
// S4-PARKED     private void resetVerification(UUID partnerId, PartnerDocumentType type) {
// S4-PARKED         if (type.isKycDocument()) {
// S4-PARKED             PartnerKyc kyc = kycs.findByPartnerId(partnerId).orElse(null);
// S4-PARKED             if (kyc != null && kyc.clearVerification()) {
// S4-PARKED                 kycs.saveAndFlush(kyc);
// S4-PARKED             }
// S4-PARKED         } else {
// S4-PARKED             PartnerBankDetail detail = bankDetails.findByPartnerId(partnerId).orElse(null);
// S4-PARKED             if (detail != null && detail.clearPassbookVerification()) {
// S4-PARKED                 bankDetails.saveAndFlush(detail);
// S4-PARKED             }
// S4-PARKED         }
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     // ---- helpers -------------------------------------------------------------------------------------------
// S4-PARKED
// S4-PARKED     /**
// S4-PARKED      * Deleting a file that nothing references any more. A failure here must not fail the request (the
// S4-PARKED      * database is already correct), so it is only logged; the unused file can be cleaned up later.
// S4-PARKED      */
// S4-PARKED     private void deleteQuietly(UUID documentId, UUID partnerId, PartnerDocumentType type) {
// S4-PARKED         try {
// S4-PARKED             documents.delete(documentId);
// S4-PARKED         } catch (RuntimeException e) {
// S4-PARKED             log.warn("Could not delete unused partner document file {} (partner {}, {}); leaving it for manual cleanup",
// S4-PARKED                     documentId, partnerId, type, e);
// S4-PARKED         }
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     /** Four small reads at most: the rows, their file metadata (one query), the uploaders' names (one query), KYC. */
// S4-PARKED     private PartnerDocumentsView view(UUID partnerId) {
// S4-PARKED         List<PartnerDocument> rows = partnerDocuments.findByPartnerId(partnerId).stream()
// S4-PARKED                 .sorted(Comparator.comparing(PartnerDocument::getDocumentType))
// S4-PARKED                 .toList();
// S4-PARKED         Map<UUID, DocumentDto> files = rows.isEmpty() ? Map.of()
// S4-PARKED                 : documents.findMetadata(rows.stream().map(PartnerDocument::getDocumentId).toList()).stream()
// S4-PARKED                         .collect(Collectors.toMap(DocumentDto::id, Function.identity()));
// S4-PARKED         Set<UUID> adminIds = rows.stream().map(PartnerDocument::getUploadedByAdminId)
// S4-PARKED                 .filter(Objects::nonNull).collect(Collectors.toSet());
// S4-PARKED         Map<UUID, String> adminNames = adminIds.isEmpty() ? Map.of() : adminActorLookup.findNames(adminIds);
// S4-PARKED
// S4-PARKED         List<PartnerDocumentView> documentViews = rows.stream().map(row -> {
// S4-PARKED             DocumentDto file = files.get(row.getDocumentId());
// S4-PARKED             return new PartnerDocumentView(row.getDocumentType(),
// S4-PARKED                     file == null ? null : file.originalFilename(),
// S4-PARKED                     file == null ? null : file.contentType(),
// S4-PARKED                     file == null ? null : file.sizeBytes(),
// S4-PARKED                     ActorRefs.fromAdminId(row.getUploadedByAdminId(), adminNames),
// S4-PARKED                     row.getUploadedAt());
// S4-PARKED         }).toList();
// S4-PARKED
// S4-PARKED         List<PartnerDocumentType> uploadedTypes = rows.stream().map(PartnerDocument::getDocumentType).toList();
// S4-PARKED         boolean aadhaarByEkyc = kycs.findByPartnerId(partnerId).map(PartnerKyc::isAadhaarVerifiedByEkyc).orElse(false);
// S4-PARKED         return new PartnerDocumentsView(partnerId, documentViews,
// S4-PARKED                 PartnerDocumentRules.missingForKyc(uploadedTypes, aadhaarByEkyc),
// S4-PARKED                 uploadedTypes.contains(PartnerDocumentType.BANK_PASSBOOK));
// S4-PARKED     }
// S4-PARKED }
