package in.anytimework.atwbackend.payroll.paystructure.api.admin.dto;

import in.anytimework.atwbackend.payroll.paystructure.application.RuleProblem;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.UUID;

/**
 * One rule-checker finding (design D25), the same shape everywhere: the draft's {@code checks}, a change's
 * {@code warnings}, and (in part 2) validate's {@code problems}.
 */
public record RuleProblemResponse(
        @Schema(description = "Stable code, e.g. `BASE_MISSING`, `GAP`, `OT_BELOW_MIN`.") String code,
        @Schema(description = "BLOCK (Activate refuses until fixed) or WARN (allowed).") RuleProblem.Severity severity,
        @Schema(description = "The component the finding is about (its identity id), if any.", nullable = true)
        UUID componentId,
        @Schema(description = "The request property it concerns, e.g. `baseComponentIds`, if any.", nullable = true)
        String field,
        @Schema(description = "A second id the finding names, e.g. the base item, if any.", nullable = true)
        UUID detailId,
        @Schema(description = "The text to show, verbatim.") String message
) {
    public static RuleProblemResponse from(RuleProblem p) {
        return new RuleProblemResponse(p.code(), p.severity(), p.componentId(), p.field(), p.detailId(), p.message());
    }
}
