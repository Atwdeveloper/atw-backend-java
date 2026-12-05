package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.payroll.domain.DeductionApprovalStatus;
import in.anytimework.atwbackend.payroll.domain.DeductionType;

import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;

/** Listing filters for the admin "monthly list for admin" screen (governing spec Sec 5.6) - {@code createdFrom}/{@code createdTo} are inclusive, in the service's own clock zone, over {@code createdAt}. */
public record DeductionSearchCriteria(
        UUID companyId,
        UUID workerId,
        Set<DeductionType> types,
        Set<DeductionApprovalStatus> approvalStatuses,
        LocalDate createdFrom,
        LocalDate createdTo
) {
}
