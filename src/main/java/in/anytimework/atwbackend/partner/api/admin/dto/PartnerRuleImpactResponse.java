package in.anytimework.atwbackend.partner.api.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Dry run of apply-to-partners. {@code eligiblePartners = willMove + alreadyOnRule + sameDateConflicts}. */
public record PartnerRuleImpactResponse(
        UUID ruleId,
        LocalDate effectiveFrom,
        @Schema(description = "Every partner that is not TERMINATED.", example = "120") long eligiblePartners,
        @Schema(description = "Would get a new assignment.", example = "95") long willMove,
        @Schema(description = "Already on this rule on that date.", example = "20") long alreadyOnRule,
        @Schema(description = "Have a different change on exactly that date - would be skipped.", example = "5")
        long sameDateConflicts,
        @Schema(description = "On that date, before applying: partners per rule, largest first.")
        List<CurrentRuleCount> currentRules
) {

    public record CurrentRuleCount(UUID ruleId, @Schema(example = "Standard 2027") String ruleName,
                                   @Schema(example = "100") long partnerCount) {
    }
}
