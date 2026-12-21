package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.identity.application.lookup.AdminActorLookupService;
import in.anytimework.atwbackend.payroll.engine.PayFormulaText;
import in.anytimework.atwbackend.payroll.engine.PayUnits;
import in.anytimework.atwbackend.payroll.paystructure.domain.CalculationMethod;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayComponentRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayEvent;
import in.anytimework.atwbackend.payroll.paystructure.domain.PaySection;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructure;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureVersion;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureVersionRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.StartsAfter;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryCategoryView;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryService;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryVersionView;
import in.anytimework.atwbackend.shared.kernel.ActorRef;
import in.anytimework.atwbackend.shared.kernel.ActorRefs;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Builds the Pay Structure views (design §8.1, §8.3, D26) from loaded data. Both the read-only query service and the
 * draft service use it, so a draft write returns exactly what a GET would show. No {@code @Transactional}: it always
 * runs inside its caller's transaction. Each view reads a fixed number of queries, never one per component.
 */
@Component
public class PayStructureViewAssembler {

    static final String OVERTIME_BASE_HINT = "The overtime hourly rate is worked out on the total of the ticked "
            + "components. Every Pay Rate Breakup row is offered (the balance too). The company does not pick the "
            + "base: this one is used for every vacancy.";
    static final String BASE_HINT = "Only components worked out before this one are offered. Tick several and the "
            + "amount is worked out on their total.";

    private static final String NUMBER = "NUMBER";
    private static final String CHECKBOX = "CHECKBOX";

    private final PayStructureLoader loader;
    private final PayStructureSettingsReader settings;
    private final StatutoryService statutoryService;
    private final PayStructureVersionRepository versions;
    private final PayComponentRepository identities;
    private final AdminActorLookupService adminActorLookup;

    public PayStructureViewAssembler(PayStructureLoader loader, PayStructureSettingsReader settings,
                                     StatutoryService statutoryService, PayStructureVersionRepository versions,
                                     PayComponentRepository identities, AdminActorLookupService adminActorLookup) {
        this.loader = loader;
        this.settings = settings;
        this.statutoryService = statutoryService;
        this.versions = versions;
        this.identities = identities;
        this.adminActorLookup = adminActorLookup;
    }

    // ================================================================================================== list

    /** The list rows of these structures (design §8.1 #1), in the order given; 2 queries plus one name lookup. */
    public List<PayStructureSummaryView> summaries(List<PayStructure> structures) {
        if (structures.isEmpty()) {
            return List.of();
        }
        LocalDate today = loader.today();
        Map<UUID, List<PayStructureVersion>> byStructure = new HashMap<>();
        versions.findByPayStructureIdIn(structures.stream().map(PayStructure::getId).toList())
                .forEach(v -> byStructure.computeIfAbsent(v.getPayStructureId(), k -> new ArrayList<>()).add(v));
        List<String> auditStrings = new ArrayList<>();
        structures.forEach(s -> auditStrings.add(s.getUpdatedBy()));
        byStructure.values().forEach(list -> list.stream().filter(PayStructureVersion::isDraft)
                .forEach(v -> auditStrings.add(v.getCreatedBy())));
        Map<UUID, String> names = names(ActorRefs.parseableAdminIds(auditStrings));

        List<PayStructureSummaryView> rows = new ArrayList<>(structures.size());
        for (PayStructure s : structures) {
            List<PayStructureVersion> list = byStructure.getOrDefault(s.getId(), List.of());
            PayStructureSummaryView.VersionRef inForce = PayStructureLoader.inForceOn(list, today)
                    .map(PayStructureViewAssembler::ref).orElse(null);
            List<PayStructureSummaryView.VersionRef> upcoming = list.stream()
                    .filter(v -> v.isActive() && v.getEffectiveFrom() != null && v.getEffectiveFrom().isAfter(today))
                    .sorted(Comparator.comparing(PayStructureVersion::getEffectiveFrom))
                    .map(PayStructureViewAssembler::ref)
                    .toList();
            PayStructureSummaryView.DraftRef draft = list.stream().filter(PayStructureVersion::isDraft).findFirst()
                    .map(v -> new PayStructureSummaryView.DraftRef(v.getId(), v.getVersionNo(), v.getCreatedAt(),
                            ActorRefs.fromAuditString(v.getCreatedBy(), names)))
                    .orElse(null);
            rows.add(new PayStructureSummaryView(s.getId(), s.getVacancyType(), s.getVacancyType().label(), s.getName(),
                    s.getVacancyType().rateUnit(), s.revision(), s.getUpdatedAt(),
                    ActorRefs.fromAuditString(s.getUpdatedBy(), names), inForce, upcoming, draft, null));
        }
        return List.copyOf(rows);
    }

