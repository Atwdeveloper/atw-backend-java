package in.anytimework.atwbackend.partner.application;

import in.anytimework.atwbackend.shared.api.BulkActionFailure;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Outcome of applying a rule to every existing partner. Each partner is processed in its own small transaction,
 * so one failure never undoes the others.
 *
 * @param processedPartners         partners looked at (every non-TERMINATED partner when the run started)
 * @param assigned                  new assignments created
 * @param alreadyOnRule             already on this rule on that date - nothing written
 * @param skippedSameDateConflicts  already had a different change on exactly that date - nothing written
 * @param skippedTerminated         terminated while the run was in progress - nothing written
 * @param failures                  anything else that went wrong, per partner
 */
public record PartnerRuleApplyResult(
        UUID ruleId,
        LocalDate effectiveFrom,
        int processedPartners,
        int assigned,
        int alreadyOnRule,
        int skippedSameDateConflicts,
        int skippedTerminated,
        List<BulkActionFailure> failures
) {
}
