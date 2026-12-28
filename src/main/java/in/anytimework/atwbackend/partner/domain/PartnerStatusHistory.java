package in.anytimework.atwbackend.partner.domain;

import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;

import java.util.UUID;

/**
 * An immutable record of one {@link PartnerStatus} change - mirrors {@code CompanyStatusHistory} exactly.
 * {@code fromStatus} is null only for the very first row (registration). {@code changedByAdminId} is
 * {@code ON DELETE SET NULL} so the fact survives the admin leaving; {@code changedByAdminEmail} is a
 * snapshot taken at write time. Never updated after creation.
 */
@Getter
@Entity
@Table(name = "partner_status_history")
public class PartnerStatusHistory extends BaseEntity {

    @Column(name = "partner_id", nullable = false)
    private UUID partnerId;

    @Enumerated(EnumType.STRING)
    @Column(name = "from_status", length = 30)
    private PartnerStatus fromStatus;

    @Enumerated(EnumType.STRING)
    @Column(name = "to_status", nullable = false, length = 30)
    private PartnerStatus toStatus;

    @Column(name = "reason", length = 500)
    private String reason;

    @Column(name = "changed_by_admin_id")
    private UUID changedByAdminId;

    @Column(name = "changed_by_admin_email", length = 320)
    private String changedByAdminEmail;

    protected PartnerStatusHistory() {
        // required by JPA
    }

    public PartnerStatusHistory(UUID partnerId, PartnerStatus fromStatus, PartnerStatus toStatus, String reason,
                                UUID changedByAdminId, String changedByAdminEmail) {
        this.partnerId = partnerId;
        this.fromStatus = fromStatus;
        this.toStatus = toStatus;
        this.reason = reason;
        this.changedByAdminId = changedByAdminId;
        this.changedByAdminEmail = changedByAdminEmail;
    }
}
