package in.anytimework.atwbackend.payroll.credit.application;

import in.anytimework.atwbackend.payroll.application.lookup.FestivalLookup;
import in.anytimework.atwbackend.payroll.application.lookup.FestivalLookup.FestivalDay;
import in.anytimework.atwbackend.payroll.application.lookup.NightShiftWindow;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest.DayKind;
import in.anytimework.atwbackend.payroll.engine.CreditKind;
import in.anytimework.atwbackend.payroll.engine.PayCalculator;
import in.anytimework.atwbackend.payroll.engine.PayInput;
import in.anytimework.atwbackend.payroll.engine.PayText;
import in.anytimework.atwbackend.payroll.engine.StatutoryAge;
import in.anytimework.atwbackend.payroll.engine.StatutoryLaw;
import in.anytimework.atwbackend.payroll.festival.application.FestivalPayLimits;
import in.anytimework.atwbackend.payroll.paystructure.application.PayRulesReader;
import in.anytimework.atwbackend.payroll.paystructure.application.PayRulesReader.LockedTerms;
import in.anytimework.atwbackend.payroll.paystructure.application.PayRulesReader.MinimumWage;
import in.anytimework.atwbackend.payroll.paystructure.application.PayRulesReader.PreparedLaw;
import in.anytimework.atwbackend.payroll.paystructure.application.PayStructureSettingsReader;
import in.anytimework.atwbackend.payroll.paystructure.application.PayStructureSettingsReader.EngineSettings;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.settings.application.PayrollSettingReader;
import in.anytimework.atwbackend.payroll.settings.domain.MonthDays;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryEligibilityService;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.worker.application.lookup.WorkerLookupService;
import in.anytimework.atwbackend.worker.application.lookup.WorkerPayrollProfile;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Reads everything one credit day needs, the same way the vacancy quote reads it ({@link PayRulesReader}), so what a
 * worker was promised at publish is what payroll pays (plan "preview = payroll"). Each missing rule stops the day with a
 * message saying what to set up; nothing is guessed. Runs in the caller's transaction (it saves the worker's
 * eligibility decisions).
 */
@Component
class CreditRulesLoader {

    private static final BigDecimal SIXTY = BigDecimal.valueOf(60);

    private final PayRulesReader payRules;
    private final PayStructureSettingsReader engineSettings;
    private final PayrollSettingReader settings;
    private final WorkerLookupService workers;
    private final StatutoryEligibilityService eligibility;
    private final ObjectMapper objectMapper;
    private final FestivalLookup festivals;

    CreditRulesLoader(PayRulesReader payRules, PayStructureSettingsReader engineSettings, PayrollSettingReader settings,
                      WorkerLookupService workers, StatutoryEligibilityService eligibility, ObjectMapper objectMapper,
                      FestivalLookup festivals) {
        this.payRules = payRules;
        this.engineSettings = engineSettings;
        this.settings = settings;
        this.workers = workers;
        this.eligibility = eligibility;
        this.objectMapper = objectMapper;
        this.festivals = festivals;
    }

