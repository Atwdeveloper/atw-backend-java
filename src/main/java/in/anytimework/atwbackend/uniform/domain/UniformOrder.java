package in.anytimework.atwbackend.uniform.domain;

import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Order header - one worker's request for one or more {@link UniformItem} units (requirement #3).
 * {@code totalAmount} is the sum of PAID lines only (see {@code UniformOrderItem#isFree}) - "is this a
 * paid order" is simply {@link #isPaid}, never a separate redundant boolean column. Admin-proxied this
 * phase (see the implementation plan) - {@code placedByAdminId} is always set, never a worker's own
 * action; a future worker-portal self-service order would leave it null.
 *
 * <p>Every lifecycle transition (see {@link UniformOrderStatus}) is a dumb setter here - the owning
 * {@code UniformOrderService} enforces every external rule (which transitions are legal from which
 * status, who may call them) BEFORE calling these, same "service owns the external rule" convention as
 * {@code vacancy.domain.Vacancy}/{@code attendance.domain.Attendance} in this codebase. Each transition
 * method is paired with a {@code UniformOrderStatusHistory} row the service appends in the same
 * transaction.</p>
 */
@Getter
@Entity
@Table(name = "uniform_order")
public class UniformOrder extends BaseEntity {

    @Column(name = "worker_id", nullable = false)
    private UUID workerId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private UniformOrderStatus status;

    @Column(name = "total_amount", nullable = false, precision = 10, scale = 2)
    private BigDecimal totalAmount;

    @Column(name = "ordered_at", nullable = false)
    private Instant orderedAt;

    @Column(name = "placed_by_admin_id")
    private UUID placedByAdminId;

    @Column(name = "approved_by_admin_id")
    private UUID approvedByAdminId;

    @Column(name = "approved_at")
    private Instant approvedAt;

    @Column(name = "dispatched_by_admin_id")
    private UUID dispatchedByAdminId;

    @Column(name = "dispatched_at")
    private Instant dispatchedAt;

    @Column(name = "received_recorded_by_admin_id")
    private UUID receivedRecordedByAdminId;

    @Column(name = "received_at")
    private Instant receivedAt;

    @Column(name = "cancelled_by_admin_id")
    private UUID cancelledByAdminId;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    @Column(name = "cancellation_reason", length = 500)
    private String cancellationReason;

    protected UniformOrder() {
        // required by JPA
    }

    public UniformOrder(UUID workerId, BigDecimal totalAmount, Instant orderedAt, UUID placedByAdminId) {
        this.workerId = workerId;
        this.status = UniformOrderStatus.ORDERED;
        this.totalAmount = totalAmount;
        this.orderedAt = orderedAt;
        this.placedByAdminId = placedByAdminId;
    }

    public boolean isPaid() {
        return totalAmount.signum() > 0;
    }

    public void approve(UUID adminId, Instant at) {
        this.status = UniformOrderStatus.APPROVED;
        this.approvedByAdminId = adminId;
        this.approvedAt = at;
    }

    public void dispatch(UUID adminId, Instant at) {
        this.status = UniformOrderStatus.DISPATCHED;
        this.dispatchedByAdminId = adminId;
        this.dispatchedAt = at;
    }

    /** Records the worker's self-confirmation of receipt - admin-recorded this phase (requirement #8), never automatic delivery tracking. */
    public void markReceived(UUID adminId, Instant at) {
        this.status = UniformOrderStatus.RECEIVED;
        this.receivedRecordedByAdminId = adminId;
        this.receivedAt = at;
    }

    public void cancel(UUID adminId, Instant at, String reason) {
        this.status = UniformOrderStatus.CANCELLED;
        this.cancelledByAdminId = adminId;
        this.cancelledAt = at;
        this.cancellationReason = reason;
    }
}
