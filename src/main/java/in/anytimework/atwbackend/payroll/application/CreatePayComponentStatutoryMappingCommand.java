package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.payroll.domain.StatutoryHead;

import java.time.LocalDate;
import java.util.UUID;

/** Input to {@link PayComponentService#createStatutoryMapping}. */
public record CreatePayComponentStatutoryMappingCommand(UUID payComponentId, StatutoryHead statutoryHead, boolean excluded, LocalDate effectiveFrom) {
}
