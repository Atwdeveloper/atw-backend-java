package in.anytimework.atwbackend.partner.application;

import in.anytimework.atwbackend.partner.domain.Partner;
import in.anytimework.atwbackend.partner.domain.PartnerRepository;
import in.anytimework.atwbackend.partner.domain.PartnerStatus;
import in.anytimework.atwbackend.shared.api.BulkActionFailure;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * A partner's exit: move every current company and worker link to another partner ({@link #transferAll}), or end
 * them all ({@link #endAll}), so the partner can then be terminated.
 *
 * <p>Each link is handled in its OWN small transaction (the same pattern as "apply a rule to all partners"): one
 * failing link never undoes the others, and no lock is held for the whole run. Running it again is safe - links
 * already moved or ended are no longer current, so they are simply not picked up. Deliberately NOT
 * {@code @Transactional}. Known limit: it runs inside the HTTP request, fine for hundreds of links.</p>
 */
@Service
public class PartnerLinkBulkService {

    private final PartnerRepository partners;
    private final PartnerCompanyLinkService companyLinks;
    private final PartnerWorkerLinkService workerLinks;
    private final TransactionTemplate requiresNewTransaction;

    PartnerLinkBulkService(PartnerRepository partners, PartnerCompanyLinkService companyLinks,
                           PartnerWorkerLinkService workerLinks, PlatformTransactionManager transactionManager) {
        this.partners = partners;
        this.companyLinks = companyLinks;
        this.workerLinks = workerLinks;
        this.requiresNewTransaction = new TransactionTemplate(transactionManager);
        this.requiresNewTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /**
     * Transfers every current link of {@code partnerId} to {@code toPartnerId} (each with the same reason).
     *
     * @throws ResourceNotFoundException (404) unknown partner or target partner
     * @throws BusinessRuleException     (422) same partner, or the target is not ACTIVE (checked once up front;
     *                                   every link re-checks it in its own transaction)
     */
    public PartnerLinkBulkResult transferAll(UUID partnerId, UUID toPartnerId, String reason) {
        PartnerChecks.requireExists(partners, partnerId);
        if (partnerId.equals(toPartnerId)) {
            throw new BusinessRuleException("Choose a different partner to transfer the links to.");
        }
        Partner target = PartnerChecks.find(partners, toPartnerId);
        if (target.getStatus() != PartnerStatus.ACTIVE) {
            throw new BusinessRuleException("Links can only be transferred to an ACTIVE partner (this partner is "
                    + target.getStatus() + ").");
        }
        return run(partnerId, toPartnerId,
                linkId -> companyLinks.transferLink(linkId, toPartnerId, reason),
                linkId -> workerLinks.transferLink(linkId, toPartnerId, reason));
    }

    /**
     * Ends every current link of {@code partnerId} today (each with the same reason).
     *
     * @throws ResourceNotFoundException (404) unknown partner
     */
    public PartnerLinkBulkResult endAll(UUID partnerId, String reason) {
        PartnerChecks.requireExists(partners, partnerId);
        return run(partnerId, null,
                linkId -> companyLinks.endLink(linkId, reason),
                linkId -> workerLinks.endLink(linkId, reason));
    }

    private PartnerLinkBulkResult run(UUID partnerId, UUID toPartnerId, Consumer<UUID> companyAction,
                                      Consumer<UUID> workerAction) {
        List<UUID> companyLinkIds = companyLinks.currentLinkIds(partnerId);
        List<UUID> workerLinkIds = workerLinks.currentLinkIds(partnerId);
        List<BulkActionFailure> failures = new ArrayList<>();
        int succeeded = 0;
        for (UUID linkId : companyLinkIds) {
            succeeded += runOne(linkId, "Company link: ", companyAction, failures);
        }
        for (UUID linkId : workerLinkIds) {
            succeeded += runOne(linkId, "Worker link: ", workerAction, failures);
        }
        return new PartnerLinkBulkResult(partnerId, toPartnerId, companyLinkIds.size(), workerLinkIds.size(), succeeded,
                failures);
    }

    /** 1 when the link was handled, 0 (and a failure recorded) when not. */
    private int runOne(UUID linkId, String label, Consumer<UUID> action, List<BulkActionFailure> failures) {
        try {
            requiresNewTransaction.executeWithoutResult(status -> action.accept(linkId));
            return 1;
        } catch (ResourceNotFoundException | BusinessRuleException | ValidationException e) {
            failures.add(new BulkActionFailure(linkId, label + e.getMessage()));
        } catch (DataIntegrityViolationException | ObjectOptimisticLockingFailureException e) {
            failures.add(new BulkActionFailure(linkId, label
                    + "another change to this link was saved at the same moment - run again to include it."));
        }
        return 0;
    }
}