    // ================================================================================================== history

    /** A structure's history, newest version first (design §8.1 #3). */
    public List<PayStructureVersionSummaryView> versionSummaries(UUID structureId) {
        LocalDate today = loader.today();
        List<PayStructureVersion> list = versions.findByPayStructureIdOrderByVersionNoDesc(structureId);
        Optional<PayStructureVersion> inForce = PayStructureLoader.inForceOn(list, today);
        Set<UUID> adminIds = new HashSet<>(ActorRefs.parseableAdminIds(
                list.stream().map(PayStructureVersion::getCreatedBy).toList()));
        list.stream().map(PayStructureVersion::getActivatedBy).filter(Objects::nonNull).forEach(adminIds::add);
        Map<UUID, String> names = names(adminIds);
        return list.stream().map(v -> new PayStructureVersionSummaryView(v.getId(), v.getVersionNo(), v.getState(),
                v.getEffectiveFrom(), inForce.map(f -> f.getId().equals(v.getId())).orElse(false), isUpcoming(v, today),
                v.getActivatedAt(), v.isActive() ? ActorRefs.fromAdminId(v.getActivatedBy(), names) : null, v.getNote(),
                v.getCreatedAt(), ActorRefs.fromAuditString(v.getCreatedBy(), names))).toList();
    }

    // ================================================================================================== one version

    /**
     * One full version (design §8.3). A draft also gets its full rule check, its "can delete" flags (design D8) and
     * its change markers against the latest ACTIVE version.
     *
     * @param revision the structure's revision to return (after a draft write: the bumped one)
     */
    public PayStructureVersionView versionView(UUID structureId, PayStructureType type, long revision,
                                               PayStructureVersion version) {
        LocalDate today = loader.today();
        PayStructureSpec spec = loader.loadSpec(version.getId(), type);
        List<StatutoryCategoryView> categoriesToday = statutoryService.listCategories(today);
        List<PayStructureVersion> all = versions.findByPayStructureIdOrderByVersionNoDesc(structureId);
        boolean inForce = PayStructureLoader.inForceOn(all, today).map(v -> v.getId().equals(version.getId()))
                .orElse(false);
        BigDecimal ceiling = settings.bonusBaseCeiling(today).orElse(null);

        PayStructureVersionView.Checks checks = null;
        Set<UUID> inActiveVersions = Set.of();
        PayStructureSpec latestActive = null;
        if (version.isDraft()) {
            RulesContext ctx = loader.rulesContext(structureId, today, categoriesToday, categoriesToday);
            checks = PayStructureVersionView.Checks.of(PayStructureRules.check(spec, ctx));
            inActiveVersions = identities.findIdsInActiveVersions(structureId);
            latestActive = loader.latestActiveByNumber(structureId).map(v -> loader.loadSpec(v.getId(), type))
                    .orElse(null);
        }

        Map<UUID, Integer> categoryOrder = new HashMap<>();
        categoriesToday.forEach(c -> categoryOrder.put(c.id(), c.displayOrder()));
        Map<UUID, List<String>> gaps = PayStructureRules.gapMisses(spec);
        PctUse pct = PayStructureRules.pctUse(spec);
        DraftChanges changes = latestActive == null ? null : new DraftChanges(latestActive,
                sharedPositions(spec, latestActive), sharedPositions(latestActive, spec));
        List<PayStructureVersionView.Section> sections = new ArrayList<>();
        for (PaySection section : PaySection.values()) {
            List<PayStructureVersionView.ComponentRow> rows = new ArrayList<>();
            for (ComponentSpec c : spec.section(section)) {
                rows.add(componentRow(c, spec, version.isDraft(), ceiling, gaps, inActiveVersions, changes,
                        categoryOrder));
            }
            sections.add(new PayStructureVersionView.Section(section, sectionTitle(section),
                    section == PaySection.EXTRA_PAY ? null : pct, rows));
        }

        List<PayStructureVersionView.StatutorySwitch> switches = categoriesToday.stream()
                .map(c -> new PayStructureVersionView.StatutorySwitch(c.id(), c.code(), c.name(),
                        spec.switchedOn(c.id()), PayStructureLoader.activeInLaw(c)))
                .toList();
        List<PayStructureTexts.StatWords> words = PayStructureTexts.statWords(spec,
                StatutoryLawMapper.toStatCategories(categoriesToday));

        ActorRef activatedBy = null;
        if (version.isActive()) {
            Map<UUID, String> names = version.getActivatedBy() == null ? Map.of()
                    : names(Set.of(version.getActivatedBy()));
            activatedBy = ActorRefs.fromAdminId(version.getActivatedBy(), names);
        }
        return new PayStructureVersionView(structureId, type, type.label(), type.rateUnit(), version.getId(),
                version.getVersionNo(), version.getState(), version.getEffectiveFrom(), inForce,
                isUpcoming(version, today), version.getActivatedAt(), activatedBy, version.getNote(), revision, checks,
                sections, PayStructureTexts.fixedValuesNote(spec), switches, PayStructureTexts.statWordsHeading(type),
                words);
    }

