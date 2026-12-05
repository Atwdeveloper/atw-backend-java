package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.payroll.domain.DeductionType;

import java.math.BigDecimal;
import java.util.UUID;

/** A single-worker deduction creation - see {@code DeductionService.create}. {@code vacancyApplicationId} is normally null for this path (set only by the "whole vacancy" bulk convenience - see {@code DeductionService.createForVacancy}). */
public record CreateDeductionCommand(
        UUID companyId,
        UUID workerId,
        UUID vacancyApplicationId,
        DeductionType deductionType,
        BigDecimal amount,
        boolean recurring,
        UUID requestedByAdminId,
        String reason
) {
}
