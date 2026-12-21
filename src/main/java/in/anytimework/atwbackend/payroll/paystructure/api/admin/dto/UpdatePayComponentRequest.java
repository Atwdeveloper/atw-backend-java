package in.anytimework.atwbackend.payroll.paystructure.api.admin.dto;

import in.anytimework.atwbackend.payroll.paystructure.domain.CalculationMethod;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayEvent;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * Save an edited component (#8): the lock token and the whole form ({@link PayComponentRequest}'s properties, flat),
 * as the dialog shows it. Send every field, changed or not: an empty one means "nothing typed".
 */
public record UpdatePayComponentRequest(
        @Schema(description = "The lock token (design D16).", example = "2")
        @NotNull Long expectedRevision,
        @Schema(example = "Night Allowance") @Size(max = 1000) String name,
        @Schema(description = "Empty = the name.", nullable = true) @Size(max = 1000) String payslipName,
        @Schema(description = "Not for the balance or Cancellation Compensation (they have no method).",
                nullable = true)
        CalculationMethod calculationMethod,
        @Schema(description = "At most 4 decimals; the unit follows the method.", example = "30", nullable = true)
        @StructuralNumber BigDecimal value,
        @Schema(description = "Benefits only: Included (inside the pay rate) or not. Ignored elsewhere.",
                nullable = true)
        Boolean insidePayRate,
        @Schema(description = "Not for the Pay Rate Breakup. Empty = the value.", nullable = true)
        @StructuralNumber BigDecimal companyMin,
        @Schema(description = "Not for the Pay Rate Breakup. Empty = the value.", nullable = true)
        @StructuralNumber BigDecimal companyMax,
        @Schema(nullable = true) Boolean countsAsWages,
        @Schema(nullable = true) @Size(max = 100) List<UUID> statutoryCategoryIds,
        @Schema(nullable = true) @Size(max = 100) List<UUID> baseComponentIds,
        @Schema(description = "Statutory Bonus only.", nullable = true) Boolean applyBonusCeiling,
        @Schema(description = "Other Extra Pay only.", nullable = true) PayEvent paidWhen,
        @Schema(description = "Overtime Pay only.", nullable = true) @Valid
        PayComponentRequest.StartsAfterHours startsAfterHours
) {
    /** The form part, for the one mapping to the rule checker's input. */
    public PayComponentRequest form() {
        return new PayComponentRequest(name, payslipName, calculationMethod, value, insidePayRate, companyMin,
                companyMax, countsAsWages, statutoryCategoryIds, baseComponentIds, applyBonusCeiling, paidWhen,
                startsAfterHours);
    }
}
