package in.anytimework.atwbackend.uniform.api.admin.dto;

import in.anytimework.atwbackend.uniform.domain.UniformOrderStatus;

import java.time.Instant;

public record UniformOrderStatusHistoryResponse(
        UniformOrderStatus fromStatus,
        UniformOrderStatus toStatus,
        String reason,
        String changedByAdminEmail,
        Instant changedAt
) {
}
