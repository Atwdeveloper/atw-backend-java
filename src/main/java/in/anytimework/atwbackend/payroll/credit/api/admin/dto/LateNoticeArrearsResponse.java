package in.anytimework.atwbackend.payroll.credit.api.admin.dto;

import in.anytimework.atwbackend.payroll.credit.application.LateNoticeArrearsView;
import in.anytimework.atwbackend.shared.kernel.ActorRef;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * One late government notice on the late-notices list (see {@link LateNoticeArrearsView}, step 2a-3): the statutory
 * version saved for a date that had already started, and what payroll did about the credits already made for its dates.
 * Empty fields are left out of the JSON.
 */
public record LateNoticeArrearsResponse(
        @Schema(description = "The notice: its statutory version (as on the Statutory Components history). LATE_NOTICE "
                + "rows of the corrections list carry it too.")
        UUID statutoryCategoryVersionId,
        UUID categoryId,
        @Schema(example = "ESIC")
        String categoryCode,
        @Schema(example = "ESIC")
        String categoryName,
        @Schema(description = "The first day the notice is in force.", example = "2026-04-01")
        LocalDate effectiveFrom,
        @Schema(description = "The last day it is in force: the day before the category's next live version. Left "
                + "out while none is saved (open).", nullable = true, example = "2026-06-30")
        LocalDate effectiveTo,
        @Schema(description = "Why the law changed, as the Super Admin wrote it.",
                example = "ESIC notification 4/2026: employee rate revised")
        String reason,
        @Schema(description = "When the notice was saved.")
        Instant savedAt,
        @Schema(description = "Who saved it, for display.")
        ActorRef savedBy,
        @Schema(description = "What payroll did with it: NOT_STARTED (not picked up yet; payroll does right after the "
                + "save, and every night), PENDING (started, not finished: days still to look at, the settle time "
                + "after the save not over yet, or a pass with a failed day; retried every night), DONE (every credit "
                + "already made for its dates got its arrears, needed none, or was flagged ARREARS_NOT_AUTOMATIC) or "
                + "NOT_AUTOMATIC (it isn't only a rate change: payroll works out no arrears for it; settle them by "
                + "hand).", example = "DONE")
        LateNoticeArrearsView.Status status,
        @Schema(description = "NOT_AUTOMATIC only: why payroll works out no arrears for it, e.g. \"Not only a rate "
                + "change: the wage ceiling of Employee PF changed\".", nullable = true)
        String notAutomaticReason,
        @Schema(description = "The rows whose rate the notice changes, in display order, with the old rate (the "
                + "version it replaced) and the new one. Empty for a category's first version or when no rate "
                + "changes.")
        List<LateNoticeArrearsView.RateChange> rateChanges,
        @Schema(description = "The days arrears were posted on (one correction per assignment and day).",
                example = "42")
        long daysPosted,
        @Schema(description = "The arrears credits posted (one per credit already made), FORFEITED ones not counted.",
                example = "42")
        long creditsPosted,
        @Schema(description = "The change in worker statutory over those credits (either sign, 6 decimals): what "
                + "workers' pay went down by (or up by, for a rate decrease).", example = "105.000000")
        BigDecimal workerStatutoryTotal,
        @Schema(description = "The change in company statutory over those credits (either sign, 6 decimals).",
                example = "0.000000")
        BigDecimal companyStatutoryTotal,
        @Schema(description = "When payroll last worked on it. Left out before the first run.", nullable = true)
        Instant lastRunAt,
        @Schema(description = "When it finished (DONE or NOT_AUTOMATIC). Left out while not finished.",
                nullable = true)
        Instant completedAt,
        @Schema(description = "What the last run did, in plain words. Left out before the first run.",
                nullable = true)
        String lastSummary
) {
    public static LateNoticeArrearsResponse from(LateNoticeArrearsView v) {
        return new LateNoticeArrearsResponse(v.statutoryCategoryVersionId(), v.categoryId(), v.categoryCode(),
                v.categoryName(), v.effectiveFrom(), v.effectiveTo(), v.reason(), v.savedAt(), v.savedBy(),
                v.status(), v.notAutomaticReason(), v.rateChanges(), v.daysPosted(), v.creditsPosted(),
                v.workerStatutoryTotal(), v.companyStatutoryTotal(), v.lastRunAt(), v.completedAt(),
                v.lastSummary());
    }
}
