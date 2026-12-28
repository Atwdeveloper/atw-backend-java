package in.anytimework.atwbackend.partner.application;

import in.anytimework.atwbackend.partner.domain.PartnerStatus;
import in.anytimework.atwbackend.shared.kernel.ActorRef;

import java.time.Instant;
import java.util.UUID;

/** One row of a partner's status audit trail; {@code fromStatus} is null for the registration row. */
public record PartnerStatusHistoryView(UUID id, PartnerStatus fromStatus, PartnerStatus toStatus, String reason,
                                       ActorRef changedBy, Instant changedAt) {
}
