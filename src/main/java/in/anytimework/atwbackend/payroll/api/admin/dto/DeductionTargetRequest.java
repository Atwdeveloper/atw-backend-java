package in.anytimework.atwbackend.payroll.api.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

import java.util.UUID;

/** One assignment in a {@link CreateBulkDeductionRequest}. */
public record DeductionTargetRequest(
        @Schema(description = "The vacancy assignment (the worker's row on the vacancy); it must still be active.")
        @NotNull UUID vacancyApplicationId
) {
}