    /**
     * The rules for {@code request}'s day.
     *
     * @throws BusinessRuleException when a rule the day needs is missing (no locked pay terms on the date, incomplete
     *                               Payroll Settings, no night shift window, no minimum wage, no worked time)
     */
    CreditRules load(PayrollIngestionRequest request) {
        LocalDate date = request.day().date();
        PayStructureType type = request.vacancyType();
        LockedTerms terms = payRules.lockedTerms(request.vacancyId(), type, date)
                .orElseThrow(() -> new BusinessRuleException("No locked pay terms for this vacancy on "
                        + PayText.date(date) + ": its pay terms start on the day it was published."));
        EngineSettings engine = engineSettings.engineSettings(date, null);
        if (!engine.complete()) {
            throw new BusinessRuleException("Payroll Settings are incomplete on " + PayText.date(date) + ": set "
                    + String.join(", ", engine.missingLabels()) + ".");
        }
        NightShiftWindow window = settings.nightShiftWindow(date)
                .orElseThrow(() -> new BusinessRuleException("The night shift window isn't set in Payroll Settings on "
                        + PayText.date(date) + "."));
        MonthDays monthDays = settings.monthDays(date).orElse(MonthDays.CALENDAR);
        PreparedLaw law = payRules.law(terms.spec(), request.designationId(), date);
        MinimumWage minimumWage = payRules.minimumWage(request.designationId(), request.companyId(),
                request.companyAddressId(), date);
        if (minimumWage.problem() != null) {
            throw new BusinessRuleException(minimumWage.problem().message(), List.of(minimumWage.problem()));
        }
        WorkerPayrollProfile profile = workers.payrollProfile(request.workerId());
        int age = profile.dateOfBirth() == null ? 0 : StatutoryAge.forRules(profile.dateOfBirth(), date);
        StatutoryEligibilityService.Result decided = eligibility.decide(request.workerId(), date, law.law());
        BigDecimal hours = type == PayStructureType.SALARY ? null : hours(request);
        BigDecimal units = type == PayStructureType.PIECE_RATE ? pieceRateUnits(request.day()) : null;
        return new CreditRules(request, terms, law, engine, monthDays, minimumWage.rate().id(),
                minimumWage.rate().minDailyRate(), profile, age, decided, hours, units,
                overtimeHours(request.day().overtimeMinutes()),
                window.overlaps(request.shift().start(), request.shift().end()), date.lengthOfMonth(),
                workedShifts(request.day()), dayShare(request), festival(request, terms), objectMapper);
    }

    /**
     * The day's festival (step 2f, plan §18 AY), checked: it must still be the festival that covers the vacancy on the
     * date (a festival is locked from its date, so a mismatch means the day was sent with stale facts), with the
     * Festival Pay of the day's pay terms. {@code null} when the day is no festival.
     *
     * @throws BusinessRuleException when the day names a festival that no longer covers it
     */
    private FestivalPay festival(PayrollIngestionRequest request, LockedTerms terms) {
        UUID festivalId = request.day().festivalId();
        if (festivalId == null) {
            return null;
        }
        LocalDate date = request.day().date();
        FestivalDay day = festivals.festivals(request.companyId(), request.vacancyId(), request.companyAddressId(),
                date, date).get(date);
        if (day == null || !day.festivalId().equals(festivalId)) {
            throw new BusinessRuleException("The festival of " + PayText.date(date) + " changed after the day was"
                    + " sent, so the day can't be paid yet: it is sent again on its next event or by the nightly"
                    + " payroll walk.");
        }
        return FestivalPay.of(day, FestivalPayLimits.of(terms.spec()).orElse(null));
    }

    /**
     * A day's festival as crediting uses it (step 2f).
     *
     * @param componentId the pay terms' active Festival Pay component; {@code null} when they pay no Festival Pay (the
     *                    festival then pays no extra: a Salary worker is still paid the day)
     * @param lower       the terms' lowest allowed multiplier; {@code null} with {@code componentId}
     * @param upper       the terms' highest allowed multiplier; {@code null} with {@code componentId}
     */
    record FestivalPay(UUID festivalId, String name, BigDecimal multiplier, UUID componentId, BigDecimal lower,
                       BigDecimal upper) {

        static FestivalPay of(FestivalDay day, FestivalPayLimits limits) {
            return new FestivalPay(day.festivalId(), day.name(), day.multiplier(),
                    limits == null ? null : limits.componentId(), limits == null ? null : limits.lower(),
                    limits == null ? null : limits.upper());
        }

        /** Whether the terms pay Festival Pay but the multiplier is outside their limits (AY-3: nothing is clamped). */
        boolean outsideLimits() {
            return componentId != null && (multiplier.compareTo(lower) < 0 || multiplier.compareTo(upper) > 0);
        }

        /** The pay terms' company values with Festival Pay set to the festival's multiplier (AY-3). */
        Map<UUID, BigDecimal> companyValues(Map<UUID, BigDecimal> termsValues) {
            if (componentId == null) {
                return termsValues;
            }
            Map<UUID, BigDecimal> values = new HashMap<>(termsValues);
            values.put(componentId, multiplier);
            return Map.copyOf(values);
        }

        CreditSnapshot.Festival pin() {
            return new CreditSnapshot.Festival(festivalId, name, multiplier, componentId);
        }
    }

