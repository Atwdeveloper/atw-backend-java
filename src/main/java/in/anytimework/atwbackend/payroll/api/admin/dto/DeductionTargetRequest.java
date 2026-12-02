package in.anytimework.atwbackend.payroll.api.admin.dto;

import jakarta.validation.constraints.NotNull;

import java.util.UUID;

/** One worker in a {@link CreateBulkDeductionRequest} - {@code vacancyApplicationId} optional, same audit-only semantics as {@link CreateDeductionRequest#vacancyApplicationId()}. */
public record DeductionTargetRequest(
        @NotNull UUID workerId,
        UUID vacancyApplicationId
) {
}
