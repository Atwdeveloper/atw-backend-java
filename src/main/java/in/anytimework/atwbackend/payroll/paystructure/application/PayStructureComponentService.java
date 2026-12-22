package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.payroll.engine.PayFormulaText;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayComponentRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.PaySection;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructure;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureComponent;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureVersion;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureVersionRepository;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Payroll Setup → Pay Structures, the edits inside a draft (design §8.1 #7-#12, #17): add, edit and validate a
 * component, delete one, reorder the allowances, change the statutory switch row, make a component active or
 * inactive.
 *
 * <p><b>Flow:</b> {@code AdminPayStructureController} → this service → {@link DraftGuard} (lock + revision) →
 * {@link PayStructureLoader} (the draft as a {@link PayStructureSpec}) → ONE {@link PayStructureRules} evaluator →
 * either a 422 refusal, or {@link PayStructureVersionWriter} saves exactly the after-state the evaluator approved →
 * PostgreSQL. This class never decides a rule itself; it only gathers the evaluator's inputs and persists its answer.</p>
 *
 * <p><b>Validate and Save share one code path</b> (design §8.2, cross-check §4.1): both map the form to
 * {@link ComponentDraft} in the controller's request record, then call {@link #evaluate}. Validate returns that
 * evaluation; Save refuses with its {@code refusals} or saves its {@code spec}. So the live dialog can never say
 * "fine" while Save refuses, or the other way round.</p>
 *
 * <p><b>Transactions:</b> every write is one {@code @Transactional} method that starts with {@link DraftGuard#begin},
 * so two admins editing one structure take turns and a stale page gets 409. Validate is read-only and takes no lock.
 * A 422 is thrown before anything is written, and the exception rolls the revision bump back with the rest.</p>
 */
@Service
public class PayStructureComponentService {

    // TODO(1b-question): the next four texts are proposed: the mockup has no success toast for a reorder, and no
    //  request that could name a missing component, a missing section or an empty switch list.
    public static final String COMPONENT_NOT_FOUND = "Pay Structure component not found.";
    public static final String SECTION_REQUIRED = "Pick the section of the new component.";
    public static final String CATEGORIES_REQUIRED = "List at least one statutory category to switch.";
    public static final String ORDER_SAVED = "Saved the new allowance order in the draft.";

    private final PayStructureRepository structures;
    private final PayStructureVersionRepository versions;
    private final PayComponentRepository identities;
    private final DraftGuard guard;
    private final PayStructureLoader loader;
    private final PayStructureVersionWriter writer;
    private final PayStructureSettingsReader settings;
    private final PayStructureViewAssembler views;

    public PayStructureComponentService(PayStructureRepository structures, PayStructureVersionRepository versions,
                                        PayComponentRepository identities, DraftGuard guard,
                                        PayStructureLoader loader, PayStructureVersionWriter writer,
                                        PayStructureSettingsReader settings, PayStructureViewAssembler views) {
        this.structures = structures;
        this.versions = versions;
        this.identities = identities;
        this.guard = guard;
        this.loader = loader;
        this.writer = writer;
        this.settings = settings;
        this.views = views;
    }

    // ================================================================================================== #7 add

    /**
     * #7 Adds a new component to the draft. The section decides its plain kind (Allowance, Other Benefit, Other Extra
     * Pay); it starts Active, at the end of its section. In the Pay Rate Breakup the rows are renumbered 1..n in the
     * order they are shown, so a new allowance lands last before the balance and the stored numbers keep matching
     * the screen (the balance's number moves up by one).
     *
     * <p>The checker evaluates the new component under a temporary id; the writer then creates the identity and the
     * database id replaces the temporary one, in the warnings too. A client never chooses an id.</p>
     *
     * @return the draft after the add; {@code componentId} is the new identity id
     * @throws ValidationException 400 {@value #SECTION_REQUIRED} when {@code section} is missing
     */
    @Transactional
    public PayStructureDraftResult addComponent(UUID structureId, PaySection section, ComponentDraft form,
                                                long expectedRevision) {
        Objects.requireNonNull(form, "form");
        if (section == null) {
            throw new ValidationException(SECTION_REQUIRED);
        }
        DraftGuard.Locked lock = guard.begin(structureId, expectedRevision);
        PayStructureVersion draft = lock.requireDraft();
        PayStructureLoader.LoadedVersion loaded = loader.load(draft.getId(), lock.type());
        UUID temporaryId = temporaryId(loaded.spec());

        ComponentSaveEvaluation evaluation = evaluate(structureId, loaded.spec(), form, null, section, temporaryId);
        PayStructureRefusals.throwIfRefused(evaluation.refusals());
        requireSpec(evaluation);

        PayStructureSpec arranged = numberedForAdd(evaluation.after(), section);
        writer.applyOrder(loaded.rowsByComponent(), arranged.without(temporaryId));
        UUID newId = writer.addComponent(structureId, draft.getId(), arranged.byId(temporaryId).orElseThrow());

        List<RuleProblem> warnings = evaluation.warnings().stream()
                .map(w -> replaceId(w, temporaryId, newId)).toList();
        return new PayStructureDraftResult(views.versionView(structureId, lock.type(), lock.revision(), draft), newId,
                evaluation.saveMessage(), warnings);
    }

    // ================================================================================================== #8 edit

    /**
     * #8 Saves an edited component (design D6, D17, D18): refused with every problem the save has, else saved exactly
     * as the checker normalised it (Breakup limits dropped, "Included" fixed by the section, an empty limit = the
     * value, an empty payslip name = the name). The toast adds the gap sentence when an allowance misses a base.
     *
     * @throws ResourceNotFoundException 404 {@value #COMPONENT_NOT_FOUND} when the draft has no such component
     */
    @Transactional
    public PayStructureDraftResult updateComponent(UUID structureId, UUID componentId, ComponentDraft form,
                                                   long expectedRevision) {
        Objects.requireNonNull(form, "form");
        DraftGuard.Locked lock = guard.begin(structureId, expectedRevision);
        PayStructureVersion draft = lock.requireDraft();
        PayStructureLoader.LoadedVersion loaded = loader.load(draft.getId(), lock.type());
        PayStructureComponent row = requireRow(loaded, componentId);

        ComponentSaveEvaluation evaluation = evaluate(structureId, loaded.spec(), form, componentId, null, null);
        PayStructureRefusals.throwIfRefused(evaluation.refusals());
        writer.updateComponent(structureId, row, requireSpec(evaluation));
        return new PayStructureDraftResult(views.versionView(structureId, lock.type(), lock.revision(), draft), null,
                evaluation.saveMessage(), evaluation.warnings());
    }

    // ================================================================================================== #9 validate

    /**
     * #9 What Save would say for this form, without saving (design §8.1 #9): read-only, no lock, never a 422 for a
     * rule problem (they come back in {@code problems}); 404 / 400 still apply. A new component gets a temporary id
     * that is never stored and never returned (see {@link PayComponentValidationView}).
     *
     * @param componentId the component being edited, or {@code null} for a new one
     * @param section     the section of a new component (required then); ignored for an edit
     * @param requestId   echoed back, may be {@code null}
     * @throws ResourceNotFoundException 404 for an unknown structure or component, or when there is no draft
     * @throws ValidationException       400 {@value #SECTION_REQUIRED} for a new component without a section
     */
    @Transactional(readOnly = true)
    public PayComponentValidationView validate(UUID structureId, UUID componentId, PaySection section,
                                               ComponentDraft form, String requestId) {
        Objects.requireNonNull(form, "form");
        PayStructure structure = structures.findById(structureId)
                .orElseThrow(() -> new ResourceNotFoundException(DraftGuard.STRUCTURE_NOT_FOUND));
        PayStructureVersion draft = versions.findDraft(structureId)
                .orElseThrow(() -> new ResourceNotFoundException(DraftGuard.NO_DRAFT));
        PayStructureSpec before = loader.loadSpec(draft.getId(), structure.getVacancyType());
        UUID temporaryId = null;
        if (componentId != null) {
            if (before.byId(componentId).isEmpty()) {
                throw new ResourceNotFoundException(COMPONENT_NOT_FOUND);
            }
        } else {
            if (section == null) {
                throw new ValidationException(SECTION_REQUIRED);
            }
            temporaryId = temporaryId(before);
        }

        ComponentSaveEvaluation evaluation = evaluate(structureId, before, form, componentId, section, temporaryId);
        String formulaText = evaluation.spec() == null ? null : PayFormulaText.formulaText(evaluation.spec(), null,
                evaluation.after(), settings.bonusBaseCeiling(loader.today()).orElse(null));
        UUID hidden = temporaryId;
        return new PayComponentValidationView(requestId, structure.revision(), evaluation.ok(),
                hide(evaluation.refusals(), hidden), hide(evaluation.warnings(), hidden),
                PayStructureVersionView.Checks.of(hide(evaluation.checkAfter(), hidden)),
                hide(evaluation.pctUseAfter(), hidden), evaluation.methods(), evaluation.effectiveMethod(),
                evaluation.unitLabel(), evaluation.baseCandidates(), evaluation.droppedBaseItems(), formulaText,
                evaluation.limitsText());
    }

    // ================================================================================================== #10 delete

    /**
     * #10 Deletes a component from the draft (design D8): only a plain component that is in no activated version and
     * in no other component's base. Its identity goes too, since nothing else uses it. Anything else is refused with
     * every reason; the admin makes it inactive instead where that is possible (never Basic Pay, the balance, Bonus or
     * Earned Leave: {@link PayStructureRules#canBeInactive}).
     */
    @Transactional
    public PayStructureDraftResult deleteComponent(UUID structureId, UUID componentId, long expectedRevision) {
        DraftGuard.Locked lock = guard.begin(structureId, expectedRevision);
        PayStructureVersion draft = lock.requireDraft();
        PayStructureLoader.LoadedVersion loaded = loader.load(draft.getId(), lock.type());
        PayStructureComponent row = requireRow(loaded, componentId);
        String name = loaded.spec().byId(componentId).orElseThrow().name();

        DeleteEvaluation evaluation = PayStructureRules.evaluateDelete(loaded.spec(), componentId,
                identities.existsInActiveVersion(componentId));
        PayStructureRefusals.throwIfRefused(evaluation.refusals());
        writer.deleteComponent(structureId, row);
        // TODO(1b-question): proposed toast; the mockup has no delete action (mockup-rules §7.6).
        return new PayStructureDraftResult(views.versionView(structureId, lock.type(), lock.revision(), draft), null,
                "Deleted " + name + " from the draft.", List.of());
    }

    // ================================================================================================== #11 order

    /**
     * #11 A new allowance order (design §6.4): the list must name every allowance of the draft exactly once, inactive
     * ones included. The Pay Rate Breakup is then renumbered 1..n (Basic first, the balance last), unless the order
     * would make an allowance use one worked out after it (each such problem prefixed {@code Can’t use this order: }).
     */
    @Transactional
    public PayStructureDraftResult reorder(UUID structureId, List<UUID> allowanceIds, long expectedRevision) {
        DraftGuard.Locked lock = guard.begin(structureId, expectedRevision);
        PayStructureVersion draft = lock.requireDraft();
        PayStructureLoader.LoadedVersion loaded = loader.load(draft.getId(), lock.type());

        ReorderEvaluation evaluation = PayStructureRules.evaluateReorder(loaded.spec(), allowanceIds,
                rulesContext(structureId));
        PayStructureRefusals.throwIfRefused(evaluation.refusals());
        writer.applyOrder(loaded.rowsByComponent(), evaluation.after());
        return new PayStructureDraftResult(views.versionView(structureId, lock.type(), lock.revision(), draft), null,
                ORDER_SAVED, List.of());
    }

    // ================================================================================================== #12 switch row

    /**
     * #12 Changes the statutory switch row (design D9): the listed categories are saved with one explicit row each;
     * the others keep their value. Switching ON is refused for a category that is inactive in the law and has no
     * scheduled version that makes it active; switching OFF is always allowed; an unknown category is refused. The
     * toast is the mockup's {@code {category} switched {on|off} for {type} in the draft.}, one sentence per category.
     *
     * @param changes category id → on / off ({@code null} counts as off), in the order to report them
     */
    @Transactional
    public PayStructureDraftResult switchCategories(UUID structureId, Map<UUID, Boolean> changes,
                                                    long expectedRevision) {
        if (changes == null || changes.isEmpty()) {
            throw new ValidationException(CATEGORIES_REQUIRED);
        }
        DraftGuard.Locked lock = guard.begin(structureId, expectedRevision);
        PayStructureVersion draft = lock.requireDraft();
        PayStructureSpec before = loader.loadSpec(draft.getId(), lock.type());
        RulesContext ctx = rulesContext(structureId);

        SwitchRowEvaluation evaluation = PayStructureRules.evaluateSwitchRow(before, changes, ctx);
        PayStructureRefusals.throwIfRefused(evaluation.refusals());
        // What the evaluator approved, for exactly the listed categories (unlisted ones keep their row).
        Map<UUID, Boolean> approved = new LinkedHashMap<>();
        changes.keySet().forEach(id -> approved.put(id, evaluation.after().switchedOn(id)));
        writer.upsertSwitches(draft.getId(), approved);

        List<String> sentences = new ArrayList<>();
        approved.forEach((id, on) -> sentences.add(ctx.category(id).orElseThrow().name() + " switched "
                + (on ? "on" : "off") + " for " + lock.type().label() + " in the draft."));
        return new PayStructureDraftResult(views.versionView(structureId, lock.type(), lock.revision(), draft), null,
                String.join(" ", sentences), List.of());
    }

    // ================================================================================================== #17 status

    /**
     * #17 Makes a component active or inactive (design D23, rules §7.7). Refused only for Basic Pay and the balance
     * (always needed), Statutory Bonus and Earned Leave (always paid, since step 1g: plan §18 AJ-4), and when switching
     * a Breakup or Benefits row back ON would put the inside of the rate over 100%. Switching OFF is never refused otherwise; any other problem the change adds (say, a base item that now
     * counts as ₹0) comes back in {@code warnings}, and Activate blocks later if it must.
     */
    @Transactional
    public PayStructureDraftResult changeStatus(UUID structureId, UUID componentId, boolean active,
                                                long expectedRevision) {
        DraftGuard.Locked lock = guard.begin(structureId, expectedRevision);
        PayStructureVersion draft = lock.requireDraft();
        PayStructureLoader.LoadedVersion loaded = loader.load(draft.getId(), lock.type());
        PayStructureComponent row = requireRow(loaded, componentId);
        String name = loaded.spec().byId(componentId).orElseThrow().name();

        StatusChangeEvaluation evaluation = PayStructureRules.evaluateStatusChange(loaded.spec(), componentId, active,
                rulesContext(structureId));
        PayStructureRefusals.throwIfRefused(evaluation.refusals());
        writer.changeStatus(row, active);
        // TODO(1b-question): proposed toast; the mockup switches without a message (mockup-rules §7.7).
        return new PayStructureDraftResult(views.versionView(structureId, lock.type(), lock.revision(), draft), null,
                name + (active ? " is now active in the draft." : " is now inactive in the draft."),
                evaluation.warnings());
    }

    // ================================================================================================== internals

    /**
     * The ONE evaluation behind validate, add and edit (design §6.4): the rules context as of today, then
     * {@link PayStructureRules#evaluateComponentSave}. Keep every caller on this method.
     */
    private ComponentSaveEvaluation evaluate(UUID structureId, PayStructureSpec before, ComponentDraft form,
                                             UUID componentId, PaySection section, UUID temporaryId) {
        return PayStructureRules.evaluateComponentSave(before, form, componentId, section, temporaryId,
                rulesContext(structureId));
    }

    /** Saves and views check against today's law, names and legal limits (design D5: only Activate uses its date). */
    private RulesContext rulesContext(UUID structureId) {
        return loader.rulesContext(structureId, loader.today());
    }

    /**
     * The approved component. Only an Overtime Pay without its "starts after" hours has none, and that is always
     * refused first, so a missing one here is a programming error.
     */
    private static ComponentSpec requireSpec(ComponentSaveEvaluation evaluation) {
        if (evaluation.spec() == null) {
            throw new IllegalStateException("An accepted component save has no component to save");
        }
        return evaluation.spec();
    }

    private static PayStructureComponent requireRow(PayStructureLoader.LoadedVersion loaded, UUID componentId) {
        PayStructureComponent row = componentId == null ? null : loaded.rowsByComponent().get(componentId);
        if (row == null) {
            throw new ResourceNotFoundException(COMPONENT_NOT_FOUND);
        }
        return row;
    }

    /** An id no row of the draft has, for the component the checker evaluates before it exists. Never stored. */
    private static UUID temporaryId(PayStructureSpec spec) {
        UUID id = UUID.randomUUID();
        while (spec.byId(id).isPresent()) {
            id = UUID.randomUUID();
        }
        return id;
    }

    /**
     * The draft after an add, with the Pay Rate Breakup numbered 1..n in shown order (Basic first, the balance last).
     * The checker gives a new row the section's highest number + 1, which in the Breakup is above the balance; the
     * other sections already end with the new row.
     */
    private static PayStructureSpec numberedForAdd(PayStructureSpec after, PaySection section) {
        if (section != PaySection.PAY_RATE_BREAKUP) {
            return after;
        }
        PayStructureSpec numbered = after;
        int order = 1;
        for (ComponentSpec c : after.breakupInOrder()) {
            if (c.displayOrder() != order) {
                numbered = numbered.withComponent(c.withDisplayOrder(order));
            }
            order++;
        }
        return numbered;
    }

    /** {@code problems} with the temporary id replaced by {@code null} (validate: it was never stored). */
    private static List<RuleProblem> hide(List<RuleProblem> problems, UUID temporaryId) {
        return temporaryId == null ? problems : problems.stream().map(p -> replaceId(p, temporaryId, null)).toList();
    }

    /** The 100% check with the temporary id replaced by {@code null}. */
    private static PctUse hide(PctUse use, UUID temporaryId) {
        if (use == null || temporaryId == null) {
            return use;
        }
        List<PctUse.Row> rows = use.rows().stream()
                .map(r -> temporaryId.equals(r.componentId())
                        ? new PctUse.Row(null, r.name(), r.pct(), r.load(), r.insideShare()) : r)
                .toList();
        UUID balance = temporaryId.equals(use.balanceComponentId()) ? null : use.balanceComponentId();
        return new PctUse(use.used(), use.balance(), use.over(), balance, use.balanceName(), rows, use.barText(),
                use.rowsText());
    }

    /** {@code p} with every reference to {@code from} (as the component or the detail) changed to {@code to}. */
    private static RuleProblem replaceId(RuleProblem p, UUID from, UUID to) {
        boolean component = from.equals(p.componentId());
        boolean detail = from.equals(p.detailId());
        if (!component && !detail) {
            return p;
        }
        return new RuleProblem(p.code(), p.severity(), component ? to : p.componentId(), p.field(),
                detail ? to : p.detailId(), p.message());
    }
}
