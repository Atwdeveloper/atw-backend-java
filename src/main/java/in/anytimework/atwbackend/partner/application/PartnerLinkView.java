package in.anytimework.atwbackend.partner.application;

import in.anytimework.atwbackend.partner.domain.PartnerLinkEndType;
import in.anytimework.atwbackend.partner.domain.PartnerLinkOrigin;
import in.anytimework.atwbackend.shared.kernel.ActorRef;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * One company or worker link with every name resolved.
 *
 * @param subject        the company or worker; {@code code} and {@code name} are null when it was deleted later
 * @param effectiveTo    exclusive, null while current
 * @param endedBy        null while current
 */
public record PartnerLinkView(
        UUID id,
        PartnerLinkKind kind,
        PartnerRef partner,
        SubjectRef subject,
        PartnerLinkOrigin origin,
        UUID previousLinkId,
        LocalDate effectiveFrom,
        LocalDate effectiveTo,
        boolean current,
        String note,
        PartnerLinkEndType endType,
        String endReason,
        ActorRef linkedBy,
        Instant linkedAt,
        ActorRef endedBy,
        Instant endedAt
) {

    public record PartnerRef(UUID id, String partnerCode, String fullName) {
    }

    /** {@code code} is the company code or worker code; {@code name} the company name or worker's full name. */
    public record SubjectRef(UUID id, String code, String name) {
    }
}
