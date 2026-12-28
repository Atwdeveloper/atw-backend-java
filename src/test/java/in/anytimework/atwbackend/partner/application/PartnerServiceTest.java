package in.anytimework.atwbackend.partner.application;

import in.anytimework.atwbackend.partner.domain.Partner;
import in.anytimework.atwbackend.partner.domain.PartnerAddress;
import in.anytimework.atwbackend.partner.domain.PartnerAddressRepository;
import in.anytimework.atwbackend.partner.domain.PartnerAddressType;
import in.anytimework.atwbackend.partner.domain.PartnerBankDetailRepository;
import in.anytimework.atwbackend.partner.domain.PartnerCommissionRule;
import in.anytimework.atwbackend.partner.domain.PartnerCommissionRuleRepository;
import in.anytimework.atwbackend.partner.domain.PartnerGender;
import in.anytimework.atwbackend.partner.domain.PartnerKyc;
import in.anytimework.atwbackend.partner.domain.PartnerKycRepository;
import in.anytimework.atwbackend.partner.domain.PartnerRepository;
import in.anytimework.atwbackend.partner.domain.PartnerCompanyLinkRepository;
import in.anytimework.atwbackend.partner.domain.PartnerWorkerLinkRepository;
import in.anytimework.atwbackend.partner.domain.PartnerRuleAssignment;
import in.anytimework.atwbackend.partner.domain.PartnerRuleAssignmentRepository;
import in.anytimework.atwbackend.partner.domain.PartnerStatus;
import in.anytimework.atwbackend.partner.domain.PartnerStatusHistory;
import in.anytimework.atwbackend.partner.domain.PartnerStatusHistoryRepository;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ConflictException;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import in.anytimework.atwbackend.shared.security.PartnerIdentityNumberHasher;
import in.anytimework.atwbackend.shared.security.jwt.CurrentAdmin;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests (no Spring, no database) for {@link PartnerService}: registration writes every row it must, and
 * every refusal happens BEFORE anything is saved. Database-level guarantees (unique indexes, encryption at rest)
 * are proven against real Postgres in {@code PartnerIntegrationTest}.
 */
class PartnerServiceTest {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    /** 23 Dec 2026, 12:00 IST. */
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-23T06:30:00Z"), IST);
    private static final UUID PARTNER_ID = UUID.randomUUID();
    private static final UUID ADMIN_ID = UUID.randomUUID();
    private static final UUID STATE_ID = UUID.randomUUID();
    private static final UUID CITY_ID = UUID.randomUUID();

    private final PartnerRepository partners = mock(PartnerRepository.class);
    private final PartnerAddressRepository addresses = mock(PartnerAddressRepository.class);
    private final PartnerKycRepository kycs = mock(PartnerKycRepository.class);
    private final PartnerBankDetailRepository bankDetails = mock(PartnerBankDetailRepository.class);
    private final PartnerStatusHistoryRepository statusHistory = mock(PartnerStatusHistoryRepository.class);
    private final PartnerRuleAssignmentRepository ruleAssignments = mock(PartnerRuleAssignmentRepository.class);
    private final PartnerCommissionRuleRepository rules = mock(PartnerCommissionRuleRepository.class);
    private final PartnerCompanyLinkRepository companyLinks = mock(PartnerCompanyLinkRepository.class);
    private final PartnerWorkerLinkRepository workerLinks = mock(PartnerWorkerLinkRepository.class);
    private final PartnerAddressService addressService = mock(PartnerAddressService.class);
    private final PartnerIdentityNumberHasher hasher = mock(PartnerIdentityNumberHasher.class);
    private final PartnerViewAssembler views = mock(PartnerViewAssembler.class);
    private final CurrentAdmin currentAdmin = mock(CurrentAdmin.class);

    private PartnerCommissionRule defaultRule;

    private PartnerService service() {
        return new PartnerService(partners, addresses, kycs, bankDetails, statusHistory, ruleAssignments, rules,
                companyLinks, workerLinks, addressService, hasher, views, currentAdmin, CLOCK);
    }

