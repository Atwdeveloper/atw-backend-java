package in.anytimework.atwbackend.payroll.paystructure.api.admin.dto;

import in.anytimework.atwbackend.payroll.paystructure.application.PayStructureDraftResult;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;
import java.util.UUID;

/** What every draft write returns (design §8.1): the version after the change, the toast and the warnings. */
public record PayStructureDraftResponse(
        @Schema(description = "The draft after the change (after Activate: the version just activated), with the new "
                + "`revision`.")
        PayStructureVersionResponse draft,
        @Schema(description = "The identity id of a component the change added.", nullable = true) UUID componentId,
        @Schema(description = "The toast text, e.g. `Draft v2 started as a copy of v1.`") String message,
        @Schema(description = "The change's warnings, e.g. Copy's dropped base items or Activate's ⚠️ lines. Never "
                + "blocking.")
        List<RuleProblemResponse> warnings
) {
    public static PayStructureDraftResponse from(PayStructureDraftResult r) {
        return new PayStructureDraftResponse(PayStructureVersionResponse.from(r.draft()), r.componentId(), r.message(),
                r.warnings().stream().map(RuleProblemResponse::from).toList());
    }
}
