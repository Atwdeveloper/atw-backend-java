package in.anytimework.atwbackend.uniform.application;

import in.anytimework.atwbackend.uniform.domain.UniformOrderStatus;

import java.time.Instant;

public record UniformOrderStatusHistoryView(
        UniformOrderStatus fromStatus,
        UniformOrderStatus toStatus,
        String reason,
        String changedByAdminEmail,
        Instant changedAt
) {
}
