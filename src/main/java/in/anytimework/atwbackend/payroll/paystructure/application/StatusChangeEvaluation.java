package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureSpec;

import java.util.List;
import java.util.Objects;

/**
 * The outcome of making a component active or inactive (design D23, rules §7.7).
 *
 * @param after    the draft with the new status; persist it only when {@link #refusals()} is empty
 * @param refusals Basic Pay or the balance switched off, or a switch back on that would go over 100%
 * @param warnings every other problem the change adds, with its own severity: a BLOCK here does not refuse the
 *                 change (the mockup allows it), but Activate will block on it. A gap counts as added when an
 *                 allowance now misses a base it did not miss before (design D24)
 */
public record StatusChangeEvaluation(PayStructureSpec after, List<RuleProblem> refusals,
                                     List<RuleProblem> warnings) {

    public StatusChangeEvaluation {
        Objects.requireNonNull(after, "after");
        refusals = List.copyOf(refusals);
        warnings = List.copyOf(warnings);
    }

    /** Whether the change may be saved. */
    public boolean ok() {
        return refusals.isEmpty();
    }
}
