package in.anytimework.atwbackend.payroll.paystructure.api.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

/** Make a component active or inactive in the draft (#17). */
public record PayComponentStatusRequest(
        @Schema(description = "true = Active, false = Inactive.", example = "false")
        @NotNull Boolean active,
        @Schema(description = "The lock token (design D16).", example = "5")
        @NotNull Long expectedRevision
) {
}
