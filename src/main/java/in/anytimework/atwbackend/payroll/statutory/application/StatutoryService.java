package in.anytimework.atwbackend.payroll.statutory.application;

import in.anytimework.atwbackend.identity.application.lookup.AdminActorLookupService;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryCategory;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryCategoryRepository;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryCategoryVersion;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryCategoryVersionRepository;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryComponent;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryComponentRate;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryComponentRateRepository;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryComponentRepository;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryVersionStatus;
import in.anytimework.atwbackend.shared.api.ApiError;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import in.anytimework.atwbackend.shared.kernel.ActorRefs;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static in.anytimework.atwbackend.payroll.statutory.application.StatutoryFormat.date;
import static in.anytimework.atwbackend.payroll.statutory.application.StatutoryFormat.normalizeName;

/**
 * Statutory Components (plan §4.2, §9.1): ONE global copy of the law, one tab per category, every change a new
 * version from a date.
 *
 * <p><b>Flow:</b> {@code AdminStatutoryController} → this service → the 4 statutory repositories → PostgreSQL. The
 * service only collects inputs and saves; every rule lives in {@link StatutoryRules} (plain Java), so the preview
 * and the save always agree.</p>
 *
 * <p><b>Transactions:</b> reads run read-only. Every write is one transaction that first takes the statutory
 * advisory lock, so two Super Admins changing the law at once run one after the other and the checks that span
 * several categories (row names unique everywhere) stay correct. Versions are never edited; only a future one can
 * be cancelled.</p>
 */
@Service
@Transactional(readOnly = true)
public class StatutoryService {

    /** The one advisory-lock key every statutory write takes: the ASCII bytes of "STATUTOR". */
    static final long WRITE_LOCK_KEY = 0x5354415455544F52L;

    /** The impact preview's default sample base: the ₹10,000 a month the plan's examples use. */
    static final BigDecimal DEFAULT_SAMPLE_BASE = new BigDecimal("10000.00");

    private static final Pattern CODE_FORMAT = Pattern.compile("^[A-Z][A-Z0-9_]*$");
    private static final int CODE_MAX = 30;
    private static final int NAME_MAX = 100;

    private final StatutoryCategoryRepository categories;
    private final StatutoryCategoryVersionRepository versions;
    private final StatutoryComponentRepository components;
    private final StatutoryComponentRateRepository rates;
    private final AdminActorLookupService adminActorLookup;
    private final Clock clock;

    public StatutoryService(StatutoryCategoryRepository categories, StatutoryCategoryVersionRepository versions,
                            StatutoryComponentRepository components, StatutoryComponentRateRepository rates,
                            AdminActorLookupService adminActorLookup, Clock clock) {
        this.categories = categories;
        this.versions = versions;
        this.components = components;
        this.rates = rates;
        this.adminActorLookup = adminActorLookup;
        this.clock = clock;
    }

    // ================================================================================================== reads

    /** Every category with the version in force on {@code asOf} (default: today) and the changes scheduled after it. */
    public List<StatutoryCategoryView> listCategories(LocalDate asOf) {
        LocalDate date = asOf != null ? asOf : today();
        List<StatutoryCategory> all = categories.findAllByOrderByDisplayOrderAscNameAsc();
        Map<UUID, List<StatutoryCategoryVersion>> live = liveVersionsByCategory();

        Map<UUID, StatutoryCategoryVersion> inForce = new HashMap<>();
        Map<UUID, List<StatutoryCategoryVersion>> upcoming = new HashMap<>();
        List<StatutoryCategoryVersion> shown = new ArrayList<>();
        for (StatutoryCategory category : all) {
            List<StatutoryCategoryVersion> list = live.getOrDefault(category.getId(), List.of());
            StatutoryCategoryVersion current = inForceOn(list, date);
            if (current != null) {
                inForce.put(category.getId(), current);
                shown.add(current);
            }
            List<StatutoryCategoryVersion> later = list.stream().filter(v -> v.getEffectiveFrom().isAfter(date)).toList();
            upcoming.put(category.getId(), later);
            shown.addAll(later);
        }

        Map<UUID, StatutoryVersionView> viewsById = viewsById(shown);
        return all.stream().map(category -> {
            StatutoryCategoryVersion current = inForce.get(category.getId());
            return new StatutoryCategoryView(category.getId(), category.getCode(), category.getName(),
                    category.getDisplayOrder(), current == null ? null : viewsById.get(current.getId()),
                    upcoming.get(category.getId()).stream().map(v -> viewsById.get(v.getId())).toList());
        }).toList();
    }

