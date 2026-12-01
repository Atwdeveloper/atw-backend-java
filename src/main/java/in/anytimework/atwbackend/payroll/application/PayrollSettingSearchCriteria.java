package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.payroll.domain.PayrollSettingKey;
import in.anytimework.atwbackend.shared.kernel.ActiveStatus;

import java.util.Set;

/** Multiselect listing filters for {@code AdminPayrollSettingController.list()}. Mirrors {@link PayrollRateSearchCriteria} exactly, keyed by {@code settingKeys}. */
public record PayrollSettingSearchCriteria(Set<PayrollSettingKey> settingKeys, Set<ActiveStatus> statuses) {
}
