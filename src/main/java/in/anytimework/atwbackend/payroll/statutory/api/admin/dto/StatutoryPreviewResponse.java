package in.anytimework.atwbackend.payroll.statutory.api.admin.dto;

import in.anytimework.atwbackend.payroll.changenotice.api.admin.dto.ChangeImpactResponse;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryPreviewView;
import in.anytimework.atwbackend.payroll.statutory.application.StatutorySampleView;
import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * The impact preview of a change, before saving: what changes, the warnings, the sample, and who and what the change
 * touches ({@code impact}, payroll redesign step 2d).
 */
public record StatutoryPreviewResponse(
        @Schema(description = "What changes compared with the version it follows, in plain words.")
        List<String> changes,
        @Schema(description = "Things to check before saving; they never block.")
        List<String> warnings,
        @Schema(description = "Every row worked out on one sample monthly base, before and after the change.")
        Sample sample,
        @Schema(description = "Who and what the change touches: the running vacancies, workers and companies whose "
                + "Pay Structure and designation have the category switched on, the monthly money worked out from "
                + "last month's credits (`statutoryMoney`), and for a late notice the credits already made from its "
                + "date (`alreadyCredited`). Saving a statutory change always emails those companies.")
        ChangeImpactResponse impact
) {
    public static StatutoryPreviewResponse from(StatutoryPreviewView v) {
        StatutorySampleView s = v.sample();
        return new StatutoryPreviewResponse(v.changes(), v.warnings(), new Sample(s.monthlyBase(),
                s.rows().stream().map(r -> new SampleRow(r.componentId(), r.name(), r.paidByBefore(), r.paidByAfter(),
                        r.amountBefore(), r.amountAfter())).toList(),
                s.workerDeductionBefore(), s.workerDeductionAfter(), s.companyCostBefore(), s.companyCostAfter(),
                s.notes()), ChangeImpactResponse.from(v.impact()));
    }

    public record Sample(
            @Schema(example = "10000.00") BigDecimal monthlyBase,
            List<SampleRow> rows,
            @Schema(description = "Total of the WORKER rows (deducted from the worker's payout) before the change.")
            BigDecimal workerDeductionBefore,
            BigDecimal workerDeductionAfter,
            @Schema(description = "Total of the COMPANY rows (added to the company bill) before the change.")
            BigDecimal companyCostBefore,
            BigDecimal companyCostAfter,
            @Schema(description = "What the sample leaves out (age rules, the 50% rule's add-back, ...).")
            List<String> notes
    ) {
    }

    public record SampleRow(
            @Schema(nullable = true, description = "Null for a row added by this change.") UUID componentId,
            String name,
            @Schema(nullable = true, description = "Null for a row added by this change.") PaidBy paidByBefore,
            @Schema(nullable = true) PaidBy paidByAfter,
            BigDecimal amountBefore,
            BigDecimal amountAfter
    ) {
    }
}
