package in.anytimework.atwbackend.payroll.api.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * The shared company/type/amount/recurring/reason one bulk action applies across several workers at once -
 * same "shared fields + list of per-item ids" shape as {@code BulkRecordManualAttendanceRequest}. Covers
 * BOTH "select several workers" (each {@link DeductionTargetRequest#vacancyApplicationId()} left null) and
 * "select a whole vacancy" (the caller - the admin frontend - first resolves that vacancy's currently-
 * assigned workers, then stamps each one's own {@code vacancyApplicationId} here for audit; see {@code
 * DeductionService}'s own class Javadoc for why this module does not resolve that itself). Partial success
 * is normal; check the response's {@code failures} list.
 */
public record CreateBulkDeductionRequest(
        @Schema(description = "The company every target in this batch is billed against.") @NotNull UUID companyId,
        @Valid @NotEmpty List<DeductionTargetRequest> targets,
        @Schema(description = "An Active deduction type, shared by every target.") @NotNull UUID deductionTypeId,
        @NotNull @DecimalMin(value = "0.01") @Digits(integer = 8, fraction = 2) BigDecimal amount,
        boolean recurring,
        @Size(max = 500) String reason
) {
}
