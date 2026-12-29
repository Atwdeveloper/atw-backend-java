package in.anytimework.atwbackend.payroll.changenotice.application;

import in.anytimework.atwbackend.company.application.lookup.CompanyLookupService;
import in.anytimework.atwbackend.company.application.lookup.CompanySummary;
import in.anytimework.atwbackend.masterdata.application.lookup.DesignationLookupService;
import in.anytimework.atwbackend.masterdata.application.lookup.DesignationSummary;
import in.anytimework.atwbackend.masterdata.application.lookup.MinimumWageRateLookupService;
import in.anytimework.atwbackend.payroll.application.lookup.DesignationStatutoryLookup;
import in.anytimework.atwbackend.payroll.application.lookup.NightShiftWindow;
import in.anytimework.atwbackend.payroll.application.lookup.RunningVacancyLookup;
import in.anytimework.atwbackend.payroll.application.lookup.RunningVacancyLookup.RunningVacancy;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditRepository.CreditReach;
import in.anytimework.atwbackend.payroll.engine.PayText;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureStatutoryCategoryRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayStructureRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayStructureRepository.PeriodVersion;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
import in.anytimework.atwbackend.payroll.settings.domain.SettingValue;
import in.anytimework.atwbackend.payroll.statutory.application.StatutorySnapshot;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryCategory;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryCategoryRepository;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryCategoryVersion;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryCategoryVersionRepository;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryComponent;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryComponentRepository;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiPredicate;

/**
 * Who and what a payroll change touches (payroll redesign step 2d, owner decisions Q1 and Q4 of 26 Dec 2026; step 2e
 * adds a Super Admin's pay terms change of running vacancies). Two kinds of answer:
 * <ul>
 *   <li><b>The running vacancies a change reaches</b> ({@link #statutoryCategory}, {@link #setting},
 *       {@link #minimumWage}, {@link #vacancyPayChange}): every PUBLISHED vacancy that ends on or after the change's
 *       date ({@link RunningVacancyLookup}, which the vacancy module implements), narrowed to the ones the change
 *       applies to. The change notices email these vacancies' companies.</li>
 *   <li><b>The impact previews</b> ({@link #statutoryPreview}, {@link #settingPreview}, {@link #minimumWagePreview},
 *       {@link #vacancyPayChangePreview}): those vacancies counted (vacancies, workers assigned today, companies, the
 *       companies with the most workers), the money where it is cheap to work out ({@link StatutoryMoneyEstimator},
 *       {@link MinimumWageMoneyEstimator}), and for a late notice the credits already made under the old values. The
 *       statutory, Payroll Settings, minimum wage and pay terms change previews show them; nothing is saved.</li>
 * </ul>
 *
 * <p><b>Which vacancies a change reaches.</b> A statutory category: the vacancies whose locked Pay Structure version on
 * the date has the category switched on and whose designation has it switched on then, the same two switches the pay
 * engine applies ({@code PayRulesReader}). A Payroll Setting: by its {@link SettingImpactScope}. A minimum wage: the
 * vacancies whose designation is in the skill category and whose company address is in the state (both as they are
 * today: a designation or address changed since isn't dated, a known limit). A pay terms change (a move to a newer Pay
 * Structure version, or a lock break): the vacancies it changes that still run on its date; the change itself names
 * them, so nothing else is read to narrow them.</p>
 *
 * <p><b>Reads.</b> One read of the running vacancies, then batches: the vacancies' pay terms periods (only their
 * vacancy, start date and Pay Structure version, in IN lists of {@value #IN_LIST_CHUNK}), one switch read per distinct
 * Pay Structure version and per distinct designation (a handful), the designations' and addresses' facts in one call
 * each, and the names of the top companies only. The already-credited counts are one aggregate query each; the index
 * on (payroll month, company) narrows them to the credits paid from the first day's month on (a credit is never paid
 * in a month before the one it was worked in).</p>
 *
 * <p><b>Transactions.</b> Read-only. Each preview runs inside the preview that asks for it (statutory, Payroll
 * Settings, minimum wage, pay terms change), so a preview reads one consistent picture.</p>
 *
 * <p><b>No dependency on the pay terms service.</b> The pay terms change preview is handed the vacancies it counts,
 * and its money is worked out by the pay terms change service itself: this class never injects
 * {@code VacancyPayTermsServiceImpl}, which would close a cycle of constructor dependencies (see
 * {@link MinimumWageMoneyEstimator}'s quotes).</p>
 */
