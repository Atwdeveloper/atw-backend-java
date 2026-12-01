package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.payroll.domain.PayrollRateType;
import in.anytimework.atwbackend.shared.kernel.ActiveStatus;

import java.util.Set;

/**
 * Multiselect listing filters for {@code AdminPayrollRateController.list()}. Mirrors
 * {@code MinimumWageRateSearchCriteria} exactly - no free-text {@code search} field, since a rate row has no
 * name/label of its own to search by.
 */
public record PayrollRateSearchCriteria(Set<PayrollRateType> rateTypes, Set<ActiveStatus> statuses) {
}
