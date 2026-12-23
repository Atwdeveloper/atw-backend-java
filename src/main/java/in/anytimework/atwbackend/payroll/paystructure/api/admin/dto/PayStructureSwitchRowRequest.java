package in.anytimework.atwbackend.payroll.paystructure.api.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Switch statutory categories on or off for this type (#12, design D9). Only the listed categories change; the others
 * keep their value.
 */
public record PayStructureSwitchRowRequest(
        @Schema(description = "The categories to change (1 to 50), in the order the toast should name them.")
        @NotEmpty @Size(max = 50) List<@NotNull @Valid Category> categories,
        @Schema(description = "The lock token (design D16).", example = "4")
        @NotNull Long expectedRevision
) {
    /** One switch. */
    @Schema(name = "PayStructureSwitchRowCategory", description = "One switch.")
    public record Category(
            @NotNull UUID statutoryCategoryId,
            @Schema(description = "On or off for this vacancy type.") @NotNull Boolean enabled) {
    }

    /** category id → on / off, in the request's order (a category listed twice keeps its last value). */
    public Map<UUID, Boolean> changes() {
        Map<UUID, Boolean> changes = new LinkedHashMap<>();
        categories.forEach(c -> changes.put(c.statutoryCategoryId(), c.enabled()));
        return changes;
    }
}