@Service
@Transactional(readOnly = true)
public class ChangeImpactService {

    /** The most companies {@link ChangeImpactView#topCompanies()} lists. */
    static final int TOP_COMPANIES = 10;
    /** The most ids one IN list carries. */
    static final int IN_LIST_CHUNK = 1000;
    /** The name shown for a company that is no longer found. */
    static final String COMPANY_NOT_FOUND = "(company not found)";
    /** The scope of a minimum wage change. */
    static final String MINIMUM_WAGE_SCOPE = "Running vacancies whose designation is in this skill category, at a"
            + " company address in this state";
    /** The scope of a pay terms change of running vacancies (payroll redesign step 2e). */
    static final String FESTIVAL_SCOPE = "The company's published vacancies that run on the festival's date and that"
            + " it covers.";

    static final String PAY_CHANGE_SCOPE = "The running vacancies whose pay terms this change moves or whose lock it"
            + " breaks";

    private final RunningVacancyLookup runningVacancies;
    private final VacancyPayStructureRepository payTermsPeriods;
    private final PayStructureStatutoryCategoryRepository payStructureSwitches;
    private final DesignationStatutoryLookup designationSwitches;
    private final StatutoryCategoryRepository categories;
    private final StatutoryCategoryVersionRepository versions;
    private final StatutoryComponentRepository components;
    private final PayrollCreditRepository credits;
    private final StatutoryMoneyEstimator statutoryMoney;
    private final MinimumWageMoneyEstimator minimumWageMoney;
    private final CompanyLookupService companies;
    private final DesignationLookupService designations;
    private final MinimumWageRateLookupService minimumWages;
    private final Clock clock;

    public ChangeImpactService(RunningVacancyLookup runningVacancies, VacancyPayStructureRepository payTermsPeriods,
                               PayStructureStatutoryCategoryRepository payStructureSwitches,
                               DesignationStatutoryLookup designationSwitches, StatutoryCategoryRepository categories,
                               StatutoryCategoryVersionRepository versions, StatutoryComponentRepository components,
                               PayrollCreditRepository credits, StatutoryMoneyEstimator statutoryMoney,
                               MinimumWageMoneyEstimator minimumWageMoney, CompanyLookupService companies,
                               DesignationLookupService designations, MinimumWageRateLookupService minimumWages,
                               Clock clock) {
        this.runningVacancies = runningVacancies;
        this.payTermsPeriods = payTermsPeriods;
        this.payStructureSwitches = payStructureSwitches;
        this.designationSwitches = designationSwitches;
        this.categories = categories;
        this.versions = versions;
        this.components = components;
        this.credits = credits;
        this.statutoryMoney = statutoryMoney;
        this.minimumWageMoney = minimumWageMoney;
        this.companies = companies;
        this.designations = designations;
        this.minimumWages = minimumWages;
        this.clock = clock;
    }

    // ================================================================================== who a change reaches

    /**
     * The running vacancies a change of one statutory category from {@code date} reaches: those whose Pay Structure
     * version locked for them on {@code date} (the pay terms period in force then; when every period starts later, the
     * first one) has the category switched on ("no row = off"), and whose designation has it switched on on
     * {@code date} (the newest live switch on or before it; none = on). A vacancy with no locked pay terms is left
     * out: nothing is worked out for it.
     *
     * @throws ResourceNotFoundException when the category doesn't exist
     */
    public AffectedVacancies statutoryCategory(UUID categoryId, LocalDate date) {
        Objects.requireNonNull(categoryId, "categoryId");
        Objects.requireNonNull(date, "date");
        StatutoryCategory category = categories.findById(categoryId)
                .orElseThrow(() -> new ResourceNotFoundException("Statutory category not found"));
        String scope = "Running vacancies whose Pay Structure and designation have " + category.getName()
                + " switched on";
        List<RunningVacancy> running = runningVacancies.findPublishedRunningOnOrAfter(date);
        if (running.isEmpty()) {
            return new AffectedVacancies(date, scope, List.of());
        }
        Map<UUID, UUID> versionByVacancy = lockedVersionsOn(running.stream().map(RunningVacancy::vacancyId).toList(),
                date);
        Map<UUID, Boolean> structureOn = new HashMap<>();
        Map<UUID, Boolean> designationOn = new HashMap<>();
        List<RunningVacancy> reached = new ArrayList<>();
        for (RunningVacancy vacancy : running) {
            UUID versionId = versionByVacancy.get(vacancy.vacancyId());
            if (versionId == null) {
                continue;
            }
            boolean inStructure = structureOn.computeIfAbsent(versionId,
                    id -> payStructureSwitches.findByPayStructureVersionId(id).stream()
                            .anyMatch(s -> categoryId.equals(s.getStatutoryCategoryId()) && s.isEnabled()));
            if (!inStructure) {
                continue;
            }
            boolean forDesignation = vacancy.designationId() == null || designationOn.computeIfAbsent(
                    vacancy.designationId(),
                    id -> designationSwitches.switchesOn(id, date).isOn(category.getCode()));
            if (forDesignation) {
                reached.add(vacancy);
            }
        }
        return new AffectedVacancies(date, scope, reached);
    }

