package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureSpec;

import java.util.List;
import java.util.Objects;

/**
 * The outcome of deleting a component from the draft (design D8). Only a plain component that was never activated
 * and that no other component uses can go; everything else must be made inactive instead, so history and reports
 * keep it.
 *
 * @param after    the draft without the component; apply it only when {@link #refusals()} is empty
 * @param refusals the reasons it can't be deleted
 */
public record DeleteEvaluation(PayStructureSpec after, List<RuleProblem> refusals) {

    public DeleteEvaluation {
        Objects.requireNonNull(after, "after");
        refusals = List.copyOf(refusals);
    }

    /** Whether the component may be deleted. */
    public boolean ok() {
        return refusals.isEmpty();
    }
}
