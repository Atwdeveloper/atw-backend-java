package in.anytimework.atwbackend.masterdata.application;

import in.anytimework.atwbackend.masterdata.api.admin.dto.CreateMinimumWageRateRequest;
import in.anytimework.atwbackend.masterdata.api.admin.dto.MinimumWageRateFilterOptionsResponse;
import in.anytimework.atwbackend.masterdata.api.admin.dto.MinimumWageRateResponse;
import in.anytimework.atwbackend.masterdata.application.lookup.MinimumWageImpact;
import in.anytimework.atwbackend.masterdata.application.lookup.MinimumWageImpactPort;
import in.anytimework.atwbackend.masterdata.application.lookup.MinimumWageImpactRequest;
import in.anytimework.atwbackend.masterdata.application.lookup.MinimumWageRateChangedEvent;
import in.anytimework.atwbackend.masterdata.application.lookup.SkillCategorySummary;
import in.anytimework.atwbackend.masterdata.application.lookup.StateSummary;
import in.anytimework.atwbackend.masterdata.domain.MinimumWageRate;
import in.anytimework.atwbackend.masterdata.domain.MinimumWageRateRepository;
import in.anytimework.atwbackend.masterdata.domain.SkillCategory;
import in.anytimework.atwbackend.masterdata.domain.SkillCategoryRepository;
import in.anytimework.atwbackend.masterdata.domain.State;
import in.anytimework.atwbackend.masterdata.domain.StateRepository;
import in.anytimework.atwbackend.shared.api.BulkActionFailure;
import in.anytimework.atwbackend.shared.api.BulkActionResult;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ConflictException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import in.anytimework.atwbackend.shared.api.PageResponse;
import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import in.anytimework.atwbackend.shared.persistence.DistinctColumnValues;
import in.anytimework.atwbackend.shared.persistence.SortValidation;
import in.anytimework.atwbackend.shared.persistence.Specifications;
import in.anytimework.atwbackend.shared.security.PermissionChecker;
import jakarta.persistence.EntityManager;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Statutory minimum daily wage per (state, skill category), effective-dated. Deliberately has no
 * update/edit of an existing rate's value - a rate change is always a new version (see
 * {@link MinimumWageRate}'s Javadoc for why), and consequently no delete/bulk-delete either: this
 * table is an append-only statutory history, and deleting a row would defeat the exact
 * "reconstruct what rate legally applied on any past date" purpose it exists for.
 * {@code minimum_wage.delete} exists in the permission catalog (inherited from the legacy module
 * list) but is deliberately left unwired, same as {@code industry.delete} etc. elsewhere in this
 * module. {@code minimum_wage.edit} is likewise unused - there is no edit-the-value endpoint at all.
 * Authorization ({@code minimum_wage.view/create/toggle_status}) is enforced at the controller.
 *
 * <p><b>Dates (payroll redesign step 2d, plan §18 AS-34).</b> A new rate starts tomorrow or later (India date),
 * so the floor of a day already worked out never changes. A date that has already started is saved only as a late
 * government notice: a Super Admin (checked here, on top of the controller's {@code minimum_wage.create}), with a
 * reason. A late notice for a date that already has an ACTIVE rate replaces it: that row is switched off and the new
 * row names it ({@code replacesRateId}). Credits already made keep the minimum wage they were worked out with: nothing
 * is posted automatically, staff settle them by hand (owner decision, 26 Dec 2026). Only a rate that hasn't started
 * can be switched off, and a rate switched off stays off.</p>
 *
 * <p><b>Change notices.</b> Saving a rate publishes {@link MinimumWageRateChangedEvent} ({@code SAVED}) and switching
 * off a rate that hadn't started publishes it ({@code WITHDRAWN}), inside the same transaction; payroll emails the
 * affected companies' owners once it commits. The preview ({@link #preview}) runs the save's checks, saves nothing,
 * and asks payroll, through {@link MinimumWageImpactPort}, who the change touches.</p>
 */
@Service
public class MinimumWageRateService {

    /** Real, directly queryable scalar columns only - see {@link SortValidation}'s Javadoc for why (notably excludes the raw stateId/skillCategoryId UUIDs - already filterable via multiselect). */
    private static final Set<String> ALLOWED_SORT = Set.of("effectiveFrom", "minDailyRate", "status", "createdAt");

    /** Same as {@link #ALLOWED_SORT} minus "status" - every row {@link #listCurrent} returns is ACTIVE by construction, so sorting by it would be meaningless. */
    private static final Set<String> ALLOWED_SORT_CURRENT = Set.of("effectiveFrom", "minDailyRate", "createdAt");

    /** How the minimum wage texts write a date, e.g. {@code 1 Apr 2027} (masterdata may not use payroll's PayText). */
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);

    /** Why a rate that was switched off can't be switched back on. */
    static final String SWITCHED_OFF_STAYS_OFF = "A minimum wage that was switched off stays off. Create it again with a "
            + "future date, or a Super Admin saves a late government notice.";

    /** Why a rate that has started can't be switched off. */
    static final String STARTED_CANT_BE_SWITCHED_OFF = "A minimum wage that has already started can't be switched off: "
            + "it is history for the days it covered. To correct it, a Super Admin saves a late government notice for "
            + "the same date.";

    private final MinimumWageRateRepository rates;
    private final StateRepository states;
    private final SkillCategoryRepository skillCategories;
    private final EntityManager entityManager;
    private final PermissionChecker authz;
    private final ApplicationEventPublisher events;
    private final ObjectProvider<MinimumWageImpactPort> impactPort;
    private final Clock clock;

    MinimumWageRateService(MinimumWageRateRepository rates, StateRepository states,
                            SkillCategoryRepository skillCategories, EntityManager entityManager,
                            PermissionChecker authz, ApplicationEventPublisher events,
                            ObjectProvider<MinimumWageImpactPort> impactPort, Clock clock) {
        this.rates = rates;
        this.states = states;
        this.skillCategories = skillCategories;
        this.entityManager = entityManager;
        this.authz = authz;
        this.events = events;
        this.impactPort = impactPort;
        this.clock = clock;
    }

    /**
     * Paged, unlike every other list() in this module: minimum_wage_rate is the one reference table
     * here that isn't bounded by how many distinct real-world entities exist - it's append-only,
     * growing with every rate change over the years (immutable rows, a correction is always a new
     * version - see {@link MinimumWageRate}'s Javadoc), so an unbounded "return everything" response
     * would only get slower over time.
     */
    @Transactional(readOnly = true)
    public PageResponse<MinimumWageRateResponse> list(MinimumWageRateSearchCriteria criteria, Pageable pageable) {
        SortValidation.assertSortable(pageable, ALLOWED_SORT);
        List<Specification<MinimumWageRate>> predicates = new ArrayList<>();
        if (criteria.stateIds() != null && !criteria.stateIds().isEmpty()) {
            predicates.add(MinimumWageRateSpecifications.hasStateIds(criteria.stateIds()));
        }
        if (criteria.skillCategoryIds() != null && !criteria.skillCategoryIds().isEmpty()) {
            predicates.add(MinimumWageRateSpecifications.hasSkillCategoryIds(criteria.skillCategoryIds()));
        }
        if (criteria.statuses() != null && !criteria.statuses().isEmpty()) {
            predicates.add(MinimumWageRateSpecifications.hasStatuses(criteria.statuses()));
        }
        Page<MinimumWageRate> page = rates.findAll(Specifications.allOf(predicates), pageable);
        // Batched once for the whole page, not per row - see nameOf()/toDtos() history in this class.
        Map<UUID, String> stateNames = nameOf(states, page.getContent().stream().map(MinimumWageRate::getStateId).distinct().toList());
        Map<UUID, String> categoryNames = nameOf(skillCategories,
                page.getContent().stream().map(MinimumWageRate::getSkillCategoryId).distinct().toList());
        return PageResponse.from(page.map(r -> toDto(r, stateNames, categoryNames)));
    }

    /**
     * The main admin "Minimum Wage" screen's listing: exactly one row per (state, skill category)
     * pair - whichever version is currently in force as of {@code asOf} (defaults to today) - rather
     * than every historical version ({@link #list}, which is unchanged and now serves as the
     * per-pair drill-down/history view instead). Uses the IDENTICAL effective-rate rule as
     * {@link #resolveEffective} (latest ACTIVE row with {@code effectiveFrom <= asOf}), just resolved
     * for every pair at once via {@link MinimumWageRateRepository#findCurrentRateIds} instead of one
     * pair at a time - never a second, slightly different definition of "current". No {@code statuses}
     * filter here (every row is ACTIVE by construction) and {@code status} is not a sortable field
     * for the same reason - see {@link #ALLOWED_SORT_CURRENT}.
     */
    @Transactional(readOnly = true)
    public PageResponse<MinimumWageRateResponse> listCurrent(MinimumWageRateSearchCriteria criteria, LocalDate asOf, Pageable pageable) {
        SortValidation.assertSortable(pageable, ALLOWED_SORT_CURRENT);
        LocalDate effectiveAsOf = asOf != null ? asOf : LocalDate.now(clock);
        List<UUID> currentIds = rates.findCurrentRateIds(effectiveAsOf);
        if (currentIds.isEmpty()) {
            return PageResponse.from(Page.empty(pageable));
        }
        List<Specification<MinimumWageRate>> predicates = new ArrayList<>();
        predicates.add(MinimumWageRateSpecifications.hasIds(Set.copyOf(currentIds)));
        if (criteria.stateIds() != null && !criteria.stateIds().isEmpty()) {
            predicates.add(MinimumWageRateSpecifications.hasStateIds(criteria.stateIds()));
        }
        if (criteria.skillCategoryIds() != null && !criteria.skillCategoryIds().isEmpty()) {
            predicates.add(MinimumWageRateSpecifications.hasSkillCategoryIds(criteria.skillCategoryIds()));
        }
        Page<MinimumWageRate> page = rates.findAll(Specifications.allOf(predicates), pageable);
        Map<UUID, String> stateNames = nameOf(states, page.getContent().stream().map(MinimumWageRate::getStateId).distinct().toList());
        Map<UUID, String> categoryNames = nameOf(skillCategories,
                page.getContent().stream().map(MinimumWageRate::getSkillCategoryId).distinct().toList());
        return PageResponse.from(page.map(r -> toDto(r, stateNames, categoryNames)));
    }

    /**
     * Scoped filter-dropdown options for this listing - only the states/skill categories actually
     * referenced by at least one rate row today, not every masterdata state/skill-category. Every row
     * here is a real row (no soft-delete/satellite-table complication, unlike worker's equivalent), so
     * a plain distinct-values query needs no extra guard predicate.
     */
    @Transactional(readOnly = true)
    public MinimumWageRateFilterOptionsResponse filterOptions() {
        Set<UUID> stateIds = Set.copyOf(DistinctColumnValues.of(entityManager, MinimumWageRate.class, "stateId", UUID.class));
        Set<UUID> categoryIds = Set.copyOf(DistinctColumnValues.of(entityManager, MinimumWageRate.class, "skillCategoryId", UUID.class));
        List<StateSummary> resolvedStates = states.findAllById(stateIds).stream()
                .map(s -> new StateSummary(s.getId(), s.getName(), s.getCode()))
                .toList();
        List<SkillCategorySummary> resolvedCategories = skillCategories.findAllById(categoryIds).stream()
                .map(c -> new SkillCategorySummary(c.getId(), c.getName(), c.getCode()))
                .toList();
        return new MinimumWageRateFilterOptionsResponse(resolvedStates, resolvedCategories);
    }

    @Transactional(readOnly = true)
    public MinimumWageRateResponse get(UUID id) {
        MinimumWageRate rate = findOrThrow(id);
        return toDto(rate, nameOf(states, List.of(rate.getStateId())), nameOf(skillCategories, List.of(rate.getSkillCategoryId())));
    }

    /** Resolves the applicable version as of {@code asOf} (defaults to today if null). */
    @Transactional(readOnly = true)
    public MinimumWageRateResponse resolveEffective(UUID stateId, UUID skillCategoryId, LocalDate asOf) {
        LocalDate effectiveAsOf = asOf != null ? asOf : LocalDate.now(clock);
        MinimumWageRate rate = rates.findFirstByStateIdAndSkillCategoryIdAndStatusAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
                        stateId, skillCategoryId, ActiveStatus.ACTIVE, effectiveAsOf)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "No minimum wage rate configured for this state/skill-category as of " + effectiveAsOf));
        return toDto(rate, nameOf(states, List.of(stateId)), nameOf(skillCategories, List.of(skillCategoryId)));
    }

    /**
     * Saves a new rate: a future-dated one, or a late government notice (see this class's Javadoc), after the checks
     * of {@link #check}. A late notice that replaces the ACTIVE rate of its date switches that row off first. Publishes
     * {@link MinimumWageRateChangedEvent} ({@code SAVED}) in this transaction.
     *
     * @throws ValidationException     unknown state or skill category (400)
     * @throws AccessDeniedException   a late notice by someone who isn't a Super Admin (403)
     * @throws BusinessRuleException   a date the request's option doesn't allow, a late notice without a reason, or
     *                                 the rate already in force on that date (422)
     * @throws ConflictException       a future-dated rate on a date that already has an ACTIVE rate (409)
     */
    @Transactional
    public MinimumWageRateResponse create(CreateMinimumWageRateRequest request) {
        Plan plan = check(request);
        MinimumWageRate replaced = plan.replaced();
        if (replaced != null) {
            // Off first, and flushed: the partial unique index takes one ACTIVE row per date, and Hibernate would
            // otherwise insert the new row before it updates the old one.
            replaced.deactivate();
            rates.saveAndFlush(replaced);
        }
        MinimumWageRate rate = plan.lateNotice()
                ? MinimumWageRate.lateNotice(request.stateId(), request.skillCategoryId(), request.minDailyRate(),
                        request.effectiveFrom(), plan.reason(), replaced == null ? null : replaced.getId())
                : MinimumWageRate.scheduled(request.stateId(), request.skillCategoryId(), request.minDailyRate(),
                        request.effectiveFrom(), plan.reason());
        // Flushed, so a clash with a rate another admin saved for the same date at the same moment (the partial unique
        // index) fails here, as a 409, before the event is published.
        rate = rates.saveAndFlush(rate);
        events.publishEvent(new MinimumWageRateChangedEvent(rate.getId(), MinimumWageRateChangedEvent.Kind.SAVED));
        return toDto(rate, nameOf(states, List.of(rate.getStateId())), nameOf(skillCategories, List.of(rate.getSkillCategoryId())));
    }

    /**
     * The impact preview of {@link #create}: the same checks in the same order (a late notice by someone who isn't a
     * Super Admin is refused here too), what changes in words, the warnings, and who the change touches (from
     * payroll's {@link MinimumWageImpactPort}; none when no implementation is present). Saves nothing.
     */
    @Transactional(readOnly = true)
    public MinimumWageRatePreviewView preview(CreateMinimumWageRateRequest request) {
        Plan plan = check(request);
        UUID stateId = request.stateId();
        UUID skillCategoryId = request.skillCategoryId();
        LocalDate effectiveFrom = request.effectiveFrom();
        BigDecimal rateAfter = request.minDailyRate();
        String stateName = states.findById(stateId).map(State::getName).orElse(null);
        String categoryName = skillCategories.findById(skillCategoryId).map(SkillCategory::getName).orElse(null);

        List<String> changes = List.of("Minimum wage, " + stateName + " · " + categoryName + ": "
                + (plan.rateBefore() == null ? "none" : inr(plan.rateBefore())) + " → " + inr(rateAfter)
                + " a day, from " + date(effectiveFrom) + ".");

        List<String> warnings = new ArrayList<>();
        if (plan.lateNotice()) {
            warnings.add("This is a late government notice: the new rate counts from " + date(effectiveFrom) + ", a "
                    + "date that has already started. Credits already made from that date keep the old minimum wage; "
                    + "nothing is posted automatically, so staff settle them by hand.");
        }
        if (plan.replaced() != null) {
            warnings.add("It replaces the rate of " + inr(plan.replaced().getMinDailyRate()) + " a day saved for the "
                    + "same date.");
        }
        rates.findFirstByStateIdAndSkillCategoryIdAndStatusAndEffectiveFromGreaterThanOrderByEffectiveFromAsc(
                        stateId, skillCategoryId, ActiveStatus.ACTIVE, effectiveFrom)
                .ifPresent(later -> warnings.add(laterRateWarning(later, rateAfter)));

        MinimumWageImpactPort port = impactPort.getIfAvailable();
        MinimumWageImpact impact = port == null ? null : port.impact(new MinimumWageImpactRequest(stateId,
                skillCategoryId, effectiveFrom, plan.lateNotice(), plan.rateBefore(), rateAfter));

        return new MinimumWageRatePreviewView(stateId, stateName, skillCategoryId, categoryName, effectiveFrom,
                plan.lateNotice(), plan.rateBefore(), rateAfter, plan.replaced() == null ? null : plan.replaced().getId(),
                changes, warnings, impact);
    }

    /**
     * The preview's warning about the next later ACTIVE rate of the pair. When it is the same amount as the new rate,
     * it would change nothing on its date (the new rate is already in force then), so the warning says so and suggests
     * switching it off; otherwise the new rate counts only until the day before it.
     */
    private static String laterRateWarning(MinimumWageRate later, BigDecimal rateAfter) {
        String starts = "A later rate already starts on " + date(later.getEffectiveFrom());
        if (later.getMinDailyRate().compareTo(rateAfter) == 0) {
            return starts + " and is also " + inr(later.getMinDailyRate()) + " a day, so it would change nothing then: "
                    + "switch it off if it is no longer needed.";
        }
        return starts + ": this one counts only until the day before.";
    }

    /**
     * Sets a rate's status. Switching off is allowed only for a rate that hasn't started (it publishes
     * {@link MinimumWageRateChangedEvent} {@code WITHDRAWN} in this transaction); switching back on is never allowed.
     * Asking for the status a rate already has changes nothing.
     *
     * @throws BusinessRuleException switching on a rate that was switched off, or switching off a rate that has
     *                               started (422)
     */
    @Transactional
    public MinimumWageRateResponse updateStatus(UUID id, ActiveStatus status) {
        MinimumWageRate rate = findOrThrow(id);
        if (applyStatus(rate, status, LocalDate.now(clock))) {
            rate = rates.save(rate);
            events.publishEvent(new MinimumWageRateChangedEvent(rate.getId(), MinimumWageRateChangedEvent.Kind.WITHDRAWN));
        }
        return toDto(rate, nameOf(states, List.of(rate.getStateId())), nameOf(skillCategories, List.of(rate.getSkillCategoryId())));
    }

    /**
     * Bulk version of the single status change above - e.g. withdrawing several future rates at once, with the same
     * rules per id. A refused id is reported with the refusal text and an unknown id as "Not found"; the others still
     * change. No bulk-delete counterpart: this entity never has a delete endpoint at all (see this class's Javadoc), so
     * there is deliberately nothing to add here beyond status.
     */
    @Transactional
    public BulkActionResult bulkUpdateStatus(Set<UUID> ids, ActiveStatus status) {
        LocalDate today = LocalDate.now(clock);
        List<BulkActionFailure> failures = new ArrayList<>();
        int successCount = 0;
        for (UUID id : ids) {
            Optional<MinimumWageRate> found = rates.findById(id);
            if (found.isEmpty()) {
                failures.add(new BulkActionFailure(id, "Not found"));
                continue;
            }
            MinimumWageRate rate = found.get();
            try {
                if (applyStatus(rate, status, today)) {
                    rates.save(rate);
                    events.publishEvent(new MinimumWageRateChangedEvent(rate.getId(), MinimumWageRateChangedEvent.Kind.WITHDRAWN));
                }
                successCount++;
            } catch (BusinessRuleException e) {
                failures.add(new BulkActionFailure(id, e.getMessage()));
            }
        }
        return new BulkActionResult(successCount, failures);
    }

    /**
     * The checks of {@link #create} and {@link #preview}, in this order: the state and skill category exist; a late
     * notice is asked by a Super Admin, for today or earlier, with a reason; any other rate starts tomorrow or later;
     * a future-dated rate doesn't collide with the ACTIVE rate of its date (a late notice replaces that one instead);
     * the new rate differs from the one in force on its date. Changes nothing.
     */
    private Plan check(CreateMinimumWageRateRequest request) {
        UUID stateId = request.stateId();
        UUID skillCategoryId = request.skillCategoryId();
        LocalDate effectiveFrom = request.effectiveFrom();
        if (!states.existsById(stateId)) {
            throw new ValidationException("Unknown state.");
        }
        if (!skillCategories.existsById(skillCategoryId)) {
            throw new ValidationException("Unknown skill category.");
        }
        boolean lateNotice = Boolean.TRUE.equals(request.lateNotice());
        String reason = request.reason() == null || request.reason().isBlank() ? null : request.reason().strip();
        LocalDate today = LocalDate.now(clock);
        if (lateNotice) {
            if (!authz.isSuperAdmin()) {
                throw new AccessDeniedException("Only a Super Admin can save a late government notice.");
            }
            if (effectiveFrom.isAfter(today)) {
                throw new BusinessRuleException("A late government notice starts today or earlier. For a future date, "
                        + "leave the late-notice option off.");
            }
            if (reason == null) {
                throw new BusinessRuleException("A late government notice needs a reason, for example the government "
                        + "notification's number and date.");
            }
        } else if (!effectiveFrom.isAfter(today)) {
            throw new BusinessRuleException("A minimum wage starts from tomorrow (" + date(today.plusDays(1)) + ") or "
                    + "later. A date that has already started is saved only as a late government notice (Super Admin, "
                    + "with a reason).");
        }

        Optional<MinimumWageRate> existing = rates.findByStateIdAndSkillCategoryIdAndEffectiveFromAndStatus(
                stateId, skillCategoryId, effectiveFrom, ActiveStatus.ACTIVE);
        if (!lateNotice && existing.isPresent()) {
            throw new ConflictException("An active rate for this state and skill category already starts on "
                    + date(effectiveFrom) + ". Switch it off first (only a rate that hasn't started can be switched off), "
                    + "then create the new one.");
        }
        MinimumWageRate replaced = lateNotice ? existing.orElse(null) : null;

        BigDecimal rateBefore = replaced != null
                ? replaced.getMinDailyRate()
                : rates.findFirstByStateIdAndSkillCategoryIdAndStatusAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
                                stateId, skillCategoryId, ActiveStatus.ACTIVE, effectiveFrom)
                        .map(MinimumWageRate::getMinDailyRate).orElse(null);
        if (rateBefore != null && rateBefore.compareTo(request.minDailyRate()) == 0) {
            throw new BusinessRuleException(inr(rateBefore) + " a day is already the minimum wage in force on "
                    + date(effectiveFrom) + ".");
        }
        return new Plan(lateNotice, reason, replaced, rateBefore);
    }

    /**
     * What {@link #check} found.
     *
     * @param lateNotice whether the request is a late government notice
     * @param reason     the trimmed reason, {@code null} when none or blank
     * @param replaced   the ACTIVE row of the same date a late notice replaces, or {@code null}
     * @param rateBefore the rate in force on the date until now (the replaced row's when there is one), or {@code null}
     */
    private record Plan(boolean lateNotice, String reason, MinimumWageRate replaced, BigDecimal rateBefore) {
    }

    /**
     * Applies {@code status} to {@code rate} under the step 2d rules. Returns {@code true} when the rate was switched
     * off now (the caller saves it and publishes the withdrawal), {@code false} when it already had that status.
     *
     * @throws BusinessRuleException switching on a rate that was switched off, or switching off a rate that has started
     */
    private static boolean applyStatus(MinimumWageRate rate, ActiveStatus status, LocalDate today) {
        if (status == ActiveStatus.ACTIVE) {
            if (rate.getStatus() == ActiveStatus.ACTIVE) {
                return false;
            }
            throw new BusinessRuleException(SWITCHED_OFF_STAYS_OFF);
        }
        if (rate.getStatus() == ActiveStatus.INACTIVE) {
            return false;
        }
        if (!rate.getEffectiveFrom().isAfter(today)) {
            throw new BusinessRuleException(STARTED_CANT_BE_SWITCHED_OFF);
        }
        rate.deactivate();
        return true;
    }

    private MinimumWageRate findOrThrow(UUID id) {
        return rates.findById(id).orElseThrow(() -> new ResourceNotFoundException("Minimum wage rate not found"));
    }

    private Map<UUID, String> nameOf(StateRepository repository, List<UUID> ids) {
        return repository.findAllById(ids).stream().collect(Collectors.toMap(State::getId, State::getName));
    }

    private Map<UUID, String> nameOf(SkillCategoryRepository repository, List<UUID> ids) {
        return repository.findAllById(ids).stream().collect(Collectors.toMap(SkillCategory::getId, SkillCategory::getName));
    }

    /** A date as the minimum wage texts write it, e.g. {@code 1 Apr 2027}. */
    private static String date(LocalDate date) {
        return DAY.format(date);
    }

    /** A rupee amount as the minimum wage texts write it, e.g. {@code ₹1,234.50} (2 decimals, rounded half up). */
    private static String inr(BigDecimal amount) {
        return String.format(Locale.ENGLISH, "₹%,.2f", amount.setScale(2, RoundingMode.HALF_UP));
    }

    private MinimumWageRateResponse toDto(MinimumWageRate rate, Map<UUID, String> stateNames, Map<UUID, String> categoryNames) {
        return new MinimumWageRateResponse(rate.getId(), rate.getStateId(), stateNames.get(rate.getStateId()),
                rate.getSkillCategoryId(), categoryNames.get(rate.getSkillCategoryId()),
                rate.getMinDailyRate(), rate.getEffectiveFrom(), rate.getStatus(),
                rate.isLateNotice(), rate.getReason(), rate.getReplacesRateId());
    }
}