    /** One category's full history, newest first, cancelled changes included. */
    public List<StatutoryVersionView> history(UUID categoryId) {
        requireCategory(categoryId);
        List<StatutoryCategoryVersion> all = versions.findByStatutoryCategoryIdOrderByEffectiveFromDescCreatedAtDesc(categoryId);
        return List.copyOf(viewsById(all).values());
    }

    /**
     * The impact preview of a change (plan §4.2): runs the same checks as the save (a problem gives 422), then lists
     * what changes and works out each row on a sample monthly base. Saves nothing.
     */
    public StatutoryPreviewView preview(UUID categoryId, StatutoryProposal proposal, BigDecimal sampleMonthlyBase) {
        BigDecimal base = sampleMonthlyBase != null ? sampleMonthlyBase : DEFAULT_SAMPLE_BASE;
        if (base.signum() <= 0) {
            throw new ValidationException("sampleMonthlyBase must be above 0.");
        }
        StatutoryCategory category = requireCategory(categoryId);
        Evaluation evaluation = evaluate(category, requireProposal(proposal));
        throwIfProblems(evaluation.result().problems());
        return new StatutoryPreviewView(
                StatutoryChangeDescriber.describe(evaluation.previous(), proposal.snapshot()),
                evaluation.warnings(),
                StatutorySample.compute(evaluation.previous(), proposal.snapshot(), base));
    }

    // ================================================================================================== writes

    /** A new category with its first version and rows. It starts OFF in every Pay Structure (step 1b). */
    @Transactional
    public StatutoryChangeResult createCategory(CreateStatutoryCategoryCommand command) {
        StatutoryProposal proposal = requireProposal(command.firstVersion());
        categories.acquireWriteLock(WRITE_LOCK_KEY);
        String code = command.code() == null ? "" : command.code().trim();
        String name = command.name() == null ? "" : command.name().trim();
        List<StatutoryCategory> all = categories.findAll();

        List<StatutoryRules.Problem> problems = new ArrayList<>();
        if (code.length() > CODE_MAX || !CODE_FORMAT.matcher(code).matches()) {
            problems.add(new StatutoryRules.Problem("code", "The code must be up to " + CODE_MAX + " characters: capital "
                    + "letters, digits and _, starting with a letter (e.g. LWF)."));
        } else {
            all.stream().filter(c -> c.getCode().equals(code)).findFirst().ifPresent(c -> problems.add(
                    new StatutoryRules.Problem("code", "The code " + code + " is already used by " + c.getName() + ".")));
        }
        if (name.isEmpty() || name.length() > NAME_MAX) {
            problems.add(new StatutoryRules.Problem("name", "The category needs a name of up to " + NAME_MAX + " characters."));
        } else {
            String key = normalizeName(name);
            all.stream().filter(c -> normalizeName(c.getName()).equals(key)).findFirst().ifPresent(c -> problems.add(
                    new StatutoryRules.Problem("name", "A category called \"" + c.getName()
                            + "\" already exists (names ignore case and spaces).")));
        }

        StatutoryRules.Context context = new StatutoryRules.Context(today(), true, Set.of(), List.of(), List.of(),
                otherCategoryRowNames(null, proposal.effectiveFrom(), liveVersionsByCategory(), all));
        StatutoryRules.Result result = StatutoryRules.check(proposal, context);
        problems.addAll(result.problems());
        throwIfProblems(problems);

        int displayOrder = all.stream().mapToInt(StatutoryCategory::getDisplayOrder).max().orElse(0) + 1;
        StatutoryCategory category = categories.save(new StatutoryCategory(code, name, displayOrder));
        StatutoryCategoryVersion version = saveVersion(category.getId(), proposal, List.of());
        return changeResult(category, version, result.warnings());
    }

    /** "Change from a date": a new version of the whole category (rules + every row). */
    @Transactional
    public StatutoryChangeResult changeFromDate(UUID categoryId, StatutoryProposal proposal) {
        requireProposal(proposal);
        categories.acquireWriteLock(WRITE_LOCK_KEY);
        StatutoryCategory category = requireCategory(categoryId);
        Evaluation evaluation = evaluate(category, proposal);
        throwIfProblems(evaluation.result().problems());
        StatutoryCategoryVersion version = saveVersion(categoryId, proposal, evaluation.existingComponents());
        return changeResult(category, version, evaluation.warnings());
    }

