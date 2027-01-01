package in.anytimework.atwbackend.payroll.paystructure.api.admin.dto;

import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayValue;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * One pick in the vacancy cost preview. Its value follows the same rules as the vacancy save's own
 * {@code vacancy.api.admin.dto.VacancyPayValueRequest} (plan §18 BC-9): at most 4 decimals and 10 digits before the
 * point, else 400 {@code VALIDATION_ERROR}, so the preview never quotes a value the save would then refuse.
 * {@code VacancyPayValueRequestRulesTest} keeps the two in step.
 */
@Schema(name = "VacancyCostPreviewPayValueRequest", description = "One value the company picks for a Benefit or "
        + "Extra Pay component in the vacancy cost preview (from GET /api/v1/admin/payroll/pay-options).")
public record VacancyPayValueRequest(
        @Schema(description = "The component id from the pay options.") @NotNull UUID componentId,
        @Schema(description = "In the component's unit (%, ₹, ×, days). Must be inside its limits; at most 4 "
                + "decimals.", example = "2") @NotNull @Digits(integer = 10, fraction = 4) BigDecimal value,
        @Schema(description = "Overtime Pay only: overtime starts after this many hours past the shift. Omit for "
                + "the default.", example = "1", nullable = true) @Min(0) @Max(24) Integer startsAfterHours) {

    public VacancyPayValue toValue() {
        return new VacancyPayValue(componentId, value, startsAfterHours);
    }
}
