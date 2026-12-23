package in.anytimework.atwbackend.vacancy.api.admin.dto;

import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayValue;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * One value the company picks for a Benefit or Extra Pay component of the vacancy type's Pay Structure. The choices
 * and their limits come from payroll's {@code GET /api/v1/admin/payroll/pay-options?vacancyType=}; payroll checks
 * the value against them when the vacancy is saved and again at publish.
 */
@Schema(description = "One value the company picks for a Benefit or Extra Pay component (see GET "
        + "/api/v1/admin/payroll/pay-options). A component left out gets the Pay Structure's default.")
public record VacancyPayValueRequest(
        @Schema(description = "The component id from the pay options.") @NotNull UUID componentId,
        @Schema(description = "In the component's unit (%, ₹, ×, days). Must be inside its limits; at most 4 "
                + "decimals.", example = "2") @NotNull @Digits(integer = 10, fraction = 4) BigDecimal value,
        @Schema(description = "Overtime Pay only: overtime starts after this many hours past the shift. Omit for "
                + "the default. It must be shorter than the time a check-out is still taken after the shift end, or "
                + "no overtime can ever be recorded: the cost preview then shows a block and publish refuses it.",
                example = "1", nullable = true) @Min(0) @Max(24) Integer startsAfterHours) {

    public VacancyPayValue toValue() {
        return new VacancyPayValue(componentId, value, startsAfterHours);
    }
}
