package in.anytimework.atwbackend.payroll.paystructure.api.admin.dto;

import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayFacts;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Schema(description = "The vacancy form as typed so far: the live cost box quotes it without saving anything.")
public record VacancyCostPreviewRequest(
        @NotNull PayStructureType vacancyType,
        @NotNull UUID companyId,
        @Schema(description = "Must belong to companyId; its state picks the minimum wage.") @NotNull UUID companyAddressId,
        @Schema(description = "Its skill category picks the minimum wage; its statutory switches apply.")
        @NotNull UUID designationId,
        @Schema(example = "1000.00") @NotNull @DecimalMin("0.01") @Digits(integer = 8, fraction = 2) BigDecimal payRate,
        @Schema(example = "09:00:00") @NotNull LocalTime shiftStartTime,
        @Schema(example = "18:00:00") @NotNull LocalTime shiftEndTime,
        @Schema(example = "60") @PositiveOrZero int lunchDurationMinutes,
        boolean lunchPaid,
        @Schema(description = "Days the shift doesn't run. Without any, Week-off Work Pay is marked not used.",
                nullable = true) Set<DayOfWeek> weekOffDays,
        boolean overtimeAllowed,
        @Schema(description = "The company's picks. A component left out gets its default.", nullable = true)
        @Size(max = 50) List<@Valid @NotNull VacancyPayValueRequest> payValues,
        @Schema(description = "Salary only: worked shifts expected in a month (used only by per-shift Extra Pay). "
                + "Default 26.", example = "26", nullable = true) @Min(0) @Max(31) Integer expectedWorkedShifts,
        @Schema(description = "Piece Rate only: pieces made in the quoted shift. Default 1.", example = "100",
                nullable = true) @PositiveOrZero @StructuralNumber BigDecimal expectedUnits) {

    public VacancyPayFacts toFacts() {
        return new VacancyPayFacts(vacancyType, companyId, companyAddressId, designationId, payRate, shiftStartTime,
                shiftEndTime, lunchDurationMinutes, lunchPaid, weekOffDays, overtimeAllowed,
                payValues == null ? List.of() : payValues.stream().map(VacancyPayValueRequest::toValue).toList(),
                expectedWorkedShifts, expectedUnits);
    }
}
