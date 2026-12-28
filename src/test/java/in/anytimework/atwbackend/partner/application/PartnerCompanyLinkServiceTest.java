package in.anytimework.atwbackend.partner.application;

import in.anytimework.atwbackend.company.application.lookup.CompanyLookupService;
import in.anytimework.atwbackend.company.application.lookup.CompanySummary;
import in.anytimework.atwbackend.identity.application.lookup.AdminActorLookupService;
import in.anytimework.atwbackend.partner.domain.Partner;
import in.anytimework.atwbackend.partner.domain.PartnerCompanyLink;
import in.anytimework.atwbackend.partner.domain.PartnerCompanyLinkRepository;
import in.anytimework.atwbackend.partner.domain.PartnerLinkEndType;
import in.anytimework.atwbackend.partner.domain.PartnerLinkOrigin;
import in.anytimework.atwbackend.partner.domain.PartnerRepository;
import in.anytimework.atwbackend.partner.domain.PartnerStatus;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ConflictException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import in.anytimework.atwbackend.shared.security.jwt.CurrentAdmin;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The company-link rules: who may onboard which company, and the shared transfer / end / list behaviour that
 * {@link PartnerLinkService} gives both link kinds (tested once, here).
 */
class PartnerCompanyLinkServiceTest {

    /** 06:30 UTC = 12:00 in India, so "today" is 2026-12-28 in both zones. */
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-28T06:30:00Z"), ZoneId.of("Asia/Kolkata"));
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 28);
    private static final UUID ADMIN_ID = UUID.randomUUID();
    private static final UUID PARTNER_ID = UUID.randomUUID();
    private static final UUID OTHER_PARTNER_ID = UUID.randomUUID();
    private static final UUID COMPANY_ID = UUID.randomUUID();

    private final PartnerRepository partners = mock(PartnerRepository.class);
    private final PartnerCompanyLinkRepository links = mock(PartnerCompanyLinkRepository.class);
    private final CompanyLookupService companyLookup = mock(CompanyLookupService.class);
    private final CurrentAdmin currentAdmin = mock(CurrentAdmin.class);
    private final AdminActorLookupService adminActorLookup = mock(AdminActorLookupService.class);

    private PartnerCompanyLinkService service;

    @BeforeEach
    void setUp() {
        service = new PartnerCompanyLinkService(partners, links, companyLookup, currentAdmin, adminActorLookup, CLOCK);
        when(currentAdmin.id()).thenReturn(Optional.of(ADMIN_ID));
        when(adminActorLookup.findNames(anySet())).thenReturn(Map.of(ADMIN_ID, "Platform Super Admin"));
        when(links.saveAndFlush(any())).thenAnswer(invocation -> PartnerTestData.withId(invocation.getArgument(0)));
        when(companyLookup.getExisting(anyCollection()))
                .thenReturn(Map.of(COMPANY_ID, new CompanySummary(COMPANY_ID, "CMP0000012", "Shree Textiles", null)));
    }

    private Partner givenPartner(UUID id, PartnerStatus status) {
        Partner partner = PartnerTestData.partnerIn(id, status, "98765" + Math.abs(id.hashCode() % 100_000), null,
                CLOCK.instant());
        when(partners.findByIdForUpdate(id)).thenReturn(Optional.of(partner));
        when(partners.findById(id)).thenReturn(Optional.of(partner));
        when(partners.findAllById(any())).thenAnswer(invocation -> List.of(partner));
        return partner;
    }

    private void givenNewCompany() {
        when(companyLookup.exists(COMPANY_ID)).thenReturn(true);
        when(companyLookup.isPendingVerification(COMPANY_ID)).thenReturn(true);
        when(links.findByCompanyIdAndOrigin(COMPANY_ID, PartnerLinkOrigin.ONBOARDING)).thenReturn(Optional.empty());
    }

    private PartnerCompanyLink currentLink(UUID partnerId) {
        PartnerCompanyLink link = PartnerTestData.withId(
                PartnerCompanyLink.onboarding(partnerId, COMPANY_ID, TODAY.minusDays(30), null, ADMIN_ID));
        when(links.findByIdForUpdate(link.getId())).thenReturn(Optional.of(link));
        return link;
    }

    // -------------------------------------------------------------------------------------------------- onboard

    @Test
    void onboard_savesAnOnboardingLinkFromToday_withTheTrimmedNote_andNamesInTheView() {
        givenPartner(PARTNER_ID, PartnerStatus.ACTIVE);
        givenNewCompany();

        PartnerLinkView view = service.onboard(PARTNER_ID, COMPANY_ID, "  Met at the Surat trade fair  ");

        ArgumentCaptor<PartnerCompanyLink> saved = ArgumentCaptor.forClass(PartnerCompanyLink.class);
        verify(links).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getOrigin()).isEqualTo(PartnerLinkOrigin.ONBOARDING);
        assertThat(saved.getValue().getEffectiveFrom()).isEqualTo(TODAY);
        assertThat(saved.getValue().getNote()).isEqualTo("Met at the Surat trade fair");
        assertThat(saved.getValue().getLinkedByAdminId()).isEqualTo(ADMIN_ID);
        assertThat(view.kind()).isEqualTo(PartnerLinkKind.COMPANY);
        assertThat(view.current()).isTrue();
        assertThat(view.subject().code()).isEqualTo("CMP0000012");
        assertThat(view.subject().name()).isEqualTo("Shree Textiles");
        assertThat(view.linkedBy().name()).isEqualTo("Platform Super Admin");
        assertThat(view.endedBy()).isNull();
    }

    @Test
    void onboard_byAPartnerWhoIsNotActive_isRefused() {
        for (PartnerStatus status : List.of(PartnerStatus.PENDING_APPROVAL, PartnerStatus.SUSPENDED,
                PartnerStatus.REJECTED, PartnerStatus.TERMINATED)) {
            UUID id = UUID.randomUUID();
            givenPartner(id, status);
            assertThatThrownBy(() -> service.onboard(id, COMPANY_ID, null))
                    .isInstanceOf(BusinessRuleException.class)
                    .hasMessage("Only an ACTIVE partner can onboard companies and workers (this partner is " + status + ").");
        }
        verify(links, never()).saveAndFlush(any());
    }

    @Test
    void onboard_unknownPartnerOrCompany_is404() {
        when(partners.findByIdForUpdate(PARTNER_ID)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.onboard(PARTNER_ID, COMPANY_ID, null))
                .isInstanceOf(ResourceNotFoundException.class).hasMessage("Partner not found");

        givenPartner(PARTNER_ID, PartnerStatus.ACTIVE);
        when(companyLookup.exists(COMPANY_ID)).thenReturn(false);
        assertThatThrownBy(() -> service.onboard(PARTNER_ID, COMPANY_ID, null))
                .isInstanceOf(ResourceNotFoundException.class).hasMessage("Company not found");
    }

    @Test
    void onboard_aCompanyThatIsNoLongerPendingVerification_isRefused() {
        givenPartner(PARTNER_ID, PartnerStatus.ACTIVE);
        when(companyLookup.exists(COMPANY_ID)).thenReturn(true);
        when(companyLookup.isPendingVerification(COMPANY_ID)).thenReturn(false);

        assertThatThrownBy(() -> service.onboard(PARTNER_ID, COMPANY_ID, null))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageStartingWith("Only a new company (still PENDING_VERIFICATION) can be onboarded");
        verify(links, never()).saveAndFlush(any());
    }

    @Test
    void onboard_aCompanyOnboardedBefore_is409_namingThePartnerAndTheDate_evenAfterThatLinkEnded() {
        givenPartner(PARTNER_ID, PartnerStatus.ACTIVE);
        givenNewCompany();
        Partner earlier = PartnerTestData.partnerIn(OTHER_PARTNER_ID, PartnerStatus.ACTIVE, "9123409876", null,
                CLOCK.instant());
        when(partners.findById(OTHER_PARTNER_ID)).thenReturn(Optional.of(earlier));
        PartnerCompanyLink old = PartnerTestData.withId(PartnerCompanyLink.onboarding(OTHER_PARTNER_ID, COMPANY_ID,
                LocalDate.of(2026, 12, 1), null, ADMIN_ID));
        old.close(LocalDate.of(2026, 12, 10), PartnerLinkEndType.ENDED, "left", ADMIN_ID, CLOCK.instant());
        when(links.findByCompanyIdAndOrigin(COMPANY_ID, PartnerLinkOrigin.ONBOARDING)).thenReturn(Optional.of(old));

        assertThatThrownBy(() -> service.onboard(PARTNER_ID, COMPANY_ID, null))
                .isInstanceOf(ConflictException.class)
                .hasMessage("This company was already onboarded by partner " + earlier.getPartnerCode()
                        + " on 2026-12-01. A company can be onboarded only once.");
    }

    // ------------------------------------------------------------------------------------------------- transfer

    @Test
    void transfer_closesTheOldLinkFirst_thenOpensATransferLinkFromTodayPointingBack() {
        givenPartner(OTHER_PARTNER_ID, PartnerStatus.ACTIVE);
        PartnerCompanyLink old = currentLink(PARTNER_ID);

        PartnerLinkView view = service.transfer(old.getId(), OTHER_PARTNER_ID, "  Partner is leaving ATW ");

        assertThat(old.isCurrent()).isFalse();
        assertThat(old.getEffectiveTo()).isEqualTo(TODAY);
        assertThat(old.getEndType()).isEqualTo(PartnerLinkEndType.TRANSFERRED);
        assertThat(old.getEndReason()).isEqualTo("Partner is leaving ATW");
        assertThat(old.getEndedByAdminId()).isEqualTo(ADMIN_ID);
        ArgumentCaptor<PartnerCompanyLink> saved = ArgumentCaptor.forClass(PartnerCompanyLink.class);
        InOrder order = inOrder(links);
        order.verify(links, times(2)).saveAndFlush(saved.capture());
        assertThat(saved.getAllValues().get(0)).isSameAs(old);
        PartnerCompanyLink successor = saved.getAllValues().get(1);
        assertThat(successor.getOrigin()).isEqualTo(PartnerLinkOrigin.TRANSFER);
        assertThat(successor.getPreviousLinkId()).isEqualTo(old.getId());
        assertThat(successor.getPartnerId()).isEqualTo(OTHER_PARTNER_ID);
        assertThat(successor.getCompanyId()).isEqualTo(COMPANY_ID);
        assertThat(successor.getEffectiveFrom()).isEqualTo(TODAY);
        assertThat(successor.getNote()).isEqualTo("Partner is leaving ATW");
        assertThat(view.id()).isEqualTo(successor.getId());
        assertThat(view.origin()).isEqualTo(PartnerLinkOrigin.TRANSFER);
    }

    @Test
    void transfer_refusals() {
        UUID unknown = UUID.randomUUID();
        when(links.findByIdForUpdate(unknown)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.transfer(unknown, OTHER_PARTNER_ID, "r"))
                .isInstanceOf(ResourceNotFoundException.class).hasMessage("Partner company link not found");

        PartnerCompanyLink link = currentLink(PARTNER_ID);
        assertThatThrownBy(() -> service.transfer(link.getId(), PARTNER_ID, "r"))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("This link already belongs to that partner - choose a different partner.");

        givenPartner(OTHER_PARTNER_ID, PartnerStatus.SUSPENDED);
        assertThatThrownBy(() -> service.transfer(link.getId(), OTHER_PARTNER_ID, "r"))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("Links can only be transferred to an ACTIVE partner (this partner is SUSPENDED).");

        link.close(TODAY, PartnerLinkEndType.ENDED, "gone", ADMIN_ID, CLOCK.instant());
        assertThatThrownBy(() -> service.transfer(link.getId(), OTHER_PARTNER_ID, "r"))
                .isInstanceOf(BusinessRuleException.class).hasMessage("This link has already ended.");
        verify(links, never()).saveAndFlush(any());
    }

    // ------------------------------------------------------------------------------------------------------ end

    @Test
    void end_closesTheLinkTodayAsEnded_andTheViewShowsWhoEndedIt() {
        givenPartner(PARTNER_ID, PartnerStatus.SUSPENDED);
        PartnerCompanyLink link = currentLink(PARTNER_ID);

        PartnerLinkView view = service.end(link.getId(), " Partner left ATW ");

        assertThat(view.current()).isFalse();
        assertThat(view.effectiveTo()).isEqualTo(TODAY);
        assertThat(view.endType()).isEqualTo(PartnerLinkEndType.ENDED);
        assertThat(view.endReason()).isEqualTo("Partner left ATW");
        assertThat(view.endedBy().name()).isEqualTo("Platform Super Admin");
        assertThat(view.endedAt()).isEqualTo(CLOCK.instant());

        assertThatThrownBy(() -> service.end(link.getId(), "again"))
                .isInstanceOf(BusinessRuleException.class).hasMessage("This link has already ended.");
    }

    // ----------------------------------------------------------------------------------------------------- list

    @Test
    void list_routesTheCurrentFilter_andRejectsAnUnknownSortProperty() {
        when(partners.existsById(PARTNER_ID)).thenReturn(true);
        Pageable pageable = PageRequest.of(0, 20, Sort.by(Sort.Direction.DESC, "effectiveFrom"));
        Page<PartnerCompanyLink> empty = new PageImpl<>(List.of(), pageable, 0);
        when(links.findByPartnerId(PARTNER_ID, pageable)).thenReturn(empty);
        when(links.findByPartnerIdAndEffectiveToIsNull(PARTNER_ID, pageable)).thenReturn(empty);
        when(links.findByPartnerIdAndEffectiveToIsNotNull(PARTNER_ID, pageable)).thenReturn(empty);

        service.listForPartner(PARTNER_ID, null, pageable);
        service.listForPartner(PARTNER_ID, true, pageable);
        service.listForPartner(PARTNER_ID, false, pageable);

        verify(links).findByPartnerId(PARTNER_ID, pageable);
        verify(links).findByPartnerIdAndEffectiveToIsNull(PARTNER_ID, pageable);
        verify(links).findByPartnerIdAndEffectiveToIsNotNull(PARTNER_ID, pageable);
        assertThatThrownBy(() -> service.listForPartner(PARTNER_ID, null, PageRequest.of(0, 20, Sort.by("companyId"))))
                .isInstanceOf(ValidationException.class)
                .hasMessage("Cannot sort by 'companyId'. Allowed fields: createdAt, effectiveFrom, effectiveTo");
    }

    @Test
    void history_ofADeletedCompany_stillListsTheLinks_withoutCodeAndName() {
        givenPartner(PARTNER_ID, PartnerStatus.ACTIVE);
        PartnerCompanyLink link = PartnerTestData.withId(
                PartnerCompanyLink.onboarding(PARTNER_ID, COMPANY_ID, TODAY, null, ADMIN_ID));
        when(links.findByCompanyIdOrderByEffectiveFromDescCreatedAtDesc(COMPANY_ID)).thenReturn(List.of(link));
        when(companyLookup.getExisting(anyCollection())).thenReturn(Map.of());

        List<PartnerLinkView> history = service.history(COMPANY_ID);

        assertThat(history).singleElement().satisfies(view -> {
            assertThat(view.subject().id()).isEqualTo(COMPANY_ID);
            assertThat(view.subject().code()).isNull();
            assertThat(view.subject().name()).isNull();
        });
    }
}
