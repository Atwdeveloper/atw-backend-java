package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.payroll.engine.PayText;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentNameHistory;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayComponent;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayComponentRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.PaySection;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructure;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureComponentRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureVersion;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureVersionRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureVersionState;
import in.anytimework.atwbackend.shared.api.ApiError;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.security.jwt.CurrentAdmin;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Payroll Setup → Pay Structures, the draft lifecycle (design §8.1 #5, #6, #13-#15): start a draft, copy another
 * type into it, check it for a date, activate it, discard it.
 *
 * <p><b>Flow:</b> {@code AdminPayStructureController} → this service → {@link DraftGuard} (lock + revision) →
 * {@link PayStructureVersionWriter} / {@link PayStructureLoader} → the paystructure repositories → PostgreSQL. Every
 * rule is decided by {@link PayStructureRules}; this class only gathers its inputs and saves what it approved.</p>
 *
 * <p><b>Transactions:</b> every write is one transaction that starts with {@link DraftGuard#begin}, so writes on one
 * structure take turns and a stale page gets 409. The activation check is read-only and takes no lock.</p>
 */
@Service
public class PayStructureDraftService {

    public static final String COPY_SAME_STRUCTURE = "Pick another vacancy type to copy from.";
    public static final String DISCARDED = "Draft discarded.";
    // TODO(1b-question): no text exists for a structure without any ACTIVE version (impossible with the V69 seeds,
    //  where every structure starts with an ACTIVE v1); this one is proposed.
    public static final String NO_ACTIVE_VERSION = "This Pay Structure has no active version to copy.";

    private static final String BASE_FIELD = "baseComponentIds";

    private final PayStructureRepository structures;
    private final PayStructureVersionRepository versions;
    private final PayComponentRepository identities;
    private final PayStructureComponentRepository rows;
    private final DraftGuard guard;
    private final PayStructureLoader loader;
    private final PayStructureVersionWriter writer;
    private final PayStructureActivationSampler sampler;
    private final PayStructureSettingsReader settings;
    private final PayStructureViewAssembler views;
    private final CurrentAdmin currentAdmin;
    private final Clock clock;

    public PayStructureDraftService(PayStructureRepository structures, PayStructureVersionRepository versions,
                                    PayComponentRepository identities, PayStructureComponentRepository rows,
                                    DraftGuard guard, PayStructureLoader loader, PayStructureVersionWriter writer,
                                    PayStructureActivationSampler sampler, PayStructureSettingsReader settings,
                                    PayStructureViewAssembler views, CurrentAdmin currentAdmin, Clock clock) {
        this.structures = structures;
        this.versions = versions;
        this.identities = identities;
        this.rows = rows;
        this.guard = guard;
        this.loader = loader;
        this.writer = writer;
        this.sampler = sampler;
        this.settings = settings;
        this.views = views;
        this.currentAdmin = currentAdmin;
        this.clock = clock;
    }

    // ================================================================================================== #5 start

    /**
     * #5 Start a draft (design D19): a copy of the ACTIVE version with the highest number (even one that starts in
     * the future), with the same identities, settings, base items, ticks and switch row, numbered max + 1.
     *
     * @throws in.anytimework.atwbackend.shared.exception.ConflictException when a draft exists, or the revision is stale
     */
    @Transactional
    public PayStructureDraftResult startDraft(UUID structureId, long expectedRevision) {
        DraftGuard.Locked lock = guard.begin(structureId, expectedRevision);
        lock.requireNoDraft();
        PayStructureVersion source = loader.latestActiveByNumber(structureId)
                .orElseThrow(() -> new BusinessRuleException(NO_ACTIVE_VERSION));
        int versionNo = versions.maxVersionNo(structureId) + 1;
        PayStructureVersion draft = writer.createDraft(structureId, versionNo, null);
        writer.replaceContent(structureId, draft.getId(), loader.loadSpec(source.getId(), lock.type()));
        String message = "Draft v" + versionNo + " started as a copy of v" + source.getVersionNo() + ".";
        return new PayStructureDraftResult(views.versionView(structureId, lock.type(), lock.revision(), draft), null,
                message, List.of());
    }

    // ================================================================================================== #6 copy

    /**
     * #6 Copy another vacancy type into this type's draft (rules §6, design D7, cross-check C2-C5, C4a). Never refused
     * for rule problems: the response carries the full rule check and Activate blocks until it is clean.
     *
     * <ul>
     *   <li>Source: the other structure's ACTIVE version with the highest number, even if future-dated (C3).</li>
     *   <li>Creates the draft when there is none (C2); otherwise replaces its whole content. The note becomes
     *       {@code Copied from {source}}.</li>
     *   <li>Identities: a built-in keeps this type's own identity of the same kind; a plain component takes this
     *       type's identity with the same name in the same section (newest version first, the draft included, each
     *       identity once), else a new identity. Piece Rate never gets Overtime Pay.</li>
     *   <li>Every copied component keeps the source's settings, status and order (renumbered 1..n per section). A
     *       built-in this type has but the source lacks is kept with this type's own settings and base, at the end of
     *       its section. This type's plain components the source lacks are dropped (their identities stay in
     *       history).</li>
     *   <li>A source base item that has no place here (in practice Overtime Pay into Piece Rate) is dropped and
     *       reported in {@code warnings}, so another structure's id is never stored (C4a).</li>
     *   <li>The switch row becomes the source's; ticks are copied by category id (categories are global).</li>
     * </ul>
     */
    @Transactional
    public PayStructureDraftResult copyFrom(UUID structureId, UUID sourceStructureId, long expectedRevision) {
        Objects.requireNonNull(structureId, "structureId");
        Objects.requireNonNull(sourceStructureId, "sourceStructureId");
        if (structureId.equals(sourceStructureId)) {
            throw new BusinessRuleException(COPY_SAME_STRUCTURE);
        }
        DraftGuard.Locked lock = guard.begin(structureId, expectedRevision);
        PayStructure source = structures.findById(sourceStructureId)
                .orElseThrow(() -> new ResourceNotFoundException(DraftGuard.STRUCTURE_NOT_FOUND));
        PayStructureType sourceType = source.getVacancyType();
        PayStructureType targetType = lock.type();
        PayStructureVersion sourceVersion = loader.latestActiveByNumber(sourceStructureId)
                .orElseThrow(() -> new BusinessRuleException(NO_ACTIVE_VERSION));
        PayStructureSpec src = loader.loadSpec(sourceVersion.getId(), sourceType);
        PayStructureSpec own = loader.latestActiveByNumber(structureId)
                .map(v -> loader.loadSpec(v.getId(), targetType)).orElse(null);

        CopyPlan plan = planCopy(structureId, targetType, src, own);

        String note = "Copied from " + sourceType.label();
        PayStructureVersion draft = lock.draft();
        if (draft == null) {
            draft = writer.createDraft(structureId, versions.maxVersionNo(structureId) + 1, note);
        } else {
            draft.changeNote(note);
        }
        writer.replaceContent(structureId, draft.getId(), plan.spec());
        writer.deleteOrphans(structureId);

        PayStructureVersionView view = views.versionView(structureId, targetType, lock.revision(), draft);
        int blocks = view.checks() == null ? 0 : view.checks().blocks().size();
        String message = "Copied " + sourceType.label() + " into the " + targetType.label()
                + " draft. Review it, then Activate."
                + (blocks > 0 ? " The rule checker found " + blocks + " thing" + (blocks == 1 ? "" : "s")
                + " to fix first: Activate… lists them." : "");
        return new PayStructureDraftResult(view, null, message, plan.warnings());
    }

    /** The content Copy writes, and the dropped base items it reports. Creates the identities it needs. */
    private CopyPlan planCopy(UUID targetId, PayStructureType targetType, PayStructureSpec src, PayStructureSpec own) {
        Map<UUID, PayComponent> identitiesById = new HashMap<>();
        identities.findByPayStructureId(targetId).forEach(i -> identitiesById.put(i.getId(), i));
        // Every name every identity had, draft included, newest version first (the sort is stable, so inside one
        // version the query's section / display order stays).
        List<ComponentNameHistory> walk = new ArrayList<>(rows.findNameHistory(targetId, PayStructureVersionState.DRAFT));
        walk.addAll(rows.findNameHistory(targetId, PayStructureVersionState.ACTIVE));
        walk.sort(Comparator.comparingInt(ComponentNameHistory::versionNo).reversed());

        List<ComponentSpec> copied = src.calculationOrder().stream()
                .filter(c -> c.kind().availableFor(targetType))
                .toList();
        Map<UUID, UUID> idMap = new HashMap<>();
        Set<UUID> used = new HashSet<>();
        for (ComponentSpec c : copied) {
            UUID target = c.kind().builtIn()
                    ? builtInIdentity(targetId, c.kind(), own, identitiesById)
                    : matchByName(c, walk, identitiesById, used)
                    .orElseGet(() -> writer.createIdentity(targetId, c.kind()));
            idMap.put(c.componentId(), target);
            used.add(target);
        }

        List<RuleProblem> warnings = new ArrayList<>();
        List<ComponentSpec> components = new ArrayList<>();
        for (ComponentSpec c : copied) {
            UUID target = idMap.get(c.componentId());
            Set<UUID> bases = new LinkedHashSet<>();
            for (UUID base : c.baseComponentIds()) {
                UUID mapped = idMap.get(base);
                if (mapped != null) {
                    bases.add(mapped);
                } else {
                    String baseName = src.byId(base).map(ComponentSpec::name).orElse(PayStructureTexts.MISSING_COMPONENT);
                    warnings.add(RuleProblem.warn(RuleCodes.BASE_OTHER_STRUCTURE, target, BASE_FIELD, base,
                            c.name() + ": " + baseName + " is not copied into " + targetType.label()
                                    + ", so it was removed from its base."));
                }
            }
            components.add(new ComponentSpec(target, c.kind(), c.name(), c.payslipName(), c.active(), c.displayOrder(),
                    c.method(), c.value(), c.insidePayRate(), c.companyMin(), c.companyMax(), c.countsAsWages(),
                    c.statutoryCategoryIds(), bases, c.applyBonusCeiling(), c.paidWhen(), c.startsAfter()));
        }

        // Built-ins this type has but the source lacks: kept with this type's settings, at the end of their section.
        if (own != null) {
            Set<ComponentKind> copiedKinds = EnumSet.noneOf(ComponentKind.class);
            copied.stream().map(ComponentSpec::kind).filter(ComponentKind::builtIn).forEach(copiedKinds::add);
            for (ComponentSpec kept : own.calculationOrder()) {
                if (kept.kind().builtIn() && !copiedKinds.contains(kept.kind())
                        && kept.kind().availableFor(targetType) && !used.contains(kept.componentId())) {
                    components.add(kept);
                    used.add(kept.componentId());
                }
            }
        }
        return new CopyPlan(new PayStructureSpec(targetType, renumbered(components), src.categorySwitches()),
                warnings);
    }

    /**
     * Display orders 1-based and contiguous per section (design §4.4), in list order: the source's order, then the
     * kept built-ins. Without this a Piece Rate copy would start its Extra Pay at 2, where the source's Overtime was.
     */
    private static List<ComponentSpec> renumbered(List<ComponentSpec> components) {
        Map<PaySection, Integer> next = new EnumMap<>(PaySection.class);
        List<ComponentSpec> numbered = new ArrayList<>(components.size());
        for (ComponentSpec c : components) {
            int order = next.merge(c.section(), 1, Integer::sum);
            numbered.add(c.displayOrder() == order ? c : c.withDisplayOrder(order));
        }
        return numbered;
    }

    /** This type's identity of a built-in kind: from its latest ACTIVE version, else any identity of that kind. */
    private UUID builtInIdentity(UUID targetId, ComponentKind kind, PayStructureSpec own,
                                 Map<UUID, PayComponent> identitiesById) {
        if (own != null) {
            Optional<ComponentSpec> mine = own.builtIn(kind);
            if (mine.isPresent()) {
                return mine.get().componentId();
            }
        }
        return identitiesById.values().stream().filter(i -> i.getKind() == kind).map(PayComponent::getId)
                .findFirst()
                .orElseGet(() -> writer.createIdentity(targetId, kind));
    }

    /** Rules §6 item 4: the first plain identity of the same section that had this name (newest version first). */
    private static Optional<UUID> matchByName(ComponentSpec c, List<ComponentNameHistory> walk,
                                              Map<UUID, PayComponent> identitiesById, Set<UUID> used) {
        String key = PayText.normalizeName(c.name());
        for (ComponentNameHistory h : walk) {
            PayComponent identity = identitiesById.get(h.componentId());
            if (identity != null && !identity.isBuiltIn() && identity.getSection() == c.section()
                    && !used.contains(h.componentId()) && PayText.normalizeName(h.name()).equals(key)) {
                return Optional.of(h.componentId());
            }
        }
        return Optional.empty();
    }

    private record CopyPlan(PayStructureSpec spec, List<RuleProblem> warnings) {
    }

    // ================================================================================================== #13 check

    /**
     * #13 The Activate dialog's checks for a date (rules §5, design §6.1): read-only, no lock. Legal limits, the law
     * and the engine settings are read as of the chosen date (design D5); with no date chosen yet they are read as of
     * today and the date line blocks.
     */
    @Transactional(readOnly = true)
    public PayStructureActivationCheckView activationCheck(UUID structureId, LocalDate effectiveFrom) {
        PayStructure structure = structures.findById(structureId)
                .orElseThrow(() -> new ResourceNotFoundException(DraftGuard.STRUCTURE_NOT_FOUND));
        PayStructureVersion draft = versions.findDraft(structureId)
                .orElseThrow(() -> new ResourceNotFoundException(DraftGuard.NO_DRAFT));
        List<ActivationItem> items = activationItems(structureId, structure.getVacancyType(), draft, effectiveFrom);
        return PayStructureActivationCheckView.of(items, structure.revision());
    }

    private List<ActivationItem> activationItems(UUID structureId, PayStructureType type, PayStructureVersion draft,
                                                 LocalDate effectiveFrom) {
        PayStructureSpec spec = loader.loadSpec(draft.getId(), type);
        LocalDate asOf = effectiveFrom != null ? effectiveFrom : loader.today();
        RulesContext ctx = loader.rulesContext(structureId, asOf);
        SampleOutcome outcome = sampler.sample(spec, settings.engineSettings(asOf, null));
        return PayStructureRules.activationChecks(spec, ctx, effectiveFrom, outcome);
    }

    // ================================================================================================== #14 activate

    /**
     * #14 Activate the draft from a date. Re-runs #13 under the lock; any ⛔ line refuses with 422, one field error
     * per line (field {@code null}). Otherwise the draft becomes ACTIVE, read-only forever: from the date, now, by the
     * signed-in admin, with the typed note or else the draft's note. The ⚠️ lines come back as warnings.
     */
    @Transactional
    public PayStructureDraftResult activate(UUID structureId, LocalDate effectiveFrom, String note,
                                            long expectedRevision) {
        Objects.requireNonNull(effectiveFrom, "effectiveFrom");
        DraftGuard.Locked lock = guard.begin(structureId, expectedRevision);
        PayStructureVersion draft = lock.requireDraft();
        List<ActivationItem> items = activationItems(structureId, lock.type(), draft, effectiveFrom);
        List<ActivationItem> blocks = items.stream().filter(ActivationItem::isBlock).toList();
        if (!blocks.isEmpty()) {
            List<ApiError.FieldError> errors = blocks.stream().map(b -> new ApiError.FieldError(null, b.text())).toList();
            throw new BusinessRuleException(blocks.size() == 1 ? blocks.get(0).text()
                    : "The change has " + blocks.size() + " problems. Fix them and try again.", errors);
        }
        String finalNote = note == null || note.isBlank() ? draft.getNote() : note.trim();
        draft.activate(effectiveFrom, Instant.now(clock), currentAdmin.requireId(), finalNote);
        versions.flush();
        List<RuleProblem> warnings = items.stream()
                .filter(i -> i.status() == ActivationItem.Status.WARN)
                .map(i -> RuleProblem.warn(i.code(), i.componentIds().isEmpty() ? null : i.componentIds().get(0),
                        null, null, i.text()))
                .toList();
        String message = lock.type().label() + " v" + draft.getVersionNo() + " activated from "
                + PayText.date(effectiveFrom) + ". Running vacancies keep their version. Use Move to a newer version"
                + " on a vacancy's pay terms to move them.";
        return new PayStructureDraftResult(views.versionView(structureId, lock.type(), lock.revision(), draft), null,
                message, warnings);
    }

    // ================================================================================================== #15 discard

    /**
     * #15 Discard the draft (design D20): the draft, all its rows and every identity created only in it are deleted;
     * the next draft reuses the number. Returns the structure's list row with the toast {@value #DISCARDED}.
     */
    @Transactional
    public PayStructureSummaryView discard(UUID structureId, long expectedRevision) {
        DraftGuard.Locked lock = guard.begin(structureId, expectedRevision);
        PayStructureVersion draft = lock.requireDraft();
        writer.deleteDraft(structureId, draft);
        // The bump cleared the persistence context, so this reads the structure row afresh (new revision and stamps).
        PayStructure structure = structures.findById(structureId)
                .orElseThrow(() -> new ResourceNotFoundException(DraftGuard.STRUCTURE_NOT_FOUND));
        return views.summaries(List.of(structure)).get(0).withMessage(DISCARDED);
    }
}
