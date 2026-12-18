package in.anytimework.atwbackend.uniform.api.admin.dto;

import in.anytimework.atwbackend.uniform.domain.UniformOrderStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record UniformOrderResponse(
        UUID id,
        UUID workerId,
        String workerCode,
        String workerFullName,
        String workerMobileNumber,
        String workerEmail,
        UniformOrderWorkerAddressResponse workerCurrentAddress,
        UniformOrderWorkerAddressResponse workerPermanentAddress,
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
        List<UniformOrderItemResponse> items,
        List<UniformOrderStatusHistoryResponse> statusHistory
) {
}
