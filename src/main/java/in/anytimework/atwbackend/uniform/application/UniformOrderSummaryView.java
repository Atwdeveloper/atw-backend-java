package in.anytimework.atwbackend.uniform.application;

import in.anytimework.atwbackend.uniform.domain.UniformOrderStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Lightweight per-row shape for the admin order LIST - omits line items and status history (both need a
 * per-order join/extra query) per this codebase's own list-vs-view DTO standard; see
 * {@link UniformOrderDetailView} for the full single-GET shape. {@code workerCode}/{@code workerFullName}
 * are resolved via {@code WorkerLookupService#getAll} - ONE batched query for the whole page, the same
 * cost-based reasoning that keeps them in this shared list row rather than requiring their own round trip.
 */
public record UniformOrderSummaryView(
        UUID id,
        UUID workerId,
        String workerCode,
        String workerFullName,
        UniformOrderStatus status,
        BigDecimal totalAmount,
        int itemCount,
        Instant orderedAt,
        Instant approvedAt,
        Instant dispatchedAt,
        Instant receivedAt,
        Instant cancelledAt
) {
}
