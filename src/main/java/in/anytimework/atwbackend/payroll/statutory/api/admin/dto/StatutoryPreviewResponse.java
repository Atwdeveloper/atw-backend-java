package in.anytimework.atwbackend.payroll.statutory.api.admin.dto;

import in.anytimework.atwbackend.payroll.statutory.application.StatutoryPreviewView;
import in.anytimework.atwbackend.payroll.statutory.application.StatutorySampleView;
import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * The impact preview of a change, before saving. Counts of affected vacancies, workers and companies are not built
 * yet: they come with Phase 2's impact previews and notices to companies.
 */
public record StatutoryPreviewResponse(
        @Schema(description = "What changes compared with the version it follows, in plain words.")
        List<String> changes,
        @Schema(description = "Things to check before saving; they never block.")
        List<String> warnings,
        @Schema(description = "Every row worked out on one sample monthly base, before and after the change.")
        Sample sample
) {
    public static StatutoryPreviewResponse from(StatutoryPreviewView v) {
        StatutorySampleView s = v.sample();
        return new StatutoryPreviewResponse(v.changes(), v.warnings(), new Sample(s.monthlyBase(),
                s.rows().stream().map(r -> new SampleRow(r.componentId(), r.name(), r.paidByBefore(), r.paidByAfter(),
                        r.amountBefore(), r.amountAfter())).toList(),
                s.workerDeductionBefore(), s.workerDeductionAfter(), s.companyCostBefore(), s.companyCostAfter(),
                s.notes()));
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
