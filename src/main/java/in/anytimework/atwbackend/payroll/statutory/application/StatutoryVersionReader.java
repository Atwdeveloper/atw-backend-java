package in.anytimework.atwbackend.payroll.statutory.application;

import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryCategory;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryCategoryRepository;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryCategoryVersion;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryCategoryVersionRepository;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryComponent;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryComponentRepository;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryVersionStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Reads statutory versions for payroll's late-notice arrears (step 2a-3, plan §18 AS-22, AT-1, AT-10): the late
 * notices themselves (versions saved with the late-notice option for a date that had already started), the version
 * each one replaced and the date its range ends. The arrears pass, the save of a notice (through its event) and the
 * late-notices list read the law through here, never through the statutory repositories.
 *
 * <p>"Live" means not cancelled ({@link StatutoryVersionStatus#ACTIVE}); a late notice is always live, because only a
 * version whose date is still ahead can be cancelled. A version is in force from its date until the day before the
 * category's next live version.</p>
 *
 * <p>Read-only; the views are built by the same mapping the Statutory Components screens use
 * ({@link StatutoryVersionViews}), in batch queries.</p>
 */
@Service
@Transactional(readOnly = true)
public class StatutoryVersionReader {

    /** Oldest saved first; the id breaks a tie, so the order is always the same. */
    private static final Comparator<StatutoryCategoryVersion> OLDEST_SAVED_FIRST = Comparator
            .comparing(StatutoryCategoryVersion::getCreatedAt, Comparator.nullsFirst(Comparator.<Instant>naturalOrder()))
            .thenComparing(StatutoryCategoryVersion::getId);

    /** By date, oldest first; for one date (only possible among cancelled versions) the newest saved last. */
    private static final Comparator<StatutoryCategoryVersion> BY_DATE = Comparator
            .comparing(StatutoryCategoryVersion::getEffectiveFrom)
            .thenComparing(StatutoryCategoryVersion::getCreatedAt, Comparator.nullsFirst(Comparator.<Instant>naturalOrder()));

    private final StatutoryCategoryVersionRepository versions;
    private final StatutoryCategoryRepository categories;
    private final StatutoryComponentRepository components;
    private final StatutoryVersionViews versionViews;

    public StatutoryVersionReader(StatutoryCategoryVersionRepository versions, StatutoryCategoryRepository categories,
                                  StatutoryComponentRepository components, StatutoryVersionViews versionViews) {
        this.versions = versions;
        this.categories = categories;
        this.components = components;
        this.versionViews = versionViews;
    }

    /**
     * A statutory version with its category, as the arrears read it.
     *
     * @param version the version with every row (rate row ids, rates, ceilings, Paid by ...)
     */
    public record LateNotice(UUID categoryId, String categoryCode, String categoryName, StatutoryVersionView version) {
    }

    /**
     * A live late notice with what its arrears are worked out against (the late-notices list).
     *
     * @param previous     the live version it replaced (the category's live version with the latest date before the
     *                     notice's); {@code null} for a category's first version
     * @param nextLiveDate the date of the category's next live version after the notice's, where the notice's range
     *                     ends (exclusive); {@code null} while none is saved
     */
    public record LateNoticeWithNeighbours(LateNotice notice, StatutoryVersionView previous, LocalDate nextLiveDate) {
    }

    /**
     * A statutory version as payroll's change notices tell it (payroll redesign step 2d): the version with its category,
     * and what it changes in plain lines.
     *
     * @param version the version (any status) with every row and its category
     * @param changes what it changes against the live version it replaced ({@link #previousLive}), worded by
     *                {@link StatutoryChangeDescriber}; for a category's first version, each of its rows. Empty when it
     *                changes nothing
     */
    public record VersionChange(LateNotice version, List<String> changes) {

        public VersionChange {
            changes = List.copyOf(changes);
        }
    }

    /** One version (any status) with its rows and its category; empty when no version has this id. */
    public Optional<LateNotice> version(UUID versionId) {
        return versions.findById(versionId).map(v -> {
            StatutoryCategory category = categories.findById(v.getStatutoryCategoryId())
                    .orElseThrow(() -> new IllegalStateException("Statutory version " + versionId
                            + " names a category that doesn't exist: " + v.getStatutoryCategoryId()));
            return new LateNotice(category.getId(), category.getCode(), category.getName(),
                    versionViews.viewsById(List.of(v)).get(v.getId()));
        });
    }

    /**
     * Every live late notice, oldest saved first, with its rows and category: the notices the nightly arrears step
     * looks at. A few batch queries whatever the count.
     */
    public List<LateNotice> liveLateNotices() {
        List<StatutoryCategoryVersion> notices = versions.findByStatus(StatutoryVersionStatus.ACTIVE).stream()
                .filter(StatutoryCategoryVersion::isLateNotice)
                .sorted(OLDEST_SAVED_FIRST)
                .toList();
        if (notices.isEmpty()) {
            return List.of();
        }
        Map<UUID, StatutoryVersionView> views = versionViews.viewsById(notices);
        Map<UUID, StatutoryCategory> categoryById = categoriesOf(notices);
        return notices.stream().map(v -> lateNotice(v, categoryById, views)).toList();
    }

    /**
     * Every live late notice, oldest saved first, each with the live version it replaced and the date its range ends
     * (the late-notices list, plan §18 AT-10). A fixed number of batch queries whatever the count: every live version
     * once, then the views of the notices and their previous versions together, then the categories.
     */
    public List<LateNoticeWithNeighbours> liveLateNoticesWithNeighbours() {
        Map<UUID, List<StatutoryCategoryVersion>> liveByCategory = liveByCategory(
                versions.findByStatus(StatutoryVersionStatus.ACTIVE));
        List<StatutoryCategoryVersion> notices = liveByCategory.values().stream()
                .flatMap(List::stream)
                .filter(StatutoryCategoryVersion::isLateNotice)
                .sorted(OLDEST_SAVED_FIRST)
                .toList();
        if (notices.isEmpty()) {
            return List.of();
        }
        Map<UUID, StatutoryCategoryVersion> toView = new LinkedHashMap<>();
        Map<UUID, StatutoryCategoryVersion> previousByNotice = new HashMap<>();
        Map<UUID, LocalDate> nextDateByNotice = new HashMap<>();
        for (StatutoryCategoryVersion notice : notices) {
            List<StatutoryCategoryVersion> live = liveByCategory.get(notice.getStatutoryCategoryId());
            toView.put(notice.getId(), notice);
            StatutoryCategoryVersion previous = previousOf(live, notice.getEffectiveFrom());
            if (previous != null) {
                previousByNotice.put(notice.getId(), previous);
                toView.putIfAbsent(previous.getId(), previous);
            }
            LocalDate next = nextDateAfter(live, notice.getEffectiveFrom());
            if (next != null) {
                nextDateByNotice.put(notice.getId(), next);
            }
        }
        Map<UUID, StatutoryVersionView> views = versionViews.viewsById(toView.values());
        Map<UUID, StatutoryCategory> categoryById = categoriesOf(notices);
        List<LateNoticeWithNeighbours> out = new ArrayList<>(notices.size());
        for (StatutoryCategoryVersion notice : notices) {
            StatutoryCategoryVersion previous = previousByNotice.get(notice.getId());
            out.add(new LateNoticeWithNeighbours(lateNotice(notice, categoryById, views),
                    previous == null ? null : views.get(previous.getId()), nextDateByNotice.get(notice.getId())));
        }
        return List.copyOf(out);
    }

    /**
     * The live version the given version replaced: the same category's live version with the latest date before its
     * own (for one date, the newest saved). Empty for a category's first version, or when no version has this id.
     */
    public Optional<StatutoryVersionView> previousLive(UUID versionId) {
        Optional<StatutoryCategoryVersion> found = versions.findById(versionId);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        StatutoryCategoryVersion version = found.get();
        StatutoryCategoryVersion previous = previousOf(liveOfCategory(version.getStatutoryCategoryId()),
                version.getEffectiveFrom());
        if (previous == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(versionViews.viewsById(List.of(previous)).get(previous.getId()));
    }

    /**
     * The date of the same category's next live version after the given version's: the end (exclusive) of the dates
     * the given version is in force for. Empty while none is saved, or when no version has this id.
     */
    public Optional<LocalDate> nextLiveDate(UUID versionId) {
        return versions.findById(versionId)
                .map(v -> nextDateAfter(liveOfCategory(v.getStatutoryCategoryId()), v.getEffectiveFrom()));
    }

    /**
     * One version (any status) with its category and what it changes against the live version it replaced, in plain
     * lines (the change notices, step 2d); empty when no version has this id. A cancelled version is compared with the
     * live version before its date, like a live one.
     */
    public Optional<VersionChange> versionChange(UUID versionId) {
        Optional<LateNotice> found = version(versionId);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        StatutoryVersionView previous = previousLive(versionId).orElse(null);
        List<String> changes = StatutoryChangeDescriber.describe(previous == null ? null : snapshotOf(previous),
                snapshotOf(found.get().version()));
        return Optional.of(new VersionChange(found.get(), changes));
    }

    /** The identities of every statutory row the category has ever had (any version). */
    public Set<UUID> componentIds(UUID categoryId) {
        return components.findByStatutoryCategoryId(categoryId).stream()
                .map(StatutoryComponent::getId)
                .collect(Collectors.toUnmodifiableSet());
    }

    // ================================================================================================== helpers

    /** The category's live versions, by date. */
    private List<StatutoryCategoryVersion> liveOfCategory(UUID categoryId) {
        return versions.findByStatutoryCategoryIdOrderByEffectiveFromDescCreatedAtDesc(categoryId).stream()
                .filter(StatutoryCategoryVersion::isLive)
                .sorted(BY_DATE)
                .toList();
    }

    /** Live versions grouped by category, each list by date. */
    private static Map<UUID, List<StatutoryCategoryVersion>> liveByCategory(Collection<StatutoryCategoryVersion> live) {
        Map<UUID, List<StatutoryCategoryVersion>> byCategory = new HashMap<>();
        live.stream()
                .filter(StatutoryCategoryVersion::isLive)
                .sorted(BY_DATE)
                .forEach(v -> byCategory.computeIfAbsent(v.getStatutoryCategoryId(), k -> new ArrayList<>()).add(v));
        return byCategory;
    }

    /** The last version (of a list by date) whose date is before {@code date}; {@code null} when none is. */
    private static StatutoryCategoryVersion previousOf(List<StatutoryCategoryVersion> byDate, LocalDate date) {
        StatutoryCategoryVersion previous = null;
        for (StatutoryCategoryVersion v : byDate) {
            if (!v.getEffectiveFrom().isBefore(date)) {
                break;
            }
            previous = v;
        }
        return previous;
    }

    /** The first date (of a list by date) after {@code date}; {@code null} when none is. */
    private static LocalDate nextDateAfter(List<StatutoryCategoryVersion> byDate, LocalDate date) {
        for (StatutoryCategoryVersion v : byDate) {
            if (v.getEffectiveFrom().isAfter(date)) {
                return v.getEffectiveFrom();
            }
        }
        return null;
    }

    private Map<UUID, StatutoryCategory> categoriesOf(Collection<StatutoryCategoryVersion> shown) {
        return categories.findAllById(shown.stream().map(StatutoryCategoryVersion::getStatutoryCategoryId)
                        .distinct().toList()).stream()
                .collect(Collectors.toMap(StatutoryCategory::getId, Function.identity()));
    }

    /** A saved version as the plain value {@link StatutoryChangeDescriber} compares (its rows in display order). */
    private static StatutorySnapshot snapshotOf(StatutoryVersionView view) {
        List<StatutorySnapshot.Row> rows = view.rows().stream()
                .map(r -> new StatutorySnapshot.Row(r.componentId(), r.name(), r.paidBy(), r.reportField(), r.active(),
                        r.ratePercent(), r.wageCeiling(), r.stopAtAge(), r.moveToComponentId(), r.rounding()))
                .toList();
        return new StatutorySnapshot(view.categoryActive(), view.eligibilityRule(), view.wageLimit(),
                view.eligibilityPeriod(), view.applyFiftyPercentRule(), rows);
    }

    private static LateNotice lateNotice(StatutoryCategoryVersion v, Map<UUID, StatutoryCategory> categoryById,
                                         Map<UUID, StatutoryVersionView> views) {
        StatutoryCategory category = categoryById.get(v.getStatutoryCategoryId());
        if (category == null) {
            throw new IllegalStateException("Statutory version " + v.getId() + " names a category that doesn't exist: "
                    + v.getStatutoryCategoryId());
        }
        return new LateNotice(category.getId(), category.getCode(), category.getName(), views.get(v.getId()));
    }
}
