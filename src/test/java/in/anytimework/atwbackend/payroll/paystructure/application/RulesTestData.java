package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.payroll.paystructure.domain.CalculationMethod;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.PaySection;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureSpec;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static in.anytimework.atwbackend.payroll.paystructure.PayStructureSeedSpecs.EPF;
import static in.anytimework.atwbackend.payroll.paystructure.PayStructureSeedSpecs.ESIC;
import static in.anytimework.atwbackend.payroll.paystructure.PayStructureSeedSpecs.GRATUITY;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Shared test data for the pure rule-checker tests: the context the task fixes (EPF / ESIC / Gratuity all active,
 * legal limits 8.33 / 7000 / 2 / 1.25, today 18-Dec-2026, latest ACTIVE version v1 from 01-Jan-2026) and small
 * builders for component saves. No Spring, no database.
 */
final class RulesTestData {

    static final LocalDate TODAY = LocalDate.of(2026, 12, 18);
    static final LocalDate TOMORROW = LocalDate.of(2026, 12, 19);
    static final LegalLimits LIMITS = new LegalLimits(dec("8.33"), dec("7000"), dec("2"), dec("1.25"));
    static final LatestActive LATEST = new LatestActive(1, LocalDate.of(2026, 1, 1));

    private RulesTestData() {
    }

    static BigDecimal dec(String value) {
        return new BigDecimal(value);
    }

    static List<CategoryRef> categories() {
        return List.of(
                new CategoryRef(EPF, "EPF", "EPF", 1, true, true),
                new CategoryRef(ESIC, "ESIC", "ESIC", 2, true, true),
                new CategoryRef(GRATUITY, "GRATUITY", "Gratuity", 3, true, true));
    }

    static RulesContext ctx() {
        return new RulesContext(TODAY, categories(), List.of(), LIMITS, LATEST);
    }

    static RulesContext ctx(List<HistoricName> history) {
        return new RulesContext(TODAY, categories(), history, LIMITS, LATEST);
    }

    static RulesContext ctx(LegalLimits limits) {
        return new RulesContext(TODAY, categories(), List.of(), limits, LATEST);
    }

    static RulesContext ctx(List<CategoryRef> categories, LatestActive latest) {
        return new RulesContext(TODAY, categories, List.of(), LIMITS, latest);
    }

    /** Every name of every component of a seed, as if that seed were the ACTIVE v1. */
    static List<HistoricName> historyV1(PayStructureSpec seed) {
        return seed.components().stream().map(c -> new HistoricName(c.componentId(), 1, null, c.name())).toList();
    }

    static ComponentSpec comp(PayStructureSpec spec, UUID componentId) {
        return spec.byId(componentId).orElseThrow();
    }

    /** A new component's form: name, method, value and base; everything else left empty. */
    static ComponentDraft newDraft(String name, CalculationMethod method, String value, UUID... base) {
        return new ComponentDraft(name, null, method, value == null ? null : dec(value), null, null, null, null,
                null, List.of(base), null, null, null, null, null);
    }

    static ComponentSaveEvaluation add(PayStructureSpec before, PaySection section, UUID newId,
                                       ComponentDraft draft) {
        return PayStructureRules.evaluateComponentSave(before, draft, null, section, newId, ctx());
    }

    static ComponentSaveEvaluation edit(PayStructureSpec before, UUID componentId, ComponentDraft draft) {
        return PayStructureRules.evaluateComponentSave(before, draft, componentId, null, null, ctx());
    }

    /** Adds a component in a test step that must succeed, and returns the draft after it. */
    static PayStructureSpec added(PayStructureSpec before, PaySection section, UUID newId, ComponentDraft draft) {
        ComponentSaveEvaluation evaluation = add(before, section, newId, draft);
        assertThat(evaluation.refusals()).as("refusals of a step that must succeed").isEmpty();
        return evaluation.after();
    }

    /** Edits a component in a test step that must succeed, and returns the draft after it. */
    static PayStructureSpec edited(PayStructureSpec before, UUID componentId, ComponentDraft draft) {
        ComponentSaveEvaluation evaluation = edit(before, componentId, draft);
        assertThat(evaluation.refusals()).as("refusals of a step that must succeed").isEmpty();
        return evaluation.after();
    }

    static List<String> names(List<BaseCandidate> candidates) {
        return candidates.stream().map(BaseCandidate::name).toList();
    }

    static List<String> breakupNames(PayStructureSpec spec) {
        return spec.breakupInOrder().stream().map(ComponentSpec::name).toList();
    }

    static List<String> codes(List<RuleProblem> problems) {
        return problems.stream().map(RuleProblem::code).toList();
    }

    static List<String> messages(List<RuleProblem> problems) {
        return problems.stream().map(RuleProblem::message).toList();
    }

    static List<String> texts(List<ActivationItem> items) {
        return items.stream().map(ActivationItem::text).toList();
    }
}
