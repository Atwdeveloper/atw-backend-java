package in.anytimework.atwbackend.partner.application;

import in.anytimework.atwbackend.identity.application.lookup.AdminActorLookupService;
import in.anytimework.atwbackend.partner.domain.Partner;
import in.anytimework.atwbackend.partner.domain.PartnerCompanyLinkRepository;
import in.anytimework.atwbackend.partner.domain.PartnerWorkerLinkRepository;
import in.anytimework.atwbackend.partner.domain.PartnerAddressRepository;
import in.anytimework.atwbackend.partner.domain.PartnerBankDetail;
import in.anytimework.atwbackend.partner.domain.PartnerBankDetailRepository;
import in.anytimework.atwbackend.partner.domain.PartnerBankVerificationMethod;
import in.anytimework.atwbackend.partner.domain.PartnerCommissionRuleRepository;
import in.anytimework.atwbackend.partner.domain.PartnerGender;
import in.anytimework.atwbackend.partner.domain.PartnerKyc;
import in.anytimework.atwbackend.partner.domain.PartnerKycRepository;
import in.anytimework.atwbackend.partner.domain.PartnerRuleAssignmentRepository;
import in.anytimework.atwbackend.shared.kernel.ActorType;
import in.anytimework.atwbackend.shared.security.PermissionChecker;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Masking lives in exactly one place - {@link PartnerViewAssembler} - so it is tested here directly. */
class PartnerViewAssemblerTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-23T06:30:00Z"), ZoneId.of("Asia/Kolkata"));
    private static final UUID PARTNER_ID = UUID.randomUUID();
    private static final UUID ADMIN_ID = UUID.randomUUID();

    private final PartnerKycRepository kycs = mock(PartnerKycRepository.class);
    private final PartnerBankDetailRepository bankDetails = mock(PartnerBankDetailRepository.class);
    private final PartnerAddressRepository addresses = mock(PartnerAddressRepository.class);
    private final PartnerRuleAssignmentRepository ruleAssignments = mock(PartnerRuleAssignmentRepository.class);
    private final PartnerCommissionRuleRepository rules = mock(PartnerCommissionRuleRepository.class);
    private final PartnerCompanyLinkRepository companyLinks = mock(PartnerCompanyLinkRepository.class);
    private final PartnerWorkerLinkRepository workerLinks = mock(PartnerWorkerLinkRepository.class);
    private final PermissionChecker permissionChecker = mock(PermissionChecker.class);
    private final AdminActorLookupService adminActorLookup = mock(AdminActorLookupService.class);

    private Partner partner;

    private PartnerViewAssembler assembler() {
        return new PartnerViewAssembler(kycs, bankDetails, addresses, ruleAssignments, rules, companyLinks, workerLinks,
                permissionChecker, adminActorLookup, CLOCK);
    }

    @BeforeEach
    void setUp() {
        partner = PartnerTestData.partner("PRT0000001", "Ravi", "9876543210", "ravi@example.com", 5);
        ReflectionTestUtils.setField(partner, "id", PARTNER_ID);
        PartnerKyc kyc = new PartnerKyc(PARTNER_ID, "234567890123", "h1", "ABCPE1234F", "h2");
        kyc.markVerified(ADMIN_ID, CLOCK.instant());
        when(kycs.findByPartnerId(PARTNER_ID)).thenReturn(Optional.of(kyc));
        PartnerBankDetail bank = new PartnerBankDetail(PARTNER_ID, "RAVI PATEL", "SBI", "33412345678", "SBIN0001234",
                CLOCK.instant());
        when(bankDetails.findByPartnerId(PARTNER_ID)).thenReturn(Optional.of(bank));
        when(addresses.findByPartnerId(PARTNER_ID)).thenReturn(List.of());
        when(ruleAssignments.findFirstByPartnerIdAndStatusAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
                any(), any(), any())).thenReturn(Optional.empty());
        when(adminActorLookup.findNames(anySet())).thenReturn(Map.of(ADMIN_ID, "Asha Admin"));
    }

    @Test
    void withoutViewSensitive_aadhaarPanAndAccountShowOnlyTheLast4() {
        when(permissionChecker.has("partner.view_sensitive")).thenReturn(false);

        PartnerView view = assembler().toView(partner);

        assertThat(view.kyc().aadhaarNumber()).isEqualTo("********0123");
        assertThat(view.kyc().panNumber()).isEqualTo("******234F");
        assertThat(view.bankDetail().accountNumber()).isEqualTo("*******5678");
        assertThat(view.bankDetail().ifscCode()).isEqualTo("SBIN0001234");
        assertThat(view.mobileNumber()).isEqualTo("9876543210");
    }

    @Test
    void withViewSensitive_numbersAreShownInFull() {
        when(permissionChecker.has("partner.view_sensitive")).thenReturn(true);

        PartnerView view = assembler().toView(partner);

        assertThat(view.kyc().aadhaarNumber()).isEqualTo("234567890123");
        assertThat(view.kyc().panNumber()).isEqualTo("ABCPE1234F");
        assertThat(view.bankDetail().accountNumber()).isEqualTo("33412345678");
    }

    @Test
    void verifiedBy_isTheVerifyingAdmin_andNullWhileUnverified() {
        PartnerView view = assembler().toView(partner);

        assertThat(view.kyc().verifiedBy().id()).isEqualTo(ADMIN_ID);
        assertThat(view.kyc().verifiedBy().name()).isEqualTo("Asha Admin");
        assertThat(view.kyc().verifiedBy().userType()).isEqualTo(ActorType.ADMIN);
        assertThat(view.bankDetail().verified()).isFalse();
        assertThat(view.bankDetail().verifiedBy()).isNull();
        verify(adminActorLookup).findNames(Set.of(ADMIN_ID));
    }

    @Test
    void nothingVerified_skipsTheAdminNameLookupEntirely() {
        PartnerBankDetail bank = new PartnerBankDetail(PARTNER_ID, "RAVI PATEL", "SBI", "33412345678", "SBIN0001234",
                CLOCK.instant());
        assertThat(bank.isVerified()).isFalse();

        assembler().toBankView(bank);

        verify(adminActorLookup, never()).findNames(any());
    }

    @Test
    void bankVerifiedByPennyDrop_showsMethodAndReference() {
        PartnerBankDetail bank = new PartnerBankDetail(PARTNER_ID, "RAVI PATEL", "SBI", "33412345678", "SBIN0001234",
                CLOCK.instant());
        bank.markVerified(PartnerBankVerificationMethod.PENNY_DROP, "ref-9", ADMIN_ID, CLOCK.instant());

        PartnerBankDetailView view = assembler().toBankView(bank);

        assertThat(view.verified()).isTrue();
        assertThat(view.verificationMethod()).isEqualTo(PartnerBankVerificationMethod.PENNY_DROP);
        assertThat(view.verificationRef()).isEqualTo("ref-9");
        assertThat(view.verifiedBy().name()).isEqualTo("Asha Admin");
    }

    @Test
    void profileAndEkycFields_areCopiedIntoTheView() {
        Partner ekycPartner = new Partner("PRT0000002", "Stub Verified Worker", LocalDate.of(1995, 1, 1),
                PartnerGender.OTHER, "Stub Father Name", "9876500000", null, 2);
        ReflectionTestUtils.setField(ekycPartner, "id", PARTNER_ID);
        ekycPartner.markMobileVerified(CLOCK.instant());
        PartnerKyc kyc = new PartnerKyc(PARTNER_ID, "234567890123", "h1", "ABCPE1234F", "h2");
        kyc.markAadhaarVerifiedByEkyc(CLOCK.instant(), "stub-ref-1");
        when(kycs.findByPartnerId(PARTNER_ID)).thenReturn(Optional.of(kyc));

        PartnerView view = assembler().toView(ekycPartner);

        assertThat(view.dateOfBirth()).isEqualTo(LocalDate.of(1995, 1, 1));
        assertThat(view.gender()).isEqualTo(PartnerGender.OTHER);
        assertThat(view.fatherName()).isEqualTo("Stub Father Name");
        assertThat(view.email()).isNull();
        assertThat(view.mobileVerified()).isTrue();
        assertThat(view.mobileVerifiedAt()).isEqualTo(CLOCK.instant());
        assertThat(view.kyc().aadhaarVerifiedByEkyc()).isTrue();
        assertThat(view.kyc().aadhaarEkycVerifiedAt()).isEqualTo(CLOCK.instant());
        assertThat(view.kyc().aadhaarEkycReference()).isEqualTo("stub-ref-1");
        assertThat(view.kyc().verified()).isFalse();
    }

    @Test
    void manuallyRegisteredPartner_isNotMarkedAsVerifiedByEkycOrSms() {
        PartnerView view = assembler().toView(partner);

        assertThat(view.mobileVerified()).isFalse();
        assertThat(view.mobileVerifiedAt()).isNull();
        assertThat(view.kyc().aadhaarVerifiedByEkyc()).isFalse();
        assertThat(view.kyc().aadhaarEkycReference()).isNull();
    }

    @Test
    void theDetailView_carriesTheCurrentLinkCounts() {
        when(companyLinks.countByPartnerIdAndEffectiveToIsNull(PARTNER_ID)).thenReturn(3L);
        when(workerLinks.countByPartnerIdAndEffectiveToIsNull(PARTNER_ID)).thenReturn(12L);

        PartnerView view = assembler().toView(partner);

        assertThat(view.currentCompanyLinks()).isEqualTo(3);
        assertThat(view.currentWorkerLinks()).isEqualTo(12);
    }
}
