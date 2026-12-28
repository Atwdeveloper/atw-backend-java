package in.anytimework.atwbackend.partner.application;

import in.anytimework.atwbackend.identity.application.lookup.AdminActorLookupService;
import in.anytimework.atwbackend.partner.domain.Partner;
import in.anytimework.atwbackend.partner.domain.PartnerCompanyLinkRepository;
import in.anytimework.atwbackend.partner.domain.PartnerKyc;
import in.anytimework.atwbackend.partner.domain.PartnerKycRepository;
import in.anytimework.atwbackend.partner.domain.PartnerRepository;
import in.anytimework.atwbackend.partner.domain.PartnerStatus;
import in.anytimework.atwbackend.partner.domain.PartnerStatusHistory;
import in.anytimework.atwbackend.partner.domain.PartnerStatusHistoryRepository;
import in.anytimework.atwbackend.partner.domain.PartnerWorkerLinkRepository;
import in.anytimework.atwbackend.shared.api.BulkActionFailure;
import in.anytimework.atwbackend.shared.api.BulkActionResult;
import in.anytimework.atwbackend.shared.api.PageResponse;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import in.anytimework.atwbackend.shared.kernel.ActorRefs;
import in.anytimework.atwbackend.shared.persistence.SortValidation;
import in.anytimework.atwbackend.shared.security.jwt.CurrentAdmin;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;

import static in.anytimework.atwbackend.partner.domain.PartnerStatus.ACTIVE;
import static in.anytimework.atwbackend.partner.domain.PartnerStatus.PENDING_APPROVAL;
import static in.anytimework.atwbackend.partner.domain.PartnerStatus.REJECTED;
import static in.anytimework.atwbackend.partner.domain.PartnerStatus.SUSPENDED;
import static in.anytimework.atwbackend.partner.domain.PartnerStatus.TERMINATED;

/**
 * The partner approval lifecycle (diagram on {@link PartnerStatus}). Every change appends one
 * {@link PartnerStatusHistory} row, in the same transaction as the change itself.
 *
 * <p>Rules:</p>
 * <ul>
 *   <li>Only the moves in {@link #ALLOWED_TRANSITIONS}; anything else (including "already in that status")
 *       is a 400.</li>
 *   <li>REJECTED, SUSPENDED and TERMINATED need a reason.</li>
 *   <li>Approval (PENDING_APPROVAL to ACTIVE) needs verified KYC - otherwise 422.</li>
 *   <li>TERMINATED is final, and needs the partner to hold no current company or worker links (transfer or end
 *       them first - slice 3). The partner row lock also blocks a new link being given at the same moment.</li>
 * </ul>
 *
 * <p>The partner row is locked first ({@link PartnerChecks#lock}), so a status change and a KYC edit on the
 * same partner can never interleave.</p>
 */
@Service
public class PartnerStatusService {

    private static final Map<PartnerStatus, Set<PartnerStatus>> ALLOWED_TRANSITIONS = Map.of(
            PENDING_APPROVAL, EnumSet.of(ACTIVE, REJECTED),
            REJECTED, EnumSet.of(PENDING_APPROVAL),
            ACTIVE, EnumSet.of(SUSPENDED, TERMINATED),
            SUSPENDED, EnumSet.of(ACTIVE, TERMINATED)
    );

    private static final Set<PartnerStatus> REASON_REQUIRED_STATUSES = EnumSet.of(REJECTED, SUSPENDED, TERMINATED);

    /** The history is always newest first; only {@code createdAt} may be given as sort. */
    private static final Set<String> HISTORY_ALLOWED_SORT = Set.of("createdAt");

    private final PartnerRepository partners;
    private final PartnerKycRepository kycs;
    private final PartnerStatusHistoryRepository statusHistory;
    private final PartnerCompanyLinkRepository companyLinks;
    private final PartnerWorkerLinkRepository workerLinks;
    private final PartnerViewAssembler views;
    private final CurrentAdmin currentAdmin;
    private final AdminActorLookupService adminActorLookup;
    private final Clock clock;

    PartnerStatusService(PartnerRepository partners, PartnerKycRepository kycs,
                         PartnerStatusHistoryRepository statusHistory, PartnerCompanyLinkRepository companyLinks,
                         PartnerWorkerLinkRepository workerLinks, PartnerViewAssembler views,
                         CurrentAdmin currentAdmin, AdminActorLookupService adminActorLookup, Clock clock) {
        this.partners = partners;
        this.kycs = kycs;
        this.statusHistory = statusHistory;
        this.companyLinks = companyLinks;
        this.workerLinks = workerLinks;
        this.views = views;
        this.currentAdmin = currentAdmin;
        this.adminActorLookup = adminActorLookup;
        this.clock = clock;
    }

