package in.anytimework.atwbackend.payroll.api.admin.dto;

import in.anytimework.atwbackend.payroll.application.CreateDeductionCommand;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Creates (or previews) one deduction for one vacancy assignment. The worker and the company come from the assignment.
 * {@code amount > 0} is enforced here AND by the table's own {@code chk_worker_deduction_amount_positive} CHECK.
 */
public record CreateDeductionRequest(
        @Schema(description = "The vacancy assignment (the worker's row on the vacancy) whose pay this comes out of. It "
                + "must still be active.") @NotNull UUID vacancyApplicationId,
        @Schema(description = "An Active deduction type (`GET /api/v1/admin/payroll/deduction-types?status=ACTIVE`). "
                + "If the type needs approval, a different admin must approve this deduction before anything is "
                + "taken.") @NotNull UUID deductionTypeId,
        @Schema(description = "One-time: the whole amount to recover. Recurring: the amount taken on each worked day.",
                example = "50.00")
        @NotNull @DecimalMin(value = "0.01") @Digits(integer = 8, fraction = 2) BigDecimal amount,
        @Schema(description = "true: taken on each worked day from `deductFrom` to `deductUntil`. false: taken once, "
                + "over as many worked days as the deduction limits need.") boolean recurring,
        @Schema(description = "India date. One-time: the first day's pay it may come out of. Recurring: the first day "
                + "charged. Today or later, inside the vacancy's dates. Left out: today, or the vacancy's first day "
                + "when it starts later.", example = "2026-12-30") LocalDate deductFrom,
        @Schema(description = "Recurring only: the last day charged, inside the vacancy's dates. Left out: until the "
                + "worker leaves the vacancy.", example = "2027-01-31") LocalDate deductUntil,
        @Schema(description = "Free-text reason, shown on the worker's pay slip with the deduction, e.g. \"Canteen "
                + "lunch, 26 Dec\".") @Size(max = 500) String reason
) {

    public CreateDeductionCommand toCommand(UUID requestedByAdminId) {
        return new CreateDeductionCommand(vacancyApplicationId, deductionTypeId, amount, recurring, deductFrom,
                deductUntil, requestedByAdminId, reason);
    }
}
