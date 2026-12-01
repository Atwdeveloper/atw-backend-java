package in.anytimework.atwbackend.payroll.api.admin.dto;

import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.UUID;

public record PayComponentResponse(
        @Schema(description = "Pay component id.", example = "9f8e7d6c-5b4a-4f3e-8d2c-1b0a9f8e7d6c") UUID id,
        @Schema(description = "Stable, machine-referenced identity.", example = "BONUS") String code,
        @Schema(description = "Admin/display label.", example = "Bonus") String name,
        @Schema(description = "Display order (lower first).", example = "1") int displayOrder,
        @Schema(description = "ACTIVE or INACTIVE.", example = "ACTIVE") ActiveStatus status
) {
}
