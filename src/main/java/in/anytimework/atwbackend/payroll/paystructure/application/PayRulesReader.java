package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.company.application.lookup.CompanyLookupService;
import in.anytimework.atwbackend.masterdata.application.lookup.DesignationLookupService;
import in.anytimework.atwbackend.masterdata.application.lookup.DesignationSummary;
import in.anytimework.atwbackend.masterdata.application.lookup.MinimumWageRateLookupService;
import in.anytimework.atwbackend.masterdata.application.lookup.MinimumWageRateSummary;
import in.anytimework.atwbackend.payroll.application.lookup.DesignationStatutoryLookup;
import in.anytimework.atwbackend.payroll.application.lookup.DesignationStatutorySwitches;
import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayQuote;
import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayValue;
import in.anytimework.atwbackend.payroll.engine.PayText;
import in.anytimework.atwbackend.payroll.engine.StatutoryLaw;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureVersion;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureVersionRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayComponentValueRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayStructure;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayStructureRepository;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryCategoryView;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryRowView;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryService;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryVersionReader;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryVersionView;
import in.anytimework.atwbackend.shared.api.ApiError;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Collection;
import java.util.Collections;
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
 * The pay rules in force on a date, collected the same way for the vacancy cost quote and for real credits (plan §8.2
 * flow 3 step 3, flow 4): a vacancy's locked terms, the statutory law with the designation's switches applied, and the
 * minimum wage.
 * Sharing this one reader is what keeps "preview = payroll" true (plan §15): both callers hand the engine the same
 * inputs.
 *
 * <p>Reads only; the caller owns the transaction.</p>
 */
@Component
public class PayRulesReader {

    private final PayStructureVersionRepository versions;
    private final PayStructureLoader loader;
    private final StatutoryService statutoryService;
    private final DesignationStatutoryLookup designationSwitches;
    private final VacancyPayStructureRepository periods;
    private final VacancyPayComponentValueRepository periodValues;
    private final DesignationLookupService designations;
    private final CompanyLookupService companies;
    private final MinimumWageRateLookupService minimumWages;
    private final StatutoryVersionReader versionReader;

    public PayRulesReader(PayStructureVersionRepository versions, PayStructureLoader loader,
                          StatutoryService statutoryService, DesignationStatutoryLookup designationSwitches,
                          VacancyPayStructureRepository periods, VacancyPayComponentValueRepository periodValues,
                          DesignationLookupService designations, CompanyLookupService companies,
                          MinimumWageRateLookupService minimumWages, StatutoryVersionReader versionReader) {
        this.versions = versions;
        this.loader = loader;
        this.statutoryService = statutoryService;
        this.designationSwitches = designationSwitches;
        this.periods = periods;
        this.periodValues = periodValues;
        this.designations = designations;
        this.companies = companies;
        this.minimumWages = minimumWages;
        this.versionReader = versionReader;
    }

    /**
     * A vacancy's terms in force on {@code date}: the lock period that started on or before it, its Pay Structure
     * version, and the company's values in force (every active Benefit and Extra Pay component that has a value).
     * Empty when the vacancy has no period on that date (not published yet, or the date is before its first period:
     * the publish day, or the vacancy's first day for a period backfilled by V73 and moved by V80).
     */
    public Optional<LockedTerms> lockedTerms(UUID vacancyId, PayStructureType type, LocalDate date) {
        Objects.requireNonNull(vacancyId, "vacancyId");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(date, "date");
        Optional<VacancyPayStructure> found = periods
                .findFirstByVacancyIdAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(vacancyId, date);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        VacancyPayStructure period = found.get();
        PayStructureVersion version = versions.findById(period.getPayStructureVersionId())
                .orElseThrow(() -> new IllegalStateException("Locked version " + period.getPayStructureVersionId()
                        + " is missing"));
        PayStructureSpec spec = loader.loadSpec(version.getId(), type);
        List<VacancyPayValue> locked = periodValues.findByVacancyPayStructureId(period.getId()).stream()
                .map(v -> new VacancyPayValue(v.getPayComponentId(), v.getValue(), v.getStartsAfterHours()))
                .toList();
        Map<UUID, BigDecimal> companyValues = new LinkedHashMap<>();
        VacancyPayQuoter.valuesInForce(spec, locked).forEach(v -> companyValues.put(v.component().componentId(), v.value()));
        return Optional.of(new LockedTerms(period.getId(), version.getId(), version.getVersionNo(), spec, locked,
                Collections.unmodifiableMap(companyValues)));
    }

