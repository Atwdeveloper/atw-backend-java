package in.anytimework.atwbackend.partner.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;

import java.time.LocalDate;
import java.util.UUID;

/** "This partner holds this company" for a date range - see {@link PartnerLink} for the shared rules. */
@Getter
@Entity
@Table(name = "partner_company_link")
public class PartnerCompanyLink extends PartnerLink {

    @Column(name = "company_id", nullable = false)
    private UUID companyId;

    protected PartnerCompanyLink() {
        // required by JPA
    }

    private PartnerCompanyLink(UUID partnerId, UUID companyId, PartnerLinkOrigin origin, UUID previousLinkId,
                               LocalDate effectiveFrom, String note, UUID linkedByAdminId) {
        super(partnerId, origin, previousLinkId, effectiveFrom, note, linkedByAdminId);
        this.companyId = companyId;
    }

    public static PartnerCompanyLink onboarding(UUID partnerId, UUID companyId, LocalDate effectiveFrom, String note,
                                                UUID linkedByAdminId) {
        return new PartnerCompanyLink(partnerId, companyId, PartnerLinkOrigin.ONBOARDING, null, effectiveFrom, note,
                linkedByAdminId);
    }

    /** The successor of {@code previous} (which the caller has just closed as TRANSFERRED). */
    public static PartnerCompanyLink transferOf(PartnerCompanyLink previous, UUID toPartnerId, LocalDate effectiveFrom,
                                                String reason, UUID linkedByAdminId) {
        return new PartnerCompanyLink(toPartnerId, previous.getCompanyId(), PartnerLinkOrigin.TRANSFER,
                previous.getId(), effectiveFrom, reason, linkedByAdminId);
    }

    @Override
    public UUID getSubjectId() {
        return companyId;
    }
}
