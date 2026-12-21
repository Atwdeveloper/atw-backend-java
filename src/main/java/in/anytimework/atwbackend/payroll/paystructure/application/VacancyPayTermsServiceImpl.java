package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.company.application.lookup.CompanyLookupService;
import in.anytimework.atwbackend.identity.application.lookup.AdminActorLookupService;
import in.anytimework.atwbackend.masterdata.application.lookup.DesignationLookupService;
import in.anytimework.atwbackend.masterdata.application.lookup.DesignationSummary;
import in.anytimework.atwbackend.masterdata.application.lookup.MinimumWageRateLookupService;
import in.anytimework.atwbackend.masterdata.application.lookup.MinimumWageRateSummary;
import in.anytimework.atwbackend.payroll.application.lookup.DesignationStatutoryLookup;
import in.anytimework.atwbackend.payroll.application.lookup.DesignationStatutorySwitches;
import in.anytimework.atwbackend.payroll.application.lookup.NightShiftWindow;
import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayFacts;
import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayQuote;
import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayTermsService;
import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayValue;
import in.anytimework.atwbackend.payroll.engine.PayText;
import in.anytimework.atwbackend.payroll.engine.PayUnits;
import in.anytimework.atwbackend.payroll.engine.StatutoryLaw;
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
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryCategoryView;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryService;
import in.anytimework.atwbackend.shared.api.ApiError;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.kernel.ActorRefs;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Vacancy pay terms (plan §4.5, §8.2 flow 4, §9.3, §10): the pay options of a type, the cost quote, the lock saved at
 * publish, the locked terms and attendance's overtime "starts after" hours. It collects the inputs (the version in
 * force, the minimum wage, the designation's statutory switches, the settings and the law) and hands them to
 * {@link VacancyPayQuoter}, the pure part, which calls the engine.
 *
 * <p>Publish runs inside the vacancy module's transaction ({@code VacancyService.publish} holds the vacancy row lock),
 * so a vacancy is locked once; the unique index on one PUBLISH period per vacancy backs that up.</p>
 */
@Service
public class VacancyPayTermsServiceImpl implements VacancyPayTermsService {

    static final String NO_PAY_TERMS = "This vacancy has no pay terms: it is not published, or it doesn't exist.";

    private final PayStructureRepository structures;
    private final PayStructureVersionRepository versions;
    private final PayStructureLoader loader;
    private final PayStructureSettingsReader settings;
    private final PayrollSettingReader settingReader;
    private final StatutoryService statutoryService;
    private final DesignationStatutoryLookup designationSwitches;
    private final DesignationLookupService designations;
    private final CompanyLookupService companies;
    private final MinimumWageRateLookupService minimumWages;
    private final VacancyPayStructureRepository periods;
    private final VacancyPayComponentValueRepository periodValues;
    private final AdminActorLookupService adminActors;
    private final ObjectMapper objectMapper;

