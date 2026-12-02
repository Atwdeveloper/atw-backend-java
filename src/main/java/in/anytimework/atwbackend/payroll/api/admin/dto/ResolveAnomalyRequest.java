package in.anytimework.atwbackend.payroll.api.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;

public record ResolveAnomalyRequest(
        @Schema(description = "Free-text note on how this was fixed.", example = "Added UAN to the worker's statutory detail.", nullable = true)
        @Size(max = 500) String resolutionNote
) {
}
