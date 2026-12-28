package in.anytimework.atwbackend.partner.application;

import java.time.LocalDate;
import java.util.UUID;

/** "From {@code effectiveFrom} (a future date) on, this partner earns under rule {@code commissionRuleId}." */
public record AssignPartnerRuleCommand(UUID commissionRuleId, LocalDate effectiveFrom, String reason) {
}
