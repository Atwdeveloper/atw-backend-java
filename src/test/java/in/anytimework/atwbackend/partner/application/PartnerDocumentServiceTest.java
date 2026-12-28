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
// S4-PARKED import in.anytimework.atwbackend.partner.domain.PartnerBankVerificationMethod;
// S4-PARKED import in.anytimework.atwbackend.partner.domain.PartnerDocument;
// S4-PARKED import in.anytimework.atwbackend.partner.domain.PartnerDocumentRepository;
// S4-PARKED import in.anytimework.atwbackend.partner.domain.PartnerDocumentType;
// S4-PARKED import in.anytimework.atwbackend.partner.domain.PartnerKyc;
// S4-PARKED import in.anytimework.atwbackend.partner.domain.PartnerKycRepository;
// S4-PARKED import in.anytimework.atwbackend.partner.domain.PartnerRepository;
// S4-PARKED import in.anytimework.atwbackend.partner.domain.PartnerStatus;
// S4-PARKED import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
// S4-PARKED import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
// S4-PARKED import in.anytimework.atwbackend.shared.exception.ValidationException;
// S4-PARKED import in.anytimework.atwbackend.shared.kernel.ActorType;
// S4-PARKED import in.anytimework.atwbackend.shared.security.jwt.CurrentAdmin;
// S4-PARKED import org.junit.jupiter.api.BeforeEach;
// S4-PARKED import org.junit.jupiter.api.Test;
// S4-PARKED import org.mockito.ArgumentCaptor;
// S4-PARKED import org.mockito.InOrder;
// S4-PARKED import org.springframework.dao.DataIntegrityViolationException;
// S4-PARKED import org.springframework.transaction.PlatformTransactionManager;
// S4-PARKED
// S4-PARKED import java.time.Clock;
// S4-PARKED import java.time.Instant;
// S4-PARKED import java.time.ZoneId;
// S4-PARKED import java.util.ArrayList;
// S4-PARKED import java.util.List;
// S4-PARKED import java.util.Map;
// S4-PARKED import java.util.Optional;
// S4-PARKED import java.util.UUID;
// S4-PARKED
// S4-PARKED import static org.assertj.core.api.Assertions.assertThat;
// S4-PARKED import static org.assertj.core.api.Assertions.assertThatThrownBy;
// S4-PARKED import static org.mockito.ArgumentMatchers.any;
// S4-PARKED import static org.mockito.ArgumentMatchers.anyCollection;
// S4-PARKED import static org.mockito.Mockito.doAnswer;
// S4-PARKED import static org.mockito.Mockito.doThrow;
// S4-PARKED import static org.mockito.Mockito.inOrder;
// S4-PARKED import static org.mockito.Mockito.mock;
// S4-PARKED import static org.mockito.Mockito.never;
// S4-PARKED import static org.mockito.Mockito.verify;
// S4-PARKED import static org.mockito.Mockito.when;
// S4-PARKED
// S4-PARKED /**
// S4-PARKED  * Unit tests for {@link PartnerDocumentService}: the upload steps happen in a safe order (new file stored, row
// S4-PARKED  * updated, only then the old file deleted), a failure cleans up the new file, and replacing / removing a file
// S4-PARKED  * resets exactly the verification that relied on it.
// S4-PARKED  */
// S4-PARKED class PartnerDocumentServiceTest {
// S4-PARKED
// S4-PARKED     private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-28T06:30:00Z"), ZoneId.of("Asia/Kolkata"));
// S4-PARKED     private static final UUID PARTNER_ID = UUID.randomUUID();
// S4-PARKED     private static final UUID ADMIN_ID = UUID.randomUUID();
// S4-PARKED     private static final byte[] JPEG = PartnerDocumentRulesTest.JPEG;
// S4-PARKED
// S4-PARKED     private final PartnerRepository partners = mock(PartnerRepository.class);
// S4-PARKED     private final PartnerDocumentRepository partnerDocuments = mock(PartnerDocumentRepository.class);
// S4-PARKED     private final PartnerKycRepository kycs = mock(PartnerKycRepository.class);
// S4-PARKED     private final PartnerBankDetailRepository bankDetails = mock(PartnerBankDetailRepository.class);
// S4-PARKED     private final DocumentService documents = mock(DocumentService.class);
// S4-PARKED     private final AdminActorLookupService adminActorLookup = mock(AdminActorLookupService.class);
// S4-PARKED     private final CurrentAdmin currentAdmin = mock(CurrentAdmin.class);
// S4-PARKED
// S4-PARKED     /** What partner_document holds in this test (the repository mock reads and writes it). */
// S4-PARKED     private final List<PartnerDocument> rows = new ArrayList<>();
// S4-PARKED     private Partner partner;
// S4-PARKED     private PartnerKyc kyc;
// S4-PARKED
// S4-PARKED     private final PartnerDocumentService service = new PartnerDocumentService(partners, partnerDocuments, kycs,
// S4-PARKED             bankDetails, documents, adminActorLookup, currentAdmin, CLOCK, mock(PlatformTransactionManager.class));
// S4-PARKED
// S4-PARKED     @BeforeEach
// S4-PARKED     void setUp() {
// S4-PARKED         usePartnerIn(PartnerStatus.ACTIVE);
// S4-PARKED         kyc = new PartnerKyc(PARTNER_ID, "234567890123", "h1", "ABCPE1234F", "h2");
// S4-PARKED         kyc.markVerified(ADMIN_ID, CLOCK.instant());
// S4-PARKED         when(kycs.findByPartnerId(PARTNER_ID)).thenReturn(Optional.of(kyc));
// S4-PARKED         when(currentAdmin.id()).thenReturn(Optional.of(ADMIN_ID));
// S4-PARKED         when(adminActorLookup.findNames(any())).thenReturn(Map.of(ADMIN_ID, "Asha Verma"));
// S4-PARKED
// S4-PARKED         when(partnerDocuments.findByPartnerId(PARTNER_ID)).thenAnswer(inv -> List.copyOf(rows));
// S4-PARKED         when(partnerDocuments.findByPartnerIdAndDocumentType(any(), any())).thenAnswer(inv -> rows.stream()
// S4-PARKED                 .filter(row -> row.getDocumentType() == inv.getArgument(1)).findFirst());
// S4-PARKED         when(partnerDocuments.saveAndFlush(any(PartnerDocument.class))).thenAnswer(inv -> {
// S4-PARKED             PartnerDocument row = inv.getArgument(0);
// S4-PARKED             if (!rows.contains(row)) {
// S4-PARKED                 rows.add(PartnerTestData.withId(row));
// S4-PARKED             }
// S4-PARKED             return row;
// S4-PARKED         });
// S4-PARKED         doAnswer(inv -> rows.remove(inv.<PartnerDocument>getArgument(0))).when(partnerDocuments).delete(any());
// S4-PARKED
// S4-PARKED         when(documents.upload(any())).thenAnswer(inv -> {
// S4-PARKED             UploadDocumentCommand command = inv.getArgument(0);
// S4-PARKED             return new DocumentDto(UUID.randomUUID(), command.originalFilename(), command.contentType(),
// S4-PARKED                     command.content().length, command.category(), command.ownerId(), CLOCK.instant());
// S4-PARKED         });
// S4-PARKED         when(documents.findMetadata(anyCollection())).thenAnswer(inv -> inv.<List<UUID>>getArgument(0).stream()
// S4-PARKED                 .map(id -> new DocumentDto(id, "file.jpg", "image/jpeg", 8, "PARTNER_DOCUMENT", PARTNER_ID,
// S4-PARKED                         CLOCK.instant()))
// S4-PARKED                 .toList());
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     private void usePartnerIn(PartnerStatus status) {
// S4-PARKED         partner = PartnerTestData.partnerIn(PARTNER_ID, status, "9876543210", "ravi@example.com", CLOCK.instant());
// S4-PARKED         when(partners.findById(PARTNER_ID)).thenReturn(Optional.of(partner));
// S4-PARKED         when(partners.findByIdForUpdate(PARTNER_ID)).thenReturn(Optional.of(partner));
// S4-PARKED         when(partners.existsById(PARTNER_ID)).thenReturn(true);
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     private UUID onRecord(PartnerDocumentType type) {
// S4-PARKED         UUID documentId = UUID.randomUUID();
// S4-PARKED         rows.add(PartnerTestData.withId(new PartnerDocument(PARTNER_ID, type, documentId, null, CLOCK.instant())));
// S4-PARKED         return documentId;
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     private PartnerDocumentsView uploadJpeg(PartnerDocumentType type) {
// S4-PARKED         return service.upload(PARTNER_ID, type, "scan.jpg", "image/jpeg", JPEG);
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     // ---- upload: first time -------------------------------------------------------------------------------
// S4-PARKED
// S4-PARKED     @Test
// S4-PARKED     void firstUpload_storesTheFile_recordsWhoAndWhen_andChangesNoVerification() {
// S4-PARKED         PartnerDocumentsView view = uploadJpeg(PartnerDocumentType.PAN_CARD);
// S4-PARKED
// S4-PARKED         ArgumentCaptor<UploadDocumentCommand> stored = ArgumentCaptor.forClass(UploadDocumentCommand.class);
// S4-PARKED         verify(documents).upload(stored.capture());
// S4-PARKED         assertThat(stored.getValue().category()).isEqualTo("PARTNER_DOCUMENT");
// S4-PARKED         assertThat(stored.getValue().ownerId()).isEqualTo(PARTNER_ID);
// S4-PARKED         assertThat(stored.getValue().contentType()).isEqualTo("image/jpeg");
// S4-PARKED         assertThat(rows).singleElement().satisfies(row -> {
// S4-PARKED             assertThat(row.getDocumentType()).isEqualTo(PartnerDocumentType.PAN_CARD);
// S4-PARKED             assertThat(row.getUploadedByAdminId()).isEqualTo(ADMIN_ID);
// S4-PARKED             assertThat(row.getUploadedAt()).isEqualTo(CLOCK.instant());
// S4-PARKED         });
// S4-PARKED         assertThat(kyc.isVerified()).isTrue();
// S4-PARKED         verify(documents, never()).delete(any());
// S4-PARKED         assertThat(view.documents()).singleElement().satisfies(document -> {
// S4-PARKED             assertThat(document.documentType()).isEqualTo(PartnerDocumentType.PAN_CARD);
// S4-PARKED             assertThat(document.uploadedBy().name()).isEqualTo("Asha Verma");
// S4-PARKED             assertThat(document.uploadedBy().userType()).isEqualTo(ActorType.ADMIN);
// S4-PARKED         });
// S4-PARKED         assertThat(view.missingForKycVerification())
// S4-PARKED                 .containsExactly(PartnerDocumentType.AADHAAR_FRONT, PartnerDocumentType.AADHAAR_BACK);
// S4-PARKED         assertThat(view.passbookUploaded()).isFalse();
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     // ---- upload: replace ----------------------------------------------------------------------------------
// S4-PARKED
// S4-PARKED     @Test
// S4-PARKED     void replacingAKycFile_pointsAtTheNewFile_thenDeletesTheOldOne_andClearsTheKycVerification() {
// S4-PARKED         UUID oldDocumentId = onRecord(PartnerDocumentType.AADHAAR_FRONT);
// S4-PARKED
// S4-PARKED         uploadJpeg(PartnerDocumentType.AADHAAR_FRONT);
// S4-PARKED
// S4-PARKED         PartnerDocument row = rows.getFirst();
// S4-PARKED         assertThat(rows).hasSize(1);
// S4-PARKED         assertThat(row.getDocumentId()).isNotEqualTo(oldDocumentId);
// S4-PARKED         assertThat(kyc.isVerified()).isFalse();
// S4-PARKED         assertThat(kyc.getVerifiedByAdminId()).isNull();
// S4-PARKED         // The old file is deleted only after the row stopped pointing at it (V95's RESTRICT would refuse otherwise).
// S4-PARKED         InOrder order = inOrder(documents, partnerDocuments);
// S4-PARKED         order.verify(documents).upload(any());
// S4-PARKED         order.verify(partnerDocuments).saveAndFlush(row);
// S4-PARKED         order.verify(documents).delete(oldDocumentId);
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     /** e-KYC proves the Aadhaar number, not a photo, so replacing a photo keeps that mark. */
// S4-PARKED     @Test
// S4-PARKED     void replacingAKycFile_keepsTheEkycMark() {
// S4-PARKED         kyc.markAadhaarVerifiedByEkyc(CLOCK.instant(), "stub-ref");
// S4-PARKED         onRecord(PartnerDocumentType.PAN_CARD);
// S4-PARKED
// S4-PARKED         uploadJpeg(PartnerDocumentType.PAN_CARD);
// S4-PARKED
// S4-PARKED         assertThat(kyc.isVerified()).isFalse();
// S4-PARKED         assertThat(kyc.isAadhaarVerifiedByEkyc()).isTrue();
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     @Test
// S4-PARKED     void replacingThePassbook_clearsAPassbookVerification_andLeavesTheKycAlone() {
// S4-PARKED         PartnerBankDetail detail = bankAccountVerifiedBy(PartnerBankVerificationMethod.PASSBOOK);
// S4-PARKED         onRecord(PartnerDocumentType.BANK_PASSBOOK);
// S4-PARKED
// S4-PARKED         PartnerDocumentsView view = uploadJpeg(PartnerDocumentType.BANK_PASSBOOK);
// S4-PARKED
// S4-PARKED         assertThat(detail.isVerified()).isFalse();
// S4-PARKED         assertThat(detail.getVerificationMethod()).isNull();
// S4-PARKED         verify(bankDetails).saveAndFlush(detail);
// S4-PARKED         assertThat(kyc.isVerified()).isTrue();
// S4-PARKED         assertThat(view.passbookUploaded()).isTrue();
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     @Test
// S4-PARKED     void replacingThePassbook_keepsAPennyDropVerification() {
// S4-PARKED         PartnerBankDetail detail = bankAccountVerifiedBy(PartnerBankVerificationMethod.PENNY_DROP);
// S4-PARKED         onRecord(PartnerDocumentType.BANK_PASSBOOK);
// S4-PARKED
// S4-PARKED         uploadJpeg(PartnerDocumentType.BANK_PASSBOOK);
// S4-PARKED
// S4-PARKED         assertThat(detail.isVerified()).isTrue();
// S4-PARKED         verify(bankDetails, never()).saveAndFlush(any());
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     @Test
// S4-PARKED     void anOldFileThatCannotBeDeleted_doesNotFailTheUpload() {
// S4-PARKED         UUID oldDocumentId = onRecord(PartnerDocumentType.PAN_CARD);
// S4-PARKED         doThrow(new IllegalStateException("storage down")).when(documents).delete(oldDocumentId);
// S4-PARKED
// S4-PARKED         PartnerDocumentsView view = uploadJpeg(PartnerDocumentType.PAN_CARD);
// S4-PARKED
// S4-PARKED         assertThat(view.documents()).hasSize(1);
// S4-PARKED         assertThat(rows.getFirst().getDocumentId()).isNotEqualTo(oldDocumentId);
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     // ---- upload: failures ---------------------------------------------------------------------------------
// S4-PARKED
// S4-PARKED     @Test
// S4-PARKED     void whenRecordingTheFileFails_theNewFileIsDeletedAgain_andTheErrorIsReturned() {
// S4-PARKED         when(partnerDocuments.saveAndFlush(any(PartnerDocument.class)))
// S4-PARKED                 .thenThrow(new DataIntegrityViolationException("uq_partner_document_type"));
// S4-PARKED
// S4-PARKED         assertThatThrownBy(() -> uploadJpeg(PartnerDocumentType.PAN_CARD))
// S4-PARKED                 .isInstanceOf(DataIntegrityViolationException.class);
// S4-PARKED
// S4-PARKED         ArgumentCaptor<UploadDocumentCommand> stored = ArgumentCaptor.forClass(UploadDocumentCommand.class);
// S4-PARKED         verify(documents).upload(stored.capture());
// S4-PARKED         verify(documents).delete(any(UUID.class));
// S4-PARKED         assertThat(rows).isEmpty();
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     /** Terminated between step 1 and the locked step 3 - the stored file must not stay behind. */
// S4-PARKED     @Test
// S4-PARKED     void partnerTerminatedWhileTheFileWasUploading_theNewFileIsDeletedAgain() {
// S4-PARKED         Partner terminated = PartnerTestData.partnerIn(PARTNER_ID, PartnerStatus.TERMINATED, "9876543210",
// S4-PARKED                 "ravi@example.com", CLOCK.instant());
// S4-PARKED         when(partners.findByIdForUpdate(PARTNER_ID)).thenReturn(Optional.of(terminated));
// S4-PARKED
// S4-PARKED         assertThatThrownBy(() -> uploadJpeg(PartnerDocumentType.PAN_CARD)).isInstanceOf(BusinessRuleException.class);
// S4-PARKED
// S4-PARKED         verify(documents).upload(any());
// S4-PARKED         verify(documents).delete(any(UUID.class));
// S4-PARKED         assertThat(rows).isEmpty();
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     @Test
// S4-PARKED     void badFile_storesNothing() {
// S4-PARKED         assertThatThrownBy(() -> service.upload(PARTNER_ID, PartnerDocumentType.PAN_CARD, "pan.png", "image/png", JPEG))
// S4-PARKED                 .isInstanceOf(ValidationException.class);
// S4-PARKED
// S4-PARKED         verify(documents, never()).upload(any());
// S4-PARKED         verify(partners, never()).findByIdForUpdate(any());
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     @Test
// S4-PARKED     void terminatedPartner_storesNothing() {
// S4-PARKED         usePartnerIn(PartnerStatus.TERMINATED);
// S4-PARKED
// S4-PARKED         assertThatThrownBy(() -> uploadJpeg(PartnerDocumentType.PAN_CARD))
// S4-PARKED                 .isInstanceOf(BusinessRuleException.class).hasMessageContaining("TERMINATED");
// S4-PARKED         verify(documents, never()).upload(any());
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     @Test
// S4-PARKED     void unknownPartner_isNotFound_andStoresNothing() {
// S4-PARKED         when(partners.findById(PARTNER_ID)).thenReturn(Optional.empty());
// S4-PARKED
// S4-PARKED         assertThatThrownBy(() -> uploadJpeg(PartnerDocumentType.PAN_CARD)).isInstanceOf(ResourceNotFoundException.class);
// S4-PARKED         verify(documents, never()).upload(any());
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     // ---- remove -------------------------------------------------------------------------------------------
// S4-PARKED
// S4-PARKED     @Test
// S4-PARKED     void remove_deletesTheRowThenTheFile_andClearsTheKycVerification() {
// S4-PARKED         UUID documentId = onRecord(PartnerDocumentType.AADHAAR_BACK);
// S4-PARKED
// S4-PARKED         PartnerDocumentsView view = service.remove(PARTNER_ID, PartnerDocumentType.AADHAAR_BACK);
// S4-PARKED
// S4-PARKED         assertThat(rows).isEmpty();
// S4-PARKED         assertThat(kyc.isVerified()).isFalse();
// S4-PARKED         InOrder order = inOrder(partnerDocuments, documents);
// S4-PARKED         order.verify(partnerDocuments).delete(any(PartnerDocument.class));
// S4-PARKED         order.verify(documents).delete(documentId);
// S4-PARKED         assertThat(view.documents()).isEmpty();
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     @Test
// S4-PARKED     void remove_whenThereIsNoFile_isNotAnError_andChangesNothing() {
// S4-PARKED         PartnerDocumentsView view = service.remove(PARTNER_ID, PartnerDocumentType.PAN_CARD);
// S4-PARKED
// S4-PARKED         assertThat(view.documents()).isEmpty();
// S4-PARKED         assertThat(kyc.isVerified()).isTrue();
// S4-PARKED         verify(documents, never()).delete(any());
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     @Test
// S4-PARKED     void remove_terminatedPartner_isReadOnly() {
// S4-PARKED         onRecord(PartnerDocumentType.PAN_CARD);
// S4-PARKED         usePartnerIn(PartnerStatus.TERMINATED);
// S4-PARKED
// S4-PARKED         assertThatThrownBy(() -> service.remove(PARTNER_ID, PartnerDocumentType.PAN_CARD))
// S4-PARKED                 .isInstanceOf(BusinessRuleException.class);
// S4-PARKED         assertThat(rows).hasSize(1);
// S4-PARKED         verify(documents, never()).delete(any());
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     // ---- download and list --------------------------------------------------------------------------------
// S4-PARKED
// S4-PARKED     @Test
// S4-PARKED     void download_returnsTheBytes_underAServerBuiltName() {
// S4-PARKED         UUID documentId = onRecord(PartnerDocumentType.PAN_CARD);
// S4-PARKED         when(documents.download(documentId)).thenReturn(new DocumentContent("my scan.jpg", "image/jpeg", JPEG));
// S4-PARKED
// S4-PARKED         PartnerDocumentFile file = service.download(PARTNER_ID, PartnerDocumentType.PAN_CARD);
// S4-PARKED
// S4-PARKED         assertThat(file.fileName()).isEqualTo(partner.getPartnerCode() + "-PAN_CARD.jpg");
// S4-PARKED         assertThat(file.contentType()).isEqualTo("image/jpeg");
// S4-PARKED         assertThat(file.content()).isEqualTo(JPEG);
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     @Test
// S4-PARKED     void download_typeNotUploaded_isNotFound() {
// S4-PARKED         assertThatThrownBy(() -> service.download(PARTNER_ID, PartnerDocumentType.BANK_PASSBOOK))
// S4-PARKED                 .isInstanceOf(ResourceNotFoundException.class).hasMessageContaining("BANK_PASSBOOK");
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     @Test
// S4-PARKED     void list_ekycPartnerWithThePanCard_isReadyForKyc_inTypeOrder() {
// S4-PARKED         kyc.markAadhaarVerifiedByEkyc(CLOCK.instant(), "stub-ref");
// S4-PARKED         onRecord(PartnerDocumentType.BANK_PASSBOOK);
// S4-PARKED         onRecord(PartnerDocumentType.PAN_CARD);
// S4-PARKED
// S4-PARKED         PartnerDocumentsView view = service.list(PARTNER_ID);
// S4-PARKED
// S4-PARKED         assertThat(view.documents()).extracting(PartnerDocumentView::documentType)
// S4-PARKED                 .containsExactly(PartnerDocumentType.PAN_CARD, PartnerDocumentType.BANK_PASSBOOK);
// S4-PARKED         assertThat(view.documents().getFirst().uploadedBy().userType()).isEqualTo(ActorType.SYSTEM);
// S4-PARKED         assertThat(view.missingForKycVerification()).isEmpty();
// S4-PARKED         assertThat(view.passbookUploaded()).isTrue();
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     @Test
// S4-PARKED     void list_unknownPartner_isNotFound() {
// S4-PARKED         when(partners.existsById(PARTNER_ID)).thenReturn(false);
// S4-PARKED
// S4-PARKED         assertThatThrownBy(() -> service.list(PARTNER_ID)).isInstanceOf(ResourceNotFoundException.class);
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     private PartnerBankDetail bankAccountVerifiedBy(PartnerBankVerificationMethod method) {
// S4-PARKED         PartnerBankDetail detail = new PartnerBankDetail(PARTNER_ID, "RAVI PATEL", "HDFC Bank", "50100012345678",
// S4-PARKED                 "HDFC0001234", CLOCK.instant());
// S4-PARKED         detail.markVerified(method, null, ADMIN_ID, CLOCK.instant());
// S4-PARKED         when(bankDetails.findByPartnerId(PARTNER_ID)).thenReturn(Optional.of(detail));
// S4-PARKED         return detail;
// S4-PARKED     }
// S4-PARKED }
