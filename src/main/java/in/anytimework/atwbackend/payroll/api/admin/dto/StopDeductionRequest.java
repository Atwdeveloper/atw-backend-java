package in.anytimework.atwbackend.payroll.api.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Stops a deduction ({@code POST /api/v1/admin/deductions/{id}/stop}). */
public record StopDeductionRequest(
        @Schema(description = "Why it is stopped (kept with the deduction).", example = "Worker no longer eats at the "
                + "canteen") @NotBlank @Size(max = 500) String reason
) {
}
