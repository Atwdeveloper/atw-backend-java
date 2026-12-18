package in.anytimework.atwbackend.uniform.application;

import in.anytimework.atwbackend.uniform.domain.UniformOrderStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Full single-GET shape - includes line items, the complete status history, and the worker's contact
 * details (mobile/email/addresses, read live from the worker profile), unlike {@link UniformOrderSummaryView}.
 * The four worker-contact fields are null when the worker can no longer be found (soft-deleted); each
 * address is also null when the worker has no address of that type on file.
 */
public record UniformOrderDetailView(
        UUID id,
        UUID workerId,
        String workerCode,
        String workerFullName,
        String workerMobileNumber,
        String workerEmail,
        UniformOrderWorkerAddressView workerCurrentAddress,
        UniformOrderWorkerAddressView workerPermanentAddress,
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
