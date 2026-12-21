package in.anytimework.atwbackend.payroll.deduction.api.admin.dto;

import in.anytimework.atwbackend.payroll.deduction.application.DeductionTypeChangeResult;
import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "The deduction type after the change, with the toast.")
public record DeductionTypeChangeResponse(
        DeductionTypeResponse deductionType,
        @Schema(example = "Added Uniform wash. No code change needed.") String message) {

    public static DeductionTypeChangeResponse from(DeductionTypeChangeResult result) {
        return new DeductionTypeChangeResponse(DeductionTypeResponse.from(result.deductionType()), result.message());
    }
}
