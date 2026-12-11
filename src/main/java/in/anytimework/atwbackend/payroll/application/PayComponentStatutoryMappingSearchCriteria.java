package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.payroll.domain.StatutoryHead;
import in.anytimework.atwbackend.shared.kernel.ActiveStatus;

import java.util.Set;
import java.util.UUID;

/** Multiselect listing filters for the statutory-mapping endpoints on {@code AdminPayComponentController}. */
public record PayComponentStatutoryMappingSearchCriteria(Set<UUID> payComponentIds, Set<StatutoryHead> statutoryHeads, Set<ActiveStatus> statuses) {
}
