package in.anytimework.atwbackend.partner.application;

import in.anytimework.atwbackend.identity.application.lookup.AdminActorLookupService;
import in.anytimework.atwbackend.partner.domain.Partner;
import in.anytimework.atwbackend.partner.domain.PartnerLink;
import in.anytimework.atwbackend.partner.domain.PartnerLinkEndType;
import in.anytimework.atwbackend.partner.domain.PartnerLinkRepository;
import in.anytimework.atwbackend.partner.domain.PartnerRepository;
import in.anytimework.atwbackend.partner.domain.PartnerStatus;
import in.anytimework.atwbackend.shared.api.PageResponse;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ConflictException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.kernel.ActorRefs;
import in.anytimework.atwbackend.shared.persistence.SortValidation;
import in.anytimework.atwbackend.shared.security.jwt.CurrentAdmin;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * What company links and worker links have in common: list a partner's links, transfer one, end one, and the
 * shared checks. {@link PartnerCompanyLinkService} and {@link PartnerWorkerLinkService} add onboarding (whose rules
 * differ) and the per-company / per-worker history.
 *
 * <p>Dates: onboarding, transfer and end all take effect TODAY (India date, from the application clock) - no
 * back-dating and no future dates. A closed link's {@code effectiveTo} is exclusive, so the link that replaces it
 * starts the same day and on every date at most one partner holds the company or worker.</p>
 *
 * <p>Locking: transfer and end lock the LINK row first, then (transfer only) the target partner's row. Onboarding
 * and a transfer TO a partner lock that partner's row, the same row the terminate guard in
 * {@link PartnerStatusService} locks - so a partner can never be terminated while a new link is being given to
 * them. The database's unique indexes are the final safety net for two admins acting at the same second.</p>
 */
public abstract class PartnerLinkService<T extends PartnerLink> {

    /** Sort properties the list endpoints accept. */
    static final Set<String> ALLOWED_SORT = Set.of("effectiveFrom", "effectiveTo", "createdAt");

    static final String ALREADY_ENDED = "This link has already ended.";

    protected final PartnerRepository partners;
    protected final PartnerLinkRepository<T> links;
    protected final CurrentAdmin currentAdmin;
    protected final AdminActorLookupService adminActorLookup;
    protected final Clock clock;

    PartnerLinkService(PartnerRepository partners, PartnerLinkRepository<T> links, CurrentAdmin currentAdmin,
                       AdminActorLookupService adminActorLookup, Clock clock) {
        this.partners = partners;
        this.links = links;
        this.currentAdmin = currentAdmin;
        this.adminActorLookup = adminActorLookup;
        this.clock = clock;
    }

    /**
     * One partner's links, page by page.
     *
     * @param current null = all, true = only current links, false = only closed ones
     */
    @Transactional(readOnly = true)
    public PageResponse<PartnerLinkView> listForPartner(UUID partnerId, Boolean current, Pageable pageable) {
        SortValidation.assertSortable(pageable, ALLOWED_SORT);
        PartnerChecks.requireExists(partners, partnerId);
        Page<T> page;
        if (current == null) {
            page = links.findByPartnerId(partnerId, pageable);
        } else if (current) {
            page = links.findByPartnerIdAndEffectiveToIsNull(partnerId, pageable);
        } else {
            page = links.findByPartnerIdAndEffectiveToIsNotNull(partnerId, pageable);
        }
        Map<UUID, PartnerLinkView> viewsById = toViews(page.getContent()).stream()
                .collect(Collectors.toMap(PartnerLinkView::id, Function.identity()));
        return PageResponse.from(page.map(link -> viewsById.get(link.getId())));
    }

    /**
     * Moves one current link to another partner: closes it today (TRANSFERRED) and opens a TRANSFER link for
     * {@code toPartnerId} from today that points back to it - both in this one transaction.
     *
     * @return the NEW link
     * @throws ResourceNotFoundException (404) unknown link or target partner
     * @throws BusinessRuleException     (422) link already ended, same partner, or target partner not ACTIVE
     */
    @Transactional
    public PartnerLinkView transfer(UUID linkId, UUID toPartnerId, String reason) {
        return toViews(List.of(transferLink(linkId, toPartnerId, reason))).getFirst();
    }

    /**
     * Ends one current link today (ENDED). From today nobody holds the company or worker, and it can never be
     * onboarded again.
     *
     * @throws ResourceNotFoundException (404) unknown link
     * @throws BusinessRuleException     (422) link already ended
     */
    @Transactional
    public PartnerLinkView end(UUID linkId, String reason) {
        return toViews(List.of(endLink(linkId, reason))).getFirst();
    }

    /**
     * The work of {@link #transfer}, without building a view. Must run inside a transaction: the public method's,
     * or the per-link transaction {@link PartnerLinkBulkService} opens.
     */
    T transferLink(UUID linkId, UUID toPartnerId, String reason) {
        T link = lockCurrentLink(linkId);
        if (link.getPartnerId().equals(toPartnerId)) {
            throw new BusinessRuleException("This link already belongs to that partner - choose a different partner.");
        }
        requireActive(PartnerChecks.lock(partners, toPartnerId), "Links can only be transferred to an ACTIVE partner");
        LocalDate today = today();
        UUID adminId = currentAdmin.id().orElse(null);
        String cleanReason = reason.strip();
        link.close(today, PartnerLinkEndType.TRANSFERRED, cleanReason, adminId, clock.instant());
        // Flush the close first: it frees the "one current link per company/worker" slot the successor takes.
        links.saveAndFlush(link);
        return links.saveAndFlush(successorOf(link, toPartnerId, today, cleanReason, adminId));
    }

