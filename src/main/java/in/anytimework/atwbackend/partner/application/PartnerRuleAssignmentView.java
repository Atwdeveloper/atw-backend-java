package in.anytimework.atwbackend.partner.application;

import in.anytimework.atwbackend.shared.kernel.ActorRef;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * One entry of a partner's commission-rule timeline.
 *
 * @param assignedBy  who scheduled it (SYSTEM when no admin was recorded)
 * @param cancelledBy null unless {@code state} is CANCELLED
 */
public record PartnerRuleAssignmentView(
        UUID id,
        UUID commissionRuleId,
        String commissionRuleName,
        LocalDate effectiveFrom,
        PartnerRuleAssignmentState state,
        String reason,
        ActorRef assignedBy,
        Instant assignedAt,
        Instant cancelledAt,
        ActorRef cancelledBy,
        String cancelReason
) {
}
