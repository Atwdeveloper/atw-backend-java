package in.anytimework.atwbackend.payroll.paystructure.api.admin.dto;

import in.anytimework.atwbackend.payroll.paystructure.domain.CalculationMethod;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayEvent;
import in.anytimework.atwbackend.payroll.paystructure.domain.PaySection;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * Add a component to the draft (#7): the section, the lock token and the form ({@link PayComponentRequest}'s
 * properties, flat). The rules are business rules (422), not Bean Validation; only the shape is checked here.
 */
public record AddPayComponentRequest(
        @Schema(description = "The section decides the kind: PAY_RATE_BREAKUP → Allowance, BENEFITS → Other Benefit, "
                + "EXTRA_PAY → Other Extra Pay.", example = "PAY_RATE_BREAKUP")
        @NotNull PaySection section,
        @Schema(description = "The lock token (design D16).", example = "1")
        @NotNull Long expectedRevision,
        @Schema(example = "Shift Allowance") @Size(max = 1000) String name,
        @Schema(description = "Empty = the name.", example = "Shift", nullable = true) @Size(max = 1000)
        String payslipName,
        @Schema(example = "PCT_OF_PAY_RATE", nullable = true) CalculationMethod calculationMethod,
        @Schema(description = "At most 4 decimals; the unit follows the method.", example = "5", nullable = true)
        @StructuralNumber BigDecimal value,
        @Schema(description = "Benefits only: Included (inside the pay rate) or not. Ignored elsewhere: the Pay Rate "
                + "Breakup is always inside, Extra Pay never.", nullable = true)
        Boolean insidePayRate,
        @Schema(description = "Not for the Pay Rate Breakup. Empty = the value.", nullable = true)
        @StructuralNumber BigDecimal companyMin,
        @Schema(description = "Not for the Pay Rate Breakup. Empty = the value.", nullable = true)
        @StructuralNumber BigDecimal companyMax,
        @Schema(nullable = true) Boolean countsAsWages,
        @Schema(description = "The statutory tick columns.", nullable = true) @Size(max = 100)
        List<UUID> statutoryCategoryIds,
        @Schema(description = "\"Of which components?\" (methods with a base only).", nullable = true) @Size(max = 100)
        List<UUID> baseComponentIds,
        @Schema(description = "Statutory Bonus only.", nullable = true) Boolean applyBonusCeiling,
        @Schema(description = "Other Extra Pay only: EVERY_SHIFT, NIGHT_SHIFT, WEEK_OFF_WORKED or FESTIVAL_WORKED.",
                nullable = true)
        PayEvent paidWhen,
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