    @Transactional
    public PartnerView updateStatus(UUID id, PartnerStatus newStatus, String reason) {
        return views.toView(changeStatus(id, newStatus, reason));
    }

    /**
     * Applies {@link #updateStatus}'s exact rules to every id independently and reports per-id failures
     * instead of stopping. One shared transaction is safe (same reasoning as
     * {@code CompanyService.bulkUpdateStatus}): every failure is a plain Java check thrown before anything is
     * written, so it can never leave the transaction broken for the ids that follow.
     *
     * <p>Ids are processed in sorted order: two bulk requests that overlap then lock their common partners in
     * the same order, so they wait for each other instead of deadlocking.</p>
     */
    @Transactional
    public BulkActionResult bulkUpdateStatus(Set<UUID> ids, PartnerStatus newStatus, String reason) {
        List<BulkActionFailure> failures = new ArrayList<>();
        int successCount = 0;
        for (UUID id : new TreeSet<>(ids)) {
            try {
                changeStatus(id, newStatus, reason);
                successCount++;
            } catch (ResourceNotFoundException e) {
                failures.add(new BulkActionFailure(id, "Not found"));
            } catch (ValidationException | BusinessRuleException e) {
                failures.add(new BulkActionFailure(id, e.getMessage()));
            }
        }
        return new BulkActionResult(successCount, failures);
    }

    /** Every status change of this partner, newest first. */
    @Transactional(readOnly = true)
    public PageResponse<PartnerStatusHistoryView> listStatusHistory(UUID id, Pageable pageable) {
        SortValidation.assertSortable(pageable, HISTORY_ALLOWED_SORT);
        PartnerChecks.requireExists(partners, id);
        Page<PartnerStatusHistory> page = statusHistory.findByPartnerIdOrderByCreatedAtDesc(id, pageable);
        Set<UUID> adminIds = page.getContent().stream()
                .map(PartnerStatusHistory::getChangedByAdminId).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<UUID, String> namesById = adminActorLookup.findNames(adminIds);
        return PageResponse.from(page.map(h -> new PartnerStatusHistoryView(h.getId(), h.getFromStatus(),
                h.getToStatus(), h.getReason(), ActorRefs.fromAdminId(h.getChangedByAdminId(), namesById),
                h.getCreatedAt())));
    }

    private Partner changeStatus(UUID id, PartnerStatus newStatus, String reason) {
        Partner partner = PartnerChecks.lock(partners, id);
        PartnerStatus oldStatus = partner.getStatus();
        if (oldStatus == newStatus) {
            throw new ValidationException("Partner is already " + newStatus + ".");
        }
        if (!ALLOWED_TRANSITIONS.getOrDefault(oldStatus, Set.of()).contains(newStatus)) {
            throw new ValidationException("Cannot move a partner from " + oldStatus + " to " + newStatus + ".");
        }
        String cleanReason = PartnerChecks.blankToNull(reason);
        if (REASON_REQUIRED_STATUSES.contains(newStatus) && cleanReason == null) {
            throw new ValidationException("A reason is required when setting status to " + newStatus + ".");
        }
        if (oldStatus == PENDING_APPROVAL && newStatus == ACTIVE && !isKycVerified(id)) {
            throw new BusinessRuleException("The partner's KYC must be verified before the partner can be approved.");
        }
        if (newStatus == TERMINATED) {
            requireNoCurrentLinks(id);
        }
        partner.changeStatus(newStatus, cleanReason, clock.instant());
        partners.save(partner);
        statusHistory.save(new PartnerStatusHistory(id, oldStatus, newStatus, cleanReason,
                currentAdmin.id().orElse(null), currentAdmin.email().orElse(null)));
        return partner;
    }

    /** Terminating needs every company and worker link transferred or ended first. */
    private void requireNoCurrentLinks(UUID partnerId) {
        long companies = companyLinks.countByPartnerIdAndEffectiveToIsNull(partnerId);
        long workers = workerLinks.countByPartnerIdAndEffectiveToIsNull(partnerId);
        if (companies + workers > 0) {
            throw new BusinessRuleException("Transfer or end this partner's " + companies + " current company link"
                    + (companies == 1 ? "" : "s") + " and " + workers + " worker link" + (workers == 1 ? "" : "s")
                    + " before terminating.");
        }
    }

    private boolean isKycVerified(UUID partnerId) {
        return kycs.findByPartnerId(partnerId).map(PartnerKyc::isVerified).orElse(false);
    }
}
