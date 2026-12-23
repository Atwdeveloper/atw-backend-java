package in.anytimework.atwbackend.payroll.application;


import java.math.BigDecimal;
import java.util.UUID;

/** A single-worker deduction creation - see {@code DeductionService.create}. {@code vacancyApplicationId} is normally null for this path (set only by the "whole vacancy" bulk convenience - see {@code DeductionService.createBulk}). */
public record CreateDeductionCommand(
        UUID companyId,
        UUID workerId,
        UUID vacancyApplicationId,
        UUID deductionTypeId,
        BigDecimal amount,
        boolean recurring,
        UUID requestedByAdminId,
        String reason
) {
}
