package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayComponentBaseItemRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureComponent;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureComponentRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureComponentStatutoryRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureStatutoryCategoryRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureVersion;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureVersionRepository;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryCategoryView;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryService;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryVersionView;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Loads what the rule checker and the engine work on (design §8.2): one version as a {@link PayStructureSpec}, and
 * the {@link RulesContext} of a structure on a date.
 *
 * <p>A version always loads in exactly 4 queries, however many components it has: the component rows, their base
 * items, their statutory ticks and the version's switch row. Components come back sorted by section, then display
 * order, so two loads of the same content are equal records; base ids come back in calculation order (dangling ids
 * last), so texts and checks never depend on the order the database happened to return.</p>
 *
 * <p>No {@code @Transactional} of its own: it runs inside the caller's transaction (read-only for the GETs).</p>
 */
@Component
public class PayStructureLoader {

    private static final Comparator<PayStructureComponent> ROW_ORDER = Comparator
            .comparing((PayStructureComponent r) -> r.getSection().ordinal())
            .thenComparingInt(PayStructureComponent::getDisplayOrder)
            .thenComparing(r -> r.getPayComponentId().toString());

    private final PayStructureComponentRepository rows;
    private final PayComponentBaseItemRepository baseItems;
    private final PayStructureComponentStatutoryRepository ticks;
    private final PayStructureStatutoryCategoryRepository switches;
    private final PayStructureVersionRepository versions;
    private final StatutoryService statutoryService;
    private final PayStructureSettingsReader settings;
    private final Clock clock;

    public PayStructureLoader(PayStructureComponentRepository rows, PayComponentBaseItemRepository baseItems,
                              PayStructureComponentStatutoryRepository ticks,
                              PayStructureStatutoryCategoryRepository switches, PayStructureVersionRepository versions,
                              StatutoryService statutoryService, PayStructureSettingsReader settings, Clock clock) {
        this.rows = rows;
        this.baseItems = baseItems;
        this.ticks = ticks;
        this.switches = switches;
        this.versions = versions;
        this.statutoryService = statutoryService;
        this.settings = settings;
        this.clock = clock;
    }

    /** Today in IST (the {@code Clock} bean): the date every "today" rule uses. */
    public LocalDate today() {
        return LocalDate.now(clock);
    }

    /** One version as a spec, plus its component rows by identity id (the writer updates them in place). */
    public LoadedVersion load(UUID versionId, PayStructureType type) {
        Objects.requireNonNull(versionId, "versionId");
        Objects.requireNonNull(type, "type");
        List<PayStructureComponent> versionRows = new ArrayList<>(rows.findByPayStructureVersionId(versionId));
        versionRows.sort(ROW_ORDER);
        List<UUID> rowIds = versionRows.stream().map(PayStructureComponent::getId).toList();

        Map<UUID, Set<UUID>> basesByRow = new HashMap<>();
        Map<UUID, Set<UUID>> ticksByRow = new HashMap<>();
        if (!rowIds.isEmpty()) {
            baseItems.findByPayStructureComponentIdIn(rowIds).forEach(b -> basesByRow
                    .computeIfAbsent(b.getPayStructureComponentId(), k -> new LinkedHashSet<>())
                    .add(b.getBasePayComponentId()));
            ticks.findByPayStructureComponentIdIn(rowIds).forEach(t -> ticksByRow
                    .computeIfAbsent(t.getPayStructureComponentId(), k -> new LinkedHashSet<>())
                    .add(t.getStatutoryCategoryId()));
        }
        Map<UUID, Boolean> switchRow = new LinkedHashMap<>();
        switches.findByPayStructureVersionId(versionId).stream()
                .sorted(Comparator.comparing(s -> s.getStatutoryCategoryId().toString()))
                .forEach(s -> switchRow.put(s.getStatutoryCategoryId(), s.isEnabled()));

        List<ComponentSpec> components = new ArrayList<>(versionRows.size());
        Map<UUID, PayStructureComponent> rowsByComponent = new LinkedHashMap<>();
        for (PayStructureComponent row : versionRows) {
            components.add(row.toSpec(basesByRow.getOrDefault(row.getId(), Set.of()),
                    sortedById(ticksByRow.getOrDefault(row.getId(), Set.of()))));
            rowsByComponent.put(row.getPayComponentId(), row);
        }
        PayStructureSpec unordered = new PayStructureSpec(type, components, switchRow);
        return new LoadedVersion(withBasesInCalculationOrder(unordered), rowsByComponent);
    }

    /** {@link #load} without the rows. */
    public PayStructureSpec loadSpec(UUID versionId, PayStructureType type) {
        return load(versionId, type).spec();
    }

    /**
     * The structure's ACTIVE version with the highest number, even when it starts in the future: what Start a draft
     * and Copy copy (design D19, C3), and what the draft's change markers compare with.
     */
    public Optional<PayStructureVersion> latestActiveByNumber(UUID structureId) {
        List<PayStructureVersion> active = versions.findActiveVersions(structureId);
        return active.isEmpty() ? Optional.empty() : Optional.of(active.get(active.size() - 1));
    }

    /**
     * The version in force on {@code date}: the ACTIVE version with the greatest {@code effective_from} on or before
     * it (design D5), or empty when none has started yet.
     */
    public static Optional<PayStructureVersion> inForceOn(Collection<PayStructureVersion> structureVersions,
                                                          LocalDate date) {
        return structureVersions.stream()
                .filter(PayStructureVersion::isActive)
                .filter(v -> v.getEffectiveFrom() != null && !v.getEffectiveFrom().isAfter(date))
                .max(Comparator.comparing(PayStructureVersion::getEffectiveFrom));
    }

