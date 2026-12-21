package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureSpec;

import java.util.List;
import java.util.Objects;

/**
 * The outcome of changing the statutory switch row (design D9, plan §11 rule 10).
 *
 * @param after    the draft with the listed categories switched (unlisted ones keep their value)
 * @param refusals an unknown category, or a category switched on that is inactive in law with nothing scheduled
 */
public record SwitchRowEvaluation(PayStructureSpec after, List<RuleProblem> refusals) {

    public SwitchRowEvaluation {
        Objects.requireNonNull(after, "after");
        refusals = List.copyOf(refusals);
    }

    /** Whether the change may be saved. */
    public boolean ok() {
        return refusals.isEmpty();
    }
}