    /** Cancels a change whose date is still ahead. A version in force can only be replaced by a newer change. */
    @Transactional
    public StatutoryChangeResult cancelFutureVersion(UUID categoryId, UUID versionId) {
        categories.acquireWriteLock(WRITE_LOCK_KEY);
        StatutoryCategory category = requireCategory(categoryId);
        StatutoryCategoryVersion version = versions.findById(versionId)
                .filter(v -> v.getStatutoryCategoryId().equals(categoryId))
                .orElseThrow(() -> new ResourceNotFoundException("Statutory version not found"));
        if (!version.isLive()) {
            throw new BusinessRuleException("This change was already cancelled.");
        }
        if (!version.getEffectiveFrom().isAfter(today())) {
            throw new BusinessRuleException("This version is in force since " + date(version.getEffectiveFrom())
                    + ". A version in force can't be cancelled; replace it with a newer change instead.");
        }
        List<StatutoryCategoryVersion> live = liveVersionsByCategory().getOrDefault(categoryId, List.of());
        if (live.size() <= 1) {
            throw new BusinessRuleException("This is the category's only version, so it can't be cancelled.");
        }
        List<String> warnings = live.stream()
                .filter(v -> v.getEffectiveFrom().isAfter(version.getEffectiveFrom()))
                .map(v -> "The later change from " + date(v.getEffectiveFrom()) + " was made while this one was "
                        + "scheduled, so check that it still has the right numbers.")
                .toList();
        version.cancel();
        versions.save(version);
        return changeResult(category, version, warnings);
    }

    // ================================================================================================== helpers

    private record Evaluation(StatutoryRules.Result result, StatutorySnapshot previous, List<String> warnings,
                              List<StatutoryComponent> existingComponents) {
    }

    /** Collects everything the rule checker needs for a change to an existing category, then runs it. */
    private Evaluation evaluate(StatutoryCategory category, StatutoryProposal proposal) {
        UUID categoryId = category.getId();
        LocalDate effectiveFrom = proposal.effectiveFrom();
        Map<UUID, List<StatutoryCategoryVersion>> live = liveVersionsByCategory();
        List<StatutoryCategoryVersion> mine = live.getOrDefault(categoryId, List.of());

        // The version this change follows: the last live one that starts before the new date.
        StatutoryCategoryVersion previousVersion = effectiveFrom == null ? null : mine.stream()
                .filter(v -> v.getEffectiveFrom().isBefore(effectiveFrom))
                .reduce((first, second) -> second)
                .orElse(null);
        StatutorySnapshot previous = previousVersion == null ? null
                : snapshot(previousVersion, rates.findByStatutoryCategoryVersionIdIn(List.of(previousVersion.getId())));

        // The rows the change must list are those of the version it follows (a row that only starts in a later
        // version is not one of them). With no version before the date - a date the checker refuses anyway -
        // fall back to every row, so that date problem is the only one reported.
        List<StatutoryComponent> existing = components.findByStatutoryCategoryId(categoryId);
        Set<UUID> rowsToList = previous != null
                ? previous.rows().stream().map(StatutorySnapshot.Row::componentId).collect(Collectors.toSet())
                : existing.stream().map(StatutoryComponent::getId).collect(Collectors.toSet());
        StatutoryRules.Context context = new StatutoryRules.Context(
                today(),
                false,
                rowsToList,
                mine.stream().map(StatutoryCategoryVersion::getEffectiveFrom).toList(),
                previous == null ? List.of() : previous.rows(),
                otherCategoryRowNames(categoryId, effectiveFrom, live, categories.findAll()));
        StatutoryRules.Result result = StatutoryRules.check(proposal, context);

        List<String> warnings = new ArrayList<>(result.warnings());
        if (result.ok() && previous != null && StatutoryChangeDescriber.describe(previous, proposal.snapshot()).isEmpty()) {
            warnings.add("Nothing changes compared with the version in force before " + date(effectiveFrom) + ".");
        }
        return new Evaluation(result, previous, List.copyOf(warnings), existing);
    }

