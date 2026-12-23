package in.anytimework.atwbackend.masterdata.api.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;

import java.math.BigDecimal;

/**
 * Super-Admin-only (see {@code AdminDesignationController}'s {@code PUT /{id}/gross-pay-cap} - no
 * {@code designation.*} permission grants this). The whole new state: {@code null} removes the cap. Replaces the old
 * statutory-settings body (V72): the PF/ESIC/Gratuity switches moved to payroll's dated
 * {@code /admin/payroll/designations/{designationId}/statutory}.
 */
public record UpdateDesignationGrossPayCapRequest(
        @Schema(description = "Optional ceiling on the total DAILY gross pay a vacancy posted under this "
                + "designation may offer. Send null (or omit it) to remove the cap. When provided, must be greater than "
                + "zero - up to 8 integer and 2 fraction digits.", nullable = true, example = "25000.00")
        @DecimalMin(value = "0.01") @Digits(integer = 8, fraction = 2) BigDecimal maxDailyGrossPayCap
) {
}
