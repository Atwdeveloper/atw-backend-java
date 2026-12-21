package in.anytimework.atwbackend.payroll.paystructure.api.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.UUID;

/**
 * A new allowance order (#11). Whether the list names every allowance exactly once is a business rule (422), so only
 * the shape is checked here.
 */
public record PayStructureOrderRequest(
        @Schema(description = "Every allowance of the draft (inactive ones too), top to bottom. Basic Pay always "
                + "stays first and the balance last, so neither is listed.")
        @NotNull @Size(max = 100) List<UUID> allowanceIds,
        @Schema(description = "The lock token (design D16).", example = "3")
        @NotNull Long expectedRevision
) {
}