    /**
     * The rules context of a structure as of {@code asOf} (design §6.2): today's date; every statutory category with
     * "active in law" as of {@code asOf} and "active now or scheduled" as of today (design D9); the name history of
     * the ACTIVE versions only; the legal limits on {@code asOf}; and the ACTIVE version with the latest date.
     *
     * @param asOf today for saves and views; the chosen effective date for the Activate checks (design D5)
     */
    public RulesContext rulesContext(UUID structureId, LocalDate asOf) {
        Objects.requireNonNull(asOf, "asOf");
        LocalDate today = today();
        List<StatutoryCategoryView> todays = statutoryService.listCategories(today);
        List<StatutoryCategoryView> onDate = asOf.equals(today) ? todays : statutoryService.listCategories(asOf);
        return rulesContext(structureId, asOf, onDate, todays);
    }

    /**
     * {@link #rulesContext(UUID, LocalDate)} with the statutory categories already read, so a caller that also shows
     * them (the version view) reads them once.
     */
    public RulesContext rulesContext(UUID structureId, LocalDate asOf, List<StatutoryCategoryView> categoriesOnDate,
                                     List<StatutoryCategoryView> categoriesToday) {
        Objects.requireNonNull(structureId, "structureId");
        Objects.requireNonNull(asOf, "asOf");
        List<CategoryRef> categories = categoryRefs(categoriesOnDate, categoriesToday);
        List<HistoricName> history = rows.findActiveNameHistory(structureId).stream().map(HistoricName::of).toList();
        LatestActive latest = versions.findActiveVersions(structureId).stream()
                .filter(v -> v.getEffectiveFrom() != null)
                .max(Comparator.comparing(PayStructureVersion::getEffectiveFrom))
                .map(v -> new LatestActive(v.getVersionNo(), v.getEffectiveFrom()))
                .orElse(null);
        return new RulesContext(today(), categories, history, settings.legalLimits(asOf), latest);
    }

    /**
     * The categories as the rule checker sees them: "active in law" from the list read on the date, "active now or
     * scheduled" from today's list (in force and active today, or an upcoming version that makes it active).
     */
    public static List<CategoryRef> categoryRefs(List<StatutoryCategoryView> categoriesOnDate,
                                                 List<StatutoryCategoryView> categoriesToday) {
        Map<UUID, StatutoryCategoryView> todayById = new HashMap<>();
        categoriesToday.forEach(c -> todayById.put(c.id(), c));
        List<CategoryRef> refs = new ArrayList<>(categoriesOnDate.size());
        for (StatutoryCategoryView c : categoriesOnDate) {
            StatutoryCategoryView today = todayById.get(c.id());
            boolean nowOrScheduled = today != null && (activeInLaw(today)
                    || today.upcoming().stream().anyMatch(StatutoryVersionView::categoryActive));
            refs.add(new CategoryRef(c.id(), c.code(), c.name(), c.displayOrder(), activeInLaw(c), nowOrScheduled));
        }
        return List.copyOf(refs);
    }

    /** Whether the category has a version in force on the list's date and that version is active. */
    public static boolean activeInLaw(StatutoryCategoryView category) {
        return category.inForce() != null && category.inForce().categoryActive();
    }

    /**
     * The ids in calculation order, then the ids the version does not have (dangling), in the order given. Used for
     * base lists so they read the same way every time.
     */
    public static List<UUID> inCalculationOrder(Collection<UUID> ids, PayStructureSpec spec) {
        List<UUID> ordered = new ArrayList<>();
        if (ids == null || ids.isEmpty()) {
            return ordered;
        }
        for (ComponentSpec c : spec.calculationOrder()) {
            if (ids.contains(c.componentId())) {
                ordered.add(c.componentId());
            }
        }
        for (UUID id : ids) {
            if (!ordered.contains(id)) {
                ordered.add(id);
            }
        }
        return ordered;
    }

    private static PayStructureSpec withBasesInCalculationOrder(PayStructureSpec spec) {
        List<ComponentSpec> ordered = new ArrayList<>(spec.components().size());
        for (ComponentSpec c : spec.components()) {
            List<UUID> known = inCalculationOrder(c.baseComponentIds(), spec);
            // Dangling ids keep a stable order too (by id), whatever order the database returned them in.
            List<UUID> head = known.stream().filter(id -> spec.byId(id).isPresent()).toList();
            List<UUID> tail = known.stream().filter(id -> spec.byId(id).isEmpty())
                    .sorted(Comparator.comparing(UUID::toString)).toList();
            Set<UUID> bases = new LinkedHashSet<>(head);
            bases.addAll(tail);
            ordered.add(c.withBaseComponentIds(bases));
        }
        return new PayStructureSpec(spec.type(), ordered, spec.categorySwitches());
    }

    private static Set<UUID> sortedById(Set<UUID> ids) {
        List<UUID> list = new ArrayList<>(ids);
        list.sort(Comparator.comparing(UUID::toString));
        return new LinkedHashSet<>(list);
    }

    /**
     * One loaded version.
     *
     * @param spec            the version in memory
     * @param rowsByComponent its component rows (managed entities) by identity id, in the spec's order
     */
    public record LoadedVersion(PayStructureSpec spec, Map<UUID, PayStructureComponent> rowsByComponent) {

        public LoadedVersion {
            Objects.requireNonNull(spec, "spec");
            rowsByComponent = rowsByComponent == null ? Map.of()
                    : Collections.unmodifiableMap(new LinkedHashMap<>(rowsByComponent));
        }
    }
}