    public VacancyPayTermsServiceImpl(PayStructureRepository structures, PayStructureVersionRepository versions,
                                      PayStructureLoader loader, PayStructureSettingsReader settings,
                                      PayrollSettingReader settingReader, StatutoryService statutoryService,
                                      DesignationStatutoryLookup designationSwitches,
                                      DesignationLookupService designations, CompanyLookupService companies,
                                      MinimumWageRateLookupService minimumWages, VacancyPayStructureRepository periods,
                                      VacancyPayComponentValueRepository periodValues,
                                      AdminActorLookupService adminActors, ObjectMapper objectMapper) {
        this.structures = structures;
        this.versions = versions;
        this.loader = loader;
        this.settings = settings;
        this.settingReader = settingReader;
        this.statutoryService = statutoryService;
        this.designationSwitches = designationSwitches;
        this.designations = designations;
        this.companies = companies;
        this.minimumWages = minimumWages;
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
                    VacancyPayQuoter.valueEditable(c),
                    s == null ? null : new VacancyPayOptionsView.StartsAfterOption(s.defaultHours(), s.minHours(),
                            s.maxHours(), s.minHours() < s.maxHours()),
                    legalMinimum(c, type, limits)));
        }
        return new VacancyPayOptionsView(type, version.getId(), version.getVersionNo(), version.getEffectiveFrom(),
                options);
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
    public void checkPayValues(PayStructureType vacancyType, List<VacancyPayValue> payValues) {
        Objects.requireNonNull(vacancyType, "vacancyType");
        List<VacancyPayValue> values = payValues == null ? List.of() : payValues;
        if (values.isEmpty()) {
            return;
        }
        PayStructureVersion version = versionInForce(vacancyType, loader.today());
        PayStructureSpec spec = loader.loadSpec(version.getId(), vacancyType);
        refuse(VacancyPayQuoter.valueProblems(spec, values));
    }

    @Override
    @Transactional(readOnly = true)
    public VacancyPayQuote preview(VacancyPayFacts facts) {
        Objects.requireNonNull(facts, "facts");
        LocalDate today = loader.today();
        PayStructureVersion version = versionInForce(facts.vacancyType(), today);
        PayStructureSpec spec = loader.loadSpec(version.getId(), facts.vacancyType());
        refuse(VacancyPayQuoter.valueProblems(spec, facts.payValues()));
        return quote(version, spec, facts, VacancyPayQuoter.valuesInForce(spec, facts.payValues()), today);
    }

    @Override
    @Transactional(readOnly = true)
    public VacancyPayQuote previewLocked(UUID vacancyId, VacancyPayFacts facts) {
        Objects.requireNonNull(vacancyId, "vacancyId");
        Objects.requireNonNull(facts, "facts");
        LocalDate today = loader.today();
        VacancyPayStructure period = periods
                .findFirstByVacancyIdAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(vacancyId, today)
                .orElseThrow(() -> new BusinessRuleException(NO_PAY_TERMS));
        PayStructureVersion version = versions.findById(period.getPayStructureVersionId())
                .orElseThrow(() -> new IllegalStateException("Locked version " + period.getPayStructureVersionId()
                        + " is missing"));
        PayStructureSpec spec = loader.loadSpec(version.getId(), facts.vacancyType());
        List<VacancyPayValue> locked = periodValues.findByVacancyPayStructureId(period.getId()).stream()
                .map(v -> new VacancyPayValue(v.getPayComponentId(), v.getValue(), v.getStartsAfterHours()))
                .toList();
        return quote(version, spec, facts, VacancyPayQuoter.valuesInForce(spec, locked), today);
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

    // =================================================================================================================
    // Locked terms (admin API)
    // =================================================================================================================

    /** Every period of a vacancy's pay terms, oldest first; 404 when it has none. */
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

        List<VacancyPayTermsView.Period> out = new ArrayList<>();
        for (VacancyPayStructure p : found) {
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
            out.add(new VacancyPayTermsView.Period(p.getId(), p.getEffectiveFrom(), p.getChangeKind(), p.getReason(),
                    ActorRefs.fromAdminId(p.getChangedByAdminId(), adminNames), p.getCreatedAt(),
                    p.getPayStructureVersionId(), version == null ? null : version.getVersionNo(), values,
                    objectMapper.readTree(p.getQuoteSnapshot())));
        }
        return new VacancyPayTermsView(vacancyId, out);
    }

    private static VacancyPayTermsView.Value value(VacancyPayComponentValue v, PayStructureSpec spec) {
        Optional<ComponentSpec> c = spec == null ? Optional.empty() : spec.byId(v.getPayComponentId());
        return new VacancyPayTermsView.Value(v.getPayComponentId(), c.map(ComponentSpec::name).orElse(null),
                v.getValue(), c.map(x -> PayUnits.unitLabel(x.kind(), x.paidWhen(), x.method(), spec.type()))
                .orElse(null), v.getStartsAfterHours());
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

    private VacancyPayQuote quote(PayStructureVersion version, PayStructureSpec spec, VacancyPayFacts facts,
                                  List<VacancyPayQuoter.InForce> values, LocalDate asOf) {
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
        BigDecimal minimumDailyWage = minimumDailyWage(facts, asOf, problems);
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

        List<StatutoryCategoryView> categories = statutoryService.listCategories(asOf);
        DesignationStatutorySwitches switches = designationSwitches.switchesOn(facts.designationId(), asOf);
        EnginePreparation prepared = PayStructureRules.prepareForEngine(spec);
        PayStructureSpec forEngine = withDesignationSwitches(prepared.sanitizedSpec(), categories, switches);
        StatutoryLaw law = StatutoryLawMapper.toLaw(forEngine, categories);
        List<VacancyPayQuote.StatutoryVersionUsed> used = categories.stream()
                .filter(c -> PayStructureLoader.activeInLaw(c) && forEngine.switchedOn(c.id()))
                .map(c -> new VacancyPayQuote.StatutoryVersionUsed(c.id(), c.code(), c.name(), c.inForce().id(),
                        c.inForce().effectiveFrom()))
                .toList();

        VacancyPayQuoter.Context ctx = new VacancyPayQuoter.Context(version.getId(), version.getVersionNo(), asOf,
                forEngine, prepared.structureNotes(), law, engineSettings.settings(), facts, minimumDailyWage,
                night.get().overlaps(facts.shiftStartTime(), facts.shiftEndTime()), hours, checkDays,
                settings.legalLimits(asOf), values, used);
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
        DesignationSummary designation = designations.getExisting(List.of(facts.designationId()))
                .get(facts.designationId());
        if (designation == null) {
            problems.add(new ApiError.FieldError("designationId", "Unknown designation."));
            return null;
        }
        Optional<UUID> stateId = companies.addressStateIdIfBelongsToCompany(facts.companyId(), facts.companyAddressId());
        if (stateId.isEmpty()) {
            problems.add(new ApiError.FieldError("companyAddressId", "Can't find the state of this company address:"
                    + " the address must belong to the company and have a state."));
            return null;
        }
        if (designation.skillCategoryId() == null) {
            problems.add(new ApiError.FieldError("designationId",
                    "This designation has no skill category, so its minimum wage can't be found."));
            return null;
        }
        Optional<MinimumWageRateSummary> rate = minimumWages.resolve(stateId.get(), designation.skillCategoryId(), asOf);
        if (rate.isEmpty()) {
            problems.add(new ApiError.FieldError(null, "No minimum wage rate is configured for this state and skill"
                    + " category on " + PayText.date(asOf) + ". Configure one first."));
            return null;
        }
        return rate.get().minDailyRate();
    }

    /**
     * The version's switch row with the designation's switches on top: a category applies only when the version
     * switches it on and the designation doesn't switch it off on the date (plan §4.2 condition 3).
     */
    static PayStructureSpec withDesignationSwitches(PayStructureSpec spec, List<StatutoryCategoryView> categories,
                                                    DesignationStatutorySwitches switches) {
        Map<UUID, Boolean> merged = new LinkedHashMap<>(spec.categorySwitches());
        for (StatutoryCategoryView c : categories) {
            merged.put(c.id(), spec.switchedOn(c.id()) && switches.isOn(c.code()));
        }
        return spec.withCategorySwitches(merged);
    }

    private static ApiError.FieldError missing(String label, LocalDate date) {
        return new ApiError.FieldError(null, "No value for “" + label + "” on " + PayText.date(date) + ".");
    }

    private static void refuse(List<ApiError.FieldError> problems) {
        PayStructureRefusals.throwIfAny(problems,
                n -> "The vacancy's pay has " + n + " problems. Fix them and try again.");
    }
}
