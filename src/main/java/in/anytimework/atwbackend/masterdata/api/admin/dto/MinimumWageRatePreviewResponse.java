package in.anytimework.atwbackend.masterdata.api.admin.dto;

import in.anytimework.atwbackend.masterdata.application.MinimumWageRatePreviewView;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@Schema(description = "The impact preview of a new minimum wage rate, before saving it. Nothing is saved.")
public record MinimumWageRatePreviewResponse(
        UUID stateId,
        @Schema(example = "Rajasthan") String stateName,
        UUID skillCategoryId,
        @Schema(example = "Skilled") String skillCategoryName,
        @Schema(description = "The date the new rate starts.", example = "2027-04-01") LocalDate effectiveFrom,
        @Schema(description = "Whether it is a late government notice (its date has already started).", example = "false")
        boolean lateNotice,
        @Schema(nullable = true, description = "The rate in force on that date until now (for a late notice that "
                + "replaces a rate: the replaced rate). Absent when no rate was in force.", example = "650.00")
        BigDecimal rateBefore,
        @Schema(description = "The new minimum daily wage.", example = "700.00") BigDecimal rateAfter,
        @Schema(nullable = true, description = "The ACTIVE rate of the same date that this late notice replaces (it "
                + "would be switched off). Absent otherwise.")
        UUID replacesRateId,
        @Schema(description = "What changes, in plain words, e.g. `Minimum wage, Rajasthan · Skilled: ₹650.00 → "
                + "₹700.00 a day, from 1 Apr 2027.` (`none` in place of the old rate when there was none).")
        List<String> changes,
        @Schema(description = "Things to know before saving; they never block. A late notice says that credits "
                + "already made keep the old minimum wage and are settled by hand; a notice that replaces a rate says "
                + "so; a later rate already saved is named.")
        List<String> warnings,
        @Schema(nullable = true, description = "Who the change touches. Absent only when the impact service isn't "
                + "available.")
        MinimumWageImpactResponse impact
) {

    public static MinimumWageRatePreviewResponse from(MinimumWageRatePreviewView view) {
        return new MinimumWageRatePreviewResponse(view.stateId(), view.stateName(), view.skillCategoryId(),
                view.skillCategoryName(), view.effectiveFrom(), view.lateNotice(), view.rateBefore(), view.rateAfter(),
                view.replacesRateId(), view.changes(), view.warnings(),
                view.impact() == null ? null : MinimumWageImpactResponse.from(view.impact()));
    }
}