    private PayStructureVersionView.ComponentRow componentRow(ComponentSpec c, PayStructureSpec spec, boolean draft,
                                                              BigDecimal ceiling, Map<UUID, List<String>> gaps,
                                                              Set<UUID> inActiveVersions, DraftChanges changes,
                                                              Map<UUID, Integer> categoryOrder) {
        List<PayStructureVersionView.BaseRef> bases = PayStructureLoader.inCalculationOrder(c.baseComponentIds(), spec)
                .stream()
                .map(id -> new PayStructureVersionView.BaseRef(id,
                        spec.byId(id).map(ComponentSpec::name).orElse(PayStructureTexts.MISSING_COMPONENT)))
                .toList();
        List<UUID> ticks = c.statutoryCategoryIds().stream()
                .sorted(Comparator.comparing((UUID id) -> categoryOrder.getOrDefault(id, Integer.MAX_VALUE))
                        .thenComparing(UUID::toString))
                .toList();
        List<String> miss = gaps.get(c.componentId());
        String rowNote = miss == null || miss.isEmpty() ? null : PayStructureTexts.gapRowNote(miss);
        boolean canDelete = draft && PayStructureRules.evaluateDelete(spec, c.componentId(),
                inActiveVersions.contains(c.componentId())).ok();
        PayStructureVersionView.DraftChange change = draft && changes != null ? changes.of(c) : null;
        PayEvent event = PayUnits.eventOf(c);
        return new PayStructureVersionView.ComponentRow(c.componentId(), c.kind(), c.kind().builtIn(), c.name(),
                c.payslipName(), c.active(), c.displayOrder(), c.method(),
                c.method() == null ? null : c.method().label(), c.value(),
                PayUnits.unitLabel(c.kind(), c.paidWhen(), c.method(), spec.type()), c.insidePayRate(),
                c.companyMin(), c.companyMax(), c.countsAsWages(), ticks, bases, c.applyBonusCeiling(), c.paidWhen(),
                PayStructureVersionView.EventInfo.of(event), c.startsAfter(),
                PayFormulaText.formulaText(c, null, spec, ceiling), PayStructureTexts.limitsText(c, spec.type()),
                PayStructureTexts.ruleShort(c.kind()), rowNote, PayStructureRules.canBeInactive(c.kind()), canDelete,
                change);
    }

    // ================================================================================================== form rules