    // ---- the day's facts as the engine takes them -------------------------------------------------------------------
    // The ONE place each formula lives: a new credit (load) and a correction's target (CreditReplayLoader, plan §18 AS)
    // both use them, so a corrected day is worked out exactly the way the day itself would have been.

    /**
     * The units a Piece Rate day is paid for: its approved units (0 when they were rejected).
     *
     * @throws BusinessRuleException when the day's units aren't decided yet
     */
    static BigDecimal pieceRateUnits(PayrollIngestionRequest.Day day) {
        if (day.unitsCompleted() == null) {
            throw new BusinessRuleException("The units for " + PayText.date(day.date()) + " aren't approved yet.");
        }
        return day.unitsCompleted();
    }

    /** Approved overtime minutes as hours, exactly (minutes ÷ 60); none counts as 0. */
    static BigDecimal overtimeHours(Integer overtimeMinutes) {
        return overtimeMinutes == null ? BigDecimal.ZERO
                : BigDecimal.valueOf(overtimeMinutes).divide(SIXTY, PayCalculator.MC).stripTrailingZeros();
    }

    /**
     * The day's share of the shift (plan §18 AJ-8): a worked day's minutes inside the shift over the shift's span; a
     * paid day off is a whole day (1). An absence earns nothing for its time, so nothing asks for its share.
     */
    static BigDecimal dayShare(PayrollIngestionRequest request) {
        return request.day().kind() == DayKind.WORKED ? request.shift().share(request.day().minutesInShift())
                : BigDecimal.ONE;
    }

    /**
     * The worked shifts of a Salary day: 1 only when the worker was there for some of the shift (a week-off worked
     * after the shift ended is paid like a day off, with no shift Extra Pay), else 0.
     */
    static int workedShifts(PayrollIngestionRequest.Day day) {
        return day.kind() == DayKind.WORKED && day.minutesInShift() > 0 ? 1 : 0;
    }

    /**
     * The share one credit of a day pays: the day's share, except an overtime credit (per hour on the whole day's rate)
     * and a Salary week-off's own day (a week-off is paid whole whether or not the worker came, plan §18 AI-3, so
     * working part of it never pays less than staying home; only its Week-off Work credit follows the share). Both
     * are 1.
     */
    static BigDecimal shareOf(CreditKind kind, boolean dayOff, BigDecimal dayShare) {
        if (kind == CreditKind.OVERTIME || (kind == CreditKind.SALARY_DAY && dayOff)) {
            return BigDecimal.ONE;
        }
        return dayShare;
    }

    /**
     * The hours of one whole shift for Daily, Hourly and Piece Rate (plan §18 AJ-7): the shift less an unpaid lunch,
     * the hours the quote priced. A part day is paid by its share of the shift ({@link CreditRules#share}), never by
     * check-in to check-out, so time before the shift and an unpaid lunch are never paid (a 22 Dec bug).
     */
    private static BigDecimal hours(PayrollIngestionRequest request) {
        PayrollIngestionRequest.Shift shift = request.shift();
        BigDecimal paid = PayRulesReader.paidHours(shift.start(), shift.end(), shift.lunchMinutes(), shift.lunchPaid());
        if (paid.signum() <= 0) {
            throw new BusinessRuleException("The vacancy's shift has no paid hours (its lunch break is as long as the"
                    + " shift).");
        }
        return paid;
    }