    @BeforeEach
    void setUp() {
        defaultRule = new PartnerCommissionRule("Standard", null, new BigDecimal("10.00"), new BigDecimal("10.00"), null);
        ReflectionTestUtils.setField(defaultRule, "id", UUID.randomUUID());
        when(rules.findByDefaultRuleTrue()).thenReturn(Optional.of(defaultRule));
        when(hasher.hash("234567890123")).thenReturn("aadhaar-hash");
        when(hasher.hash("ABCPE1234F")).thenReturn("pan-hash");
        when(partners.nextPartnerCodeSequenceValue()).thenReturn(42L);
        when(partners.saveAndFlush(any(Partner.class))).thenAnswer(inv -> {
            Partner partner = inv.getArgument(0);
            ReflectionTestUtils.setField(partner, "id", PARTNER_ID);
            return partner;
        });
        when(currentAdmin.id()).thenReturn(Optional.of(ADMIN_ID));
        when(currentAdmin.email()).thenReturn(Optional.of("admin@example.com"));
    }

    private static PartnerAddressInput anAddress() {
        return new PartnerAddressInput("  Flat 12  ", "   ", STATE_ID, CITY_ID, "380015");
    }

    private static CreatePartnerCommand aCreateCommand(PartnerAddressInput permanent, PartnerAddressInput current) {
        return new CreatePartnerCommand("  Ravi Patel  ", PartnerTestData.ADULT_DATE_OF_BIRTH, PartnerGender.MALE,
                "  Ramesh Patel  ", "9876543210", "ravi@example.com", 5, "234567890123", "ABCPE1234F", permanent, current);
    }

    private static CreatePartnerCommand aCreateCommandBornOn(LocalDate dateOfBirth, String email) {
        return new CreatePartnerCommand("Ravi Patel", dateOfBirth, PartnerGender.MALE, null, "9876543210", email, 5,
                "234567890123", "ABCPE1234F", null, null);
    }

    // ---- create() ----------------------------------------------------------------------------------

    @Test
    void create_savesPartnerKycAddressesDefaultRuleFromTodayAndFirstHistoryRow() {
        service().create(aCreateCommand(anAddress(), anAddress()));

        ArgumentCaptor<Partner> partner = ArgumentCaptor.forClass(Partner.class);
        verify(partners).saveAndFlush(partner.capture());
        assertThat(partner.getValue().getPartnerCode()).isEqualTo("PRT0000042");
        assertThat(partner.getValue().getFullName()).isEqualTo("Ravi Patel");
        assertThat(partner.getValue().getDateOfBirth()).isEqualTo(PartnerTestData.ADULT_DATE_OF_BIRTH);
        assertThat(partner.getValue().getGender()).isEqualTo(PartnerGender.MALE);
        assertThat(partner.getValue().getFatherName()).isEqualTo("Ramesh Patel");
        assertThat(partner.getValue().getMobileVerifiedAt()).isNull();
        assertThat(partner.getValue().getStatus()).isEqualTo(PartnerStatus.PENDING_APPROVAL);
        assertThat(partner.getValue().getApprovedAt()).isNull();

        ArgumentCaptor<PartnerKyc> kyc = ArgumentCaptor.forClass(PartnerKyc.class);
        verify(kycs).saveAndFlush(kyc.capture());
        assertThat(kyc.getValue().getPartnerId()).isEqualTo(PARTNER_ID);
        assertThat(kyc.getValue().getAadhaarNumberHash()).isEqualTo("aadhaar-hash");
        assertThat(kyc.getValue().getPanNumberHash()).isEqualTo("pan-hash");
        assertThat(kyc.getValue().isVerified()).isFalse();
        assertThat(kyc.getValue().isAadhaarVerifiedByEkyc()).isFalse();

        ArgumentCaptor<PartnerAddress> address = ArgumentCaptor.forClass(PartnerAddress.class);
        verify(addresses, times(2)).save(address.capture());
        assertThat(address.getAllValues()).extracting(PartnerAddress::getAddressType)
                .containsExactly(PartnerAddressType.PERMANENT, PartnerAddressType.CURRENT);
        assertThat(address.getValue().getAddress().getLine1()).isEqualTo("Flat 12");
        assertThat(address.getValue().getAddress().getLine2()).isNull();

        ArgumentCaptor<PartnerRuleAssignment> assignment = ArgumentCaptor.forClass(PartnerRuleAssignment.class);
        verify(ruleAssignments).save(assignment.capture());
        assertThat(assignment.getValue().getCommissionRuleId()).isEqualTo(defaultRule.getId());
        assertThat(assignment.getValue().getEffectiveFrom()).isEqualTo(LocalDate.of(2026, 12, 23));
        assertThat(assignment.getValue().getReason()).isEqualTo(PartnerService.REGISTRATION_RULE_REASON);
        assertThat(assignment.getValue().getAssignedByAdminId()).isEqualTo(ADMIN_ID);

        ArgumentCaptor<PartnerStatusHistory> history = ArgumentCaptor.forClass(PartnerStatusHistory.class);
        verify(statusHistory).save(history.capture());
        assertThat(history.getValue().getFromStatus()).isNull();
        assertThat(history.getValue().getToStatus()).isEqualTo(PartnerStatus.PENDING_APPROVAL);
        assertThat(history.getValue().getReason()).isEqualTo(PartnerService.MANUAL_REGISTRATION_REASON);
        assertThat(history.getValue().getChangedByAdminId()).isEqualTo(ADMIN_ID);
        assertThat(history.getValue().getChangedByAdminEmail()).isEqualTo("admin@example.com");
    }

