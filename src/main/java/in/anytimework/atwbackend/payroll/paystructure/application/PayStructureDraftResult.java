package in.anytimework.atwbackend.payroll.paystructure.application;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * What every draft write returns (design §8.1 {@code PayStructureDraftResponse}): the draft (or, after Activate, the
 * version just activated) in full, the toast text, and the warnings of the change.
 *
 * @param draft       the version after the change, with the new {@code revision}
 * @param componentId the identity id of a component the change added (step-1b part 2, #7); {@code null} otherwise
 * @param message     the toast text, e.g. {@code Draft v2 started as a copy of v1.}
 * @param warnings    the change's warnings (e.g. Copy's dropped base items, Activate's ⚠️ lines); never blocking
 */
public record PayStructureDraftResult(PayStructureVersionView draft, UUID componentId, String message,
                                      List<RuleProblem> warnings) {

    public PayStructureDraftResult {
        Objects.requireNonNull(draft, "draft");
        Objects.requireNonNull(message, "message");
        warnings = warnings == null ? List.of() : List.copyOf(warnings);
    }
}
