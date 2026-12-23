package in.anytimework.atwbackend.payroll.paystructure.api.admin.dto;

import in.anytimework.atwbackend.payroll.paystructure.application.TryPayStructureCommand;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

/**
 * Try it's sample (#16, design §8.4). The screen pre-fills it from the form rules' {@code tryIt.fields}. Ranges and
 * "required" are checked by the service (422 with the field and a plain message), so a type can ignore the fields
 * it does not use: hours on Salary, units outside Piece Rate, worked shifts outside Salary. Only a structural size
 * guard runs before the service ({@link StructuralNumber} on every number, 400), so a 12-character JSON number like
 * {@code 1E+10000000} can't tie up the engine (step 1b review A1).
 */
public record TryPayStructureRequest(
        @Schema(description = "Required, 0 or more. Piece Rate: the rate per piece.", example = "1000")
        @StructuralNumber BigDecimal payRate,
        @Schema(description = "Piece Rate only: pieces made, required, 0 or more.", example = "70", nullable = true)
        @StructuralNumber BigDecimal units,
        @Schema(description = "Required, 0 or more (an example value).", example = "283")
        @StructuralNumber BigDecimal minimumDailyWage,
        @Schema(description = "Daily, Hourly, Piece Rate: above 0, at most 24. Default 8 (Daily, Piece Rate) or 1 "
                + "(Hourly).", example = "8", nullable = true)
        @StructuralNumber BigDecimal hours,
        @Schema(description = "28-31, default 30.", example = "30", nullable = true) Integer daysInMonth,
        @Schema(description = "Salary only: 0-31, default 26.", example = "26", nullable = true) Integer workedShifts,
        @Schema(description = "0-120, default 30.", example = "30", nullable = true) Integer workerAge,
        @Schema(description = "Default true.", nullable = true) Boolean esicEligible,
        @Schema(description = "Default false.", nullable = true) Boolean nightShift,
        @Schema(description = "0 or more, default 0.", example = "0", nullable = true)
        @StructuralNumber BigDecimal employeePfAlreadyThisMonth,
        @Schema(description = "Component id → the company's value. Only the version's company choices (Active "
                + "Benefits / Extra Pay whose lower limit is below the upper one), each within its limits, at most 4 "
                + "decimals. Missing ones use the default.", nullable = true)
        @Size(max = 100) Map<UUID, @StructuralNumber BigDecimal> companyValues,
        @Schema(description = "0-100, at most 4 decimals, default 8.", example = "8", nullable = true)
        @StructuralNumber BigDecimal serviceFeePercent,
        @Schema(description = "The date for the law and the settings. Default: today for a draft, the later of today "
                + "and its date for an activated version.", nullable = true)
        LocalDate asOf
) {
    public TryPayStructureCommand toCommand() {
        return new TryPayStructureCommand(payRate, units, minimumDailyWage, hours, daysInMonth, workedShifts, workerAge,
                esicEligible, nightShift, employeePfAlreadyThisMonth, companyValues, serviceFeePercent, asOf);
    }
}