    /** Everything the dialog and Try it need for the structure's type (design D26), read as of today. */
    public PayStructureFormRulesView formRules(PayStructure structure) {
        LocalDate today = loader.today();
        PayStructureType type = structure.getVacancyType();
        BigDecimal ceiling = settings.bonusBaseCeiling(today).orElse(null);

        List<PayStructureFormRulesView.SectionRule> sections = new ArrayList<>();
        for (PaySection section : PaySection.values()) {
            sections.add(sectionRule(section));
        }
        List<PayStructureFormRulesView.KindRule> kinds = new ArrayList<>();
        for (ComponentKind kind : ComponentKind.values()) {
            kinds.add(kindRule(kind, type, ceiling));
        }
        List<PayStructureFormRulesView.MethodRule> methods = new ArrayList<>();
        for (CalculationMethod method : CalculationMethod.values()) {
            methods.add(new PayStructureFormRulesView.MethodRule(method, method.label(),
                    PayUnits.unitOf(method).symbol(), PayUnits.unitWords(method), method.needsBase(), method.isPercent(),
                    BigDecimal.ZERO, PayStructureRules.valueMax(method)));
        }
        List<PayStructureFormRulesView.EventRule> events = new ArrayList<>();
        for (PayEvent event : PayEvent.values()) {
            ComponentKind owner = null;
            for (ComponentKind kind : ComponentKind.values()) {
                if (kind.fixedEvent() == event) {
                    owner = kind;
                }
            }
            events.add(new PayStructureFormRulesView.EventRule(event, event.label(), event.unit(), event.pickable(),
                    owner, PayStructureTexts.twinExample(event)));
        }
        Map<CalculationMethod, BigDecimal> valueMax = new EnumMap<>(CalculationMethod.class);
        for (CalculationMethod method : CalculationMethod.values()) {
            valueMax.put(method, PayStructureRules.valueMax(method));
        }
        PayStructureFormRulesView.FieldLimits fieldLimits = new PayStructureFormRulesView.FieldLimits(
                PayStructureRules.NAME_MAX_LENGTH, PayStructureRules.NAME_MAX_LENGTH, BigDecimal.ZERO,
                PayStructureRules.VALUE_MAX_DECIMALS, valueMax, BigDecimal.ZERO,
                PayStructureRules.STARTS_AFTER_MIN_HOURS, PayStructureRules.STARTS_AFTER_MAX_HOURS, true,
                new StartsAfter(1, 0, 4));

        List<PayStructureFormRulesView.StatutoryCategoryRule> categories = statutoryService.listCategories(today)
                .stream().map(PayStructureViewAssembler::categoryRule).toList();

        PayStructureFormRulesView.TryIt tryIt = new PayStructureFormRulesView.TryIt(tryItFields(type),
                settings.assumptions(today, null));

        PayStructureFormRulesView.DraftCandidates draft = versions.findDraft(structure.getId())
                .map(d -> draftCandidates(d, loader.loadSpec(d.getId(), type)))
                .orElse(null);
        return new PayStructureFormRulesView(today, type, type.label(), type.rateUnit(), sections, kinds, methods,
                events, settings.legalLimitDetails(today), fieldLimits, categories, tryIt, null, structure.getId(),
                structure.revision(), draft);
    }

    /** {@code 1) Pay Rate Breakup}, {@code 2) Benefits}, {@code 3) Extra Pay} (rules §1.3). */
    public static String sectionTitle(PaySection section) {
        return (section.ordinal() + 1) + ") " + section.label();
    }

    private static PayStructureFormRulesView.SectionRule sectionRule(PaySection section) {
        return switch (section) {
            case PAY_RATE_BREAKUP -> new PayStructureFormRulesView.SectionRule(section, sectionTitle(section),
                    section.label(), "allowance", "Splits the pay rate. Always inside the pay rate, % only, and only "
                    + "admin can change it. Everything inside the rate must fit in 100%: the Balance of Pay Rate row "
                    + "takes the rest.", section.plainKind(), "Value", false, false, true, "e.g. Shift Allowance");
            case BENEFITS -> new PayStructureFormRulesView.SectionRule(section, sectionTitle(section),
                    section.label(), "benefit", "Inside the pay rate (\"Included\", % only) or on top (\"Not "
                    + "included\"), your choice per vacancy type. The company may change only the amount, inside "
                    + "your limits.", section.plainKind(), "Default", true, true, true, "e.g. Attendance Benefit");
            case EXTRA_PAY -> new PayStructureFormRulesView.SectionRule(section, sectionTitle(section),
                    section.label(), "extra pay", "Paid when an event happens: a worked shift, a night shift, a "
                    + "week-off or festival worked, overtime hours. Always on top. The company chooses values inside "
                    + "your limits.", section.plainKind(), "Default", true, false, false, "e.g. Site Allowance");
        };
    }

