package in.anytimework.atwbackend.payroll.statutory.application;

import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryVersionStatus;
import in.anytimework.atwbackend.shared.kernel.ActorRef;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** One dated switch row. */
public record DesignationSwitchRowView(UUID id, boolean enabled, LocalDate effectiveFrom, String reason,
                                       StatutoryVersionStatus status, ActorRef createdBy, Instant createdAt) {
}