    /**
     * The running vacancies a change of one Payroll Setting from {@code date} reaches, by its
     * {@link SettingImpactScope}: all of them, the Salary ones, the other types, the Piece Rate ones, or (the night
     * shift window) those whose shift touches the window before or after the change. A setting of scope NONE reaches
     * none, and nothing is read.
     *
     * @param before the value in force before the change ({@link SettingValue}, or for the night shift window also a
     *               {@link NightShiftWindow}); {@code null} when there was none
     * @param after  the new value, the same way
     */
    public AffectedVacancies setting(PayrollSettingKey key, Object before, Object after, LocalDate date) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(date, "date");
        SettingImpactScope scope = SettingImpactScope.of(key);
        String text = SettingImpactScope.scopeText(key);
        if (scope == SettingImpactScope.NONE) {
            return new AffectedVacancies(date, text, List.of());
        }
        List<NightShiftWindow> windows = scope == SettingImpactScope.NIGHT_OVERLAP ? windows(before, after) : List.of();
        List<RunningVacancy> reached = runningVacancies.findPublishedRunningOnOrAfter(date).stream()
                .filter(vacancy -> switch (scope) {
                    case ALL -> true;
                    case SALARY -> vacancy.vacancyType() == PayStructureType.SALARY;
                    case NON_SALARY -> vacancy.vacancyType() != null
                            && vacancy.vacancyType() != PayStructureType.SALARY;
                    case PIECE_RATE -> vacancy.vacancyType() == PayStructureType.PIECE_RATE;
                    case NIGHT_OVERLAP -> touchesNight(vacancy, windows);
                    case NONE -> false;
                })
                .toList();
        return new AffectedVacancies(date, text, reached);
    }

    /**
     * The running vacancies a minimum wage change of one (state, skill category) pair from {@code date} reaches: those
     * whose designation is in the skill category and whose company address is in the state. Both are today's values:
     * a designation's skill category or an address's state changed since isn't dated (a known limit).
     */
    public AffectedVacancies minimumWage(UUID stateId, UUID skillCategoryId, LocalDate date) {
        Objects.requireNonNull(stateId, "stateId");
        Objects.requireNonNull(skillCategoryId, "skillCategoryId");
        Objects.requireNonNull(date, "date");
        List<RunningVacancy> running = runningVacancies.findPublishedRunningOnOrAfter(date);
        if (running.isEmpty()) {
            return new AffectedVacancies(date, MINIMUM_WAGE_SCOPE, List.of());
        }
        Map<UUID, DesignationSummary> designationFacts = designations.getExisting(running.stream()
                .map(RunningVacancy::designationId).filter(Objects::nonNull).distinct().toList());
        Map<UUID, UUID> stateByAddress = companies.addressStateIds(running.stream()
                .map(RunningVacancy::companyAddressId).filter(Objects::nonNull).distinct().toList());
        List<RunningVacancy> reached = running.stream()
                .filter(vacancy -> {
                    DesignationSummary designation = vacancy.designationId() == null ? null
                            : designationFacts.get(vacancy.designationId());
                    return designation != null && skillCategoryId.equals(designation.skillCategoryId())
                            && vacancy.companyAddressId() != null
                            && stateId.equals(stateByAddress.get(vacancy.companyAddressId()));
                })
                .toList();
        return new AffectedVacancies(date, MINIMUM_WAGE_SCOPE, reached);
    }

    /**
     * Step 2e: the vacancies among {@code vacancyIds} still running on {@code date}, as the notices count them: those
     * still PUBLISHED that end on or after it, each with the workers assigned to it today. The ids are the vacancies
     * a saved pay terms change moved or whose lock it broke, read from the change itself (not from its periods, which a
     * cancel deletes), so the notices of a cancelled change still find them. A vacancy that ended, or was unpublished,
     * since the change was saved is left out: there is nobody to tell about it any more.
     *
     * @param vacancyIds the vacancies the change changed; an empty list reaches none, and nothing is read
     * @param date       the change's start date
     */
    public AffectedVacancies vacancyPayChange(Collection<UUID> vacancyIds, LocalDate date) {
        Objects.requireNonNull(vacancyIds, "vacancyIds");
        Objects.requireNonNull(date, "date");
        if (vacancyIds.isEmpty()) {
            return new AffectedVacancies(date, PAY_CHANGE_SCOPE, List.of());
        }
        return new AffectedVacancies(date, PAY_CHANGE_SCOPE, runningVacancies.findRunning(vacancyIds, date));
    }

    /**
     * The running vacancies a company festival covers on its date (step 2f): the company's PUBLISHED vacancies that run
     * on that date and that {@code covers} accepts (by vacancy id and work site). Its notice goes to that company even
     * when none is listed.
     */
    public AffectedVacancies festival(UUID companyId, LocalDate date, BiPredicate<UUID, UUID> covers) {
        Objects.requireNonNull(companyId, "companyId");
        Objects.requireNonNull(date, "date");
        Objects.requireNonNull(covers, "covers");
        return new AffectedVacancies(date, FESTIVAL_SCOPE, runningVacancies.findPublishedRunningOfCompany(companyId, date)
                .stream()
                .filter(v -> !v.startDate().isAfter(date) && covers.test(v.vacancyId(), v.companyAddressId()))
                .toList());
    }

    // ============================================================================================= previews

    /**
     * The impact of changing one statutory category from {@code previous} to {@code proposed} from
     * {@code effectiveFrom}: the vacancies it reaches ({@link #statutoryCategory}) counted, its monthly money from last
     * month's credits ({@link StatutoryMoneyEstimator}), and for a late notice the credits already made from its date.
     * Saving a statutory change always emails the companies it reaches.
     *
     * @param previous the version the change follows; {@code null} when there is none
     */
    public ChangeImpactView statutoryPreview(UUID categoryId, StatutorySnapshot previous, StatutorySnapshot proposed,
                                             LocalDate effectiveFrom, boolean lateNotice) {
        Objects.requireNonNull(categoryId, "categoryId");
        Objects.requireNonNull(proposed, "proposed");
        Objects.requireNonNull(effectiveFrom, "effectiveFrom");
        AffectedVacancies affected = statutoryCategory(categoryId, effectiveFrom);
        ChangeImpactView.StatutoryMoney money = statutoryMoney.estimate(categoryId, previous, proposed);
        List<String> notes = new ArrayList<>();
        notes.add(countsNote(effectiveFrom));
        notes.add("The money is a monthly estimate from the category's statutory lines on every credit of "
                + PayText.date(money.from()) + " to " + PayText.date(money.to()) + ": each row's lines are scaled from"
                + " the rate they were worked out at to the row's rate before this change and to its new rate; the side"
                + " paying the row before the change gives up the first amount and the side paying it after takes on"
                + " the second.");
        return view(affected, true, money, null, lateNotice ? statutoryAlreadyCredited(categoryId, effectiveFrom) : null,
                notes);
    }

    /**
     * The impact of changing one Payroll Setting from {@code before} to {@code after} from {@code effectiveFrom}: the
     * vacancies it reaches ({@link #setting}) counted. No money: the settings preview keeps its worked examples. Only a
     * setting that reaches running vacancies emails their companies when saved.
     *
     * @param before the value in force before the change, or {@code null}; see {@link #setting}
     * @param after  the new value
     */
    public ChangeImpactView settingPreview(PayrollSettingKey key, Object before, Object after,
                                           LocalDate effectiveFrom) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(effectiveFrom, "effectiveFrom");
        SettingImpactScope scope = SettingImpactScope.of(key);
        AffectedVacancies affected = setting(key, before, after, effectiveFrom);
        List<String> notes = new ArrayList<>();
        if (scope.notifiesCompanies()) {
            notes.add(countsNote(effectiveFrom));
        }
        notes.add(scope.caveat());
        return view(affected, scope.notifiesCompanies(), null, null, null, notes);
    }

    /**
     * The impact of one (state, skill category) pair's minimum wage changing from {@code rateBefore} to
     * {@code rateAfter} from {@code effectiveFrom}: the vacancies it reaches ({@link #minimumWage}) counted, their money
     * per day from the pay engine's quotes ({@link MinimumWageMoneyEstimator}), and for a late notice the credits
     * already made from its date (settled by hand: nothing is posted automatically). Saving a minimum wage change
     * always emails the companies it reaches.
     *
     * @param rateBefore the rate in force on {@code effectiveFrom} until now (for a late notice that replaces a rate,
     *                   the replaced rate); {@code null} when none was
     * @param rateAfter  the new minimum daily wage
     */
    public ChangeImpactView minimumWagePreview(UUID stateId, UUID skillCategoryId, LocalDate effectiveFrom,
                                               boolean lateNotice, BigDecimal rateBefore, BigDecimal rateAfter) {
        Objects.requireNonNull(effectiveFrom, "effectiveFrom");
        Objects.requireNonNull(rateAfter, "rateAfter");
        AffectedVacancies affected = minimumWage(stateId, skillCategoryId, effectiveFrom);
        ChangeImpactView.MinimumWageMoney money = minimumWageMoney.estimate(affected.vacancies(), stateId,
                skillCategoryId, effectiveFrom, rateBefore, rateAfter);
        List<String> notes = new ArrayList<>();
        notes.add(countsNote(effectiveFrom));
        notes.add("A vacancy counts by its designation's skill category and its company address's state as they are"
                + " today.");
        return view(affected, true, null, money,
                lateNotice ? minimumWageAlreadyCredited(stateId, skillCategoryId, effectiveFrom) : null, notes);
    }

    /**
     * Step 2e: 2d's counts for a pay terms change preview: these vacancies, counted on {@code date}; saving always
     * tells companies. The caller (the pay terms change preview) has already worked out which running vacancies the
     * change would move or whose lock it would break, so they are handed in as they are and nothing is read again but
     * the top companies' names. No money block and no credits already made: the preview works out its own money per
     * day, and a pay terms change always starts tomorrow or later, so nothing can be credited under it yet.
     *
     * @param vacancies the running vacancies the change would change, each with the workers assigned to it today
     * @param date      the change's start date
     */
    public ChangeImpactView vacancyPayChangePreview(List<RunningVacancy> vacancies, LocalDate date) {
        Objects.requireNonNull(date, "date");
        return view(new AffectedVacancies(date, PAY_CHANGE_SCOPE, vacancies), true, null, null, null,
                List.of(countsNote(date)));
    }

    // ===================================================================================== already credited

    /**
     * The credits a statutory late notice from {@code from} reaches back to: those worked out with one of the
     * category's rows from {@code from} up to today, or up to the day before the category's next live version when that
     * starts sooner. {@code null} when {@code from} is still ahead (nothing can be credited yet).
     */
    private ChangeImpactView.AlreadyCredited statutoryAlreadyCredited(UUID categoryId, LocalDate from) {
        LocalDate today = today();
        if (from.isAfter(today)) {
            return null;
        }
        Optional<LocalDate> nextVersion = versions.findByStatutoryCategoryIdOrderByEffectiveFromDescCreatedAtDesc(
                        categoryId).stream()
                .filter(StatutoryCategoryVersion::isLive)
                .map(StatutoryCategoryVersion::getEffectiveFrom)
                .filter(date -> date.isAfter(from))
                .min(Comparator.naturalOrder());
        LocalDate to = lastDayCounted(today, nextVersion);
        List<UUID> componentIds = components.findByStatutoryCategoryId(categoryId).stream()
                .map(StatutoryComponent::getId).toList();
        CreditReach reach = componentIds.isEmpty() ? null : credits.countCreditedWithStatutory(componentIds, from, to);
        return alreadyCredited(from, to, reach,
                "was worked out under the old rates; the late-notice warning says how it is settled.",
                "were worked out under the old rates; the late-notice warning says how they are settled.");
    }

    /**
     * The credits a minimum wage late notice from {@code from} reaches back to: those worked out with any rate of the
     * pair from {@code from} up to today, or up to the day before the pair's next ACTIVE rate when that starts sooner.
     * {@code null} when {@code from} is still ahead.
     */
    private ChangeImpactView.AlreadyCredited minimumWageAlreadyCredited(UUID stateId, UUID skillCategoryId,
                                                                        LocalDate from) {
        LocalDate today = today();
        if (from.isAfter(today)) {
            return null;
        }
        LocalDate to = lastDayCounted(today, minimumWages.nextActiveFrom(stateId, skillCategoryId, from));
        List<UUID> rateIds = minimumWages.rateIdsOf(stateId, skillCategoryId);
        CreditReach reach = rateIds.isEmpty() ? null : credits.countCreditedWithMinimumWage(rateIds, from, to);
        return alreadyCredited(from, to, reach,
                "was worked out with the old minimum wage. Nothing is posted automatically: staff settle it by hand.",
                "were worked out with the old minimum wage. Nothing is posted automatically: staff settle them by"
                        + " hand.");
    }

    /** Today, or the day before {@code next} when that comes first. */
    private static LocalDate lastDayCounted(LocalDate today, Optional<LocalDate> next) {
        return next.map(date -> date.minusDays(1)).filter(dayBefore -> dayBefore.isBefore(today)).orElse(today);
    }

    /**
     * The already-credited block: the counts and the spec's text, its words agreeing with the numbers
     * ({@code howSettledOne} ends the text for exactly one credit, {@code howSettledMany} otherwise).
     */
    private static ChangeImpactView.AlreadyCredited alreadyCredited(LocalDate from, LocalDate to, CreditReach reach,
                                                                    String howSettledOne, String howSettledMany) {
        int creditCount = reach == null ? 0 : count(reach.getCredits());
        int workerCount = reach == null ? 0 : count(reach.getWorkers());
        int companyCount = reach == null ? 0 : count(reach.getCompanies());
        String text = plural(creditCount, "credit", "credits") + " already made for "
                + plural(workerCount, "worker", "workers") + " of " + plural(companyCount, "company", "companies")
                + ", from " + PayText.date(from) + " to " + PayText.date(to) + ", "
                + (creditCount == 1 ? howSettledOne : howSettledMany);
        return new ChangeImpactView.AlreadyCredited(from, to, creditCount, workerCount, companyCount, text);
    }

    // ============================================================================================== helpers

    /**
     * The Pay Structure version locked for each vacancy on {@code date}: its pay terms period in force then (the latest
     * one starting on or before it); when every period starts later, the first one. A vacancy with no period is left
     * out. Same rule as the pay terms service's batch read.
     */
    private Map<UUID, UUID> lockedVersionsOn(List<UUID> vacancyIds, LocalDate date) {
        Map<UUID, UUID> versionByVacancy = new HashMap<>();
        for (int from = 0; from < vacancyIds.size(); from += IN_LIST_CHUNK) {
            List<UUID> chunk = vacancyIds.subList(from, Math.min(from + IN_LIST_CHUNK, vacancyIds.size()));
            // Oldest first: the latest period starting on or before the date wins; a vacancy whose periods all start
            // after it keeps its first one. Three values per period, not the periods themselves (no quote snapshots).
            for (PeriodVersion period : payTermsPeriods.findPeriodVersionsByVacancyIdIn(chunk)) {
                if (!versionByVacancy.containsKey(period.getVacancyId()) || !period.getEffectiveFrom().isAfter(date)) {
                    versionByVacancy.put(period.getVacancyId(), period.getPayStructureVersionId());
                }
            }
        }
        return versionByVacancy;
    }

    /** The night shift windows of the values before and after a change (either may be missing). */
    private static List<NightShiftWindow> windows(Object before, Object after) {
        List<NightShiftWindow> windows = new ArrayList<>(2);
        for (Object value : new Object[]{before, after}) {
            if (value instanceof SettingValue.TimeWindowValue(NightShiftWindow window)) {
                windows.add(window);
            } else if (value instanceof NightShiftWindow window) {
                windows.add(window);
            }
        }
        return windows;
    }

    /** Whether any part of the vacancy's shift falls in one of the windows; a shift without times counts (safe side). */
    private static boolean touchesNight(RunningVacancy vacancy, List<NightShiftWindow> windows) {
        if (vacancy.shiftStartTime() == null || vacancy.shiftEndTime() == null) {
            return true;
        }
        return windows.stream().anyMatch(w -> w.overlaps(vacancy.shiftStartTime(), vacancy.shiftEndTime()));
    }

    /** The counts of {@code affected} with the given money, credits and notes. */
    private ChangeImpactView view(AffectedVacancies affected, boolean companiesNotified,
                                  ChangeImpactView.StatutoryMoney statutory, ChangeImpactView.MinimumWageMoney wage,
                                  ChangeImpactView.AlreadyCredited alreadyCredited, List<String> notes) {
        Map<UUID, List<RunningVacancy>> byCompany = affected.byCompany();
        return new ChangeImpactView(affected.countedOn(), affected.scope(), affected.vacancies().size(),
                affected.workers().size(), byCompany.size(), companiesNotified, topCompanies(byCompany), statutory,
                wage, alreadyCredited, notes);
    }

    /**
     * Up to {@value #TOP_COMPANIES} companies with the most workers, then by name (then id, so the order is the same
     * every time). Names are read only for the companies that can still make the list: those with at least as many
     * workers as the tenth.
     */
    private List<ChangeImpactView.CompanyCount> topCompanies(Map<UUID, List<RunningVacancy>> byCompany) {
        if (byCompany.isEmpty()) {
            return List.of();
        }
        record Tally(UUID companyId, int vacancies, int workers) {
        }
        List<Tally> tallies = new ArrayList<>();
        byCompany.forEach((companyId, vacancies) -> {
            Set<UUID> workers = new HashSet<>();
            vacancies.forEach(v -> workers.addAll(v.activeWorkerIds()));
            tallies.add(new Tally(companyId, vacancies.size(), workers.size()));
        });
        tallies.sort(Comparator.comparingInt(Tally::workers).reversed());
        int cut = tallies.size() <= TOP_COMPANIES ? 0 : tallies.get(TOP_COMPANIES - 1).workers();
        List<Tally> candidates = tallies.stream().filter(t -> t.workers() >= cut).toList();
        Map<UUID, CompanySummary> names = companyNames(candidates.stream().map(Tally::companyId).toList());
        return candidates.stream()
                .map(t -> new ChangeImpactView.CompanyCount(t.companyId(), Optional.ofNullable(names.get(t.companyId()))
                        .map(CompanySummary::name).orElse(COMPANY_NOT_FOUND), t.vacancies(), t.workers()))
                .sorted(Comparator.comparingInt(ChangeImpactView.CompanyCount::workers).reversed()
                        .thenComparing(ChangeImpactView.CompanyCount::companyName, String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(c -> c.companyId().toString()))
                .limit(TOP_COMPANIES)
                .toList();
    }

    /** The companies that still exist among {@code ids}, by id, read in IN lists of {@value #IN_LIST_CHUNK}. */
    private Map<UUID, CompanySummary> companyNames(Collection<UUID> ids) {
        List<UUID> list = List.copyOf(ids);
        Map<UUID, CompanySummary> found = new HashMap<>();
        for (int from = 0; from < list.size(); from += IN_LIST_CHUNK) {
            found.putAll(companies.getExisting(list.subList(from, Math.min(from + IN_LIST_CHUNK, list.size()))));
        }
        return found;
    }

    private static String countsNote(LocalDate date) {
        return "Counts are the vacancies published and running on or after " + PayText.date(date) + " and the workers"
                + " assigned to them today.";
    }

    private static int count(Long value) {
        return value == null ? 0 : Math.toIntExact(value);
    }

    /** {@code 1 credit}, {@code 3 credits}. */
    private static String plural(int n, String one, String many) {
        return n + " " + (n == 1 ? one : many);
    }

    private LocalDate today() {
        return LocalDate.now(clock);
    }
}
