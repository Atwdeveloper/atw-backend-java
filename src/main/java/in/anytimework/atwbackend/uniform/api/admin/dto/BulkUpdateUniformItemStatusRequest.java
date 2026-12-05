package in.anytimework.atwbackend.uniform.api.admin.dto;

import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import java.util.Set;
import java.util.UUID;

public record BulkUpdateUniformItemStatusRequest(
        @NotEmpty Set<UUID> ids,
        @NotNull ActiveStatus status
) {
}
