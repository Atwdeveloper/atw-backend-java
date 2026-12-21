package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.payroll.engine.CreditKind;
import in.anytimework.atwbackend.payroll.engine.PayCalculator;
import in.anytimework.atwbackend.payroll.engine.PayInput;
import in.anytimework.atwbackend.payroll.engine.PayResult;
import in.anytimework.atwbackend.payroll.engine.PayText;
import in.anytimework.atwbackend.payroll.engine.PayUnits;
import in.anytimework.atwbackend.payroll.engine.StatutoryLaw;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructure;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureVersion;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureVersionRepository;
import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityRule;
import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryCategoryView;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryService;
import in.anytimework.atwbackend.shared.api.ApiError;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Payroll Setup → Pay Structures → Try it (#16, design §8.4): works out one sample credit for a DRAFT or an ACTIVE
 * version, so the admin sees what a worker, the company and the statutory funds would get before activating.
 * Read-only: nothing is saved, and it needs only the view permission.
 *
 * <p><b>Flow:</b> {@code AdminPayStructureController} → this service: load the version as a {@link PayStructureSpec}
 * → check the sample (defaults, ranges, company choices) → {@link PayStructureRules#prepareForEngine} (blocked base
 * items count as ₹0, each base problem becomes a note) → the law in force on {@code asOf} from
 * {@link StatutoryService#listCategories} ({@link StatutoryLawMapper#toLaw}) → the settings on {@code asOf}
 * ({@link PayStructureSettingsReader}) → {@link PayCalculator#calculate} → {@link PayStructureTryView}.</p>
 *
 * <p><b>Errors are answers, never 500s:</b> a sample value the engine can't use, a company value outside its
 * limits, a setting with no value on {@code asOf} and the engine's own errors (no Basic Pay, no balance) all give
 * 422 with a plain message.</p>
 */
@Service
public class PayStructureTryService {

    /** Days in the sample month when the request sends none (design §8.4). */
    public static final int DEFAULT_DAYS_IN_MONTH = 30;
    /** Salary's worked shifts when the request sends none. */
    public static final int DEFAULT_WORKED_SHIFTS = 26;
    public static final int DEFAULT_WORKER_AGE = 30;

    // TODO(1b-question): the input messages below are proposed; design §8.4 gives the ranges, not the texts. The two
    //  company-value texts and the missing-setting text are the design's own.
    static final String PAY_RATE_INVALID = "Enter a pay rate of 0 or more.";
    static final String UNITS_INVALID = "Enter the pieces made: 0 or more.";
    static final String MINIMUM_WAGE_INVALID = "Enter a daily minimum wage of 0 or more.";
    static final String HOURS_INVALID = "Hours must be above 0 and at most 24.";
    static final String DAYS_INVALID = "Days in this month must be from 28 to 31.";
    static final String SHIFTS_INVALID = "Worked shifts must be from 0 to 31.";
    static final String AGE_INVALID = "Worker age must be from 0 to 120.";
    static final String PF_INVALID = "Employee PF already deducted must be 0 or more.";
    static final String FEE_INVALID = "Service fee must be between 0 and 100, with at most 4 decimals.";

    /**
     * The 422 headline when Try it finds several problems at once (a single problem keeps its own text). Step 1a's
     * "The change has N problems" reads wrong here, because Try it changes nothing.
     */
    // TODO(1b-question): proposed text; neither the mockup nor the design words Try it's several-problems headline. It
    //  is also used for several settings missing on asOf, which come from the asOf input.
    static String severalProblems(int count) {
        return "The Try it inputs have " + count + " problems. Fix them and try again.";
    }

    private static final int MAX_DECIMALS = PayStructureRules.VALUE_MAX_DECIMALS;
    private static final BigDecimal MAX_HOURS = new BigDecimal("24");
    private static final BigDecimal HUNDRED = new BigDecimal("100");

    private final PayStructureRepository structures;
    private final PayStructureVersionRepository versions;
    private final PayStructureLoader loader;
    private final PayStructureSettingsReader settings;
    private final StatutoryService statutoryService;

    public PayStructureTryService(PayStructureRepository structures, PayStructureVersionRepository versions,
                                  PayStructureLoader loader, PayStructureSettingsReader settings,
                                  StatutoryService statutoryService) {
        this.structures = structures;
        this.versions = versions;
        this.loader = loader;
        this.settings = settings;
        this.statutoryService = statutoryService;
    }

    /**
     * Runs Try it on one version.
     *
     * @throws ResourceNotFoundException 404 {@value PayStructureQueryService#VERSION_NOT_FOUND} for an unknown version
     * @throws in.anytimework.atwbackend.shared.exception.BusinessRuleException 422 for a sample value it can't use, a
     *         company value that is not a choice or is outside its limits, a setting missing on {@code asOf}, or an
     *         engine error
     */
    @Transactional(readOnly = true)
    public PayStructureTryView tryIt(UUID versionId, TryPayStructureCommand command) {
        Objects.requireNonNull(versionId, "versionId");
        Objects.requireNonNull(command, "command");
        PayStructureVersion version = versions.findById(versionId)
                .orElseThrow(() -> new ResourceNotFoundException(PayStructureQueryService.VERSION_NOT_FOUND));
        PayStructure structure = structures.findById(version.getPayStructureId())
                .orElseThrow(() -> new ResourceNotFoundException(DraftGuard.STRUCTURE_NOT_FOUND));
        PayStructureType type = structure.getVacancyType();
        PayStructureSpec spec = loader.loadSpec(versionId, type);
        LocalDate asOf = command.asOf() != null ? command.asOf() : defaultAsOf(version);

        // 1. The sample: defaults, ranges and company choices, every problem at once.
        List<ApiError.FieldError> problems = new ArrayList<>();
        TrySample sample = sample(type, command, problems);
        Map<UUID, BigDecimal> chosen = new LinkedHashMap<>();
        Map<UUID, BigDecimal> used = companyValues(spec, command.companyValues(), chosen, problems);
        BigDecimal fee = command.serviceFeePercent() != null ? command.serviceFeePercent()
                : PayStructureSettingsReader.DEFAULT_SERVICE_FEE_PERCENT;
        if (fee.signum() < 0 || fee.compareTo(HUNDRED) > 0 || decimals(fee) > MAX_DECIMALS) {
            problems.add(new ApiError.FieldError("serviceFeePercent", FEE_INVALID));
        }
        PayStructureRefusals.throwIfAny(problems, PayStructureTryService::severalProblems);

        // 2. The settings on asOf (design D3): a missing one is a 422 naming it, never a 500.
        PayStructureSettingsReader.EngineSettings engineSettings = settings.engineSettings(asOf, fee);
        if (!engineSettings.complete()) {
            PayStructureRefusals.throwIfAny(engineSettings.missingLabels().stream()
                    .map(label -> new ApiError.FieldError(null, "No value for “" + label + "” on "
                            + PayText.date(asOf) + "."))
                    .toList(), PayStructureTryService::severalProblems);
        }

        // 3. The version as the engine may use it, and the law in force on asOf with this version's switch row.
        EnginePreparation prepared = PayStructureRules.prepareForEngine(spec);
        List<StatutoryCategoryView> categories = statutoryService.listCategories(asOf);
        StatutoryLaw law = StatutoryLawMapper.toLaw(prepared.sanitizedSpec(), categories);

        // 4. The engine. Its error (no Basic Pay, no balance) is the answer, verbatim.
        PayResult result = PayCalculator.calculate(new PayInput(prepared.sanitizedSpec(), credit(type, sample, law),
                chosen, law, engineSettings.settings(), prepared.structureNotes()));
        if (result.hasError()) {
            PayStructureRefusals.throwIfAny(List.of(new ApiError.FieldError(null, result.error())),
                    PayStructureTryService::severalProblems);
        }

        PayStructureTryView.InputsUsed inputsUsed = new PayStructureTryView.InputsUsed(sample.payRate(),
                sample.hours(), sample.units(), sample.daysInMonth(),
                type == PayStructureType.SALARY ? sample.workedShifts() : null, sample.minimumDailyWage(),
                sample.workerAge(), sample.esicEligible(), sample.nightShift(), sample.employeePfAlreadyThisMonth(),
                used);
        return new PayStructureTryView(structure.getId(), type, version.getId(), version.getVersionNo(),
                version.getState(), asOf, inputsUsed, settings.assumptions(asOf, fee), fee,
                engineSettings.settings().gstPercent(), versionsUsed(spec, categories), result);
    }

    /**
     * Design §8.4: today (IST) for a draft; for an activated version the later of today and its own date, so a
     * version that starts next month is tried with next month's law and settings.
     */
    private LocalDate defaultAsOf(PayStructureVersion version) {
        LocalDate today = loader.today();
        LocalDate from = version.getEffectiveFrom();
        return version.isActive() && from != null && from.isAfter(today) ? from : today;
    }

    /**
     * The engine's sample after the defaults. Fields the type does not use are ignored, even when out of range:
     * hours on Salary, units outside Piece Rate, worked shifts outside Salary. Every problem is added to
     * {@code problems}; when there is one, the returned sample only carries placeholders and is never used.
     */
    private static TrySample sample(PayStructureType type, TryPayStructureCommand c,
                                    List<ApiError.FieldError> problems) {
        BigDecimal payRate = c.payRate();
        if (payRate == null || payRate.signum() < 0) {
            problems.add(new ApiError.FieldError("payRate", PAY_RATE_INVALID));
        }
        BigDecimal units = null;
        if (type == PayStructureType.PIECE_RATE) {
            units = c.units();
            if (units == null || units.signum() < 0) {
                problems.add(new ApiError.FieldError("units", UNITS_INVALID));
            }
        }
        BigDecimal minimumDailyWage = c.minimumDailyWage();
        if (minimumDailyWage == null || minimumDailyWage.signum() < 0) {
            problems.add(new ApiError.FieldError("minimumDailyWage", MINIMUM_WAGE_INVALID));
        }
        BigDecimal hours = null;
        if (type != PayStructureType.SALARY) {
            hours = c.hours() != null ? c.hours() : defaultHours(type);
            if (hours.signum() <= 0 || hours.compareTo(MAX_HOURS) > 0) {
                problems.add(new ApiError.FieldError("hours", HOURS_INVALID));
            }
        }
        int daysInMonth = c.daysInMonth() != null ? c.daysInMonth() : DEFAULT_DAYS_IN_MONTH;
        if (daysInMonth < 28 || daysInMonth > 31) {
            problems.add(new ApiError.FieldError("daysInMonth", DAYS_INVALID));
        }
        // Any type other than Salary is one day credit; the engine counts it as one shift whatever is sent.
        int workedShifts = 1;
        if (type == PayStructureType.SALARY) {
            workedShifts = c.workedShifts() != null ? c.workedShifts() : DEFAULT_WORKED_SHIFTS;
            if (workedShifts < 0 || workedShifts > 31) {
                problems.add(new ApiError.FieldError("workedShifts", SHIFTS_INVALID));
            }
        }
        int workerAge = c.workerAge() != null ? c.workerAge() : DEFAULT_WORKER_AGE;
        if (workerAge < 0 || workerAge > 120) {
            problems.add(new ApiError.FieldError("workerAge", AGE_INVALID));
        }
        BigDecimal pfSoFar = c.employeePfAlreadyThisMonth() != null ? c.employeePfAlreadyThisMonth() : BigDecimal.ZERO;
        if (pfSoFar.signum() < 0) {
            problems.add(new ApiError.FieldError("employeePfAlreadyThisMonth", PF_INVALID));
        }
        if (!problems.isEmpty()) {
            return null;
        }
        return new TrySample(payRate, hours, units, daysInMonth, workedShifts, minimumDailyWage, workerAge,
                c.esicEligible() == null || c.esicEligible(), Boolean.TRUE.equals(c.nightShift()), pfSoFar);
    }

    /**
     * The engine's credit for the sample (design D13, R3): a Salary month for Salary, else one worked day. The
     * "eligible" box applies to every category whose rule is {@code WAGE_LIMIT}, and "Employee PF already this month"
     * to every Worker row with a wage ceiling, as Try it has always shown them.
     */
    private static PayInput.Credit credit(PayStructureType type, TrySample sample, StatutoryLaw law) {
        Set<UUID> notEligible = sample.esicEligible() ? Set.of() : law.categories().stream()
                .filter(c -> c.eligibilityRule() == EligibilityRule.WAGE_LIMIT)
                .map(StatutoryLaw.Category::id)
                .collect(Collectors.toUnmodifiableSet());
        Map<UUID, BigDecimal> already = new LinkedHashMap<>();
        law.categories().forEach(c -> c.rows().stream()
                .filter(r -> r.paidBy() == PaidBy.WORKER && r.wageCeiling() != null)
                .forEach(r -> already.put(r.componentId(), sample.employeePfAlreadyThisMonth())));
        CreditKind kind = type == PayStructureType.SALARY ? CreditKind.SALARY_MONTH : CreditKind.DAY;
        return new PayInput.Credit(kind, sample.payRate(), sample.hours(), sample.units(), sample.daysInMonth(),
                sample.workedShifts(), sample.minimumDailyWage(), sample.workerAge(), notEligible, sample.nightShift(),
                already, null);
    }

    /** The Try-it form's values after the defaults (design §8.4), as {@code inputsUsed} echoes them. */
    private record TrySample(BigDecimal payRate, BigDecimal hours, BigDecimal units, int daysInMonth,
                             int workedShifts, BigDecimal minimumDailyWage, int workerAge, boolean esicEligible,
                             boolean nightShift, BigDecimal employeePfAlreadyThisMonth) {
    }

    /** Design §8.4: 8 paid hours on a Daily or Piece Rate day, 1 on Hourly (the form rules' sample defaults). */
    private static BigDecimal defaultHours(PayStructureType type) {
        return type == PayStructureType.HOURLY ? BigDecimal.ONE : new BigDecimal("8");
    }

    /**
     * Checks the company's values against the version's choices (rules §10: Active Benefits / Extra Pay with lower <
     * upper limit) and fills {@code chosen} with the valid, non-empty ones for the engine.
     *
     * @return every choice with the value used (the request's, else the default), for {@code inputsUsed}
     */
    private static Map<UUID, BigDecimal> companyValues(PayStructureSpec spec, Map<UUID, BigDecimal> sent,
                                                       Map<UUID, BigDecimal> chosen,
                                                       List<ApiError.FieldError> problems) {
        Map<UUID, ComponentSpec> choices = new LinkedHashMap<>();
        PayStructureRules.companyChoices(spec).forEach(c -> choices.put(c.componentId(), c));
        for (Map.Entry<UUID, BigDecimal> entry : sent.entrySet()) {
            UUID id = entry.getKey();
            BigDecimal value = entry.getValue();
            String field = "companyValues[" + id + "]";
            ComponentSpec choice = id == null ? null : choices.get(id);
            if (choice == null) {
                problems.add(new ApiError.FieldError(field, id + " is not a company choice in this version."));
            } else if (value != null) {
                PayUnits.Unit unit = PayUnits.unitOf(choice.method());
                if (decimals(value) > MAX_DECIMALS) {
                    // TODO(1b-question): proposed text; design §8.4 only says "at most 4 dp".
                    problems.add(new ApiError.FieldError(field, choice.name() + " can have at most " + MAX_DECIMALS
                            + " decimals."));
                } else if (value.compareTo(choice.companyMin()) < 0 || value.compareTo(choice.companyMax()) > 0) {
                    problems.add(new ApiError.FieldError(field, choice.name() + " must be between "
                            + PayUnits.fmtu(choice.companyMin(), unit) + " and "
                            + PayUnits.fmtu(choice.companyMax(), unit) + "."));
                } else {
                    chosen.put(id, value);
                }
            }
        }
        Map<UUID, BigDecimal> used = new LinkedHashMap<>();
        choices.forEach((id, c) -> used.put(id, chosen.getOrDefault(id, c.value())));
        return used;
    }

    /**
     * The statutory versions whose rows the engine applied (design §8.4 step 6): each category with a version in force
     * on {@code asOf} that makes it active, and switched on in this version.
     */
    private static List<PayStructureTryView.StatutoryVersionUsed> versionsUsed(PayStructureSpec spec,
                                                                             List<StatutoryCategoryView> categories) {
        return categories.stream()
                .filter(c -> PayStructureLoader.activeInLaw(c) && spec.switchedOn(c.id()))
                .map(c -> new PayStructureTryView.StatutoryVersionUsed(c.id(), c.code(), c.name(), c.inForce().id(),
                        c.inForce().effectiveFrom()))
                .toList();
    }

    /** Decimals actually used: {@code 8.3300} has 2, {@code 1E+1} has 0. */
    private static int decimals(BigDecimal value) {
        return Math.max(0, value.stripTrailingZeros().scale());
    }
}
