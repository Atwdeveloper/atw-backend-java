package in.anytimework.atwbackend.payroll.paystructure.api.admin.dto;

import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayValue;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.util.UUID;

@Schema(name = "VacancyCostPreviewPayValueRequest", description = "One value the company picks for a Benefit or "
        + "Extra Pay component in the vacancy cost preview (from GET /api/v1/admin/payroll/pay-options).")
public record VacancyPayValueRequest(
        @Schema(description = "The component id from the pay options.") @NotNull UUID componentId,
        @Schema(description = "In the component's unit: %, ₹, × or days. Must be inside its limits.", example = "2")
        @NotNull @StructuralNumber BigDecimal value,
        @Schema(description = "Overtime Pay only: overtime starts after this many hours past the shift. Omit for "
                + "the default.", example = "1", nullable = true) @Min(0) @Max(24) Integer startsAfterHours) {

    public VacancyPayValue toValue() {
        return new VacancyPayValue(componentId, value, startsAfterHours);
    }
}
