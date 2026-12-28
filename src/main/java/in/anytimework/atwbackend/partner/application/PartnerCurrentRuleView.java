package in.anytimework.atwbackend.partner.application;

import java.time.LocalDate;
import java.util.UUID;

/** The commission rule a partner is on today, and since when. The full timeline is a separate endpoint. */
public record PartnerCurrentRuleView(UUID assignmentId, UUID commissionRuleId, String commissionRuleName,
                                     LocalDate effectiveFrom) {
}
