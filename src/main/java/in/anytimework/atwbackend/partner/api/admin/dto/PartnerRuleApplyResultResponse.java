package in.anytimework.atwbackend.partner.api.admin.dto;

import in.anytimework.atwbackend.shared.api.BulkActionFailure;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** What apply-to-partners did. Running it again is safe: partners already done count as alreadyOnRule. */
public record PartnerRuleApplyResultResponse(
        UUID ruleId,
        LocalDate effectiveFrom,
        @Schema(example = "120") int processedPartners,
        @Schema(example = "95") int assigned,
        @Schema(example = "20") int alreadyOnRule,
        @Schema(example = "5") int skippedSameDateConflicts,
        @Schema(example = "0") int skippedTerminated,
        List<BulkActionFailure> failures
) {
}
