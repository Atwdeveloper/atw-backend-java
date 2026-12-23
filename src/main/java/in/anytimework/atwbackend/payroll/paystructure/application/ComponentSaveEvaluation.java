package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.payroll.paystructure.domain.CalculationMethod;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureSpec;

import java.util.List;
import java.util.Objects;

/**
 * Everything validate and Save need about one component save (design §6.4), from ONE pure call
 * ({@link PayStructureRules#evaluateComponentSave}). Validate returns it; Save refuses with {@link #refusals()} or
 * persists {@link #spec()}. Because both use the same object, the dialog can never say "OK" while Save refuses.
 *
 * @param spec             the normalised component (design D17), or {@code null} when it can't be built (only an
 *                         Overtime save whose "starts after" hours are missing, not whole or outside 0-24; then
 *                         {@link #refusals()} explains why)
 * @param after            the draft after this save ({@code before} when {@code spec} is {@code null})
 * @param refusals         exactly design D6's set: the 422 list of Save and validate's {@code problems[]}
 * @param warnings         design D24: every gap the save adds, whichever component was saved (new when an
 *                         allowance now misses a base it did not miss before, so a longer gap list counts), B3 for
 *                         the saved component, the twin hint and the "Not offered here … saving removes them" notice
 * @param checkAfter       the full rule check of {@link #after()} (validate's {@code checks})
 * @param pctUseAfter      the 100% check of {@link #after()} (the dialog's live bar)
 * @param methods          the methods the dialog offers for the form as typed (Included → % only)
 * @param effectiveMethod  the typed method when it is offered, otherwise the first offered method ({@code null} for
 *                         the balance and Cancellation Compensation)
 * @param baseCandidates   "Of which components?" for the form as typed, in order
 * @param droppedBaseItems saved base items the form no longer offers, which the save removes
 * @param limitsText       the "Company can choose" text of {@link #spec()}, or {@code null} without a spec
 * @param unitLabel        the unit after the value box, e.g. {@code (₹ per night shift)}; empty without a method
 * @param saveMessage      the toast after a successful save, e.g. {@code Added Shift Allowance in the draft.} plus
 *                         the gap suffix for an allowance
 */
public record ComponentSaveEvaluation(
        ComponentSpec spec,
        PayStructureSpec after,
        List<RuleProblem> refusals,
        List<RuleProblem> warnings,
        List<RuleProblem> checkAfter,
        PctUse pctUseAfter,
        List<CalculationMethod> methods,
        CalculationMethod effectiveMethod,
        List<BaseCandidate> baseCandidates,
        List<BaseCandidate> droppedBaseItems,
        String limitsText,
        String unitLabel,
        String saveMessage) {

    public ComponentSaveEvaluation {
        Objects.requireNonNull(after, "after");
        refusals = List.copyOf(refusals);
        warnings = List.copyOf(warnings);
        checkAfter = List.copyOf(checkAfter);
        methods = List.copyOf(methods);
        baseCandidates = List.copyOf(baseCandidates);
        droppedBaseItems = List.copyOf(droppedBaseItems);
    }

    /** Whether Save may persist {@link #spec()}: nothing refuses it. */
    public boolean ok() {
        return refusals.isEmpty();
    }
}
