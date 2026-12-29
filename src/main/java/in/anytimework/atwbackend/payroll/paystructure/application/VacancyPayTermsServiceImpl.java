package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.identity.application.lookup.AdminActorLookupService;
import in.anytimework.atwbackend.payroll.application.lookup.NightShiftWindow;
import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayFacts;
import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayQuote;
import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayTermsService;
import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayValue;
import in.anytimework.atwbackend.payroll.engine.PayText;
import in.anytimework.atwbackend.payroll.engine.PayUnits;
import in.anytimework.atwbackend.payroll.paystructure.domain.CalculationMethod;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.PaySection;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructure;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureVersion;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureVersionRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.StartsAfter;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayComponentValue;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayComponentValueRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayStructure;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayStructureRepository;
import in.anytimework.atwbackend.payroll.settings.application.PayrollSettingReader;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
import in.anytimework.atwbackend.shared.api.ApiError;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.kernel.ActorRefs;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Vacancy pay terms (plan §4.5, §8.2 flow 4, §9.3, §10): the pay options of a type, the cost quote, the lock saved at
 * publish, the locked terms, attendance's overtime "starts after" hours, and the quotes a Super Admin's pay terms
 * change checks (step 2e: {@link #quoteChange}, {@link #quoteLockedAt}). It collects the inputs (the version in
 * force, the minimum wage, the designation's statutory switches, the settings and the law) and hands them to
 * {@link VacancyPayQuoter}, the pure part, which calls the engine.
 *
 * <p>Publish runs inside the vacancy module's transaction ({@code VacancyService.publish} holds the vacancy row lock),
 * so a vacancy is locked once; the unique index on one PUBLISH period per vacancy backs that up.</p>
 */
@Service
public class VacancyPayTermsServiceImpl implements VacancyPayTermsService {

    static final String NO_PAY_TERMS = "This vacancy has no pay terms: it is not published, or it doesn't exist.";

    /** The most vacancy ids one IN list of the batch "starts after" read carries. */
    static final int IN_LIST_CHUNK = 500;

    private final PayStructureRepository structures;
    private final PayStructureVersionRepository versions;
    private final PayStructureLoader loader;
    private final PayStructureSettingsReader settings;
    private final PayrollSettingReader settingReader;
    private final PayRulesReader payRules;
    private final VacancyPayStructureRepository periods;
    private final VacancyPayComponentValueRepository periodValues;
    private final AdminActorLookupService adminActors;
    private final ObjectMapper objectMapper;

    public VacancyPayTermsServiceImpl(PayStructureRepository structures, PayStructureVersionRepository versions,
                                      PayStructureLoader loader, PayStructureSettingsReader settings,
                                      PayrollSettingReader settingReader, PayRulesReader payRules,
                                      VacancyPayStructureRepository periods,
                                      VacancyPayComponentValueRepository periodValues,
                                      AdminActorLookupService adminActors, ObjectMapper objectMapper) {
        this.structures = structures;
        this.versions = versions;
        this.loader = loader;
        this.settings = settings;
        this.settingReader = settingReader;
        this.payRules = payRules;
        this.periods = periods;
        this.periodValues = periodValues;
        this.adminActors = adminActors;
        this.objectMapper = objectMapper;
    }

    // =================================================================================================================
    // Pay options (admin API)
    // =================================================================================================================

    /** The pay part of the vacancy form for {@code type}, from the version in force today. */
    @Transactional(readOnly = true)
    public VacancyPayOptionsView payOptions(PayStructureType type) {
        Objects.requireNonNull(type, "type");
        LocalDate today = loader.today();
        PayStructureVersion version = versionInForce(type, today);
        PayStructureSpec spec = loader.loadSpec(version.getId(), type);
        LegalLimits limits = settings.legalLimits(today);
        List<VacancyPayOptionsView.Option> options = new ArrayList<>();
        for (ComponentSpec c : spec.calculationOrder()) {
            if (!c.active() || c.section() == PaySection.PAY_RATE_BREAKUP || c.value() == null) {
                continue;
            }
            StartsAfter s = c.kind() == ComponentKind.OVERTIME_PAY ? c.startsAfter() : null;
            options.add(new VacancyPayOptionsView.Option(c.componentId(), c.kind(), c.section(), c.name(), c.method(),
                    PayUnits.unitLabel(c.kind(), c.paidWhen(), c.method(), type),
                    c.section() == PaySection.EXTRA_PAY ? PayUnits.eventOf(c).label() : null,
                    VacancyPayQuoter.baseText(c, spec), c.value(), c.companyMin(), c.companyMax(),
                    VacancyPayQuoter.valueEditable(c) && c.kind() != ComponentKind.FESTIVAL_PAY,
                    s == null ? null : new VacancyPayOptionsView.StartsAfterOption(s.defaultHours(), s.minHours(),
                            s.maxHours(), s.minHours() < s.maxHours()),
                    legalMinimum(c, type, limits),
                    c.kind() == ComponentKind.FESTIVAL_PAY ? VacancyPayQuoter.festivalPayNote(c) : null));
        }
        return new VacancyPayOptionsView(type, version.getId(), version.getVersionNo(), version.getEffectiveFrom(),
                VacancyPayQuoter.overtimeOffered(spec), options);
    }

    private static BigDecimal legalMinimum(ComponentSpec c, PayStructureType type, LegalLimits limits) {
        return switch (c.kind()) {
            case STATUTORY_BONUS -> limits.bonusMinPercent();
            case EARNED_LEAVE -> type == PayStructureType.SALARY && c.method() == CalculationMethod.DAYS_OF_PAY
                    ? limits.earnedLeaveMinDays() : null;
            case OVERTIME_PAY -> limits.overtimeMinMultiplier();
            default -> null;
        };
    }

    // =================================================================================================================
    // VacancyPayTermsService (vacancy → payroll)
    // =================================================================================================================

    @Override
    @Transactional(readOnly = true)
    public void checkDraftPayTerms(PayStructureType vacancyType, List<VacancyPayValue> payValues,
                                   boolean overtimeAllowed) {
        Objects.requireNonNull(vacancyType, "vacancyType");
        List<VacancyPayValue> values = payValues == null ? List.of() : payValues;
        if (values.isEmpty() && !overtimeAllowed) {
            return;
        }
        PayStructureVersion version = versionInForce(vacancyType, loader.today());
        PayStructureSpec spec = loader.loadSpec(version.getId(), vacancyType);
        List<ApiError.FieldError> problems = new ArrayList<>(VacancyPayQuoter.valueProblems(spec, values));
        if (overtimeAllowed && !VacancyPayQuoter.overtimeOffered(spec)) {
            problems.add(new ApiError.FieldError("overtimeAllowed", VacancyPayQuoter.overtimeNotOffered(vacancyType)));
        }
        refuse(problems);
    }

    @Override
    @Transactional(readOnly = true)
    public VacancyPayQuote preview(VacancyPayFacts facts) {
        Objects.requireNonNull(facts, "facts");
        LocalDate today = loader.today();
        PayStructureVersion version = versionInForce(facts.vacancyType(), today);
        PayStructureSpec spec = loader.loadSpec(version.getId(), facts.vacancyType());
        refuse(VacancyPayQuoter.valueProblems(spec, facts.payValues()));
        return quote(version, spec, facts, VacancyPayQuoter.valuesInForce(spec, facts.payValues()), today, null);
    }

    @Override
    @Transactional(readOnly = true)
    public VacancyPayQuote previewLocked(UUID vacancyId, VacancyPayFacts facts) {
        Objects.requireNonNull(vacancyId, "vacancyId");
        Objects.requireNonNull(facts, "facts");
        return quoteLocked(vacancyId, facts, loader.today(), null);
    }

    /**
     * {@link #previewLocked} on {@code asOf}, with {@code minimumDailyWage} in place of the minimum wage in force then
     * (payroll redesign step 2d, owner decision Q4 of 26 Dec 2026): the vacancy's locked version and values in force
     * on {@code asOf}, with the law and settings of {@code asOf}. The minimum wage change preview quotes each affected
     * vacancy with the old and with the new rate and compares the two. Payroll's own: it is not on
     * {@link VacancyPayTermsService}, so no other module can call it.
     *
     * <p>A refusal is the same {@link BusinessRuleException} as every quote's (no pay terms on {@code asOf}, a setting
     * with no value then, …), and it leaves the caller's transaction usable ({@code noRollbackFor}): the preview quotes
     * many vacancies in one read-only transaction and counts a refused one as not quoted, while an exception crossing a
     * {@code @Transactional} proxy otherwise marks the caller's whole transaction rollback-only, so catching it still
     * ends in a 500 at commit (the bug fixed in commit 0309b4b).</p>
     *
     * @param asOf             the quote's date: the locked terms, law and settings in force then
     * @param minimumDailyWage the minimum daily wage to quote with, used instead of the one in force on {@code asOf}
     */
    @Transactional(readOnly = true, noRollbackFor = BusinessRuleException.class)
    public VacancyPayQuote quoteLockedOn(UUID vacancyId, VacancyPayFacts facts, LocalDate asOf,
                                         BigDecimal minimumDailyWage) {
        Objects.requireNonNull(vacancyId, "vacancyId");
        Objects.requireNonNull(facts, "facts");
        Objects.requireNonNull(asOf, "asOf");
        Objects.requireNonNull(minimumDailyWage, "minimumDailyWage");
        return quoteLocked(vacancyId, facts, asOf, minimumDailyWage);
    }

    @Override
    @Transactional
    public VacancyPayQuote lockAtPublish(UUID vacancyId, VacancyPayFacts facts, UUID adminId) {
        Objects.requireNonNull(vacancyId, "vacancyId");
        if (periods.existsByVacancyId(vacancyId)) {
            throw new BusinessRuleException("This vacancy's pay terms are already locked.");
        }
        VacancyPayQuote quote = preview(facts);
        if (!quote.blocks().isEmpty()) {
            List<ApiError.FieldError> errors = quote.blocks().stream()
                    .map(text -> new ApiError.FieldError(null, text)).toList();
            throw new BusinessRuleException(errors.size() == 1 ? errors.get(0).message()
                    : "The vacancy can't be published yet: " + errors.size() + " problems. Fix them and try again.",
                    errors);
        }
        VacancyPayStructure period = periods.save(VacancyPayStructure.published(vacancyId,
                quote.payStructureVersionId(), quote.asOf(), adminId, objectMapper.writeValueAsString(quote)));
        periodValues.saveAll(quote.valuesUsed().stream()
                .map(v -> new VacancyPayComponentValue(period.getId(), v.componentId(), v.value(), v.startsAfterHours()))
                .toList());
        return quote;
    }

    @Override
    @Transactional(readOnly = true)
    public OptionalInt overtimeStartsAfterHours(UUID vacancyId, LocalDate date) {
        Objects.requireNonNull(vacancyId, "vacancyId");
        Objects.requireNonNull(date, "date");
        // Only Overtime Pay's row carries "starts after" hours, and only active components are locked.
        return periods.findFirstByVacancyIdAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(vacancyId, date)
                .flatMap(p -> periodValues.findByVacancyPayStructureId(p.getId()).stream()
                        .map(VacancyPayComponentValue::getStartsAfterHours).filter(Objects::nonNull).findFirst())
                .map(OptionalInt::of).orElseGet(OptionalInt::empty);
    }

    @Override
    public Map<UUID, Integer> overtimeStartsAfterHours(Collection<UUID> vacancyIds, LocalDate date) {
        Objects.requireNonNull(vacancyIds, "vacancyIds");
        Objects.requireNonNull(date, "date");
        List<UUID> ids = vacancyIds.stream().distinct().toList();
        Map<UUID, Integer> hours = new HashMap<>();
        for (int from = 0; from < ids.size(); from += IN_LIST_CHUNK) {
            List<UUID> chunk = ids.subList(from, Math.min(from + IN_LIST_CHUNK, ids.size()));
            // Oldest first: the latest period starting on or before the date wins; a vacancy whose terms all start
            // after it keeps its first period.
            Map<UUID, UUID> periodIdByVacancy = new HashMap<>();
            Map<UUID, UUID> vacancyByPeriodId = new HashMap<>();
            for (VacancyPayStructure period : periods.findByVacancyIdInOrderByEffectiveFromAsc(chunk)) {
                if (!periodIdByVacancy.containsKey(period.getVacancyId()) || !period.getEffectiveFrom().isAfter(date)) {
                    periodIdByVacancy.put(period.getVacancyId(), period.getId());
                }
            }
            periodIdByVacancy.forEach((vacancyId, periodId) -> vacancyByPeriodId.put(periodId, vacancyId));
            if (vacancyByPeriodId.isEmpty()) {
                continue;
            }
            // Only Overtime Pay's row carries "starts after" hours.
            for (VacancyPayComponentValue value : periodValues.findByVacancyPayStructureIdIn(vacancyByPeriodId.keySet())) {
                if (value.getStartsAfterHours() != null) {
                    hours.put(vacancyByPeriodId.get(value.getVacancyPayStructureId()), value.getStartsAfterHours());
                }
            }
        }
        return hours;
    }

    @Override
    public long paidMinutesPerShift(LocalTime shiftStartTime, LocalTime shiftEndTime, int lunchDurationMinutes,
                                    boolean lunchPaid) {
        Objects.requireNonNull(shiftStartTime, "shiftStartTime");
        Objects.requireNonNull(shiftEndTime, "shiftEndTime");
        return VacancyPayQuoter.paidMinutes(shiftStartTime, shiftEndTime, lunchDurationMinutes, lunchPaid);
    }

    // =================================================================================================================
    // Pay terms changes (step 2e: the Super Admin's move and lock break)
    // =================================================================================================================

    /**
     * Step 2e: the quote of {@code facts} on {@code on} with the Pay Structure version {@code versionId} and the
     * company's values {@code picks} (a move's carried values, or the values a lock break sets), with the law,
     * settings and minimum wage in force on {@code on}: what the vacancy would cost, and whether it would pass, if
     * these terms paid from that day. The move and the lock break check new terms with it before saving them, and the
     * new period saves this quote. Payroll's own: it is not on {@link VacancyPayTermsService}, so no other module can
     * call it.
     *
     * <p>Blocks (a legal limit, overtime allowed with no Overtime Pay, the minimum wage, …) come back in the quote's
     * {@code blocks}, never thrown: the caller decides which of them refuse the change (plan §18 AW-2). A 422 comes
     * only when the picks break the version's limits, the facts can't be quoted (a shift with no paid hours, …) or
     * setup is missing on {@code on} (a setting with no value then, no minimum wage for the address, …), and a 404
     * when the version doesn't exist.</p>
     *
     * <p>A refusal leaves the caller's transaction usable ({@code noRollbackFor}), for the same reason as
     * {@link #quoteLockedOn}: the change's preview and save quote many vacancies in one transaction and list a refused
     * one as skipped, while an exception crossing a {@code @Transactional} proxy otherwise marks the caller's whole
     * transaction rollback-only, so catching it still ends in a 500 at commit (the bug fixed in commit 0309b4b).</p>
     *
     * @param versionId the version to quote with; {@code facts.vacancyType()} must be its Pay Structure's type (the
     *                  change only moves a vacancy within its own Pay Structure)
     * @param picks     the company's values on that version; a component left out takes the version's default, and
     *                  {@code null} means none
     * @param on        the quote's date: the change's first day
     */
    @Transactional(readOnly = true, noRollbackFor = BusinessRuleException.class)
    public VacancyPayQuote quoteChange(UUID versionId, VacancyPayFacts facts, List<VacancyPayValue> picks,
                                       LocalDate on) {
        Objects.requireNonNull(versionId, "versionId");
        Objects.requireNonNull(facts, "facts");
        Objects.requireNonNull(on, "on");
        PayStructureVersion version = versions.findById(versionId)
                .orElseThrow(() -> new ResourceNotFoundException("No Pay Structure version " + versionId + "."));
        PayStructureSpec spec = loader.loadSpec(version.getId(), facts.vacancyType());
        List<VacancyPayValue> values = picks == null ? List.of() : picks;
        refuse(VacancyPayQuoter.valueProblems(spec, values));
        return quote(version, spec, facts, VacancyPayQuoter.valuesInForce(spec, values), on, null);
    }

    /**
     * Step 2e: a published vacancy's quote on {@code on}, with its locked version and values in force then (the
     * latest period starting on or before {@code on}) and the minimum wage in force then: what its current terms would
     * cost, and whether they would pass, on a change's first day. The move and the lock break set it beside
     * {@link #quoteChange}'s quote of the new terms: a minimum-wage failure refuses a change only when the change
     * causes it, that is when the current terms pass on that day (plan §18 AW-2), and the preview's money is the
     * difference between the two. Payroll's own, like {@link #quoteChange}.
     *
     * <p>422 when the vacancy has no pay terms on {@code on}, its facts can't be quoted or setup is missing then. A
     * refusal leaves the caller's transaction usable ({@code noRollbackFor}), for the reason given on
     * {@link #quoteChange}.</p>
     *
     * @param on the quote's date: the locked terms, law, settings and minimum wage in force then
     */
    @Transactional(readOnly = true, noRollbackFor = BusinessRuleException.class)
    public VacancyPayQuote quoteLockedAt(UUID vacancyId, VacancyPayFacts facts, LocalDate on) {
        Objects.requireNonNull(vacancyId, "vacancyId");
        Objects.requireNonNull(facts, "facts");
        Objects.requireNonNull(on, "on");
        return quoteLocked(vacancyId, facts, on, null);
    }

    // =================================================================================================================
    // Locked terms (admin API)
    // =================================================================================================================

    /**
     * Every period of a vacancy's pay terms, oldest first; 404 when it has none. Each period says when it ends (the
     * day before the next one starts) and where it stands today in IST (ended, in force or scheduled), and names the
     * step 2e change that added it; each value carries its version's limits and whether a lock break may change it.
     */
    @Transactional(readOnly = true)
    public VacancyPayTermsView payTerms(UUID vacancyId) {
        Objects.requireNonNull(vacancyId, "vacancyId");
        List<VacancyPayStructure> found = periods.findByVacancyIdOrderByEffectiveFromAsc(vacancyId);
        if (found.isEmpty()) {
            throw new ResourceNotFoundException(NO_PAY_TERMS);
        }
        Map<UUID, List<VacancyPayComponentValue>> valuesByPeriod = periodValues
                .findByVacancyPayStructureIdIn(found.stream().map(VacancyPayStructure::getId).toList()).stream()
                .collect(Collectors.groupingBy(VacancyPayComponentValue::getVacancyPayStructureId));
        Map<UUID, String> adminNames = adminActors.findNames(found.stream().map(VacancyPayStructure::getChangedByAdminId)
                .filter(Objects::nonNull).collect(Collectors.toSet()));
        Map<UUID, PayStructureVersion> versionsById = new HashMap<>();
        versions.findAllById(found.stream().map(VacancyPayStructure::getPayStructureVersionId).collect(Collectors.toSet()))
                .forEach(v -> versionsById.put(v.getId(), v));
        Map<UUID, PayStructureType> typeByStructure = new HashMap<>();
        Map<UUID, PayStructureSpec> specByVersion = new HashMap<>();
        LocalDate today = loader.today();

        List<VacancyPayTermsView.Period> out = new ArrayList<>();
        for (int i = 0; i < found.size(); i++) {
            VacancyPayStructure p = found.get(i);
            // Oldest first, one period per start date (uq_vacancy_pay_structure_vacancy_from): the next one ends it.
            LocalDate nextStart = i + 1 < found.size() ? found.get(i + 1).getEffectiveFrom() : null;
            PayStructureVersion version = versionsById.get(p.getPayStructureVersionId());
            PayStructureSpec spec = null;
            if (version != null) {
                PayStructureType type = typeByStructure.computeIfAbsent(version.getPayStructureId(),
                        id -> structures.findById(id).map(PayStructure::getVacancyType).orElse(null));
                if (type != null) {
                    spec = specByVersion.computeIfAbsent(version.getId(), id -> loader.loadSpec(id, type));
                }
            }
            PayStructureSpec versionSpec = spec;
            List<VacancyPayTermsView.Value> values = valuesByPeriod.getOrDefault(p.getId(), List.of()).stream()
                    .map(v -> value(v, versionSpec)).toList();
            out.add(new VacancyPayTermsView.Period(p.getId(), p.getEffectiveFrom(),
                    nextStart == null ? null : nextStart.minusDays(1), periodStatus(p.getEffectiveFrom(), nextStart,
                    today), p.getChangeKind(), p.getVacancyPayChangeId(), p.getReason(),
                    ActorRefs.fromAdminId(p.getChangedByAdminId(), adminNames), p.getCreatedAt(),
                    p.getPayStructureVersionId(), version == null ? null : version.getVersionNo(), values,
                    objectMapper.readTree(p.getQuoteSnapshot())));
        }
        return new VacancyPayTermsView(vacancyId, out);
    }

    /**
     * Where a period starting on {@code start} stands on {@code today}: still to come; in force while no later period
     * has started ({@code nextStart} is the next period's start, {@code null} for the last period); else ended.
     */
    static VacancyPayTermsView.PeriodStatus periodStatus(LocalDate start, LocalDate nextStart, LocalDate today) {
        if (start.isAfter(today)) {
            return VacancyPayTermsView.PeriodStatus.SCHEDULED;
        }
        return nextStart == null || nextStart.isAfter(today) ? VacancyPayTermsView.PeriodStatus.IN_FORCE
                : VacancyPayTermsView.PeriodStatus.ENDED;
    }

    /**
     * One stored value with its version's name, unit and limits. {@code breakable} follows the lock break's own
     * rule (step 2e): a company choice of the version. Festival Pay never is one: each company festival sets its own
     * multiplier (step 2f, plan §18 AY-3).
     */
    private static VacancyPayTermsView.Value value(VacancyPayComponentValue v, PayStructureSpec spec) {
        Optional<ComponentSpec> found = spec == null ? Optional.empty() : spec.byId(v.getPayComponentId());
        if (found.isEmpty()) {
            return new VacancyPayTermsView.Value(v.getPayComponentId(), null, v.getValue(), null,
                    v.getStartsAfterHours(), null, null, null, null, false);
        }
        ComponentSpec c = found.get();
        StartsAfter s = c.kind() == ComponentKind.OVERTIME_PAY ? c.startsAfter() : null;
        return new VacancyPayTermsView.Value(v.getPayComponentId(), c.name(), v.getValue(),
                PayUnits.unitLabel(c.kind(), c.paidWhen(), c.method(), spec.type()), v.getStartsAfterHours(),
                c.companyMin(), c.companyMax(), s == null ? null : s.minHours(), s == null ? null : s.maxHours(),
                VacancyPayQuoter.companyChoice(c));
    }

    // =================================================================================================================
    // Collecting the inputs
    // =================================================================================================================

    private PayStructureVersion versionInForce(PayStructureType type, LocalDate date) {
        PayStructure structure = structures.findByVacancyTypeAndCompanyIdIsNullAndVacancyIdIsNull(type)
                .orElseThrow(() -> new BusinessRuleException("There is no " + type.label() + " Pay Structure."));
        return PayStructureLoader.inForceOn(versions.findActiveVersions(structure.getId()), date)
                .orElseThrow(() -> new BusinessRuleException("No " + type.label() + " Pay Structure version is in"
                        + " force on " + PayText.date(date) + "."));
    }

    /**
     * A published vacancy's quote on {@code asOf}, from its locked version and values in force then; 422 when it has
     * no pay terms on that date. {@code minimumDailyWage} is the wage to quote with, or {@code null} to look up the one
     * in force on {@code asOf} (see {@link #quote}).
     */
    private VacancyPayQuote quoteLocked(UUID vacancyId, VacancyPayFacts facts, LocalDate asOf,
                                        BigDecimal minimumDailyWage) {
        PayRulesReader.LockedTerms terms = payRules.lockedTerms(vacancyId, facts.vacancyType(), asOf)
                .orElseThrow(() -> new BusinessRuleException(NO_PAY_TERMS));
        PayStructureVersion version = versions.findById(terms.payStructureVersionId())
                .orElseThrow(() -> new IllegalStateException("Locked version " + terms.payStructureVersionId()
                        + " is missing"));
        return quote(version, terms.spec(), facts, VacancyPayQuoter.valuesInForce(terms.spec(), terms.lockedValues()),
                asOf, minimumDailyWage);
    }

    /**
     * The quote on {@code asOf}, or a 422 listing every problem found.
     *
     * @param minimumDailyWageOverride the minimum daily wage to quote with ({@link #quoteLockedOn}); {@code null} looks
     *                                 up the one in force on {@code asOf} for the address's state and the designation's
     *                                 skill category, as every other quote does
     */
    private VacancyPayQuote quote(PayStructureVersion version, PayStructureSpec spec, VacancyPayFacts facts,
                                  List<VacancyPayQuoter.InForce> values, LocalDate asOf,
                                  BigDecimal minimumDailyWageOverride) {
        List<ApiError.FieldError> problems = new ArrayList<>();
        if (facts.payRate().signum() <= 0) {
            problems.add(new ApiError.FieldError("payRate", "Enter a pay rate above 0."));
        }
        BigDecimal hours = VacancyPayQuoter.payableHours(facts.shiftStartTime(), facts.shiftEndTime(),
                facts.lunchDurationMinutes(), facts.lunchPaid());
        if (hours.signum() <= 0) {
            problems.add(new ApiError.FieldError("shiftEndTime",
                    "The shift has no paid hours: check the shift times and the unpaid lunch."));
        }
        if (facts.expectedWorkedShifts() != null && (facts.expectedWorkedShifts() < 0 || facts.expectedWorkedShifts() > 31)) {
            problems.add(new ApiError.FieldError("expectedWorkedShifts", "Worked shifts must be from 0 to 31."));
        }
        if (facts.expectedUnits() != null && facts.expectedUnits().signum() < 0) {
            problems.add(new ApiError.FieldError("expectedUnits", "Enter the pieces made: 0 or more."));
        }
        BigDecimal minimumDailyWage = minimumDailyWageOverride != null ? minimumDailyWageOverride
                : minimumDailyWage(facts, asOf, problems);
        PayStructureSettingsReader.EngineSettings engineSettings = settings.engineSettings(asOf, null);
        if (!engineSettings.complete()) {
            engineSettings.missingLabels().forEach(label -> problems.add(missing(label, asOf)));
        }
        BigDecimal checkDays = null;
        if (facts.vacancyType() == PayStructureType.SALARY) {
            checkDays = settingReader.number(PayrollSettingKey.SALARY_MIN_WAGE_CHECK_DAYS, asOf)
                    .filter(d -> d.signum() > 0 && d.stripTrailingZeros().scale() <= 0).orElse(null);
            if (checkDays == null) {
                problems.add(missing(PayrollSettingKey.SALARY_MIN_WAGE_CHECK_DAYS.label(), asOf));
            }
        }
        Optional<NightShiftWindow> night = settingReader.nightShiftWindow(asOf);
        if (night.isEmpty()) {
            problems.add(missing(PayrollSettingKey.NIGHT_SHIFT_WINDOW.label(), asOf));
        }
        refuse(problems);

        PayRulesReader.PreparedLaw law = payRules.law(spec, facts.designationId(), asOf);
        // Plan §18 AO-Q2: overtime must fit before a check-out closes. Only a vacancy allowing overtime needs the two
        // settings, so no other vacancy reads them, nor is blocked when one has no value.
        CheckOutLimits checkOutLimits = facts.overtimeAllowed() ? settings.checkOutLimits(asOf) : CheckOutLimits.none();

        VacancyPayQuoter.Context ctx = new VacancyPayQuoter.Context(version.getId(), version.getVersionNo(), asOf,
                law.forEngine(), law.structureNotes(), law.law(), engineSettings.settings(), facts, minimumDailyWage,
                night.get().overlaps(facts.shiftStartTime(), facts.shiftEndTime()), hours, checkDays,
                settings.legalLimits(asOf), checkOutLimits, values, law.versionsUsed());
        try {
            return VacancyPayQuoter.quote(ctx);
        } catch (IllegalStateException e) {
            throw new BusinessRuleException(e.getMessage());
        }
    }

    /**
     * The minimum daily wage for the address's state and the designation's skill category on {@code asOf}, or
     * {@code null} with a problem added.
     */
    private BigDecimal minimumDailyWage(VacancyPayFacts facts, LocalDate asOf, List<ApiError.FieldError> problems) {
        PayRulesReader.MinimumWage found = payRules.minimumWage(facts.designationId(), facts.companyId(),
                facts.companyAddressId(), asOf);
        if (found.problem() != null) {
            problems.add(found.problem());
            return null;
        }
        return found.rate().minDailyRate();
    }

    private static ApiError.FieldError missing(String label, LocalDate date) {
        return new ApiError.FieldError(null, "No value for “" + label + "” on " + PayText.date(date) + ".");
    }

    private static void refuse(List<ApiError.FieldError> problems) {
        PayStructureRefusals.throwIfAny(problems,
                n -> "The vacancy's pay has " + n + " problems. Fix them and try again.");
    }
}