    private static PayStructureFormRulesView.KindRule kindRule(ComponentKind kind, PayStructureType type,
                                                               BigDecimal ceiling) {
        List<CalculationMethod> notIncluded = PayStructureRules.methodsFor(kind, false);
        List<CalculationMethod> included = PayStructureRules.methodsFor(kind, true);
        boolean hasBase = notIncluded.stream().anyMatch(CalculationMethod::needsBase);
        String baseHint = !hasBase ? null : kind == ComponentKind.OVERTIME_PAY ? OVERTIME_BASE_HINT : BASE_HINT;
        boolean bonus = kind == ComponentKind.STATUTORY_BONUS;
        boolean cancellation = kind == ComponentKind.CANCELLATION_COMPENSATION;
        return new PayStructureFormRulesView.KindRule(kind, kind.label(), kind.section(), kind.builtIn(),
                kind.availableFor(type), kind.hasMethod(), notIncluded, included,
                PayStructureRules.defaultMethod(kind, false), PayStructureRules.defaultMethod(kind, true),
                kind.fixedEvent(), PayStructureRules.canBeInactive(kind), PayStructureTexts.cannotBeInactiveTitle(kind),
                kind.section() != PaySection.PAY_RATE_BREAKUP && !cancellation, bonus,
                bonus ? PayStructureTexts.ceilingLabel(ceiling) : null, kind == ComponentKind.OTHER_EXTRA_PAY,
                kind == ComponentKind.OVERTIME_PAY, cancellation, PayStructureTexts.rule(kind, ceiling),
                PayStructureTexts.ruleShort(kind), baseHint);
    }

    private static PayStructureFormRulesView.StatutoryCategoryRule categoryRule(StatutoryCategoryView c) {
        boolean activeToday = PayStructureLoader.activeInLaw(c);
        LocalDate activeFrom = activeToday ? c.inForce().effectiveFrom()
                : c.upcoming().stream().filter(StatutoryVersionView::categoryActive)
                .map(StatutoryVersionView::effectiveFrom).min(Comparator.naturalOrder()).orElse(null);
        return new PayStructureFormRulesView.StatutoryCategoryRule(c.id(), c.code(), c.name(), c.displayOrder(),
                activeToday, activeFrom, activeToday || activeFrom != null);
    }

    /** The Try-it inputs of a type with the mockup's sample defaults (rules §10), days in month on every type (D13). */
    static List<PayStructureFormRulesView.TryItField> tryItFields(PayStructureType type) {
        List<PayStructureFormRulesView.TryItField> fields = new ArrayList<>();
        switch (type) {
            case SALARY -> {
                fields.add(number("payRate", "Monthly salary (₹)", "20000"));
                fields.add(number("daysInMonth", "Days in this month", "30"));
                fields.add(number("workedShifts", "Worked shifts in this month (for per-shift Extra Pay)", "26"));
            }
            case DAILY -> {
                fields.add(number("payRate", "Day rate (₹)", "1000"));
                fields.add(number("hours", "Shift hours", "8"));
                fields.add(number("daysInMonth", "Days in this month", "30"));
            }
            case HOURLY -> {
                fields.add(number("payRate", "Hourly rate (₹)", "100"));
                fields.add(number("hours", "Hours worked", "1"));
                fields.add(number("daysInMonth", "Days in this month", "30"));
            }
            case PIECE_RATE -> {
                fields.add(number("units", "Pieces made", "70"));
                fields.add(number("payRate", "Rate per piece (₹)", "3"));
                fields.add(number("hours", "Hours worked", "8"));
                fields.add(number("daysInMonth", "Days in this month", "30"));
            }
        }
        fields.add(number("minimumDailyWage", "Daily minimum wage (₹, example)", "283"));
        fields.add(number("workerAge", "Worker age", "30"));
        fields.add(number("employeePfAlreadyThisMonth",
                "Employee PF already deducted this month, all companies (₹)", "0"));
        fields.add(new PayStructureFormRulesView.TryItField("esicEligible", "ESIC eligible this half-year", CHECKBOX,
                null, true));
        fields.add(new PayStructureFormRulesView.TryItField("nightShift", type == PayStructureType.SALARY
                ? "Night shifts (every worked shift touches the night window)"
                : "Night shift (adds Night Allowance)", CHECKBOX, null, false));
        return List.copyOf(fields);
    }

    private static PayStructureFormRulesView.TryItField number(String key, String label, String defaultValue) {
        return new PayStructureFormRulesView.TryItField(key, label, NUMBER, new BigDecimal(defaultValue), null);
    }