    /** Row names of every OTHER category's version in force on {@code date} or later: normalized name -> category name. */
    private Map<String, String> otherCategoryRowNames(UUID excludeCategoryId, LocalDate date,
                                                      Map<UUID, List<StatutoryCategoryVersion>> live,
                                                      List<StatutoryCategory> allCategories) {
        if (date == null) {
            return Map.of();
        }
        Map<UUID, String> categoryNames = allCategories.stream()
                .collect(Collectors.toMap(StatutoryCategory::getId, StatutoryCategory::getName));
        Map<UUID, UUID> versionToCategory = new HashMap<>();
        live.forEach((categoryId, list) -> {
            if (categoryId.equals(excludeCategoryId)) {
                return;
            }
            StatutoryCategoryVersion current = inForceOn(list, date);
            if (current != null) {
                versionToCategory.put(current.getId(), categoryId);
            }
            list.stream().filter(v -> v.getEffectiveFrom().isAfter(date))
                    .forEach(v -> versionToCategory.put(v.getId(), categoryId));
        });
        if (versionToCategory.isEmpty()) {
            return Map.of();
        }
        Map<String, String> names = new HashMap<>();
        for (StatutoryComponentRate rate : rates.findByStatutoryCategoryVersionIdIn(versionToCategory.keySet())) {
            UUID categoryId = versionToCategory.get(rate.getStatutoryCategoryVersionId());
            names.putIfAbsent(normalizeName(rate.getName()), categoryNames.get(categoryId));
        }
        return names;
    }

    /** Saves the version and its rows; a row without a component id gets a new identity at the end of the list. */
    private StatutoryCategoryVersion saveVersion(UUID categoryId, StatutoryProposal proposal,
                                                 List<StatutoryComponent> existingComponents) {
        StatutorySnapshot snapshot = proposal.snapshot();
        StatutoryCategoryVersion version = versions.save(new StatutoryCategoryVersion(categoryId, proposal.effectiveFrom(),
                snapshot.categoryActive(), snapshot.eligibilityRule(), scale2(snapshot.wageLimit()),
                snapshot.eligibilityPeriod(), snapshot.applyFiftyPercentRule(), proposal.lateNotice(),
                proposal.reason().trim()));

        int nextOrder = existingComponents.stream().mapToInt(StatutoryComponent::getDisplayOrder).max().orElse(0) + 1;
        List<StatutoryComponentRate> rows = new ArrayList<>();
        for (StatutorySnapshot.Row row : snapshot.rows()) {
            UUID componentId = row.componentId();
            if (componentId == null) {
                componentId = components.save(new StatutoryComponent(categoryId, nextOrder++)).getId();
            }
            rows.add(new StatutoryComponentRate(version.getId(), componentId, row.name().trim(), row.paidBy(),
                    row.reportField().trim(), row.active(), row.ratePercent().setScale(4, RoundingMode.HALF_UP),
                    scale2(row.wageCeiling()), row.stopAtAge(), row.moveToComponentId(), row.rounding()));
        }
        rates.saveAll(rows);
        return version;
    }

    private StatutoryChangeResult changeResult(StatutoryCategory category, StatutoryCategoryVersion version,
                                               List<String> warnings) {
        return new StatutoryChangeResult(category.getId(), category.getCode(), category.getName(),
                viewsById(List.of(version)).get(version.getId()), warnings);
    }

    /** Every live version, grouped by category, oldest first. One query: a few dozen rows at most. */
    private Map<UUID, List<StatutoryCategoryVersion>> liveVersionsByCategory() {
        Map<UUID, List<StatutoryCategoryVersion>> byCategory = new HashMap<>();
        versions.findByStatus(StatutoryVersionStatus.ACTIVE).stream()
                .sorted(Comparator.comparing(StatutoryCategoryVersion::getEffectiveFrom))
                .forEach(v -> byCategory.computeIfAbsent(v.getStatutoryCategoryId(), k -> new ArrayList<>()).add(v));
        return byCategory;
    }

    /** The version in force on a date: the last one (oldest-first list) starting on or before it. */
    private static StatutoryCategoryVersion inForceOn(List<StatutoryCategoryVersion> oldestFirst, LocalDate date) {
        StatutoryCategoryVersion current = null;
        for (StatutoryCategoryVersion version : oldestFirst) {
            if (version.getEffectiveFrom().isAfter(date)) {
                break;
            }
            current = version;
        }
        return current;
    }

