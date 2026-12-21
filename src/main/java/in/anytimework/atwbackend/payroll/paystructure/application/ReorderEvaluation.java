package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureSpec;

import java.util.List;
import java.util.Objects;

/**
 * The outcome of a new allowance order (rules §3.8, design D6).
 *
 * @param after    the draft with the Pay Rate Breakup renumbered 1..n (Basic first, the allowances in the new
 *                 order, the balance last); the unchanged draft when the list itself is wrong
 * @param refusals the exact-list problem, or every block the new order adds, each prefixed
 *                 {@code Can’t use this order: }
 */
public record ReorderEvaluation(PayStructureSpec after, List<RuleProblem> refusals) {

    public ReorderEvaluation {
        Objects.requireNonNull(after, "after");
        refusals = List.copyOf(refusals);
    }

    /** Whether the order may be saved. */
    public boolean ok() {
        return refusals.isEmpty();
    }
}
