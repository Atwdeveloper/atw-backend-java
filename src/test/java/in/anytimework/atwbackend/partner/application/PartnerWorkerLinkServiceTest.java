package in.anytimework.atwbackend.partner.application;

import in.anytimework.atwbackend.identity.application.lookup.AdminActorLookupService;
import in.anytimework.atwbackend.partner.domain.Partner;
import in.anytimework.atwbackend.partner.domain.PartnerLinkOrigin;
import in.anytimework.atwbackend.partner.domain.PartnerRepository;
import in.anytimework.atwbackend.partner.domain.PartnerStatus;
import in.anytimework.atwbackend.partner.domain.PartnerWorkerLink;
import in.anytimework.atwbackend.partner.domain.PartnerWorkerLinkRepository;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ConflictException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.security.jwt.CurrentAdmin;
import in.anytimework.atwbackend.worker.application.lookup.WorkerContactSummary;
import in.anytimework.atwbackend.worker.application.lookup.WorkerLookupService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * What is special about worker links: only a NEW worker (REGISTERED / KYC_PENDING) can be onboarded, and never the
 * partner themselves. Transfer / end / list are shared code, tested in {@link PartnerCompanyLinkServiceTest}.
 */
class PartnerWorkerLinkServiceTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-28T06:30:00Z"), ZoneId.of("Asia/Kolkata"));
    private static final UUID ADMIN_ID = UUID.randomUUID();
    private static final UUID PARTNER_ID = UUID.randomUUID();
    private static final UUID WORKER_ID = UUID.randomUUID();
    private static final String PARTNER_MOBILE = "9876543210";
    private static final String PARTNER_EMAIL = "ravi.patel@example.com";

    private final PartnerRepository partners = mock(PartnerRepository.class);
    private final PartnerWorkerLinkRepository links = mock(PartnerWorkerLinkRepository.class);
    private final WorkerLookupService workerLookup = mock(WorkerLookupService.class);
    private final CurrentAdmin currentAdmin = mock(CurrentAdmin.class);
    private final AdminActorLookupService adminActorLookup = mock(AdminActorLookupService.class);

    private PartnerWorkerLinkService service;
    private Partner partner;

    @BeforeEach
    void setUp() {
        service = new PartnerWorkerLinkService(partners, links, workerLookup, currentAdmin, adminActorLookup, CLOCK);
        partner = PartnerTestData.partnerIn(PARTNER_ID, PartnerStatus.ACTIVE, PARTNER_MOBILE, PARTNER_EMAIL,
                CLOCK.instant());
        when(partners.findByIdForUpdate(PARTNER_ID)).thenReturn(Optional.of(partner));
        when(partners.findAllById(any())).thenReturn(List.of(partner));
        when(currentAdmin.id()).thenReturn(Optional.of(ADMIN_ID));
        when(adminActorLookup.findNames(anySet())).thenReturn(Map.of());
        when(links.saveAndFlush(any())).thenAnswer(invocation -> PartnerTestData.withId(invocation.getArgument(0)));
        when(workerLookup.getAll(anyCollection())).thenReturn(Map.of());
        when(workerLookup.exists(WORKER_ID)).thenReturn(true);
        when(workerLookup.isOnboarding(WORKER_ID)).thenReturn(true);
        when(workerLookup.contactDetail(WORKER_ID)).thenReturn(Optional.of(contact("9123409876", null)));
        when(links.findByWorkerIdAndOrigin(WORKER_ID, PartnerLinkOrigin.ONBOARDING)).thenReturn(Optional.empty());
    }

    private static WorkerContactSummary contact(String mobile, String email) {
        return new WorkerContactSummary(mobile, email, null, null);
    }

    @Test
    void onboard_aNewWorker_savesAnOnboardingLinkFromToday() {
        PartnerLinkView view = service.onboard(PARTNER_ID, WORKER_ID, null);

        assertThat(view.kind()).isEqualTo(PartnerLinkKind.WORKER);
        assertThat(view.origin()).isEqualTo(PartnerLinkOrigin.ONBOARDING);
        assertThat(view.effectiveFrom()).isEqualTo(LocalDate.of(2026, 12, 28));
        assertThat(view.note()).isNull();
        assertThat(view.subject().id()).isEqualTo(WORKER_ID);
    }

    @Test
    void onboard_unknownWorker_is404() {
        when(workerLookup.exists(WORKER_ID)).thenReturn(false);
        assertThatThrownBy(() -> service.onboard(PARTNER_ID, WORKER_ID, null))
                .isInstanceOf(ResourceNotFoundException.class).hasMessage("Worker not found");
    }

    @Test
    void onboard_aWorkerWhoIsNoLongerNew_isRefused() {
        when(workerLookup.isOnboarding(WORKER_ID)).thenReturn(false);
        assertThatThrownBy(() -> service.onboard(PARTNER_ID, WORKER_ID, null))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageStartingWith("Only a new worker (still REGISTERED or KYC_PENDING) can be onboarded");
        verify(links, never()).saveAndFlush(any());
    }

    @ParameterizedTest(name = "worker mobile={0}, email={1}")
    @CsvSource(nullValues = "null", value = {
            "9876543210, null",
            "+91 98765 43210, null",
            "919876543210, null",
            "9123409876, RAVI.PATEL@example.com",
            "9123409876, ' ravi.patel@example.com '"
    })
    void onboard_thePartnerThemselves_isRefused(String workerMobile, String workerEmail) {
        when(workerLookup.contactDetail(WORKER_ID)).thenReturn(Optional.of(contact(workerMobile, workerEmail)));

        assertThatThrownBy(() -> service.onboard(PARTNER_ID, WORKER_ID, null))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("A partner cannot onboard themselves: this worker has the partner's own mobile number or email.");
        verify(links, never()).saveAndFlush(any());
    }

    @Test
    void selfReferral_needsBothEmailsToMatch_aMissingEmailNeverMatches() {
        Partner withoutEmail = PartnerTestData.partnerIn(UUID.randomUUID(), PartnerStatus.ACTIVE, PARTNER_MOBILE, null,
                CLOCK.instant());
        assertThat(PartnerWorkerLinkService.isSelfReferral(withoutEmail, contact("9123409876", null))).isFalse();
        assertThat(PartnerWorkerLinkService.isSelfReferral(withoutEmail, contact("9123409876", "x@example.com"))).isFalse();
        assertThat(PartnerWorkerLinkService.isSelfReferral(partner, contact("9123409876", "other@example.com"))).isFalse();
        assertThat(PartnerWorkerLinkService.isSelfReferral(partner, contact("12345", null))).isFalse();
    }

    @Test
    void onboard_aWorkerOnboardedBefore_is409() {
        when(partners.findById(PARTNER_ID)).thenReturn(Optional.of(partner));
        PartnerWorkerLink existing = PartnerTestData.withId(PartnerWorkerLink.onboarding(PARTNER_ID, WORKER_ID,
                LocalDate.of(2026, 12, 5), null, ADMIN_ID));
        when(links.findByWorkerIdAndOrigin(WORKER_ID, PartnerLinkOrigin.ONBOARDING)).thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> service.onboard(PARTNER_ID, WORKER_ID, null))
                .isInstanceOf(ConflictException.class)
                .hasMessage("This worker was already onboarded by partner " + partner.getPartnerCode()
                        + " on 2026-12-05. A worker can be onboarded only once.");
    }
}