    /**
     * Views of several versions, in the given order, in three batch queries whatever the count (rates, the rows'
     * display order, the admins' names) - no N+1.
     */
    private Map<UUID, StatutoryVersionView> viewsById(Collection<StatutoryCategoryVersion> shown) {
        if (shown.isEmpty()) {
            return Map.of();
        }
        List<StatutoryComponentRate> allRates = rates.findByStatutoryCategoryVersionIdIn(
                shown.stream().map(StatutoryCategoryVersion::getId).toList());
        Map<UUID, Integer> order = allRates.isEmpty() ? Map.of() : components.findByIdIn(
                        allRates.stream().map(StatutoryComponentRate::getStatutoryComponentId).collect(Collectors.toSet()))
                .stream().collect(Collectors.toMap(StatutoryComponent::getId, StatutoryComponent::getDisplayOrder));
        Map<UUID, List<StatutoryRowView>> rowsByVersion = new HashMap<>();
        allRates.stream().collect(Collectors.groupingBy(StatutoryComponentRate::getStatutoryCategoryVersionId))
                .forEach((versionId, list) -> rowsByVersion.put(versionId, rowViews(list, order)));

        Set<UUID> adminIds = ActorRefs.parseableAdminIds(shown.stream().map(StatutoryCategoryVersion::getCreatedBy).toList());
        Map<UUID, String> adminNames = adminIds.isEmpty() ? Map.of() : adminActorLookup.findNames(adminIds);

        Map<UUID, StatutoryVersionView> result = new LinkedHashMap<>();
        for (StatutoryCategoryVersion v : shown) {
            result.put(v.getId(), new StatutoryVersionView(v.getId(), v.getEffectiveFrom(), v.getStatus(),
                    v.isCategoryActive(), v.getEligibilityRule(), v.getWageLimit(), v.getEligibilityPeriod(),
                    v.isApplyFiftyPercentRule(), v.isLateNotice(), v.getReason(), v.getCreatedAt(),
                    ActorRefs.fromAuditString(v.getCreatedBy(), adminNames),
                    rowsByVersion.getOrDefault(v.getId(), List.of())));
        }
        return result;
    }

    /** One version's rows in display order, with the age rule's target named as it is in that same version. */
    private static List<StatutoryRowView> rowViews(List<StatutoryComponentRate> versionRates, Map<UUID, Integer> order) {
        Map<UUID, String> names = versionRates.stream().collect(
                Collectors.toMap(StatutoryComponentRate::getStatutoryComponentId, StatutoryComponentRate::getName));
        return versionRates.stream()
                .sorted(Comparator.comparingInt(r -> order.getOrDefault(r.getStatutoryComponentId(), Integer.MAX_VALUE)))
                .map(r -> new StatutoryRowView(r.getStatutoryComponentId(), r.getId(),
                        order.getOrDefault(r.getStatutoryComponentId(), 0), r.getName(), r.getPaidBy(),
                        r.getReportField(), r.isActive(), r.getRatePercent(), r.getWageCeiling(),
                        r.getStopAtAge(), r.getMoveToComponentId(),
                        r.getMoveToComponentId() == null ? null : names.get(r.getMoveToComponentId()),
                        r.getRounding()))
                .toList();
    }

    private static StatutorySnapshot snapshot(StatutoryCategoryVersion v, List<StatutoryComponentRate> rows) {
        return new StatutorySnapshot(v.isCategoryActive(), v.getEligibilityRule(), v.getWageLimit(),
                v.getEligibilityPeriod(), v.isApplyFiftyPercentRule(),
                rows.stream().map(r -> new StatutorySnapshot.Row(r.getStatutoryComponentId(), r.getName(), r.getPaidBy(),
                        r.getReportField(), r.isActive(), r.getRatePercent(), r.getWageCeiling(), r.getStopAtAge(),
                        r.getMoveToComponentId(), r.getRounding())).toList());
    }

    private StatutoryCategory requireCategory(UUID categoryId) {
        return categories.findById(categoryId)
                .orElseThrow(() -> new ResourceNotFoundException("Statutory category not found"));
    }

    private static StatutoryProposal requireProposal(StatutoryProposal proposal) {
        if (proposal == null || proposal.snapshot() == null) {
            throw new ValidationException("The change (date, rules and rows) is required.");
        }
        return proposal;
    }

    private static void throwIfProblems(List<StatutoryRules.Problem> problems) {
        if (problems.isEmpty()) {
            return;
        }
        String message = problems.size() == 1 ? problems.getFirst().message()
                : "The change has " + problems.size() + " problems. Fix them and try again.";
        throw new BusinessRuleException(message,
                problems.stream().map(p -> new ApiError.FieldError(p.field(), p.message())).toList());
    }

    private static BigDecimal scale2(BigDecimal value) {
        return value == null ? null : value.setScale(2, RoundingMode.HALF_UP);
    }

    private LocalDate today() {
        return LocalDate.now(clock);
    }
}
