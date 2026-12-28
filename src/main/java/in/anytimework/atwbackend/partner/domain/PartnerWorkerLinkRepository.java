package in.anytimework.atwbackend.partner.domain;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PartnerWorkerLinkRepository extends PartnerLinkRepository<PartnerWorkerLink> {

    /** The worker's onboarding link, if it was ever onboarded (at most one - {@code uq_partner_worker_link_onboarding}). */
    Optional<PartnerWorkerLink> findByWorkerIdAndOrigin(UUID workerId, PartnerLinkOrigin origin);

    /** The worker's whole partner history, newest first. */
    List<PartnerWorkerLink> findByWorkerIdOrderByEffectiveFromDescCreatedAtDesc(UUID workerId);
}
