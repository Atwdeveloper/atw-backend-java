package in.anytimework.atwbackend.payroll.api.admin.dto;

import in.anytimework.atwbackend.payroll.application.CreateDeductionCommand;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** The same deduction for several vacancy assignments (one row each); the fields mean what they mean on {@link CreateDeductionRequest}. */
public record CreateBulkDeductionRequest(
        @Valid @NotEmpty List<DeductionTargetRequest> targets,
        @Schema(description = "An Active deduction type, shared by every target.") @NotNull UUID deductionTypeId,
        @NotNull @DecimalMin(value = "0.01") @Digits(integer = 8, fraction = 2) BigDecimal amount,
        boolean recurring,
        @Schema(description = "Shared by every target; see the single create.", example = "2026-12-30")
        LocalDate deductFrom,
        @Schema(description = "Recurring only; shared by every target; see the single create.", example = "2027-01-31")
        LocalDate deductUntil,
        @Size(max = 500) String reason
) {

    public List<CreateDeductionCommand> toCommands(UUID requestedByAdminId) {
        return targets.stream()
                .map(t -> new CreateDeductionCommand(t.vacancyApplicationId(), deductionTypeId, amount, recurring,
                        deductFrom, deductUntil, requestedByAdminId, reason))
                .toList();
    }
}
