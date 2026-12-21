package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.payroll.paystructure.domain.CalculationMethod;

import java.util.List;
import java.util.Objects;

/**
 * What validate (#9, design §8.1) answers while the admin types in the component dialog: exactly what Save would
 * say for the same form, without saving anything. Built from the same {@link ComponentSaveEvaluation} Save uses, so
 * the two can never disagree.
 *
 * <p>For a component that is not added yet, the rule checker works with a temporary id that is never stored. Every
 * {@code componentId} / {@code detailId} that would carry it is {@code null} here, so a screen can't mistake it for a
 * real id: "{@code null}" means "the component in the dialog".</p>
 *
 * @param requestId        echoed from the request, so a screen can drop answers that arrive out of order
 * @param revision         the structure's revision now (validate never changes it)
 * @param ok               Save would accept the form ({@code problems} is empty)
 * @param problems         exactly Save's refusal set (design D6), same texts and fields
 * @param warnings         what Save would accept but warn about (design D24: new gaps, the twin hint, B3, the
 *                         "Not offered here … saving removes them" notice)
 * @param checks           the FULL rule check of the draft as it would be after the save
 * @param pctUse           the 100% check after the save
 * @param methods          the methods the form may offer (Included benefits: % only)
 * @param effectiveMethod  the method the checker used: the typed one when allowed, else the list's first
 * @param unitLabel        the unit after the value box, e.g. {@code (%)} or {@code (₹ per night shift)}
 * @param baseCandidates   the "Of which components?" tick boxes for this form
 * @param droppedBaseItems saved base items this form no longer offers (saving removes them)
 * @param formulaText      the formula in words for the form as it would be saved; {@code null} when the form can't be
 *                         saved as typed (an Overtime Pay without its "starts after" hours)
 * @param limitsText       "Company can choose" for the form; {@code null} in the same case
 */
public record PayComponentValidationView(
        String requestId,
        long revision,
        boolean ok,
        List<RuleProblem> problems,
        List<RuleProblem> warnings,
        PayStructureVersionView.Checks checks,
        PctUse pctUse,
        List<CalculationMethod> methods,
        CalculationMethod effectiveMethod,
        String unitLabel,
        List<BaseCandidate> baseCandidates,
        List<BaseCandidate> droppedBaseItems,
        String formulaText,
        String limitsText) {

    public PayComponentValidationView {
        problems = List.copyOf(problems);
        warnings = List.copyOf(warnings);
        Objects.requireNonNull(checks, "checks");
        methods = List.copyOf(methods);
        baseCandidates = List.copyOf(baseCandidates);
        droppedBaseItems = List.copyOf(droppedBaseItems);
    }
}
