package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.payroll.domain.StatutoryHead;
import in.anytimework.atwbackend.shared.kernel.ActiveStatus;

import java.time.LocalDate;
import java.util.UUID;

/** Full detail for a pay-component statutory-mapping row. */
public record PayComponentStatutoryMappingView(
        UUID id, UUID payComponentId, StatutoryHead statutoryHead, boolean excluded, LocalDate effectiveFrom, ActiveStatus status) {
}