    /**
     * The statutory law on {@code date} for {@code spec}, with the designation's switches on top (plan §4.2: a category
     * applies only when it is active in the law, on in the version and not switched off for the designation that day).
     */
    public PreparedLaw law(PayStructureSpec spec, UUID designationId, LocalDate date) {
        Objects.requireNonNull(spec, "spec");
        Objects.requireNonNull(date, "date");
        return prepare(spec, designationId, date, statutoryService.listCategories(date));
    }

    /**
     * The statutory law on {@code date} for {@code spec} as the given category versions make it (payroll redesign step
     * 2a-3, plan §18 AT-7): like {@link #law}, with each given version in place of its category's version in force on
     * the date, and the designation's switches still as on the date. A correction re-runs a day under the versions it
     * was paid under and prices the corrected facts under the versions it was last priced under; a late government
     * notice may have replaced either in the date's law since.
     *
     * @param versionIds the category versions, at most one per category: exactly the versions that should apply
     * @return the law; empty when the categories that apply under these versions (active in the version, switched on in
     *         {@code spec} and for the designation) aren't exactly the given versions' categories (a category started or
     *         stopped applying since), a version doesn't exist, or two are of one category
     */
    public Optional<PreparedLaw> lawOfVersions(PayStructureSpec spec, UUID designationId, LocalDate date,
                                               Collection<UUID> versionIds) {
        Objects.requireNonNull(spec, "spec");
        Objects.requireNonNull(date, "date");
        Objects.requireNonNull(versionIds, "versionIds");
        Set<UUID> wanted = Set.copyOf(versionIds);
        List<StatutoryCategoryView> onDate = statutoryService.listCategories(date);
        // The given version of each category: the one in force on the date when it is given, else read by its id.
        Map<UUID, StatutoryVersionView> givenByCategory = new HashMap<>();
        Set<UUID> inForceGiven = new HashSet<>();
        for (StatutoryCategoryView c : onDate) {
            if (c.inForce() != null && wanted.contains(c.inForce().id())) {
                givenByCategory.put(c.id(), c.inForce());
                inForceGiven.add(c.inForce().id());
            }
        }
        for (UUID versionId : wanted) {
            if (inForceGiven.contains(versionId)) {
                continue;
            }
            Optional<StatutoryVersionReader.LateNotice> version = versionReader.version(versionId);
            if (version.isEmpty()
                    || givenByCategory.putIfAbsent(version.get().categoryId(), version.get().version()) != null) {
                return Optional.empty();
            }
        }
        List<StatutoryCategoryView> categories = onDate.stream()
                .map(c -> {
                    StatutoryVersionView given = givenByCategory.get(c.id());
                    boolean asOnDate = given == null || (c.inForce() != null && given.id().equals(c.inForce().id()));
                    return asOnDate ? c : new StatutoryCategoryView(c.id(), c.code(), c.name(), c.displayOrder(),
                            given, c.upcoming());
                })
                .toList();
        PreparedLaw law = prepare(spec, designationId, date, categories);
        Set<UUID> applying = new HashSet<>();
        law.versionsUsed().forEach(v -> applying.add(v.versionId()));
        return applying.equals(wanted) ? Optional.of(law) : Optional.empty();
    }

    /**
     * The law the engine gets from these categories, each with the version to use as its {@code inForce}: the
     * designation's switches on the date on top, each row's rate id, and the versions that apply. {@link #law} and
     * {@link #lawOfVersions} share it, so both build a law exactly alike.
     */
    private PreparedLaw prepare(PayStructureSpec spec, UUID designationId, LocalDate date,
                                List<StatutoryCategoryView> categories) {
        DesignationStatutorySwitches switches = designationSwitches.switchesOn(designationId, date);
        EnginePreparation prepared = PayStructureRules.prepareForEngine(spec);
        PayStructureSpec forEngine = withDesignationSwitches(prepared.sanitizedSpec(), categories, switches);
        StatutoryLaw law = StatutoryLawMapper.toLaw(forEngine, categories);
        Map<UUID, UUID> rateIds = new LinkedHashMap<>();
        for (StatutoryCategoryView c : categories) {
            if (c.inForce() != null) {
                for (StatutoryRowView r : c.inForce().rows()) {
                    rateIds.put(r.componentId(), r.rateId());
                }
            }
        }
        List<VacancyPayQuote.StatutoryVersionUsed> used = categories.stream()
                .filter(c -> PayStructureLoader.activeInLaw(c) && forEngine.switchedOn(c.id()))
                .map(c -> new VacancyPayQuote.StatutoryVersionUsed(c.id(), c.code(), c.name(), c.inForce().id(),
                        c.inForce().effectiveFrom()))
                .toList();
        return new PreparedLaw(forEngine, prepared.structureNotes(), law, categories,
                Collections.unmodifiableMap(rateIds), used);
    }

