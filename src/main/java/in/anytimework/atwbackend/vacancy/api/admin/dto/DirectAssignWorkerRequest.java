package in.anytimework.atwbackend.vacancy.api.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

import java.util.UUID;

@Schema(description = "Directly assign one worker to this published vacancy.")
public record DirectAssignWorkerRequest(
        @Schema(description = "Must be an existing, currently ACTIVE worker.") @NotNull UUID workerId
) {
}
