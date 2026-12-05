package in.anytimework.atwbackend.uniform.application;

import in.anytimework.atwbackend.uniform.domain.UniformOrderStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Full single-GET shape - includes line items and the complete status history, unlike {@link UniformOrderSummaryView}. */
public record UniformOrderDetailView(
        UUID id,
        UUID workerId,
        String workerCode,
        String workerFullName,
        UniformOrderStatus status,
        BigDecimal totalAmount,
        Instant orderedAt,
        UUID placedByAdminId,
        UUID approvedByAdminId,
        Instant approvedAt,
        UUID dispatchedByAdminId,
        Instant dispatchedAt,
        UUID receivedRecordedByAdminId,
        Instant receivedAt,
        UUID cancelledByAdminId,
        Instant cancelledAt,
        String cancellationReason,
        List<UniformOrderItemView> items,
        List<UniformOrderStatusHistoryView> statusHistory
) {
}
