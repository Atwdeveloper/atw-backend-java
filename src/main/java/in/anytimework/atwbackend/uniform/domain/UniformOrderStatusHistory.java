package in.anytimework.atwbackend.uniform.domain;

import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;

import java.util.UUID;

/**
 * An immutable record of one {@link UniformOrderStatus} transition - mirrors
 * {@code vacancy.domain.VacancyStatusHistory} field-for-field, including the "who did this" admin
 * snapshot ({@code changedByAdminId}/{@code changedByAdminEmail} - {@code ON DELETE SET NULL} plus an
 * email snapshot, so the history fact survives the admin who made the change later leaving). Never
 * updated after creation. Cascades on delete with its parent {@link UniformOrder}.
 */
@Getter
@Entity
@Table(name = "uniform_order_status_history")
public class UniformOrderStatusHistory extends BaseEntity {

    @Column(name = "order_id", nullable = false)
    private UUID orderId;

    @Enumerated(EnumType.STRING)
    @Column(name = "from_status", length = 20)
    private UniformOrderStatus fromStatus;

    @Enumerated(EnumType.STRING)
    @Column(name = "to_status", nullable = false, length = 20)
    private UniformOrderStatus toStatus;

    @Column(name = "reason", length = 500)
    private String reason;

    @Column(name = "changed_by_admin_id")
    private UUID changedByAdminId;

    @Column(name = "changed_by_admin_email", length = 320)
    private String changedByAdminEmail;

    protected UniformOrderStatusHistory() {
        // required by JPA
    }

    public UniformOrderStatusHistory(UUID orderId, UniformOrderStatus fromStatus, UniformOrderStatus toStatus,
                                     String reason, UUID changedByAdminId, String changedByAdminEmail) {
        this.orderId = orderId;
        this.fromStatus = fromStatus;
        this.toStatus = toStatus;
        this.reason = reason;
        this.changedByAdminId = changedByAdminId;
        this.changedByAdminEmail = changedByAdminEmail;
    }
}
