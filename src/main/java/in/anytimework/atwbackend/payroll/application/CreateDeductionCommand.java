package in.anytimework.atwbackend.payroll.application;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * One deduction to make (or preview) for one vacancy assignment - see {@code DeductionService.create}. The worker and
 * the company come from the assignment.
 *
 * @param deductFrom  one-time: the first credit date it may come out of; recurring: the first day charged. {@code null}
 *                    = today, or the vacancy's first day when it starts later
 * @param deductUntil recurring only: the last day charged; {@code null} = until the worker leaves the vacancy
 */
public record CreateDeductionCommand(
        UUID vacancyApplicationId,
        UUID deductionTypeId,
        BigDecimal amount,
        boolean recurring,
        LocalDate deductFrom,
        LocalDate deductUntil,
        UUID requestedByAdminId,
        String reason
) {
}
