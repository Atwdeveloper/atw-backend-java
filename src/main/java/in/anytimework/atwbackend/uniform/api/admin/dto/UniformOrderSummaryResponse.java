package in.anytimework.atwbackend.uniform.api.admin.dto;

import in.anytimework.atwbackend.uniform.domain.UniformOrderStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record UniformOrderSummaryResponse(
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
