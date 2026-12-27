package in.anytimework.atwbackend.payroll.paystructure.api.admin.dto;

import in.anytimework.atwbackend.payroll.paystructure.application.BreakLockCommand;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * A lock break and its preview (payroll redesign step 2e): the vacancy comes from the path. A missing date, no values,
 * more than 20 values or a malformed value is a 400 {@code VALIDATION_ERROR}; the rules (the date from tomorrow, the
 * version's company limits, the reason to save) come back as 422 with the field to fix
 * ({@code values[i].componentId|value|startsAfterHours}).
 */
@Schema(description = "Set some company values of one running vacancy's Pay Structure version from a date; every other "
        + "value stays as it is.")
public record BreakLockRequest(
        @Schema(description = "The first day of the new values: tomorrow (IST) or later, any day of the month, and "
                + "after the start of the vacancy's latest pay terms period.", example = "2027-02-01")
        @NotNull LocalDate effectiveFrom,
        @Schema(description = "Why (required to save; the preview doesn't need it). Kept for the audit trail; not sent "
                + "to companies.", example = "Company agreed a higher night shift allowance")
        @Size(max = 500) String reason,
        @Schema(description = "1 to 20 values to set, each a company choice of the vacancy's version (`breakable` in "
                + "GET .../vacancies/{vacancyId}/pay-terms), inside its company limits. Festival Pay can't be set.")
        @NotEmpty @Size(max = 20) List<@NotNull @Valid Value> values) {

    /** One value to set. */
    @Schema(name = "BreakLockValueRequest", description = "One company value a lock break sets.")
    public record Value(
            @Schema(description = "The component id, from the vacancy's pay terms.")
            @NotNull UUID componentId,
            @Schema(description = "The new value, in the component's unit (%, ₹, × or days), inside the version's "
                    + "company limits.", example = "60")
            @NotNull @DecimalMin("0") @StructuralNumber BigDecimal value,
            @Schema(description = "Overtime Pay only: the new \"starts after\" hours, inside the version's range. Omit "
                    + "to keep the current hours.", example = "2", nullable = true)
            @Min(0) @Max(24) Integer startsAfterHours) {
    }

    public BreakLockCommand toCommand(UUID vacancyId) {
        List<BreakLockCommand.Value> commandValues = values == null ? List.of() : values.stream()
                .map(v -> v == null ? null
                        : new BreakLockCommand.Value(v.componentId(), v.value(), v.startsAfterHours()))
                .toList();
        return new BreakLockCommand(vacancyId, effectiveFrom, reason, commandValues);
    }
}