    /** The draft's "Of which components?" lists (rules §3.2): per component that has a method, and per new one. */
    static PayStructureFormRulesView.DraftCandidates draftCandidates(PayStructureVersion draft, PayStructureSpec spec) {
        List<PayStructureFormRulesView.BaseCandidateSet> components = new ArrayList<>();
        for (ComponentSpec c : spec.calculationOrder()) {
            if (c.kind().hasMethod()) {
                components.add(candidateSet(spec, c.componentId(), c.section()));
            }
        }
        List<PayStructureFormRulesView.BaseCandidateSet> fresh = new ArrayList<>();
        for (PaySection section : PaySection.values()) {
            fresh.add(candidateSet(spec, null, section));
        }
        return new PayStructureFormRulesView.DraftCandidates(draft.getId(), draft.getVersionNo(), components, fresh);
    }

    private static PayStructureFormRulesView.BaseCandidateSet candidateSet(PayStructureSpec spec, UUID componentId,
                                                                           PaySection section) {
        if (section == PaySection.BENEFITS) {
            return new PayStructureFormRulesView.BaseCandidateSet(componentId, section, null,
                    PayStructureRules.baseCandidates(spec, componentId, section, true),
                    PayStructureRules.baseCandidates(spec, componentId, section, false));
        }
        return new PayStructureFormRulesView.BaseCandidateSet(componentId, section,
                PayStructureRules.baseCandidates(spec, componentId, section, false), null, null);
    }

    // ================================================================================================== helpers

    /**
     * A draft row's change marker against the latest ACTIVE version (mockup rules §3.8, §7.9: only the component the
     * admin touched gets a badge). NEW when that version has no such component. CHANGED when a field other than the
     * display order differs, or when the row moved among the components both versions have. Otherwise none.
     *
     * <p>Why not compare display orders: adding an allowance renumbers the Pay Rate Breakup 1..n and a delete leaves
     * a hole, so the numbers of untouched rows change. Their position among the shared components does not; only a
     * real reorder moves it.</p>
     *
     * @param draftPositions  each shared component's index among the shared ones of its section, in the draft
     * @param activePositions the same, in the latest ACTIVE version
     */
    private record DraftChanges(PayStructureSpec latestActive, Map<UUID, Integer> draftPositions,
                                Map<UUID, Integer> activePositions) {

        PayStructureVersionView.DraftChange of(ComponentSpec c) {
            Optional<ComponentSpec> before = latestActive.byId(c.componentId());
            if (before.isEmpty()) {
                return PayStructureVersionView.DraftChange.NEW;
            }
            boolean fieldsDiffer = !before.get().withDisplayOrder(c.displayOrder()).equals(c);
            boolean moved = !Objects.equals(draftPositions.get(c.componentId()),
                    activePositions.get(c.componentId()));
            return fieldsDiffer || moved ? PayStructureVersionView.DraftChange.CHANGED : null;
        }
    }

    /**
     * For each component that {@code other} also has: its index among those shared components of its section, in the
     * order {@code shown} shows them ({@link PayStructureSpec#section}, which is {@code breakupInOrder} for the Pay
     * Rate Breakup).
     */
    private static Map<UUID, Integer> sharedPositions(PayStructureSpec shown, PayStructureSpec other) {
        Set<UUID> otherIds = new HashSet<>();
        other.components().forEach(c -> otherIds.add(c.componentId()));
        Map<UUID, Integer> positions = new HashMap<>();
        for (PaySection section : PaySection.values()) {
            int index = 0;
            for (ComponentSpec c : shown.section(section)) {
                if (otherIds.contains(c.componentId())) {
                    positions.put(c.componentId(), index++);
                }
            }
        }
        return positions;
    }

    private Map<UUID, String> names(Collection<UUID> adminIds) {
        if (adminIds.isEmpty()) {
            return Map.of();
        }
        return new LinkedHashMap<>(adminActorLookup.findNames(new HashSet<>(adminIds)));
    }

    private static boolean isUpcoming(PayStructureVersion v, LocalDate today) {
        return v.isActive() && v.getEffectiveFrom() != null && v.getEffectiveFrom().isAfter(today);
    }

    private static PayStructureSummaryView.VersionRef ref(PayStructureVersion v) {
        return new PayStructureSummaryView.VersionRef(v.getId(), v.getVersionNo(), v.getEffectiveFrom());
    }
}
