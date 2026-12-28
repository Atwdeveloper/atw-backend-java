package in.anytimework.atwbackend.partner.application;

import in.anytimework.atwbackend.identity.application.lookup.AdminActorLookupService;
import in.anytimework.atwbackend.partner.domain.Partner;
import in.anytimework.atwbackend.partner.domain.PartnerLinkOrigin;
import in.anytimework.atwbackend.partner.domain.PartnerRepository;
import in.anytimework.atwbackend.partner.domain.PartnerWorkerLink;
import in.anytimework.atwbackend.partner.domain.PartnerWorkerLinkRepository;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ConflictException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.security.jwt.CurrentAdmin;
import in.anytimework.atwbackend.worker.application.lookup.WorkerContactSummary;
import in.anytimework.atwbackend.worker.application.lookup.WorkerLookupService;
import in.anytimework.atwbackend.worker.application.lookup.WorkerSummary;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.Clock;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Which partner holds which worker (slice 3). Transfer, end and the partner's list come from
 * {@link PartnerLinkService}; this class adds onboarding and the worker's own partner history.
 *
 * <p>Onboarding rules: the partner is ACTIVE; the worker exists and is still REGISTERED or KYC_PENDING (a new
 * worker - "the first partner linked before the worker becomes ACTIVE wins"); the worker is not the partner
 * themselves (same mobile number, or both have an email and it is the same - decided 2026-12-26); and the worker
 * was never onboarded before. Everything about the worker is asked through the worker module's public
 * {@link WorkerLookupService}.</p>
 */
@Service
public class PartnerWorkerLinkService extends PartnerLinkService<PartnerWorkerLink> {

    private final PartnerWorkerLinkRepository workerLinks;
    private final WorkerLookupService workerLookup;

    PartnerWorkerLinkService(PartnerRepository partners, PartnerWorkerLinkRepository workerLinks,
                             WorkerLookupService workerLookup, CurrentAdmin currentAdmin,
                             AdminActorLookupService adminActorLookup, Clock clock) {
        super(partners, workerLinks, currentAdmin, adminActorLookup, clock);
        this.workerLinks = workerLinks;
        this.workerLookup = workerLookup;
    }

    /**
     * Records that the partner sourced this worker, from today.
     *
     * @throws ResourceNotFoundException (404) unknown partner or worker
     * @throws BusinessRuleException     (422) partner not ACTIVE, worker not new any more, or self-referral
     * @throws ConflictException         (409) the worker was already onboarded (by anyone, ever)
     */
    @Transactional
    public PartnerLinkView onboard(UUID partnerId, UUID workerId, String note) {
        Partner partner = lockPartnerForNewLink(partnerId);
        if (!workerLookup.exists(workerId)) {
            throw new ResourceNotFoundException("Worker not found");
        }
        if (!workerLookup.isOnboarding(workerId)) {
            throw new BusinessRuleException("Only a new worker (still REGISTERED or KYC_PENDING) can be onboarded by a "
                    + "partner - workers who are already active earn no partner commission.");
        }
        workerLookup.contactDetail(workerId).filter(contact -> isSelfReferral(partner, contact)).ifPresent(contact -> {
            throw new BusinessRuleException("A partner cannot onboard themselves: this worker has the partner's own "
                    + "mobile number or email.");
        });
        workerLinks.findByWorkerIdAndOrigin(workerId, PartnerLinkOrigin.ONBOARDING).ifPresent(existing -> {
            throw alreadyOnboarded("worker", existing);
        });
        PartnerWorkerLink saved = workerLinks.saveAndFlush(PartnerWorkerLink.onboarding(partnerId, workerId, today(),
                PartnerChecks.blankToNull(note), currentAdmin.id().orElse(null)));
        return toViews(List.of(saved)).getFirst();
    }

    /** Every partner that ever held this worker, newest first (empty if none). Works for a deleted worker too. */
    @Transactional(readOnly = true)
    public List<PartnerLinkView> history(UUID workerId) {
        return toViews(workerLinks.findByWorkerIdOrderByEffectiveFromDescCreatedAtDesc(workerId));
    }

    /**
     * Same person? Mobile numbers are compared on their last 10 digits (so "+91 98765 43210" equals
     * "9876543210"); emails ignoring case, and only when both are present.
     */
    static boolean isSelfReferral(Partner partner, WorkerContactSummary worker) {
        String partnerMobile = lastTenDigits(partner.getMobileNumber());
        if (partnerMobile != null && partnerMobile.equals(lastTenDigits(worker.mobileNumber()))) {
            return true;
        }
        return StringUtils.hasText(partner.getEmail()) && StringUtils.hasText(worker.email())
                && partner.getEmail().strip().equalsIgnoreCase(worker.email().strip());
    }

    private static String lastTenDigits(String mobile) {
        if (mobile == null) {
            return null;
        }
        String digits = mobile.replaceAll("\\D", "");
        if (digits.length() < 10) {
            return null;
        }
        return digits.substring(digits.length() - 10);
    }

    @Override
    protected PartnerWorkerLink successorOf(PartnerWorkerLink previous, UUID toPartnerId, LocalDate today,
                                            String reason, UUID adminId) {
        return PartnerWorkerLink.transferOf(previous, toPartnerId, today, reason, adminId);
    }

    @Override
    protected Map<UUID, PartnerLinkView.SubjectRef> subjectRefs(Collection<UUID> workerIds) {
        return workerLookup.getAll(workerIds).values().stream().collect(Collectors.toMap(WorkerSummary::id,
                w -> new PartnerLinkView.SubjectRef(w.id(), w.workerCode(), w.fullName())));
    }

    @Override
    protected PartnerLinkKind kind() {
        return PartnerLinkKind.WORKER;
    }

    @Override
    protected String notFoundMessage() {
        return "Partner worker link not found";
    }
}
