package in.anytimework.atwbackend.partner.application;

import in.anytimework.atwbackend.partner.domain.PartnerRepository;
import in.anytimework.atwbackend.partner.domain.PartnerStatus;
import in.anytimework.atwbackend.shared.api.BulkActionFailure;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Transfer-all / end-all: every link on its own, one failure never stops or undoes the others. */
class PartnerLinkBulkServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-28T06:30:00Z");
    private static final UUID PARTNER_ID = UUID.randomUUID();
    private static final UUID TARGET_ID = UUID.randomUUID();

    private final PartnerRepository partners = mock(PartnerRepository.class);
    private final PartnerCompanyLinkService companyLinks = mock(PartnerCompanyLinkService.class);
    private final PartnerWorkerLinkService workerLinks = mock(PartnerWorkerLinkService.class);
    private final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);

    private PartnerLinkBulkService service;

    @BeforeEach
    void setUp() {
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        service = new PartnerLinkBulkService(partners, companyLinks, workerLinks, transactionManager);
        when(partners.existsById(PARTNER_ID)).thenReturn(true);
        when(partners.findById(TARGET_ID)).thenReturn(Optional.of(
                PartnerTestData.partnerIn(TARGET_ID, PartnerStatus.ACTIVE, "9123409876", null, NOW)));
    }

    @Test
    void transferAll_movesEveryLink_eachInItsOwnTransaction_andReportsTheFailuresWithoutStopping() {
        UUID company1 = UUID.randomUUID();
        UUID company2 = UUID.randomUUID();
        UUID worker1 = UUID.randomUUID();
        UUID worker2 = UUID.randomUUID();
        when(companyLinks.currentLinkIds(PARTNER_ID)).thenReturn(List.of(company1, company2));
        when(workerLinks.currentLinkIds(PARTNER_ID)).thenReturn(List.of(worker1, worker2));
        when(companyLinks.transferLink(company2, TARGET_ID, "leaving"))
                .thenThrow(new BusinessRuleException("This link has already ended."));
        when(workerLinks.transferLink(worker2, TARGET_ID, "leaving"))
                .thenThrow(new DataIntegrityViolationException("duplicate"));

        PartnerLinkBulkResult result = service.transferAll(PARTNER_ID, TARGET_ID, "leaving");

        assertThat(result.partnerId()).isEqualTo(PARTNER_ID);
        assertThat(result.toPartnerId()).isEqualTo(TARGET_ID);
        assertThat(result.companyLinks()).isEqualTo(2);
        assertThat(result.workerLinks()).isEqualTo(2);
        assertThat(result.succeeded()).isEqualTo(2);
        assertThat(result.failures()).containsExactly(
                new BulkActionFailure(company2, "Company link: This link has already ended."),
                new BulkActionFailure(worker2, "Worker link: another change to this link was saved at the same "
                        + "moment - run again to include it."));
        verify(transactionManager, times(4)).getTransaction(any());
        verify(transactionManager, times(2)).commit(any());
        verify(transactionManager, times(2)).rollback(any());
    }

    @Test
    void transferAll_isRefusedUpFront_forTheSamePartner_anUnknownTarget_orATargetThatIsNotActive() {
        assertThatThrownBy(() -> service.transferAll(PARTNER_ID, PARTNER_ID, "r"))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("Choose a different partner to transfer the links to.");

        UUID unknown = UUID.randomUUID();
        when(partners.findById(unknown)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.transferAll(PARTNER_ID, unknown, "r"))
                .isInstanceOf(ResourceNotFoundException.class).hasMessage("Partner not found");

        when(partners.findById(TARGET_ID)).thenReturn(Optional.of(
                PartnerTestData.partnerIn(TARGET_ID, PartnerStatus.SUSPENDED, "9123409876", null, NOW)));
        assertThatThrownBy(() -> service.transferAll(PARTNER_ID, TARGET_ID, "r"))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("Links can only be transferred to an ACTIVE partner (this partner is SUSPENDED).");

        when(partners.existsById(PARTNER_ID)).thenReturn(false);
        assertThatThrownBy(() -> service.transferAll(PARTNER_ID, TARGET_ID, "r"))
                .isInstanceOf(ResourceNotFoundException.class).hasMessage("Partner not found");
        verify(companyLinks, never()).currentLinkIds(any());
    }

    @Test
    void endAll_endsEveryCurrentLink_andAPartnerWithoutLinksIsAnEmptySuccess() {
        UUID company1 = UUID.randomUUID();
        UUID worker1 = UUID.randomUUID();
        when(companyLinks.currentLinkIds(PARTNER_ID)).thenReturn(List.of(company1));
        when(workerLinks.currentLinkIds(PARTNER_ID)).thenReturn(List.of(worker1));

        PartnerLinkBulkResult result = service.endAll(PARTNER_ID, "Partner left ATW");

        verify(companyLinks).endLink(company1, "Partner left ATW");
        verify(workerLinks).endLink(worker1, "Partner left ATW");
        assertThat(result.toPartnerId()).isNull();
        assertThat(result.succeeded()).isEqualTo(2);
        assertThat(result.failures()).isEmpty();

        when(companyLinks.currentLinkIds(PARTNER_ID)).thenReturn(List.of());
        when(workerLinks.currentLinkIds(PARTNER_ID)).thenReturn(List.of());
        PartnerLinkBulkResult none = service.endAll(PARTNER_ID, "again");
        assertThat(none.companyLinks() + none.workerLinks() + none.succeeded()).isZero();
    }
}
