package in.anytimework.atwbackend.partner.application;

import in.anytimework.atwbackend.partner.domain.Partner;
import in.anytimework.atwbackend.partner.domain.PartnerBankDetail;
import in.anytimework.atwbackend.partner.domain.PartnerBankDetailRepository;
import in.anytimework.atwbackend.partner.domain.PartnerBankVerificationMethod;
// S4-PARKED import in.anytimework.atwbackend.partner.domain.PartnerDocumentRepository;
// S4-PARKED import in.anytimework.atwbackend.partner.domain.PartnerDocumentType;
import in.anytimework.atwbackend.partner.domain.PartnerRepository;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ConflictException;
import in.anytimework.atwbackend.shared.security.jwt.CurrentAdmin;
import in.anytimework.atwbackend.worker.application.BankVerificationPort;
import in.anytimework.atwbackend.worker.application.BankVerificationResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link PartnerBankDetailService}. The transaction manager is a mock, so the explicit
 * transactions simply run their code - what is tested here is the business behaviour around them.
 */
class PartnerBankDetailServiceTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-23T06:30:00Z"), ZoneId.of("Asia/Kolkata"));
    private static final UUID PARTNER_ID = UUID.randomUUID();
    private static final UUID ADMIN_ID = UUID.randomUUID();

    private final PartnerRepository partners = mock(PartnerRepository.class);
    private final PartnerBankDetailRepository bankDetails = mock(PartnerBankDetailRepository.class);
    // S4-PARKED private final PartnerDocumentRepository partnerDocuments = mock(PartnerDocumentRepository.class);
    private final BankVerificationPort bankVerificationPort = mock(BankVerificationPort.class);
    private final PartnerViewAssembler views = mock(PartnerViewAssembler.class);
    private final CurrentAdmin currentAdmin = mock(CurrentAdmin.class);

    private Partner partner;

    private PartnerBankDetailService service() {
        return new PartnerBankDetailService(partners, bankDetails,
                // S4-PARKED partnerDocuments,
                bankVerificationPort, views, currentAdmin, CLOCK,
                mock(PlatformTransactionManager.class));
    }

    @BeforeEach
    void setUp() {
        partner = PartnerTestData.partner("PRT0000001", "Ravi", "9876543210", "ravi@example.com", null);
        ReflectionTestUtils.setField(partner, "id", PARTNER_ID);
        when(partners.findById(PARTNER_ID)).thenReturn(Optional.of(partner));
        when(partners.findByIdForUpdate(PARTNER_ID)).thenReturn(Optional.of(partner));
        when(bankDetails.saveAndFlush(any(PartnerBankDetail.class))).thenAnswer(inv -> inv.getArgument(0));
        when(currentAdmin.id()).thenReturn(Optional.of(ADMIN_ID));
    }

    private PartnerBankDetail onFile(String holderName) {
        PartnerBankDetail detail = new PartnerBankDetail(PARTNER_ID, holderName, "State Bank of India",
                "33412345678", "SBIN0001234", CLOCK.instant());
        when(bankDetails.findByPartnerId(PARTNER_ID)).thenReturn(Optional.of(detail));
        return detail;
    }

    private static UpdatePartnerBankDetailCommand command(String accountNumber) {
        return new UpdatePartnerBankDetailCommand(" RAVI PATEL ", "State Bank of India", accountNumber, "SBIN0001234");
    }

    // ---- upsert() ----------------------------------------------------------------------------------

    @Test
    void upsert_firstTime_createsTheAccount_withA24HourPayoutHold() {
        when(bankDetails.findByPartnerId(PARTNER_ID)).thenReturn(Optional.empty());

        service().upsert(PARTNER_ID, command("33412345678"));

        verify(bankDetails).saveAndFlush(org.mockito.ArgumentMatchers.argThat(d ->
                d.getAccountHolderName().equals("RAVI PATEL")
                        && d.getPayoutHoldUntil().equals(CLOCK.instant().plus(Duration.ofHours(24)))
                        && !d.isVerified()));
    }

    @Test
    void upsert_realChange_clearsTheVerification_andRestartsTheHold() {
        PartnerBankDetail detail = onFile("RAVI PATEL");
        detail.markVerified(PartnerBankVerificationMethod.PASSBOOK, null, ADMIN_ID, CLOCK.instant());

        service().upsert(PARTNER_ID, command("99988877766"));

        assertThat(detail.getAccountNumber()).isEqualTo("99988877766");
        assertThat(detail.isVerified()).isFalse();
        assertThat(detail.getVerificationMethod()).isNull();
        assertThat(detail.getPayoutHoldUntil()).isEqualTo(CLOCK.instant().plus(Duration.ofHours(24)));
    }

    @Test
    void upsert_sameDetails_changesNothing() {
        PartnerBankDetail detail = onFile("RAVI PATEL");
        detail.markVerified(PartnerBankVerificationMethod.PASSBOOK, null, ADMIN_ID, CLOCK.instant());

        service().upsert(PARTNER_ID, command("33412345678"));

        assertThat(detail.isVerified()).isTrue();
        assertThat(detail.getPayoutHoldUntil()).isEqualTo(CLOCK.instant());
        verify(bankDetails, never()).saveAndFlush(any());
    }

    // ---- verify() ----------------------------------------------------------------------------------

    @Test
    void verify_passbook_marksVerified_withoutCallingTheProvider() {
        PartnerBankDetail detail = onFile("RAVI PATEL");
        // S4-PARKED when(partnerDocuments.existsByPartnerIdAndDocumentType(PARTNER_ID, PartnerDocumentType.BANK_PASSBOOK))
        // S4-PARKED         .thenReturn(true);

        service().verify(PARTNER_ID, PartnerBankVerificationMethod.PASSBOOK);

        assertThat(detail.isVerified()).isTrue();
        assertThat(detail.getVerificationMethod()).isEqualTo(PartnerBankVerificationMethod.PASSBOOK);
        assertThat(detail.getVerificationRef()).isNull();
        assertThat(detail.getVerifiedByAdminId()).isEqualTo(ADMIN_ID);
        verify(bankVerificationPort, never()).verify(anyString(), anyString());
    }

    @Test
    void verify_pennyDrop_confirmed_storesTheProviderReference() {
        PartnerBankDetail detail = onFile("RAVI PATEL");
        when(bankVerificationPort.verify("33412345678", "SBIN0001234"))
                .thenReturn(new BankVerificationResult(true, null, "ref-123"));

        service().verify(PARTNER_ID, PartnerBankVerificationMethod.PENNY_DROP);

        assertThat(detail.isVerified()).isTrue();
        assertThat(detail.getVerificationMethod()).isEqualTo(PartnerBankVerificationMethod.PENNY_DROP);
        assertThat(detail.getVerificationRef()).isEqualTo("ref-123");
    }

    @Test
    void verify_pennyDrop_nameDiffersOnlyInCaseAndSpaces_isAMatch() {
        PartnerBankDetail detail = onFile("Ravi  Patel");
        when(bankVerificationPort.verify(anyString(), anyString()))
                .thenReturn(new BankVerificationResult(true, " RAVI PATEL", "ref-1"));

        service().verify(PARTNER_ID, PartnerBankVerificationMethod.PENNY_DROP);

        assertThat(detail.isVerified()).isTrue();
    }

    @Test
    void verify_pennyDrop_accountNotConfirmed_isBusinessRuleError_andNothingIsSaved() {
        PartnerBankDetail detail = onFile("RAVI PATEL");
        when(bankVerificationPort.verify(anyString(), anyString()))
                .thenReturn(new BankVerificationResult(false, null, "ref-x"));

        assertThatThrownBy(() -> service().verify(PARTNER_ID, PartnerBankVerificationMethod.PENNY_DROP))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("could not confirm");
        assertThat(detail.isVerified()).isFalse();
        verify(bankDetails, never()).saveAndFlush(any());
    }

    @Test
    void verify_pennyDrop_nameMismatch_isConflict() {
        PartnerBankDetail detail = onFile("RAVI PATEL");
        when(bankVerificationPort.verify(anyString(), anyString()))
                .thenReturn(new BankVerificationResult(true, "SOMEONE ELSE", "ref-x"));

        assertThatThrownBy(() -> service().verify(PARTNER_ID, PartnerBankVerificationMethod.PENNY_DROP))
                .isInstanceOf(ConflictException.class).hasMessageContaining("does not match");
        assertThat(detail.isVerified()).isFalse();
    }

    /** Another admin changed the account while the provider call was running: the old answer must not be saved. */
    @Test
    void verify_pennyDrop_detailsChangedDuringTheProviderCall_isConflict() {
        PartnerBankDetail beforeCall = new PartnerBankDetail(PARTNER_ID, "RAVI PATEL", "SBI", "33412345678",
                "SBIN0001234", CLOCK.instant());
        PartnerBankDetail afterCall = new PartnerBankDetail(PARTNER_ID, "RAVI PATEL", "SBI", "99988877766",
                "SBIN0001234", CLOCK.instant());
        ReflectionTestUtils.setField(afterCall, "version", 1L);
        when(bankDetails.findByPartnerId(PARTNER_ID)).thenReturn(Optional.of(beforeCall), Optional.of(afterCall));
        when(bankVerificationPort.verify(anyString(), anyString()))
                .thenReturn(new BankVerificationResult(true, null, "ref-1"));

        assertThatThrownBy(() -> service().verify(PARTNER_ID, PartnerBankVerificationMethod.PENNY_DROP))
                .isInstanceOf(ConflictException.class).hasMessageContaining("changed while");
        assertThat(afterCall.isVerified()).isFalse();
    }

    @Test
    void verify_alreadyVerified_doesNotCallTheProviderAgain() {
        PartnerBankDetail detail = onFile("RAVI PATEL");
        detail.markVerified(PartnerBankVerificationMethod.PASSBOOK, null, ADMIN_ID, CLOCK.instant());

        service().verify(PARTNER_ID, PartnerBankVerificationMethod.PENNY_DROP);

        verify(bankVerificationPort, never()).verify(anyString(), anyString());
        assertThat(detail.getVerificationMethod()).isEqualTo(PartnerBankVerificationMethod.PASSBOOK);
    }

    // S4-PARKED-NOTE: partner documents (slice 4) are parked - see docs/partner-module-guide.md section 7.
    // S4-PARKED /** Slice 4: the admin confirms by looking at the passbook, so its file must be on record. */
    // S4-PARKED @Test
    // S4-PARKED void verify_passbook_withoutThePassbookFile_isRefused_andNothingIsSaved() {
    // S4-PARKED     PartnerBankDetail detail = onFile("RAVI PATEL");
    // S4-PARKED
    // S4-PARKED     assertThatThrownBy(() -> service().verify(PARTNER_ID, PartnerBankVerificationMethod.PASSBOOK))
    // S4-PARKED             .isInstanceOf(BusinessRuleException.class)
    // S4-PARKED             .hasMessageContaining("BANK_PASSBOOK");
    // S4-PARKED     assertThat(detail.isVerified()).isFalse();
    // S4-PARKED     verify(bankDetails, never()).saveAndFlush(any());
    // S4-PARKED }
    // S4-PARKED
    // S4-PARKED @Test
    // S4-PARKED void verify_pennyDrop_doesNotNeedThePassbookFile() {
    // S4-PARKED     PartnerBankDetail detail = onFile("RAVI PATEL");
    // S4-PARKED     when(bankVerificationPort.verify(anyString(), anyString()))
    // S4-PARKED             .thenReturn(new BankVerificationResult(true, "RAVI PATEL", "pd-ref-9"));
    // S4-PARKED
    // S4-PARKED     service().verify(PARTNER_ID, PartnerBankVerificationMethod.PENNY_DROP);
    // S4-PARKED
    // S4-PARKED     assertThat(detail.isVerified()).isTrue();
    // S4-PARKED     verify(partnerDocuments, never()).existsByPartnerIdAndDocumentType(any(), any());
    // S4-PARKED }

    @Test
    void verify_withoutBankDetails_isBusinessRuleError() {
        when(bankDetails.findByPartnerId(PARTNER_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service().verify(PARTNER_ID, PartnerBankVerificationMethod.PASSBOOK))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("No bank details");
        assertThatThrownBy(() -> service().verify(PARTNER_ID, PartnerBankVerificationMethod.PENNY_DROP))
                .isInstanceOf(BusinessRuleException.class);
    }
}
