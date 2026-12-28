package in.anytimework.atwbackend.partner.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;

import java.time.LocalDate;
import java.util.UUID;

/** "This partner holds this worker" for a date range - see {@link PartnerLink} for the shared rules. */
@Getter
@Entity
@Table(name = "partner_worker_link")
public class PartnerWorkerLink extends PartnerLink {

    @Column(name = "worker_id", nullable = false)
    private UUID workerId;

    protected PartnerWorkerLink() {
        // required by JPA
    }

    private PartnerWorkerLink(UUID partnerId, UUID workerId, PartnerLinkOrigin origin, UUID previousLinkId,
                               LocalDate effectiveFrom, String note, UUID linkedByAdminId) {
        super(partnerId, origin, previousLinkId, effectiveFrom, note, linkedByAdminId);
        this.workerId = workerId;
    }

    public static PartnerWorkerLink onboarding(UUID partnerId, UUID workerId, LocalDate effectiveFrom, String note,
                                                UUID linkedByAdminId) {
        return new PartnerWorkerLink(partnerId, workerId, PartnerLinkOrigin.ONBOARDING, null, effectiveFrom, note,
                linkedByAdminId);
    }

    /** The successor of {@code previous} (which the caller has just closed as TRANSFERRED). */
    public static PartnerWorkerLink transferOf(PartnerWorkerLink previous, UUID toPartnerId, LocalDate effectiveFrom,
                                                String reason, UUID linkedByAdminId) {
        return new PartnerWorkerLink(toPartnerId, previous.getWorkerId(), PartnerLinkOrigin.TRANSFER,
                previous.getId(), effectiveFrom, reason, linkedByAdminId);
    }

    @Override
    public UUID getSubjectId() {
        return workerId;
    }
}
