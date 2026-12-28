package in.anytimework.atwbackend.partner.domain;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PartnerCompanyLinkRepository extends PartnerLinkRepository<PartnerCompanyLink> {

    /** The company's onboarding link, if it was ever onboarded (at most one - {@code uq_partner_company_link_onboarding}). */
    Optional<PartnerCompanyLink> findByCompanyIdAndOrigin(UUID companyId, PartnerLinkOrigin origin);

    /** The company's whole partner history, newest first. */
    List<PartnerCompanyLink> findByCompanyIdOrderByEffectiveFromDescCreatedAtDesc(UUID companyId);
}