    /**
     * The minimum daily wage on {@code date} for the work site's state and the designation's skill category, or the
     * problem that stops it being found (each one names the field to fix).
     */
    public MinimumWage minimumWage(UUID designationId, UUID companyId, UUID companyAddressId, LocalDate date) {
        Objects.requireNonNull(date, "date");
        DesignationSummary designation = designationId == null ? null
                : designations.getExisting(List.of(designationId)).get(designationId);
        if (designation == null) {
            return MinimumWage.problem("designationId", "Unknown designation.");
        }
        Optional<UUID> stateId = companies.addressStateIdIfBelongsToCompany(companyId, companyAddressId);
        if (stateId.isEmpty()) {
            return MinimumWage.problem("companyAddressId", "Can't find the state of this company address:"
                    + " the address must belong to the company and have a state.");
        }
        if (designation.skillCategoryId() == null) {
            return MinimumWage.problem("designationId",
                    "This designation has no skill category, so its minimum wage can't be found.");
        }
        Optional<MinimumWageRateSummary> rate = minimumWages.resolve(stateId.get(), designation.skillCategoryId(), date);
        return rate.map(MinimumWage::found).orElseGet(() -> MinimumWage.problem(null, "No minimum wage rate is"
                + " configured for this state and skill category on " + PayText.date(date) + ". Configure one first."));
    }

    /**
     * The shift's paid hours: start to end (an end at or before the start is the next day) less the lunch break when it
     * is unpaid, exact to the minute; 0 or less for a nonsense shift. The quote prices the same hours.
     */
    public static BigDecimal paidHours(LocalTime start, LocalTime end, int lunchMinutes, boolean lunchPaid) {
        return VacancyPayQuoter.payableHours(start, end, lunchMinutes, lunchPaid);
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

    /** The minimum wage found ({@code rate}), or why not ({@code problem}); exactly one is set. */
    public record MinimumWage(MinimumWageRateSummary rate, ApiError.FieldError problem) {

        static MinimumWage found(MinimumWageRateSummary rate) {
            return new MinimumWage(rate, null);
        }

        static MinimumWage problem(String field, String message) {
            return new MinimumWage(null, new ApiError.FieldError(field, message));
        }
    }

    /**
     * A vacancy's lock in force on a date.
     *
     * @param vacancyPayStructureId the lock period (a credit saves it: it leads to the company's values)
     * @param lockedValues          the period's stored values, as saved at publish
     * @param companyValues         the values in force for the engine, keyed by pay component id, in calculation order
     */
    public record LockedTerms(UUID vacancyPayStructureId, UUID payStructureVersionId, int versionNo,
                              PayStructureSpec spec, List<VacancyPayValue> lockedValues,
                              Map<UUID, BigDecimal> companyValues) {

        public LockedTerms {
            lockedValues = List.copyOf(lockedValues);
        }
    }

    /**
     * The statutory law on a date, ready for the engine.
     *
     * @param forEngine           the version sanitised for the engine, with the designation's switches applied
     * @param structureNotes      the rule checker's notes for the engine
     * @param categories          the categories as read for the date (the law is built from them)
     * @param rateIdByComponentId each statutory row's rate id on the date (what a credit's statutory line stores)
     * @param versionsUsed        the category versions that apply here (active in law and switched on)
     */
    public record PreparedLaw(PayStructureSpec forEngine, List<String> structureNotes, StatutoryLaw law,
                              List<StatutoryCategoryView> categories, Map<UUID, UUID> rateIdByComponentId,
                              List<VacancyPayQuote.StatutoryVersionUsed> versionsUsed) {

        public PreparedLaw {
            structureNotes = structureNotes == null ? List.of() : List.copyOf(structureNotes);
            categories = List.copyOf(categories);
            versionsUsed = List.copyOf(versionsUsed);
        }
    }
}
