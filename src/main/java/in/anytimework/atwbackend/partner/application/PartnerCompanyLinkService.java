package in.anytimework.atwbackend.partner.application;

import in.anytimework.atwbackend.company.application.lookup.CompanyLookupService;
import in.anytimework.atwbackend.company.application.lookup.CompanySummary;
import in.anytimework.atwbackend.identity.application.lookup.AdminActorLookupService;
import in.anytimework.atwbackend.partner.domain.PartnerCompanyLink;
import in.anytimework.atwbackend.partner.domain.PartnerCompanyLinkRepository;
import in.anytimework.atwbackend.partner.domain.PartnerLinkOrigin;
import in.anytimework.atwbackend.partner.domain.PartnerRepository;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ConflictException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.security.jwt.CurrentAdmin;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Which partner holds which company (slice 3). Transfer, end and the partner's list come from
 * {@link PartnerLinkService}; this class adds onboarding and the company's own partner history.
 *
 * <p>Onboarding rules: the partner is ACTIVE; the company exists and is still PENDING_VERIFICATION (a new company -
 * existing companies earn no partner commission); it was never onboarded before (once in its life, even after its
 * link ended). The company's status is asked through the company module's public
 * {@link CompanyLookupService} - this module never reads company tables.</p>
 */
@Service
public class PartnerCompanyLinkService extends PartnerLinkService<PartnerCompanyLink> {

    private final PartnerCompanyLinkRepository companyLinks;
    private final CompanyLookupService companyLookup;

    PartnerCompanyLinkService(PartnerRepository partners, PartnerCompanyLinkRepository companyLinks,
                              CompanyLookupService companyLookup, CurrentAdmin currentAdmin,
                              AdminActorLookupService adminActorLookup, Clock clock) {
        super(partners, companyLinks, currentAdmin, adminActorLookup, clock);
        this.companyLinks = companyLinks;
        this.companyLookup = companyLookup;
    }

    /**
     * Records that the partner brought this company to ATW, from today.
     *
     * @throws ResourceNotFoundException (404) unknown partner or company
     * @throws BusinessRuleException     (422) partner not ACTIVE, or the company is not new any more
     * @throws ConflictException         (409) the company was already onboarded (by anyone, ever)
     */
    @Transactional
    public PartnerLinkView onboard(UUID partnerId, UUID companyId, String note) {
        lockPartnerForNewLink(partnerId);
        if (!companyLookup.exists(companyId)) {
            throw new ResourceNotFoundException("Company not found");
        }
        if (!companyLookup.isPendingVerification(companyId)) {
            throw new BusinessRuleException("Only a new company (still PENDING_VERIFICATION) can be onboarded by a "
                    + "partner - companies that are already approved earn no partner commission.");
        }
        companyLinks.findByCompanyIdAndOrigin(companyId, PartnerLinkOrigin.ONBOARDING).ifPresent(existing -> {
            throw alreadyOnboarded("company", existing);
        });
        PartnerCompanyLink saved = companyLinks.saveAndFlush(PartnerCompanyLink.onboarding(partnerId, companyId,
                today(), PartnerChecks.blankToNull(note), currentAdmin.id().orElse(null)));
        return toViews(List.of(saved)).getFirst();
    }

    /** Every partner that ever held this company, newest first (empty if none). Works for a deleted company too. */
    @Transactional(readOnly = true)
    public List<PartnerLinkView> history(UUID companyId) {
        return toViews(companyLinks.findByCompanyIdOrderByEffectiveFromDescCreatedAtDesc(companyId));
    }

    @Override
    protected PartnerCompanyLink successorOf(PartnerCompanyLink previous, UUID toPartnerId, LocalDate today,
                                             String reason, UUID adminId) {
        return PartnerCompanyLink.transferOf(previous, toPartnerId, today, reason, adminId);
    }

    @Override
    protected Map<UUID, PartnerLinkView.SubjectRef> subjectRefs(Collection<UUID> companyIds) {
        return companyLookup.getExisting(companyIds).values().stream().collect(Collectors.toMap(CompanySummary::id,
                c -> new PartnerLinkView.SubjectRef(c.id(), c.companyCode(), c.name())));
    }

    @Override
    protected PartnerLinkKind kind() {
        return PartnerLinkKind.COMPANY;
    }

    @Override
    protected String notFoundMessage() {
        return "Partner company link not found";
    }
}
