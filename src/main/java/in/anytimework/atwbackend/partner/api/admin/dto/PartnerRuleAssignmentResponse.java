package in.anytimework.atwbackend.partner.api.admin.dto;

import in.anytimework.atwbackend.partner.application.PartnerRuleAssignmentState;
import in.anytimework.atwbackend.shared.kernel.ActorRef;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** One entry of a partner's commission-rule timeline. */
public record PartnerRuleAssignmentResponse(
        UUID id,
        UUID commissionRuleId,
        @Schema(example = "Gold 2027") String commissionRuleName,
        @Schema(example = "2027-01-01") LocalDate effectiveFrom,
        @Schema(description = "As of today: CURRENT, UPCOMING (cancellable), PAST or CANCELLED.", example = "UPCOMING")
        PartnerRuleAssignmentState state,
        @Schema(example = "Top performer upgrade") String reason,
        ActorRef assignedBy,
        Instant assignedAt,
        @Schema(nullable = true) Instant cancelledAt,
        @Schema(nullable = true) ActorRef cancelledBy,
        @Schema(nullable = true) String cancelReason
) {
}
