package in.anytimework.atwbackend.payroll.api.admin.dto;

import in.anytimework.atwbackend.payroll.domain.DeductionType;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Creates one deduction for one worker. {@code amount > 0} is enforced here AND by the table's own {@code
 * chk_worker_deduction_amount_positive} CHECK - mirrors {@code CreatePayrollRateRequest}'s identical
 * "validated at both layers so a bad value surfaces as a clean 400, never a confusing 409/500" reasoning.
 */
public record CreateDeductionRequest(
        @Schema(description = "The company this deduction is billed against.") @NotNull UUID companyId,
        @Schema(description = "The worker this deduction applies to.") @NotNull UUID workerId,
        @Schema(description = "Set ONLY when this single creation is itself part of a \"whole vacancy\" "
                + "selection - for audit/display only, never ownership-validated against workerId/companyId.")
        UUID vacancyApplicationId,
        @Schema(description = "FOOD/ACCOMMODATION/TRAVEL are usable immediately; CUSTOM requires a different "
                + "admin's approval before it is ever applied against pay.") @NotNull DeductionType deductionType,
        @Schema(description = "The per-occurrence rupee amount.", example = "50.00")
        @NotNull @DecimalMin(value = "0.01") @Digits(integer = 8, fraction = 2) BigDecimal amount,
        @Schema(description = "true: applied again every day the worker has an attendance-driven payroll "
                + "credit at this company, until the assignment ends. false: applied exactly once.") boolean recurring,
        @Schema(description = "Free-text reason this deduction was created.") @Size(max = 500) String reason
) {
}
