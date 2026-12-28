package in.anytimework.atwbackend.partner.application;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Dry run of "apply this rule to all existing partners from {@code effectiveFrom}" - nothing is written.
 * {@code eligiblePartners = willMove + alreadyOnRule + sameDateConflicts}.
 *
 * @param eligiblePartners  every partner that is not TERMINATED
 * @param willMove          partners who would get a new assignment
 * @param alreadyOnRule     partners already on this rule on that date (nothing to do)
 * @param sameDateConflicts partners who already have a different change starting on exactly that date - they
 *                          are skipped (cancel that change first to include them)
 * @param currentRules      on that date, before applying: how many eligible partners are on each rule
 */
public record PartnerRuleImpactView(
        UUID ruleId,
        LocalDate effectiveFrom,
        long eligiblePartners,
        long willMove,
        long alreadyOnRule,
        long sameDateConflicts,
        List<CurrentRuleCount> currentRules
) {

    public record CurrentRuleCount(UUID ruleId, String ruleName, long partnerCount) {
    }
}
