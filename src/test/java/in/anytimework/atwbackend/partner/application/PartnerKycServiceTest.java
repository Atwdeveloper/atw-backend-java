package in.anytimework.atwbackend.partner.application;

import in.anytimework.atwbackend.partner.domain.Partner;
// S4-PARKED import in.anytimework.atwbackend.partner.domain.PartnerDocument;
// S4-PARKED import in.anytimework.atwbackend.partner.domain.PartnerDocumentRepository;
// S4-PARKED import in.anytimework.atwbackend.partner.domain.PartnerDocumentType;
import in.anytimework.atwbackend.partner.domain.PartnerKyc;
import in.anytimework.atwbackend.partner.domain.PartnerKycRepository;
import in.anytimework.atwbackend.partner.domain.PartnerRepository;
import in.anytimework.atwbackend.partner.domain.PartnerStatus;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ConflictException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.security.PartnerIdentityNumberHasher;
import in.anytimework.atwbackend.shared.security.jwt.CurrentAdmin;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
// S4-PARKED import java.util.Arrays;
// S4-PARKED import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Unit tests for {@link PartnerKycService}: a real change clears the verification, a no-op keeps it. */
class PartnerKycServiceTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-23T06:30:00Z"), ZoneId.of("Asia/Kolkata"));
    private static final UUID PARTNER_ID = UUID.randomUUID();
    private static final UUID ADMIN_ID = UUID.randomUUID();

    private final PartnerRepository partners = mock(PartnerRepository.class);
    private final PartnerKycRepository kycs = mock(PartnerKycRepository.class);
    // S4-PARKED private final PartnerDocumentRepository partnerDocuments = mock(PartnerDocumentRepository.class);
    private final PartnerIdentityNumberHasher hasher = mock(PartnerIdentityNumberHasher.class);
    private final PartnerViewAssembler views = mock(PartnerViewAssembler.class);
    private final CurrentAdmin currentAdmin = mock(CurrentAdmin.class);

    private Partner partner;
    private PartnerKyc kyc;

    private PartnerKycService service() {
        return new PartnerKycService(partners, kycs,
                // S4-PARKED partnerDocuments,
                hasher, views, currentAdmin, CLOCK);
    }

    // S4-PARKED private void uploaded(PartnerDocumentType... types) {
    // S4-PARKED     List<PartnerDocument> rows = Arrays.stream(types)
    // S4-PARKED             .map(type -> new PartnerDocument(PARTNER_ID, type, UUID.randomUUID(), ADMIN_ID, CLOCK.instant()))
    // S4-PARKED             .toList();
    // S4-PARKED     when(partnerDocuments.findByPartnerId(PARTNER_ID)).thenReturn(rows);
    // S4-PARKED }

    @BeforeEach
    void setUp() {
        partner = PartnerTestData.partner("PRT0000001", "Ravi", "9876543210", "ravi@example.com", null);
        ReflectionTestUtils.setField(partner, "id", PARTNER_ID);
        when(partners.findByIdForUpdate(PARTNER_ID)).thenReturn(Optional.of(partner));
        kyc = new PartnerKyc(PARTNER_ID, "234567890123", "old-aadhaar-hash", "ABCPE1234F", "old-pan-hash");
        kyc.markVerified(UUID.randomUUID(), CLOCK.instant());
        when(kycs.findByPartnerId(PARTNER_ID)).thenReturn(Optional.of(kyc));
        when(kycs.saveAndFlush(any(PartnerKyc.class))).thenAnswer(inv -> inv.getArgument(0));
        when(hasher.hash("234567890123")).thenReturn("old-aadhaar-hash");
        when(hasher.hash("ABCPE1234F")).thenReturn("old-pan-hash");
        when(hasher.hash("999988887777")).thenReturn("new-aadhaar-hash");
        when(currentAdmin.id()).thenReturn(Optional.of(ADMIN_ID));
    }

    @Test
    void update_withANewNumber_replacesItAndClearsTheVerification() {
        service().update(PARTNER_ID, new UpdatePartnerKycCommand("999988887777", "ABCPE1234F"));

        assertThat(kyc.getAadhaarNumber()).isEqualTo("999988887777");
        assertThat(kyc.getAadhaarNumberHash()).isEqualTo("new-aadhaar-hash");
        assertThat(kyc.isVerified()).isFalse();
        assertThat(kyc.getVerifiedByAdminId()).isNull();
        verify(kycs).saveAndFlush(kyc);
    }

    @Test
    void update_withTheNumbersAlreadyOnFile_changesNothing_andKeepsTheVerification() {
        service().update(PARTNER_ID, new UpdatePartnerKycCommand("234567890123", "ABCPE1234F"));

        assertThat(kyc.isVerified()).isTrue();
        verify(kycs, never()).saveAndFlush(any());
    }

    /** e-KYC confirmed the OLD Aadhaar number: a different number must not keep that mark. */
    @Test
    void update_withANewAadhaar_alsoRemovesTheEkycMark() {
        kyc.markAadhaarVerifiedByEkyc(CLOCK.instant(), "stub-ref-1");

        service().update(PARTNER_ID, new UpdatePartnerKycCommand("999988887777", "ABCPE1234F"));

        assertThat(kyc.isAadhaarVerifiedByEkyc()).isFalse();
        assertThat(kyc.getAadhaarEkycVerifiedAt()).isNull();
        assertThat(kyc.getAadhaarEkycReference()).isNull();
    }

    /** Only the PAN changed: the Aadhaar is still the e-KYC-confirmed one, but the admin must check the new PAN. */
    @Test
    void update_withOnlyANewPan_keepsTheEkycMark_butClearsTheAdminsVerification() {
        when(hasher.hash("ABCPF5678G")).thenReturn("new-pan-hash");
        kyc.markAadhaarVerifiedByEkyc(CLOCK.instant(), "stub-ref-1");

        service().update(PARTNER_ID, new UpdatePartnerKycCommand("234567890123", "ABCPF5678G"));

        assertThat(kyc.isAadhaarVerifiedByEkyc()).isTrue();
        assertThat(kyc.getAadhaarEkycReference()).isEqualTo("stub-ref-1");
        assertThat(kyc.isVerified()).isFalse();
        verify(kycs).saveAndFlush(kyc);
    }

    @Test
    void update_aadhaarOfAnotherPartner_isConflict() {
        when(kycs.existsByAadhaarNumberHashAndPartnerIdNot("new-aadhaar-hash", PARTNER_ID)).thenReturn(true);

        assertThatThrownBy(() -> service().update(PARTNER_ID, new UpdatePartnerKycCommand("999988887777", "ABCPE1234F")))
                .isInstanceOf(ConflictException.class).hasMessageContaining("Aadhaar");
        assertThat(kyc.getAadhaarNumber()).isEqualTo("234567890123");
    }

    @Test
    void update_activePartner_staysActive_butKycBecomesUnverified() {
        partner.changeStatus(PartnerStatus.ACTIVE, null, CLOCK.instant());

        service().update(PARTNER_ID, new UpdatePartnerKycCommand("999988887777", "ABCPE1234F"));

        assertThat(partner.getStatus()).isEqualTo(PartnerStatus.ACTIVE);
        assertThat(kyc.isVerified()).isFalse();
    }

    @Test
    void update_terminatedPartner_isReadOnly() {
        partner.changeStatus(PartnerStatus.ACTIVE, null, CLOCK.instant());
        partner.changeStatus(PartnerStatus.TERMINATED, "exit", CLOCK.instant());

        assertThatThrownBy(() -> service().update(PARTNER_ID, new UpdatePartnerKycCommand("999988887777", "ABCPE1234F")))
                .isInstanceOf(BusinessRuleException.class);
    }

    @Test
    void verify_unverifiedKyc_recordsTheAdminAndTime() {
        PartnerKyc unverified = new PartnerKyc(PARTNER_ID, "234567890123", "h1", "ABCPE1234F", "h2");
        when(kycs.findByPartnerId(PARTNER_ID)).thenReturn(Optional.of(unverified));
        // S4-PARKED uploaded(PartnerDocumentType.PAN_CARD, PartnerDocumentType.AADHAAR_FRONT, PartnerDocumentType.AADHAAR_BACK);

        service().verify(PARTNER_ID);

        assertThat(unverified.isVerified()).isTrue();
        assertThat(unverified.getVerifiedAt()).isEqualTo(CLOCK.instant());
        assertThat(unverified.getVerifiedByAdminId()).isEqualTo(ADMIN_ID);
    }

    // S4-PARKED-NOTE: partner documents (slice 4) are parked - see docs/partner-module-guide.md section 7.
    // S4-PARKED @Test
    // S4-PARKED void verify_withDocumentsMissing_isRefused_andNamesThemInOrder() {
    // S4-PARKED     PartnerKyc unverified = new PartnerKyc(PARTNER_ID, "234567890123", "h1", "ABCPE1234F", "h2");
    // S4-PARKED     when(kycs.findByPartnerId(PARTNER_ID)).thenReturn(Optional.of(unverified));
    // S4-PARKED     uploaded(PartnerDocumentType.AADHAAR_BACK, PartnerDocumentType.BANK_PASSBOOK);
    // S4-PARKED
    // S4-PARKED     assertThatThrownBy(() -> service().verify(PARTNER_ID))
    // S4-PARKED             .isInstanceOf(BusinessRuleException.class)
    // S4-PARKED             .hasMessage("Upload these documents before verifying KYC: PAN_CARD, AADHAAR_FRONT.");
    // S4-PARKED     assertThat(unverified.isVerified()).isFalse();
    // S4-PARKED     verify(kycs, never()).saveAndFlush(any());
    // S4-PARKED }
    // S4-PARKED
    // S4-PARKED /** e-KYC already confirmed the Aadhaar, so only the PAN card is needed (developer's decision, 2026-12-28). */
    // S4-PARKED @Test
    // S4-PARKED void verify_ekycPartner_needsOnlyThePanCard() {
    // S4-PARKED     PartnerKyc unverified = new PartnerKyc(PARTNER_ID, "234567890123", "h1", "ABCPE1234F", "h2");
    // S4-PARKED     unverified.markAadhaarVerifiedByEkyc(CLOCK.instant(), "stub-ref");
    // S4-PARKED     when(kycs.findByPartnerId(PARTNER_ID)).thenReturn(Optional.of(unverified));
    // S4-PARKED     uploaded(PartnerDocumentType.PAN_CARD);
    // S4-PARKED
    // S4-PARKED     service().verify(PARTNER_ID);
    // S4-PARKED
    // S4-PARKED     assertThat(unverified.isVerified()).isTrue();
    // S4-PARKED }
    // S4-PARKED
    // S4-PARKED @Test
    // S4-PARKED void verify_ekycPartner_withoutThePanCard_isRefused() {
    // S4-PARKED     PartnerKyc unverified = new PartnerKyc(PARTNER_ID, "234567890123", "h1", "ABCPE1234F", "h2");
    // S4-PARKED     unverified.markAadhaarVerifiedByEkyc(CLOCK.instant(), "stub-ref");
    // S4-PARKED     when(kycs.findByPartnerId(PARTNER_ID)).thenReturn(Optional.of(unverified));
    // S4-PARKED     uploaded(PartnerDocumentType.AADHAAR_FRONT, PartnerDocumentType.AADHAAR_BACK);
    // S4-PARKED
    // S4-PARKED     assertThatThrownBy(() -> service().verify(PARTNER_ID))
    // S4-PARKED             .isInstanceOf(BusinessRuleException.class)
    // S4-PARKED             .hasMessage("Upload these documents before verifying KYC: PAN_CARD.");
    // S4-PARKED }

    @Test
    void verify_alreadyVerified_changesNothing() {
        UUID firstVerifier = kyc.getVerifiedByAdminId();

        service().verify(PARTNER_ID);

        assertThat(kyc.getVerifiedByAdminId()).isEqualTo(firstVerifier);
        verify(kycs, never()).saveAndFlush(any());
    }

    @Test
    void unknownPartner_isNotFound() {
        UUID unknown = UUID.randomUUID();
        when(partners.findByIdForUpdate(unknown)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service().verify(unknown)).isInstanceOf(ResourceNotFoundException.class);
    }
}
