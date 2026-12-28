package in.anytimework.atwbackend.partner.domain;

import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.MappedSuperclass;
import lombok.Getter;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * The columns {@link PartnerCompanyLink} and {@link PartnerWorkerLink} share, written once. A link says "this
 * partner holds this company (or worker) from {@link #effectiveFrom} until {@link #effectiveTo}".
 *
 * <p>{@code effectiveTo} is EXCLUSIVE and null while the link is current: a link closed on 10 March covers up to
 * 9 March, and the transfer that replaced it starts on 10 March - so on any date at most one partner holds the
 * company or worker. A link is closed once ({@link #close}) and never reopened or deleted.</p>
 */
@Getter
@MappedSuperclass
public abstract class PartnerLink extends BaseEntity {

    @Column(name = "partner_id", nullable = false)
    private UUID partnerId;

    @Enumerated(EnumType.STRING)
    @Column(name = "origin", nullable = false, length = 20)
    private PartnerLinkOrigin origin;

    /** The link this one replaced - set only for a TRANSFER. */
    @Column(name = "previous_link_id")
    private UUID previousLinkId;

    @Column(name = "effective_from", nullable = false)
    private LocalDate effectiveFrom;

    /** Exclusive; null while current. */
    @Column(name = "effective_to")
    private LocalDate effectiveTo;

    /** Optional note at onboarding; for a transfer, the transfer reason. */
    @Column(name = "note", length = 500)
    private String note;

    @Enumerated(EnumType.STRING)
    @Column(name = "end_type", length = 20)
    private PartnerLinkEndType endType;

    @Column(name = "end_reason", length = 500)
    private String endReason;

    @Column(name = "linked_by_admin_id")
    private UUID linkedByAdminId;

    @Column(name = "ended_by_admin_id")
    private UUID endedByAdminId;

    @Column(name = "ended_at")
    private Instant endedAt;

    protected PartnerLink() {
        // required by JPA
    }

    protected PartnerLink(UUID partnerId, PartnerLinkOrigin origin, UUID previousLinkId, LocalDate effectiveFrom,
                          String note, UUID linkedByAdminId) {
        this.partnerId = partnerId;
        this.origin = origin;
        this.previousLinkId = previousLinkId;
        this.effectiveFrom = effectiveFrom;
        this.note = note;
        this.linkedByAdminId = linkedByAdminId;
    }

    /** The company's or worker's id. */
    public abstract UUID getSubjectId();

    public boolean isCurrent() {
        return effectiveTo == null;
    }

    /**
     * Closes the link from {@code today} on (exclusive, so the last day it covers is yesterday).
     *
     * @throws IllegalStateException if it is already closed - callers check {@link #isCurrent()} first
     */
    public void close(LocalDate today, PartnerLinkEndType endType, String endReason, UUID endedByAdminId,
                      Instant endedAt) {
        if (!isCurrent()) {
            throw new IllegalStateException("Link " + getId() + " is already closed");
        }
        this.effectiveTo = today;
        this.endType = endType;
        this.endReason = endReason;
        this.endedByAdminId = endedByAdminId;
        this.endedAt = endedAt;
    }
}