    @Test
    void create_partnerOneDayShortOf18_isRejected_beforeAnythingIsSaved() {
        // CLOCK is 23 Dec 2026 (IST): born 24 Dec 2008 = 17 years and 364 days.
        assertThatThrownBy(() -> service().create(aCreateCommandBornOn(LocalDate.of(2008, 12, 24), "ravi@example.com")))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("at least 18");
        verify(partners, never()).saveAndFlush(any());
    }

    @Test
    void create_partnerTurning18Today_isAccepted() {
        service().create(aCreateCommandBornOn(LocalDate.of(2008, 12, 23), "ravi@example.com"));

        verify(partners).saveAndFlush(any(Partner.class));
    }

    /**
     * Email is optional. A missing email must never be looked up: Spring Data would turn existsByEmail(null) into
     * "email IS NULL" - "does any partner have no email?" - and wrongly answer "email already exists".
     */
    @Test
    void create_withoutEmail_neverRunsTheEmailUniquenessQuery() {
        service().create(aCreateCommandBornOn(PartnerTestData.ADULT_DATE_OF_BIRTH, null));

        verify(partners, never()).existsByEmailAndStatusNot(any(), any());
        ArgumentCaptor<Partner> partner = ArgumentCaptor.forClass(Partner.class);
        verify(partners).saveAndFlush(partner.capture());
        assertThat(partner.getValue().getEmail()).isNull();
    }

    @Test
    void register_withEkycProofs_marksTheMobileVerified_andTheKycVerifiedByEkyc_withTheGivenHistoryReason() {
        Instant mobileVerifiedAt = Instant.parse("2026-12-23T06:00:00Z");
        Instant ekycVerifiedAt = Instant.parse("2026-12-23T06:10:00Z");

        service().register(new PartnerRegistration("Stub Verified Worker", PartnerTestData.ADULT_DATE_OF_BIRTH,
                PartnerGender.FEMALE, "S/O: Stub Father", "9876543210", mobileVerifiedAt, null, null, "234567890123",
                "ABCPE1234F", new PartnerRegistration.AadhaarEkycProof(ekycVerifiedAt, "stub-ref-1"), null, null,
                "Registered through Aadhaar e-KYC"));

        ArgumentCaptor<Partner> partner = ArgumentCaptor.forClass(Partner.class);
        verify(partners).saveAndFlush(partner.capture());
        assertThat(partner.getValue().getMobileVerifiedAt()).isEqualTo(mobileVerifiedAt);
        assertThat(partner.getValue().getGender()).isEqualTo(PartnerGender.FEMALE);
        ArgumentCaptor<PartnerKyc> kyc = ArgumentCaptor.forClass(PartnerKyc.class);
        verify(kycs).saveAndFlush(kyc.capture());
        assertThat(kyc.getValue().getAadhaarEkycVerifiedAt()).isEqualTo(ekycVerifiedAt);
        assertThat(kyc.getValue().getAadhaarEkycReference()).isEqualTo("stub-ref-1");
        // e-KYC never replaces the admin's own check: the PAN still needs Verify KYC.
        assertThat(kyc.getValue().isVerified()).isFalse();
        ArgumentCaptor<PartnerStatusHistory> history = ArgumentCaptor.forClass(PartnerStatusHistory.class);
        verify(statusHistory).save(history.capture());
        assertThat(history.getValue().getReason()).isEqualTo("Registered through Aadhaar e-KYC");
    }

    @Test
    void create_withoutAddresses_savesNoAddressRows() {
        service().create(aCreateCommand(null, null));

        verify(addresses, never()).save(any());
        verify(addressService, never()).validate(any());
    }

