// S4-PARKED-NOTE: Partner documents (slice 4) - built on 2026-12-28 and parked the same day at the developer's
// S4-PARKED-NOTE: request. Every line of this file is commented out, so it is not compiled or tested.
// S4-PARKED-NOTE: To re-enable slice 4, follow docs/partner-module-guide.md section 7.
// S4-PARKED package in.anytimework.atwbackend.partner;
// S4-PARKED
// S4-PARKED import in.anytimework.atwbackend.document.FileStorageTestConfig;
// S4-PARKED import in.anytimework.atwbackend.document.application.DocumentService;
// S4-PARKED import in.anytimework.atwbackend.document.application.dto.UploadDocumentCommand;
// S4-PARKED import in.anytimework.atwbackend.partner.application.CreatePartnerCommand;
// S4-PARKED import in.anytimework.atwbackend.partner.application.CreatePartnerCommissionRuleCommand;
// S4-PARKED import in.anytimework.atwbackend.partner.application.PartnerBankDetailService;
// S4-PARKED import in.anytimework.atwbackend.partner.application.PartnerCommissionRuleService;
// S4-PARKED import in.anytimework.atwbackend.partner.application.PartnerDocumentFile;
// S4-PARKED import in.anytimework.atwbackend.partner.application.PartnerDocumentService;
// S4-PARKED import in.anytimework.atwbackend.partner.application.PartnerDocumentsView;
// S4-PARKED import in.anytimework.atwbackend.partner.application.PartnerKycService;
// S4-PARKED import in.anytimework.atwbackend.partner.application.PartnerService;
// S4-PARKED import in.anytimework.atwbackend.partner.application.PartnerStatusService;
// S4-PARKED import in.anytimework.atwbackend.partner.application.PartnerView;
// S4-PARKED import in.anytimework.atwbackend.partner.application.UpdatePartnerBankDetailCommand;
// S4-PARKED import in.anytimework.atwbackend.partner.domain.PartnerBankVerificationMethod;
// S4-PARKED import in.anytimework.atwbackend.partner.domain.PartnerDocumentType;
// S4-PARKED import in.anytimework.atwbackend.partner.domain.PartnerGender;
// S4-PARKED import in.anytimework.atwbackend.partner.domain.PartnerStatus;
// S4-PARKED import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
// S4-PARKED import org.junit.jupiter.api.AfterEach;
// S4-PARKED import org.junit.jupiter.api.BeforeEach;
// S4-PARKED import org.junit.jupiter.api.Test;
// S4-PARKED import org.springframework.beans.factory.annotation.Autowired;
// S4-PARKED import org.springframework.boot.test.context.SpringBootTest;
// S4-PARKED import org.springframework.context.annotation.Import;
// S4-PARKED import org.springframework.dao.DataIntegrityViolationException;
// S4-PARKED import org.springframework.jdbc.core.JdbcTemplate;
// S4-PARKED import org.springframework.test.context.ActiveProfiles;
// S4-PARKED
// S4-PARKED import java.math.BigDecimal;
// S4-PARKED import java.security.SecureRandom;
// S4-PARKED import java.time.LocalDate;
// S4-PARKED import java.util.ArrayList;
// S4-PARKED import java.util.List;
// S4-PARKED import java.util.UUID;
// S4-PARKED import java.util.concurrent.Callable;
// S4-PARKED import java.util.concurrent.CountDownLatch;
// S4-PARKED import java.util.concurrent.ExecutorService;
// S4-PARKED import java.util.concurrent.Executors;
// S4-PARKED import java.util.concurrent.Future;
// S4-PARKED import java.util.concurrent.TimeUnit;
// S4-PARKED
// S4-PARKED import static org.assertj.core.api.Assertions.assertThat;
// S4-PARKED import static org.assertj.core.api.Assertions.assertThatThrownBy;
// S4-PARKED
// S4-PARKED /**
// S4-PARKED  * Slice 4 against the real local Postgres (V95 itself is exercised) with the in-memory file store. Proves what a
// S4-PARKED  * Mockito test cannot: V95's constraints hold when the service is bypassed, a replaced file's record really is
// S4-PARKED  * gone, Verify KYC / PASSBOOK really read the uploaded documents, and two admins replacing the same file at the
// S4-PARKED  * same moment leave exactly one file behind.
// S4-PARKED  *
// S4-PARKED  * <p>The test database is shared and never rolled back: every value that must be unique is random, and each test
// S4-PARKED  * deletes the document rows and files it made (the partners stay, like in the other partner tests).</p>
// S4-PARKED  */
// S4-PARKED @SpringBootTest
// S4-PARKED @ActiveProfiles("test")
// S4-PARKED @Import(FileStorageTestConfig.class)
// S4-PARKED class PartnerDocumentIntegrationTest {
// S4-PARKED
// S4-PARKED     private static final SecureRandom RANDOM = new SecureRandom();
// S4-PARKED
// S4-PARKED     @Autowired
// S4-PARKED     private PartnerService partnerService;
// S4-PARKED     @Autowired
// S4-PARKED     private PartnerStatusService statusService;
// S4-PARKED     @Autowired
// S4-PARKED     private PartnerKycService kycService;
// S4-PARKED     @Autowired
// S4-PARKED     private PartnerBankDetailService bankDetailService;
// S4-PARKED     @Autowired
// S4-PARKED     private PartnerDocumentService documentService;
// S4-PARKED     @Autowired
// S4-PARKED     private PartnerCommissionRuleService ruleService;
// S4-PARKED     @Autowired
// S4-PARKED     private DocumentService documents;
// S4-PARKED     @Autowired
// S4-PARKED     private JdbcTemplate jdbc;
// S4-PARKED
// S4-PARKED     private final List<UUID> partners = new ArrayList<>();
// S4-PARKED
// S4-PARKED     @BeforeEach
// S4-PARKED     void makeOwnDefaultRule() {
// S4-PARKED         ruleService.makeDefault(ruleService.create(new CreatePartnerCommissionRuleCommand("Document IT default " + unique(),
// S4-PARKED                 null, new BigDecimal("10.00"), new BigDecimal("10.00"), null)).id());
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     @AfterEach
// S4-PARKED     void deleteTheDocumentsMade() {
// S4-PARKED         for (UUID partnerId : partners) {
// S4-PARKED             jdbc.update("DELETE FROM partner_document WHERE partner_id = ?", partnerId);
// S4-PARKED             jdbc.update("DELETE FROM documents WHERE owner_id = ? AND category = 'PARTNER_DOCUMENT'", partnerId);
// S4-PARKED         }
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     // ---- helpers ------------------------------------------------------------------------------------------
// S4-PARKED
// S4-PARKED     private static String unique() {
// S4-PARKED         return UUID.randomUUID().toString().substring(0, 8);
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     private static String digits(int count) {
// S4-PARKED         StringBuilder value = new StringBuilder();
// S4-PARKED         for (int i = 0; i < count; i++) {
// S4-PARKED             value.append(RANDOM.nextInt(10));
// S4-PARKED         }
// S4-PARKED         return value.toString();
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     private static char letter() {
// S4-PARKED         return (char) ('A' + RANDOM.nextInt(26));
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     /** A manually registered partner (PENDING_APPROVAL, KYC not verified, no e-KYC mark). */
// S4-PARKED     private PartnerView newPartner() {
// S4-PARKED         String pan = "" + letter() + letter() + letter() + 'P' + letter() + digits(4) + letter();
// S4-PARKED         PartnerView partner = partnerService.create(new CreatePartnerCommand("Document IT Partner " + unique(),
// S4-PARKED                 LocalDate.of(1990, 5, 15), PartnerGender.FEMALE, null, "9" + digits(9),
// S4-PARKED                 "partner-doc-it-" + unique() + "@example.com", 1, (2 + RANDOM.nextInt(8)) + digits(11), pan, null, null));
// S4-PARKED         partners.add(partner.id());
// S4-PARKED         return partner;
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     private PartnerDocumentsView upload(UUID partnerId, PartnerDocumentType type) {
// S4-PARKED         return documentService.upload(partnerId, type, type.name().toLowerCase() + ".jpg", "image/jpeg",
// S4-PARKED                 PartnerTestFiles.JPEG);
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     private UUID documentIdOf(UUID partnerId, PartnerDocumentType type) {
// S4-PARKED         return jdbc.queryForObject("SELECT document_id FROM partner_document WHERE partner_id = ? AND document_type = ?",
// S4-PARKED                 UUID.class, partnerId, type.name());
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     private int documentRowsOf(UUID partnerId) {
// S4-PARKED         return jdbc.queryForObject("SELECT count(*) FROM documents WHERE owner_id = ? AND category = 'PARTNER_DOCUMENT'",
// S4-PARKED                 Integer.class, partnerId);
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     private boolean documentExists(UUID documentId) {
// S4-PARKED         return jdbc.queryForObject("SELECT count(*) FROM documents WHERE id = ?", Integer.class, documentId) == 1;
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     private boolean kycVerified(UUID partnerId) {
// S4-PARKED         return partnerService.get(partnerId).kyc().verified();
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     // ---- tests --------------------------------------------------------------------------------------------
// S4-PARKED
// S4-PARKED     @Test
// S4-PARKED     void v95Constraints_holdEvenWhenTheServiceIsBypassed() {
// S4-PARKED         UUID partnerId = newPartner().id();
// S4-PARKED         upload(partnerId, PartnerDocumentType.PAN_CARD);
// S4-PARKED         UUID panDocumentId = documentIdOf(partnerId, PartnerDocumentType.PAN_CARD);
// S4-PARKED         UUID spareDocumentId = documents.upload(new UploadDocumentCommand("PARTNER_DOCUMENT", partnerId, "spare.jpg",
// S4-PARKED                 "image/jpeg", PartnerTestFiles.JPEG)).id();
// S4-PARKED         String insert = "INSERT INTO partner_document (id, partner_id, document_type, document_id, uploaded_at) "
// S4-PARKED                 + "VALUES (gen_random_uuid(), ?, ?, ?, now())";
// S4-PARKED
// S4-PARKED         // a second file of the same type
// S4-PARKED         assertThatThrownBy(() -> jdbc.update(insert, partnerId, "PAN_CARD", spareDocumentId))
// S4-PARKED                 .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("uq_partner_document_type");
// S4-PARKED         // an unknown type
// S4-PARKED         assertThatThrownBy(() -> jdbc.update(insert, partnerId, "SELFIE", spareDocumentId))
// S4-PARKED                 .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("chk_partner_document_type");
// S4-PARKED         // one stored file used by two rows
// S4-PARKED         assertThatThrownBy(() -> jdbc.update(insert, partnerId, "AADHAAR_BACK", panDocumentId))
// S4-PARKED                 .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("uq_partner_document_document");
// S4-PARKED         // a file still referenced cannot be deleted
// S4-PARKED         assertThatThrownBy(() -> jdbc.update("DELETE FROM documents WHERE id = ?", panDocumentId))
// S4-PARKED                 .isInstanceOf(DataIntegrityViolationException.class);
// S4-PARKED         documents.delete(spareDocumentId);
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     @Test
// S4-PARKED     void manualPartner_verifyNeedsAllThreeKycFiles_andReplacingOneUnverifiesKyc_butKeepsThePartnerActive() {
// S4-PARKED         UUID partnerId = newPartner().id();
// S4-PARKED         assertThatThrownBy(() -> kycService.verify(partnerId))
// S4-PARKED                 .isInstanceOf(BusinessRuleException.class)
// S4-PARKED                 .hasMessage("Upload these documents before verifying KYC: PAN_CARD, AADHAAR_FRONT, AADHAAR_BACK.");
// S4-PARKED
// S4-PARKED         upload(partnerId, PartnerDocumentType.PAN_CARD);
// S4-PARKED         upload(partnerId, PartnerDocumentType.AADHAAR_FRONT);
// S4-PARKED         PartnerDocumentsView ready = upload(partnerId, PartnerDocumentType.AADHAAR_BACK);
// S4-PARKED         assertThat(ready.missingForKycVerification()).isEmpty();
// S4-PARKED         assertThat(ready.documents()).hasSize(3);
// S4-PARKED         assertThat(kycService.verify(partnerId).verified()).isTrue();
// S4-PARKED         statusService.updateStatus(partnerId, PartnerStatus.ACTIVE, null);
// S4-PARKED
// S4-PARKED         UUID oldPanDocumentId = documentIdOf(partnerId, PartnerDocumentType.PAN_CARD);
// S4-PARKED         documentService.upload(partnerId, PartnerDocumentType.PAN_CARD, "pan.pdf", "application/pdf", PartnerTestFiles.PDF);
// S4-PARKED
// S4-PARKED         assertThat(kycVerified(partnerId)).isFalse();
// S4-PARKED         assertThat(partnerService.get(partnerId).status()).isEqualTo(PartnerStatus.ACTIVE);
// S4-PARKED         assertThat(documentExists(oldPanDocumentId)).isFalse();
// S4-PARKED         assertThat(documentRowsOf(partnerId)).isEqualTo(3);
// S4-PARKED         PartnerDocumentFile file = documentService.download(partnerId, PartnerDocumentType.PAN_CARD);
// S4-PARKED         assertThat(file.content()).isEqualTo(PartnerTestFiles.PDF);
// S4-PARKED         assertThat(file.contentType()).isEqualTo("application/pdf");
// S4-PARKED         assertThat(file.fileName()).endsWith("-PAN_CARD.pdf");
// S4-PARKED         assertThat(kycService.verify(partnerId).verified()).isTrue();
// S4-PARKED
// S4-PARKED         UUID backDocumentId = documentIdOf(partnerId, PartnerDocumentType.AADHAAR_BACK);
// S4-PARKED         PartnerDocumentsView afterRemove = documentService.remove(partnerId, PartnerDocumentType.AADHAAR_BACK);
// S4-PARKED
// S4-PARKED         assertThat(afterRemove.missingForKycVerification()).containsExactly(PartnerDocumentType.AADHAAR_BACK);
// S4-PARKED         assertThat(kycVerified(partnerId)).isFalse();
// S4-PARKED         assertThat(documentExists(backDocumentId)).isFalse();
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     @Test
// S4-PARKED     void ekycPartner_canBeVerifiedWithOnlyThePanCard() {
// S4-PARKED         UUID partnerId = newPartner().id();
// S4-PARKED         jdbc.update("UPDATE partner_kyc SET aadhaar_ekyc_verified_at = now(), aadhaar_ekyc_reference = 'doc-it' "
// S4-PARKED                 + "WHERE partner_id = ?", partnerId);
// S4-PARKED         assertThatThrownBy(() -> kycService.verify(partnerId))
// S4-PARKED                 .isInstanceOf(BusinessRuleException.class).hasMessageEndingWith(": PAN_CARD.");
// S4-PARKED
// S4-PARKED         PartnerDocumentsView view = upload(partnerId, PartnerDocumentType.PAN_CARD);
// S4-PARKED
// S4-PARKED         assertThat(view.missingForKycVerification()).isEmpty();
// S4-PARKED         assertThat(kycService.verify(partnerId).verified()).isTrue();
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     @Test
// S4-PARKED     void passbookVerification_needsThePassbookFile_andReplacingItClearsOnlyAPassbookVerification() {
// S4-PARKED         UUID partnerId = newPartner().id();
// S4-PARKED         bankDetailService.upsert(partnerId, new UpdatePartnerBankDetailCommand("DOC IT HOLDER", "Doc IT Bank",
// S4-PARKED                 digits(12), "SBIN0001234"));
// S4-PARKED         assertThatThrownBy(() -> bankDetailService.verify(partnerId, PartnerBankVerificationMethod.PASSBOOK))
// S4-PARKED                 .isInstanceOf(BusinessRuleException.class).hasMessageContaining("BANK_PASSBOOK");
// S4-PARKED
// S4-PARKED         assertThat(upload(partnerId, PartnerDocumentType.BANK_PASSBOOK).passbookUploaded()).isTrue();
// S4-PARKED         assertThat(bankDetailService.verify(partnerId, PartnerBankVerificationMethod.PASSBOOK).verified()).isTrue();
// S4-PARKED
// S4-PARKED         upload(partnerId, PartnerDocumentType.BANK_PASSBOOK);
// S4-PARKED         assertThat(partnerService.get(partnerId).bankDetail().verified()).isFalse();
// S4-PARKED
// S4-PARKED         assertThat(bankDetailService.verify(partnerId, PartnerBankVerificationMethod.PENNY_DROP).verified()).isTrue();
// S4-PARKED         upload(partnerId, PartnerDocumentType.BANK_PASSBOOK);
// S4-PARKED         assertThat(partnerService.get(partnerId).bankDetail().verified()).isTrue();
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     /**
// S4-PARKED      * Two admins replace the PAN card at the same moment: the partner row lock makes the two "record it" steps run
// S4-PARKED      * one after the other, and each deletes the file it replaced - so exactly one file is left, and it is the one
// S4-PARKED      * on record.
// S4-PARKED      */
// S4-PARKED     @Test
// S4-PARKED     void twoReplacementsAtTheSameMoment_leaveExactlyOneFile_theOneOnRecord() throws Exception {
// S4-PARKED         UUID partnerId = newPartner().id();
// S4-PARKED         upload(partnerId, PartnerDocumentType.PAN_CARD);
// S4-PARKED         CountDownLatch startTogether = new CountDownLatch(1);
// S4-PARKED         ExecutorService pool = Executors.newFixedThreadPool(2);
// S4-PARKED         try {
// S4-PARKED             Callable<PartnerDocumentsView> replace = () -> {
// S4-PARKED                 startTogether.await();
// S4-PARKED                 return upload(partnerId, PartnerDocumentType.PAN_CARD);
// S4-PARKED             };
// S4-PARKED             Future<PartnerDocumentsView> first = pool.submit(replace);
// S4-PARKED             Future<PartnerDocumentsView> second = pool.submit(replace);
// S4-PARKED             startTogether.countDown();
// S4-PARKED             first.get(30, TimeUnit.SECONDS);
// S4-PARKED             second.get(30, TimeUnit.SECONDS);
// S4-PARKED         } finally {
// S4-PARKED             pool.shutdownNow();
// S4-PARKED         }
// S4-PARKED
// S4-PARKED         assertThat(jdbc.queryForObject("SELECT count(*) FROM partner_document WHERE partner_id = ?", Integer.class,
// S4-PARKED                 partnerId)).isEqualTo(1);
// S4-PARKED         UUID current = documentIdOf(partnerId, PartnerDocumentType.PAN_CARD);
// S4-PARKED         assertThat(jdbc.queryForList("SELECT id FROM documents WHERE owner_id = ? AND category = 'PARTNER_DOCUMENT'",
// S4-PARKED                 UUID.class, partnerId)).containsExactly(current);
// S4-PARKED     }
// S4-PARKED
// S4-PARKED     @Test
// S4-PARKED     void terminatedPartner_documentsCanBeListedAndOpened_butNotChanged() {
// S4-PARKED         UUID partnerId = newPartner().id();
// S4-PARKED         PartnerTestFiles.uploadKycDocuments(documentService, partnerId);
// S4-PARKED         kycService.verify(partnerId);
// S4-PARKED         statusService.updateStatus(partnerId, PartnerStatus.ACTIVE, null);
// S4-PARKED         statusService.updateStatus(partnerId, PartnerStatus.TERMINATED, "Document IT");
// S4-PARKED
// S4-PARKED         assertThatThrownBy(() -> upload(partnerId, PartnerDocumentType.BANK_PASSBOOK))
// S4-PARKED                 .isInstanceOf(BusinessRuleException.class).hasMessageContaining("TERMINATED");
// S4-PARKED         assertThatThrownBy(() -> documentService.remove(partnerId, PartnerDocumentType.PAN_CARD))
// S4-PARKED                 .isInstanceOf(BusinessRuleException.class);
// S4-PARKED         assertThat(documentService.list(partnerId).documents()).hasSize(3);
// S4-PARKED         assertThat(documentService.download(partnerId, PartnerDocumentType.PAN_CARD).content())
// S4-PARKED                 .isEqualTo(PartnerTestFiles.JPEG);
// S4-PARKED         assertThat(documentRowsOf(partnerId)).isEqualTo(3);
// S4-PARKED     }
// S4-PARKED }
