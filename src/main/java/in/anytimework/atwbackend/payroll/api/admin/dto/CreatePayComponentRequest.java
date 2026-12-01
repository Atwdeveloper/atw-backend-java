package in.anytimework.atwbackend.payroll.api.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

public record CreatePayComponentRequest(
        @Schema(description = "Stable, machine-referenced identity - never shown to end users directly. Must be unique.", example = "BONUS")
        @NotBlank @Size(max = 40) String code,
        @Schema(description = "Admin/display label.", example = "Bonus")
        @NotBlank @Size(max = 100) String name,
        @Schema(description = "Display order on a payslip/breakdown screen (lower first).", example = "1")
        @NotNull @PositiveOrZero Integer displayOrder
) {
}