    /**
     * Everything one day's engine runs use, and what each credit saves about them.
     *
     * @param minimumWageRateId the minimum wage rate in force (saved on the credit)
     * @param workedShifts      1 on a day worked inside the shift, 0 on a Salary paid day off (or a week-off worked
     *                          only outside the shift)
     * @param share             the day's share of the shift (plan §18 AJ-8): 1 for a whole day or a paid day off, 0 for
     *                          a worked day with no minute inside the shift ({@link #shareOf} decides per credit)
     */
    record CreditRules(PayrollIngestionRequest request, LockedTerms terms, PreparedLaw law, EngineSettings engine,
                       MonthDays monthDays, UUID minimumWageRateId, BigDecimal minimumDailyWage,
                       WorkerPayrollProfile profile, int workerAge, StatutoryEligibilityService.Result eligibility,
                       BigDecimal hours, BigDecimal units, BigDecimal overtimeHours, boolean nightShift,
                       int daysInMonth, int workedShifts, BigDecimal share, FestivalPay festival,
                       ObjectMapper objectMapper) {

        /** The engine input for one credit of this day. */
        PayInput input(CreditKind kind, Map<UUID, BigDecimal> alreadyThisMonth) {
            PayInput.Credit credit = new PayInput.Credit(kind, request.payRate(), hours, units, daysInMonth,
                    kind == CreditKind.SALARY_DAY ? workedShifts : 1, minimumDailyWage, workerAge,
                    eligibility.notEligibleCategoryIds(), nightShift, alreadyThisMonth,
                    kind == CreditKind.OVERTIME ? overtimeHours : null, shareOf(kind));
            return new PayInput(law.forEngine(), credit, companyValues(kind), law.law(), engine.settings(),
                    law.structureNotes());
        }

        /** The company values a credit uses: a festival's Festival Work credit pays the festival's multiplier. */
        private Map<UUID, BigDecimal> companyValues(CreditKind kind) {
            return kind == CreditKind.FESTIVAL_WORK && festival != null ? festival.companyValues(terms.companyValues())
                    : terms.companyValues();
        }

        /**
         * The statutory rows with a monthly wage ceiling that apply to this worker (today: Employee PF). Their running
         * totals are locked for the month before any credit of the day is worked out (plan §18 AI-13).
         */
        List<UUID> cappedRowIds() {
            return cappedRowIds(law.law(), eligibility.notEligibleCategoryIds());
        }

        static List<UUID> cappedRowIds(StatutoryLaw law, Set<UUID> notEligible) {
            return law.categories().stream()
                    .filter(c -> c.activeInLaw() && c.enabledHere() && !notEligible.contains(c.id()))
                    .flatMap(c -> c.rows().stream())
                    .filter(r -> r.active() && r.wageCeiling() != null && r.wageCeiling().signum() > 0)
                    .map(StatutoryLaw.Row::componentId)
                    .distinct()
                    .toList();
        }

        /** Each statutory row's rate id on the date (what a statutory line saves). */
        Optional<UUID> rateIdOf(UUID statutoryComponentId) {
            return Optional.ofNullable(law.rateIdByComponentId().get(statutoryComponentId));
        }

        /** The share a credit of this day pays ({@link CreditRulesLoader#shareOf(CreditKind, boolean, BigDecimal)}). */
        BigDecimal shareOf(CreditKind kind) {
            return CreditRulesLoader.shareOf(kind, request.day().dayOff(), share);
        }

        /** The credit's snapshot as JSON (plan §18 AI-20). */
        String snapshotJson(CreditKind kind, Map<UUID, BigDecimal> alreadyThisMonth) {
            PayrollIngestionRequest.Trial trial = request.trial();
            CreditSnapshot.Facts facts = new CreditSnapshot.Facts(request.payRate(), hours, units, daysInMonth,
                    kind == CreditKind.SALARY_DAY ? workedShifts : 1, nightShift, minimumDailyWage, workerAge,
                    profile.dateOfBirth() == null, kind == CreditKind.OVERTIME ? overtimeHours : null,
                    Map.copyOf(alreadyThisMonth), trial.inTrialWindow(), trial.paid(), trial.passed(),
                    request.day().minutesInShift(), shareOf(kind));
            CreditSnapshot snapshot = new CreditSnapshot(engine.settings(), monthDays, facts, law.versionsUsed(),
                    eligibility.decisions(), law.structureNotes(),
                    kind == CreditKind.FESTIVAL_WORK && festival != null ? festival.pin() : null);
            return objectMapper.writeValueAsString(snapshot);
        }
    }
}
