package in.anytimework.atwbackend.payroll.paystructure.api.admin.dto;

import in.anytimework.atwbackend.payroll.paystructure.application.PayComponentValidationView;
import in.anytimework.atwbackend.payroll.paystructure.domain.CalculationMethod;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/**
 * Validate's answer (#9, design §8.1): what Save would say for the form, and everything the dialog redraws while the
 * admin types. Rule problems never make it a 422: they come back in {@code problems}.
 */
public record PayComponentValidationResponse(
        @Schema(description = "Echoed from the request.", nullable = true) String requestId,
        @Schema(description = "The structure's revision now; validate never changes it.") long revision,
        @Schema(description = "Save would accept this form (`problems` is empty).") boolean ok,
        @Schema(description = "Exactly what Save would refuse with, same texts and fields. A `componentId` of null "
                + "means the component in the dialog when it is not added yet.")
        List<RuleProblemResponse> problems,
        @Schema(description = "Allowed, but worth knowing: new gaps, the twin hint, an inactive base item, saved "
                + "base items that saving removes.")
        List<RuleProblemResponse> warnings,
        @Schema(description = "The FULL rule check of the draft as it would be after the save.")
        PayStructureVersionResponse.Checks checks,
        @Schema(description = "The 100% check after the save.") PctUseResponse pctUse,
        @Schema(description = "The methods the form may offer (Included benefits: % only); empty for the balance and "
                + "Cancellation Compensation.")
        List<CalculationMethod> methods,
        @Schema(description = "The method the checker used: the typed one when allowed, else the list's first.",
                nullable = true)
        CalculationMethod effectiveMethod,
        @Schema(description = "The unit after the value box.", example = "(%)") String unitLabel,
        @Schema(description = "The \"Of which components?\" tick boxes for this form.")
        List<BaseCandidateResponse> baseCandidates,
        @Schema(description = "Saved base items this form no longer offers: saving removes them.")
        List<BaseCandidateResponse> droppedBaseItems,
        @Schema(description = "The formula in words for the form as it would be saved. Null when the form can't be "
                + "saved as typed (Overtime Pay without its \"starts after\" hours).",
                example = "5% of Pay Rate, limited to what is left", nullable = true)
        String formulaText,
        @Schema(description = "\"Company can choose\" for the form; null in the same case.", nullable = true)
        String limitsText
) {
    public static PayComponentValidationResponse from(PayComponentValidationView v) {
        return new PayComponentValidationResponse(v.requestId(), v.revision(), v.ok(),
                v.problems().stream().map(RuleProblemResponse::from).toList(),
                v.warnings().stream().map(RuleProblemResponse::from).toList(),
                new PayStructureVersionResponse.Checks(
                        v.checks().blocks().stream().map(RuleProblemResponse::from).toList(),
                        v.checks().warnings().stream().map(RuleProblemResponse::from).toList()),
                PctUseResponse.from(v.pctUse()), v.methods(), v.effectiveMethod(), v.unitLabel(),
                v.baseCandidates().stream().map(BaseCandidateResponse::from).toList(),
                v.droppedBaseItems().stream().map(BaseCandidateResponse::from).toList(),
                v.formulaText(), v.limitsText());
    }
}
