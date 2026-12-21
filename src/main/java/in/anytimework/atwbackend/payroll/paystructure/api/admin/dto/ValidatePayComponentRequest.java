package in.anytimework.atwbackend.payroll.paystructure.api.admin.dto;

import in.anytimework.atwbackend.payroll.paystructure.domain.CalculationMethod;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayEvent;
import in.anytimework.atwbackend.payroll.paystructure.domain.PaySection;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * Check a form without saving (#9): which component (none = a new one, then its section), an optional request id,
 * and the form ({@link PayComponentRequest}'s properties, flat, exactly as add / edit would send them). No
 * {@code expectedRevision}: validate locks nothing and changes nothing.
 */
public record ValidatePayComponentRequest(
        @Schema(description = "The component being edited; empty for a new one.", nullable = true) UUID componentId,
        @Schema(description = "A new component's section (required then); ignored for an edit.", nullable = true)
        PaySection section,
        @Schema(description = "Echoed back, so the screen can drop answers that arrive out of order.",
                nullable = true)
        @Size(max = 100) String requestId,
        @Size(max = 1000) String name,
        @Schema(nullable = true) @Size(max = 1000) String payslipName,
        @Schema(nullable = true) CalculationMethod calculationMethod,
        @Schema(nullable = true) @StructuralNumber BigDecimal value,
        @Schema(nullable = true) Boolean insidePayRate,
        @Schema(nullable = true) @StructuralNumber BigDecimal companyMin,
        @Schema(nullable = true) @StructuralNumber BigDecimal companyMax,
        @Schema(nullable = true) Boolean countsAsWages,
        @Schema(nullable = true) @Size(max = 100) List<UUID> statutoryCategoryIds,
        @Schema(nullable = true) @Size(max = 100) List<UUID> baseComponentIds,
        @Schema(nullable = true) Boolean applyBonusCeiling,
        @Schema(nullable = true) PayEvent paidWhen,
        @Schema(nullable = true) @Valid PayComponentRequest.StartsAfterHours startsAfterHours
) {
    /** The form part, for the one mapping to the rule checker's input (the same one add and edit use). */
    public PayComponentRequest form() {
        return new PayComponentRequest(name, payslipName, calculationMethod, value, insidePayRate, companyMin,
                companyMax, countsAsWages, statutoryCategoryIds, baseComponentIds, applyBonusCeiling, paidWhen,
                startsAfterHours);
    }
}