    @Test
    void create_mobileUsedByALivePartner_isConflict_andNothingIsSaved() {
        when(partners.existsByMobileNumberAndStatusNot("9876543210", PartnerStatus.TERMINATED)).thenReturn(true);

        assertThatThrownBy(() -> service().create(aCreateCommand(null, null)))
                .isInstanceOf(ConflictException.class).hasMessageContaining("mobile number");
        verify(partners, never()).saveAndFlush(any());
    }

    @Test
    void create_emailUsedByALivePartner_isConflict() {
        when(partners.existsByEmailAndStatusNot("ravi@example.com", PartnerStatus.TERMINATED)).thenReturn(true);

        assertThatThrownBy(() -> service().create(aCreateCommand(null, null)))
                .isInstanceOf(ConflictException.class).hasMessageContaining("email");
        verify(partners, never()).saveAndFlush(any());
    }

    @Test
    void create_aadhaarUsedByAnyPartnerEver_isConflict() {
        when(kycs.existsByAadhaarNumberHash("aadhaar-hash")).thenReturn(true);

        assertThatThrownBy(() -> service().create(aCreateCommand(null, null)))
                .isInstanceOf(ConflictException.class).hasMessageContaining("Aadhaar");
        verify(partners, never()).saveAndFlush(any());
    }

    @Test
    void create_panUsedByAnyPartnerEver_isConflict() {
        when(kycs.existsByPanNumberHash("pan-hash")).thenReturn(true);

        assertThatThrownBy(() -> service().create(aCreateCommand(null, null)))
                .isInstanceOf(ConflictException.class).hasMessageContaining("PAN");
        verify(partners, never()).saveAndFlush(any());
    }