    /** The work of {@link #end}, without building a view - same transaction rule as {@link #transferLink}. */
    T endLink(UUID linkId, String reason) {
        T link = lockCurrentLink(linkId);
        link.close(today(), PartnerLinkEndType.ENDED, reason.strip(), currentAdmin.id().orElse(null), clock.instant());
        return links.saveAndFlush(link);
    }

    /** Ids of the partner's current links, in a fixed order. */
    List<UUID> currentLinkIds(UUID partnerId) {
        return links.findCurrentIdsByPartnerId(partnerId);
    }

    /** The TRANSFER link that replaces {@code previous} (already closed by the caller). */
    protected abstract T successorOf(T previous, UUID toPartnerId, LocalDate today, String reason, UUID adminId);

    /** Code and name of each company / worker that still exists; deleted ones are simply left out. */
    protected abstract Map<UUID, PartnerLinkView.SubjectRef> subjectRefs(Collection<UUID> subjectIds);

    protected abstract PartnerLinkKind kind();

    /** "Partner company link not found" / "Partner worker link not found". */
    protected abstract String notFoundMessage();

    /**
     * Locks the partner that is about to get a NEW link (onboarding) and checks it may get one.
     *
     * @throws ResourceNotFoundException (404) unknown partner
     * @throws BusinessRuleException     (422) partner not ACTIVE
     */
    protected Partner lockPartnerForNewLink(UUID partnerId) {
        Partner partner = PartnerChecks.lock(partners, partnerId);
        requireActive(partner, "Only an ACTIVE partner can onboard companies and workers");
        return partner;
    }

    /**
     * 409 "already onboarded", naming the partner and the date - a company or worker is onboarded once in its life.
     */
    protected ConflictException alreadyOnboarded(String what, T onboarding) {
        String partnerCode = partners.findById(onboarding.getPartnerId()).map(Partner::getPartnerCode).orElse("unknown");
        return new ConflictException("This " + what + " was already onboarded by partner " + partnerCode + " on "
                + onboarding.getEffectiveFrom() + ". A " + what + " can be onboarded only once.");
    }

    protected LocalDate today() {
        return LocalDate.now(clock);
    }

    /** Views for {@code rows} with every name resolved in one batch call per kind of name (never one per row). */
    protected List<PartnerLinkView> toViews(List<T> rows) {
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<UUID, Partner> partnersById = partners.findAllById(
                        rows.stream().map(PartnerLink::getPartnerId).collect(Collectors.toSet())).stream()
                .collect(Collectors.toMap(Partner::getId, Function.identity()));
        Map<UUID, PartnerLinkView.SubjectRef> subjects =
                new HashMap<>(subjectRefs(rows.stream().map(PartnerLink::getSubjectId).collect(Collectors.toSet())));
        Set<UUID> adminIds = new HashSet<>();
        for (T row : rows) {
            if (row.getLinkedByAdminId() != null) {
                adminIds.add(row.getLinkedByAdminId());
            }
            if (row.getEndedByAdminId() != null) {
                adminIds.add(row.getEndedByAdminId());
            }
        }
        Map<UUID, String> adminNames = adminIds.isEmpty() ? Map.of() : adminActorLookup.findNames(adminIds);
        return rows.stream().map(link -> {
            Partner partner = partnersById.get(link.getPartnerId());
            return new PartnerLinkView(link.getId(), kind(),
                    new PartnerLinkView.PartnerRef(link.getPartnerId(),
                            partner == null ? null : partner.getPartnerCode(),
                            partner == null ? null : partner.getFullName()),
                    subjects.getOrDefault(link.getSubjectId(),
                            new PartnerLinkView.SubjectRef(link.getSubjectId(), null, null)),
                    link.getOrigin(), link.getPreviousLinkId(), link.getEffectiveFrom(), link.getEffectiveTo(),
                    link.isCurrent(), link.getNote(), link.getEndType(), link.getEndReason(),
                    ActorRefs.fromAdminId(link.getLinkedByAdminId(), adminNames), link.getCreatedAt(),
                    link.getEndedAt() == null ? null : ActorRefs.fromAdminId(link.getEndedByAdminId(), adminNames),
                    link.getEndedAt());
        }).toList();
    }

    private T lockCurrentLink(UUID linkId) {
        T link = links.findByIdForUpdate(linkId).orElseThrow(() -> new ResourceNotFoundException(notFoundMessage()));
        if (!link.isCurrent()) {
            throw new BusinessRuleException(ALREADY_ENDED);
        }
        return link;
    }

    private static void requireActive(Partner partner, String message) {
        if (partner.getStatus() != PartnerStatus.ACTIVE) {
            throw new BusinessRuleException(message + " (this partner is " + partner.getStatus() + ").");
        }
    }
}
