package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.payroll.domain.DeductionApprovalStatus;

import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;

/**
 * Listing filters for the admin deductions list (governing spec Sec 5.6) - {@code createdFrom}/{@code createdTo} are
 * inclusive, in the service's own clock zone, over {@code createdAt}. {@code vacancyApplicationId}: one assignment's
 * deductions; {@code vacancyId}: the deductions of every assignment of one vacancy.
 */
public record DeductionSearchCriteria(
        UUID companyId,
        UUID workerId,
        UUID vacancyApplicationId,
        UUID vacancyId,
        Set<UUID> deductionTypeIds,
        Set<DeductionApprovalStatus> approvalStatuses,
        LocalDate createdFrom,
        LocalDate createdTo
) {
}
