package in.anytimework.atwbackend.partner.application;

import in.anytimework.atwbackend.identity.application.lookup.AdminActorLookupService;
import in.anytimework.atwbackend.partner.domain.Partner;
import in.anytimework.atwbackend.partner.domain.PartnerKyc;
import in.anytimework.atwbackend.partner.domain.PartnerKycRepository;
import in.anytimework.atwbackend.partner.domain.PartnerRepository;
import in.anytimework.atwbackend.partner.domain.PartnerCompanyLinkRepository;
import in.anytimework.atwbackend.partner.domain.PartnerWorkerLinkRepository;
import in.anytimework.atwbackend.partner.domain.PartnerStatus;
import in.anytimework.atwbackend.partner.domain.PartnerStatusHistory;
import in.anytimework.atwbackend.partner.domain.PartnerStatusHistoryRepository;
import in.anytimework.atwbackend.shared.api.BulkActionResult;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import in.anytimework.atwbackend.shared.security.jwt.CurrentAdmin;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Unit tests for the partner status machine in {@link PartnerStatusService}. */
class PartnerStatusServiceTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-23T06:30:00Z"), ZoneId.of("Asia/Kolkata"));

    private final PartnerRepository partners = mock(PartnerRepository.class);
    private final PartnerKycRepository kycs = mock(PartnerKycRepository.class);
    private final PartnerStatusHistoryRepository statusHistory = mock(PartnerStatusHistoryRepository.class);
    private final PartnerCompanyLinkRepository companyLinks = mock(PartnerCompanyLinkRepository.class);
    private final PartnerWorkerLinkRepository workerLinks = mock(PartnerWorkerLinkRepository.class);
    private final PartnerViewAssembler views = mock(PartnerViewAssembler.class);
    private final CurrentAdmin currentAdmin = mock(CurrentAdmin.class);
    private final AdminActorLookupService adminActorLookup = mock(AdminActorLookupService.class);

    private PartnerStatusService service(Clock clock) {
        when(currentAdmin.id()).thenReturn(Optional.empty());
        when(currentAdmin.email()).thenReturn(Optional.empty());
        return new PartnerStatusService(partners, kycs, statusHistory, companyLinks, workerLinks, views, currentAdmin,
                adminActorLookup, clock);
    }

    private PartnerStatusService service() {
        return service(CLOCK);
    }

    /** A partner in {@code status}, reached the legal way (so approvedAt is consistent). */
    private Partner partnerIn(PartnerStatus status) {
        Partner partner = PartnerTestData.partner("PRT0000001", "Ravi", "9876543210", "ravi@example.com", null);
        UUID id = UUID.randomUUID();
        ReflectionTestUtils.setField(partner, "id", id);
        switch (status) {
            case PENDING_APPROVAL -> { }
            case REJECTED -> partner.changeStatus(PartnerStatus.REJECTED, "r", CLOCK.instant());
            case ACTIVE -> partner.changeStatus(PartnerStatus.ACTIVE, null, CLOCK.instant());
            case SUSPENDED -> {
                partner.changeStatus(PartnerStatus.ACTIVE, null, CLOCK.instant());
                partner.changeStatus(PartnerStatus.SUSPENDED, "s", CLOCK.instant());
            }
            case TERMINATED -> {
                partner.changeStatus(PartnerStatus.ACTIVE, null, CLOCK.instant());
                partner.changeStatus(PartnerStatus.TERMINATED, "t", CLOCK.instant());
            }
        }
        when(partners.findByIdForUpdate(id)).thenReturn(Optional.of(partner));
        return partner;
    }

    private void kycVerified(UUID partnerId, boolean verified) {
        PartnerKyc kyc = new PartnerKyc(partnerId, "234567890123", "a", "ABCPE1234F", "p");
        if (verified) {
            kyc.markVerified(UUID.randomUUID(), CLOCK.instant());
        }
        when(kycs.findByPartnerId(partnerId)).thenReturn(Optional.of(kyc));
    }

    @Test
    void approve_withVerifiedKyc_activatesStampsApprovedAtAndWritesHistory() {
        Partner partner = partnerIn(PartnerStatus.PENDING_APPROVAL);
        kycVerified(partner.getId(), true);

        service().updateStatus(partner.getId(), PartnerStatus.ACTIVE, null);

        assertThat(partner.getStatus()).isEqualTo(PartnerStatus.ACTIVE);
        assertThat(partner.getApprovedAt()).isEqualTo(CLOCK.instant());
        ArgumentCaptor<PartnerStatusHistory> history = ArgumentCaptor.forClass(PartnerStatusHistory.class);
        verify(statusHistory).save(history.capture());
        assertThat(history.getValue().getFromStatus()).isEqualTo(PartnerStatus.PENDING_APPROVAL);
        assertThat(history.getValue().getToStatus()).isEqualTo(PartnerStatus.ACTIVE);
    }

    @Test
    void approve_withUnverifiedKyc_isRefused_andNothingChanges() {
        Partner partner = partnerIn(PartnerStatus.PENDING_APPROVAL);
        kycVerified(partner.getId(), false);

        assertThatThrownBy(() -> service().updateStatus(partner.getId(), PartnerStatus.ACTIVE, null))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("KYC must be verified");
        assertThat(partner.getStatus()).isEqualTo(PartnerStatus.PENDING_APPROVAL);
        verify(statusHistory, never()).save(any());
    }

    @Test
    void reject_suspend_terminate_requireAReason() {
        Partner pending = partnerIn(PartnerStatus.PENDING_APPROVAL);
        Partner active = partnerIn(PartnerStatus.ACTIVE);

        assertThatThrownBy(() -> service().updateStatus(pending.getId(), PartnerStatus.REJECTED, "   "))
                .isInstanceOf(ValidationException.class).hasMessageContaining("reason is required");
        assertThatThrownBy(() -> service().updateStatus(active.getId(), PartnerStatus.SUSPENDED, null))
                .isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> service().updateStatus(active.getId(), PartnerStatus.TERMINATED, null))
                .isInstanceOf(ValidationException.class);
        verify(statusHistory, never()).save(any());
    }

    @Test
    void movesOutsideTheDiagram_areRefused() {
        Partner pending = partnerIn(PartnerStatus.PENDING_APPROVAL);
        Partner rejected = partnerIn(PartnerStatus.REJECTED);
        Partner active = partnerIn(PartnerStatus.ACTIVE);

        assertThatThrownBy(() -> service().updateStatus(pending.getId(), PartnerStatus.SUSPENDED, "x"))
                .isInstanceOf(ValidationException.class).hasMessageContaining("Cannot move");
        assertThatThrownBy(() -> service().updateStatus(rejected.getId(), PartnerStatus.ACTIVE, null))
                .isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> service().updateStatus(active.getId(), PartnerStatus.REJECTED, "x"))
                .isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> service().updateStatus(active.getId(), PartnerStatus.ACTIVE, null))
                .isInstanceOf(ValidationException.class).hasMessageContaining("already ACTIVE");
    }

    @Test
    void terminated_isFinal() {
        Partner terminated = partnerIn(PartnerStatus.TERMINATED);

        for (PartnerStatus target : PartnerStatus.values()) {
            assertThatThrownBy(() -> service().updateStatus(terminated.getId(), target, "x"))
                    .isInstanceOf(ValidationException.class);
        }
    }

    @Test
    void suspendThenReinstate_keepsTheFirstApprovalTime_andReinstateNeedsNoReason() {
        Partner partner = partnerIn(PartnerStatus.ACTIVE);
        Instant firstApproval = partner.getApprovedAt();
        Clock later = Clock.offset(CLOCK, java.time.Duration.ofDays(10));

        service(later).updateStatus(partner.getId(), PartnerStatus.SUSPENDED, "Complaint under review");
        service(later).updateStatus(partner.getId(), PartnerStatus.ACTIVE, null);

        assertThat(partner.getStatus()).isEqualTo(PartnerStatus.ACTIVE);
        assertThat(partner.getApprovedAt()).isEqualTo(firstApproval);
    }

    @Test
    void resubmit_movesRejectedBackToPending() {
        Partner partner = partnerIn(PartnerStatus.REJECTED);

        service().updateStatus(partner.getId(), PartnerStatus.PENDING_APPROVAL, null);

        assertThat(partner.getStatus()).isEqualTo(PartnerStatus.PENDING_APPROVAL);
        assertThat(partner.getApprovedAt()).isNull();
    }

    @Test
    void bulk_reportsEachFailureSeparately_andLocksIdsInSortedOrder() {
        Partner ok = partnerIn(PartnerStatus.ACTIVE);
        Partner wrongState = partnerIn(PartnerStatus.PENDING_APPROVAL);
        UUID missing = UUID.randomUUID();
        when(partners.findByIdForUpdate(missing)).thenReturn(Optional.empty());
        LinkedHashSet<UUID> ids = new LinkedHashSet<>(List.of(wrongState.getId(), missing, ok.getId()));

        BulkActionResult result = service().bulkUpdateStatus(ids, PartnerStatus.SUSPENDED, "Audit");

        assertThat(result.successCount()).isEqualTo(1);
        assertThat(result.failures()).hasSize(2);
        assertThat(result.failures()).anySatisfy(f -> {
            assertThat(f.id()).isEqualTo(missing);
            assertThat(f.reason()).isEqualTo("Not found");
        });
        assertThat(result.failures()).anySatisfy(f -> {
            assertThat(f.id()).isEqualTo(wrongState.getId());
            assertThat(f.reason()).contains("Cannot move");
        });
        assertThat(ok.getStatus()).isEqualTo(PartnerStatus.SUSPENDED);

        List<UUID> sorted = ids.stream().sorted().toList();
        InOrder lockOrder = inOrder(partners);
        for (UUID id : sorted) {
            lockOrder.verify(partners).findByIdForUpdate(id);
        }
    }

    @Test
    void terminate_whileThePartnerStillHoldsLinks_isRefused_namingBothCounts_andNothingChanges() {
        Partner partner = partnerIn(PartnerStatus.ACTIVE);
        when(companyLinks.countByPartnerIdAndEffectiveToIsNull(partner.getId())).thenReturn(1L);
        when(workerLinks.countByPartnerIdAndEffectiveToIsNull(partner.getId())).thenReturn(3L);

        assertThatThrownBy(() -> service().updateStatus(partner.getId(), PartnerStatus.TERMINATED, "Left ATW"))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("Transfer or end this partner's 1 current company link and 3 worker links before terminating.");
        assertThat(partner.getStatus()).isEqualTo(PartnerStatus.ACTIVE);
        verify(statusHistory, never()).save(any());
    }

    @Test
    void terminate_afterEveryLinkWasClosed_works_andOtherStatusesNeverCountLinks() {
        Partner partner = partnerIn(PartnerStatus.ACTIVE);
        when(companyLinks.countByPartnerIdAndEffectiveToIsNull(partner.getId())).thenReturn(0L);
        when(workerLinks.countByPartnerIdAndEffectiveToIsNull(partner.getId())).thenReturn(0L);

        service().updateStatus(partner.getId(), PartnerStatus.SUSPENDED, "Audit");
        verify(companyLinks, never()).countByPartnerIdAndEffectiveToIsNull(any());

        service().updateStatus(partner.getId(), PartnerStatus.TERMINATED, "Left ATW");
        assertThat(partner.getStatus()).isEqualTo(PartnerStatus.TERMINATED);
    }

    @Test
    void bulkTerminate_skipsOnlyThePartnersThatStillHoldLinks() {
        Partner withLinks = partnerIn(PartnerStatus.ACTIVE);
        Partner withoutLinks = partnerIn(PartnerStatus.ACTIVE);
        when(companyLinks.countByPartnerIdAndEffectiveToIsNull(withLinks.getId())).thenReturn(2L);

        BulkActionResult result = service().bulkUpdateStatus(Set.of(withLinks.getId(), withoutLinks.getId()),
                PartnerStatus.TERMINATED, "Closing the region");

        assertThat(result.successCount()).isEqualTo(1);
        assertThat(result.failures()).singleElement().satisfies(f -> {
            assertThat(f.id()).isEqualTo(withLinks.getId());
            assertThat(f.reason()).isEqualTo(
                    "Transfer or end this partner's 2 current company links and 0 worker links before terminating.");
        });
        assertThat(withoutLinks.getStatus()).isEqualTo(PartnerStatus.TERMINATED);
        assertThat(withLinks.getStatus()).isEqualTo(PartnerStatus.ACTIVE);
    }

    @Test
    void statusHistory_canBeSortedOnlyByCreatedAt() {
        assertThatThrownBy(() -> service().listStatusHistory(UUID.randomUUID(),
                org.springframework.data.domain.PageRequest.of(0, 20,
                        org.springframework.data.domain.Sort.by("toStatus"))))
                .isInstanceOf(ValidationException.class)
                .hasMessage("Cannot sort by 'toStatus'. Allowed fields: createdAt");
        verify(partners, never()).existsById(any());
    }
}