    @Test
    void create_withoutAnyDefaultRule_isBusinessRuleError_andNothingIsSaved() {
        when(rules.findByDefaultRuleTrue()).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service().create(aCreateCommand(null, null)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("default commission rule");
        verify(partners, never()).saveAndFlush(any());
    }

    @Test
    void create_withAnInvalidAddress_isRejected_beforeAnythingIsSaved() {
        PartnerAddressInput badAddress = anAddress();
        doThrow(new ValidationException("The selected city does not belong to the selected state."))
                .when(addressService).validate(badAddress);

        assertThatThrownBy(() -> service().create(aCreateCommand(badAddress, null)))
                .isInstanceOf(ValidationException.class);
        verify(partners, never()).saveAndFlush(any());
    }

    // ---- update() ----------------------------------------------------------------------------------

    private Partner existingPartner(PartnerStatus status) {
        Partner partner = PartnerTestData.partner("PRT0000001", "Old Name", "9000000000", "old@example.com", 1);
        ReflectionTestUtils.setField(partner, "id", PARTNER_ID);
        if (status != PartnerStatus.PENDING_APPROVAL) {
            partner.changeStatus(status, "test", CLOCK.instant());
        }
        when(partners.findByIdForUpdate(PARTNER_ID)).thenReturn(Optional.of(partner));
        return partner;
    }

    private static UpdatePartnerCommand anUpdate(String fullName, LocalDate dateOfBirth, String mobileNumber) {
        return new UpdatePartnerCommand(fullName, dateOfBirth, PartnerGender.FEMALE, null, mobileNumber,
                "new@example.com", null);
    }

    /** A KYC whose Aadhaar was confirmed by e-KYC at registration. */
    private PartnerKyc existingEkycKyc() {
        PartnerKyc kyc = new PartnerKyc(PARTNER_ID, "234567890123", "aadhaar-hash", "ABCPE1234F", "pan-hash");
        kyc.markAadhaarVerifiedByEkyc(CLOCK.instant(), "stub-ref-1");
        when(kycs.findByPartnerId(PARTNER_ID)).thenReturn(Optional.of(kyc));
        return kyc;
    }

    @Test
    void update_replacesTheProfile_checkingUniquenessAgainstOtherPartnersOnly() {
        Partner partner = existingPartner(PartnerStatus.ACTIVE);

        service().update(PARTNER_ID, new UpdatePartnerCommand(" New Name ", LocalDate.of(1985, 3, 1),
                PartnerGender.FEMALE, "  Father  ", "9876543210", "new@example.com", 7));

        verify(partners).existsByMobileNumberAndStatusNotAndIdNot("9876543210", PartnerStatus.TERMINATED, PARTNER_ID);
        verify(partners).existsByEmailAndStatusNotAndIdNot("new@example.com", PartnerStatus.TERMINATED, PARTNER_ID);
        assertThat(partner.getFullName()).isEqualTo("New Name");
        assertThat(partner.getDateOfBirth()).isEqualTo(LocalDate.of(1985, 3, 1));
        assertThat(partner.getGender()).isEqualTo(PartnerGender.FEMALE);
        assertThat(partner.getFatherName()).isEqualTo("Father");
        assertThat(partner.getMobileNumber()).isEqualTo("9876543210");
        assertThat(partner.getEmail()).isEqualTo("new@example.com");
        assertThat(partner.getWorkExperienceYears()).isEqualTo(7);
    }

    @Test
    void update_mobileUsedByAnotherLivePartner_isConflict() {
        existingPartner(PartnerStatus.ACTIVE);
        when(partners.existsByMobileNumberAndStatusNotAndIdNot("9876543210", PartnerStatus.TERMINATED, PARTNER_ID))
                .thenReturn(true);

        assertThatThrownBy(() -> service().update(PARTNER_ID,
                anUpdate("Name", PartnerTestData.ADULT_DATE_OF_BIRTH, "9876543210")))
                .isInstanceOf(ConflictException.class);
        verify(partners, never()).saveAndFlush(any());
    }

    @Test
    void update_terminatedPartner_isReadOnly() {
        Partner partner = existingPartner(PartnerStatus.TERMINATED);

        assertThatThrownBy(() -> service().update(PARTNER_ID,
                anUpdate("Name", PartnerTestData.ADULT_DATE_OF_BIRTH, "9876543210")))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("TERMINATED");
        assertThat(partner.getFullName()).isEqualTo("Old Name");
    }

    @Test
    void update_toADateOfBirthUnder18_isRejected_andChangesNothing() {
        Partner partner = existingPartner(PartnerStatus.ACTIVE);

        assertThatThrownBy(() -> service().update(PARTNER_ID,
                anUpdate("Old Name", LocalDate.of(2010, 1, 1), "9000000000")))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("at least 18");
        assertThat(partner.getDateOfBirth()).isEqualTo(PartnerTestData.ADULT_DATE_OF_BIRTH);
        verify(partners, never()).saveAndFlush(any());
    }

    /** e-KYC confirmed the OLD name: once the name changes, the KYC must stop claiming it was confirmed. */
    @Test
    void update_newName_removesTheEkycMark_butKeepsTheAdminsKycVerification() {
        existingPartner(PartnerStatus.ACTIVE);
        PartnerKyc kyc = existingEkycKyc();
        kyc.markVerified(ADMIN_ID, CLOCK.instant());

        service().update(PARTNER_ID, anUpdate("A Different Name", PartnerTestData.ADULT_DATE_OF_BIRTH, "9000000000"));

        assertThat(kyc.isAadhaarVerifiedByEkyc()).isFalse();
        assertThat(kyc.getAadhaarEkycReference()).isNull();
        assertThat(kyc.isVerified()).isTrue();
        verify(kycs).saveAndFlush(kyc);
    }

    @Test
    void update_newDateOfBirth_removesTheEkycMark() {
        existingPartner(PartnerStatus.ACTIVE);
        PartnerKyc kyc = existingEkycKyc();

        service().update(PARTNER_ID, anUpdate("Old Name", LocalDate.of(1991, 1, 1), "9000000000"));

        assertThat(kyc.isAadhaarVerifiedByEkyc()).isFalse();
        verify(kycs).saveAndFlush(kyc);
    }

    @Test
    void update_sameNameAndDateOfBirth_keepsTheEkycMark_withoutEvenLoadingTheKyc() {
        existingPartner(PartnerStatus.ACTIVE);

        service().update(PARTNER_ID, anUpdate("Old Name", PartnerTestData.ADULT_DATE_OF_BIRTH, "9000000000"));

        verify(kycs, never()).findByPartnerId(any());
        verify(kycs, never()).saveAndFlush(any());
    }

    @Test
    void update_newMobileNumber_isNoLongerMarkedVerified_butTheSameNumberStaysVerified() {
        Partner partner = existingPartner(PartnerStatus.ACTIVE);
        partner.markMobileVerified(CLOCK.instant());

        service().update(PARTNER_ID, anUpdate("Old Name", PartnerTestData.ADULT_DATE_OF_BIRTH, "9000000000"));
        assertThat(partner.getMobileVerifiedAt()).isEqualTo(CLOCK.instant());

        service().update(PARTNER_ID, anUpdate("Old Name", PartnerTestData.ADULT_DATE_OF_BIRTH, "9111111111"));
        assertThat(partner.getMobileVerifiedAt()).isNull();
    }

    @Test
    void list_rejectsSortingByAnUnknownField() {
        PartnerSearchCriteria noFilters = new PartnerSearchCriteria(null, null, null, null, null, null, null);

        assertThatThrownBy(() -> service().list(noFilters,
                org.springframework.data.domain.PageRequest.of(0, 20,
                        org.springframework.data.domain.Sort.by("aadhaarNumber"))))
                .isInstanceOf(ValidationException.class).hasMessageContaining("Cannot sort by 'aadhaarNumber'");
        verify(partners, never()).findAll(any(org.springframework.data.jpa.domain.Specification.class),
                any(org.springframework.data.domain.Pageable.class));
    }

    @Test
    void list_marksKycVerifiedPerRow_withOneLookupForThePage() {
        Partner verified = PartnerTestData.partner("PRT0000001", "A", "9000000001", "a@example.com", null);
        Partner unverified = PartnerTestData.partner("PRT0000002", "B", "9000000002", "b@example.com", null);
        ReflectionTestUtils.setField(verified, "id", UUID.randomUUID());
        ReflectionTestUtils.setField(unverified, "id", UUID.randomUUID());
        org.springframework.data.domain.Pageable pageable = org.springframework.data.domain.PageRequest.of(0, 20);
        when(partners.findAll((org.springframework.data.jpa.domain.Specification<Partner>) null, pageable))
                .thenReturn(new org.springframework.data.domain.PageImpl<>(List.of(verified, unverified), pageable, 2));
        when(kycs.findVerifiedPartnerIds(any())).thenReturn(List.of(verified.getId()));

        var page = service().list(new PartnerSearchCriteria(null, null, null, null, null, null, null), pageable);

        assertThat(page.content()).extracting(PartnerSummaryView::kycVerified).containsExactly(true, false);
        verify(kycs, times(1)).findVerifiedPartnerIds(any());
    }

    @Test
    void list_fillsTheLinkCounts_withOneGroupedQueryPerKindForThePage_andZeroForPartnersWithoutLinks() {
        Partner busy = PartnerTestData.partner("PRT0000001", "A", "9000000001", "a@example.com", null);
        Partner idle = PartnerTestData.partner("PRT0000002", "B", "9000000002", "b@example.com", null);
        ReflectionTestUtils.setField(busy, "id", UUID.randomUUID());
        ReflectionTestUtils.setField(idle, "id", UUID.randomUUID());
        org.springframework.data.domain.Pageable pageable = org.springframework.data.domain.PageRequest.of(0, 20);
        when(partners.findAll((org.springframework.data.jpa.domain.Specification<Partner>) null, pageable))
                .thenReturn(new org.springframework.data.domain.PageImpl<>(List.of(busy, idle), pageable, 2));
        when(kycs.findVerifiedPartnerIds(any())).thenReturn(List.of());
        when(companyLinks.countCurrentByPartnerIds(any())).thenReturn(List.of(linkCount(busy.getId(), 3)));
        when(workerLinks.countCurrentByPartnerIds(any())).thenReturn(List.of(linkCount(busy.getId(), 7)));

        var page = service().list(new PartnerSearchCriteria(null, null, null, null, null, null, null), pageable);

        assertThat(page.content()).extracting(PartnerSummaryView::currentCompanyLinks).containsExactly(3L, 0L);
        assertThat(page.content()).extracting(PartnerSummaryView::currentWorkerLinks).containsExactly(7L, 0L);
        verify(companyLinks, times(1)).countCurrentByPartnerIds(any());
        verify(workerLinks, times(1)).countCurrentByPartnerIds(any());
    }

    @Test
    void list_ofAnEmptyPage_skipsTheCountQueries() {
        org.springframework.data.domain.Pageable pageable = org.springframework.data.domain.PageRequest.of(0, 20);
        when(partners.findAll((org.springframework.data.jpa.domain.Specification<Partner>) null, pageable))
                .thenReturn(new org.springframework.data.domain.PageImpl<>(List.of(), pageable, 0));

        service().list(new PartnerSearchCriteria(null, null, null, null, null, null, null), pageable);

        verify(companyLinks, never()).countCurrentByPartnerIds(any());
        verify(workerLinks, never()).countCurrentByPartnerIds(any());
    }

    private static in.anytimework.atwbackend.partner.domain.PartnerLinkCount linkCount(UUID partnerId, long count) {
        return new in.anytimework.atwbackend.partner.domain.PartnerLinkCount() {
            @Override
            public UUID getPartnerId() {
                return partnerId;
            }

            @Override
            public long getLinkCount() {
                return count;
            }
        };
    }
}
