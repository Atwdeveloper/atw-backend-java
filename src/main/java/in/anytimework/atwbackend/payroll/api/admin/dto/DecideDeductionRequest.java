package in.anytimework.atwbackend.payroll.api.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

public record DecideDeductionRequest(
        @Schema(description = "true: approve. false: reject.") @NotNull Boolean approved
) {
}
