package in.anytimework.atwbackend.payroll.credit.application;

import in.anytimework.atwbackend.payroll.application.lookup.NightShiftWindow;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest.DayKind;
import in.anytimework.atwbackend.payroll.engine.CreditKind;
import in.anytimework.atwbackend.payroll.engine.PayCalculator;
import in.anytimework.atwbackend.payroll.engine.PayInput;
import in.anytimework.atwbackend.payroll.engine.PayText;
import in.anytimework.atwbackend.payroll.engine.StatutoryAge;
import in.anytimework.atwbackend.payroll.engine.StatutoryLaw;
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
import java.time.Duration;
import java.time.LocalDate;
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

    CreditRulesLoader(PayRulesReader payRules, PayStructureSettingsReader engineSettings, PayrollSettingReader settings,
                      WorkerLookupService workers, StatutoryEligibilityService eligibility, ObjectMapper objectMapper) {
        this.payRules = payRules;
        this.engineSettings = engineSettings;
        this.settings = settings;
        this.workers = workers;
        this.eligibility = eligibility;
        this.objectMapper = objectMapper;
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
        BigDecimal units = null;
        if (type == PayStructureType.PIECE_RATE) {
            units = request.day().unitsCompleted();
            if (units == null) {
                throw new BusinessRuleException("The units for " + PayText.date(date) + " aren't approved yet.");
            }
        }
        BigDecimal overtimeHours = request.day().overtimeMinutes() == null ? BigDecimal.ZERO
                : BigDecimal.valueOf(request.day().overtimeMinutes()).divide(SIXTY, PayCalculator.MC).stripTrailingZeros();
        boolean worked = request.day().kind() == DayKind.WORKED;
        return new CreditRules(request, terms, law, engine, monthDays, minimumWage.rate().id(),
                minimumWage.rate().minDailyRate(), profile, age, decided, hours, units, overtimeHours,
                window.overlaps(request.shift().start(), request.shift().end()), date.lengthOfMonth(),
                worked ? 1 : 0, objectMapper);
    }

    /**
     * The hours the engine pays (plan §18 AI-6): Daily = the shift's paid hours (no half-day, spec §7.9); Hourly and
     * Piece Rate = the actual check-in to check-out time, never more than the shift's paid hours. Paid hours are the
     * shift less an unpaid lunch, the same hours the quote priced.
     */
    private static BigDecimal hours(PayrollIngestionRequest request) {
        PayrollIngestionRequest.Shift shift = request.shift();
        BigDecimal paid = PayRulesReader.paidHours(shift.start(), shift.end(), shift.lunchMinutes(), shift.lunchPaid());
        if (paid.signum() <= 0) {
            throw new BusinessRuleException("The vacancy's shift has no paid hours (its lunch break is as long as the"
                    + " shift).");
        }
        if (request.vacancyType() == PayStructureType.DAILY) {
            return paid;
        }
        PayrollIngestionRequest.Day day = request.day();
        long minutes = Math.max(0, Duration.between(day.checkInAt(), day.checkOutAt()).toMinutes());
        if (minutes == 0) {
            throw new BusinessRuleException("No time was worked on " + PayText.date(day.date())
                    + ": the check-out is not after the check-in.");
        }
        BigDecimal actual = BigDecimal.valueOf(minutes).divide(SIXTY, PayCalculator.MC).stripTrailingZeros();
        return actual.min(paid);
    }

    /**
     * Everything one day's engine runs use, and what each credit saves about them.
     *
     * @param minimumWageRateId the minimum wage rate in force (saved on the credit)
     * @param workedShifts      1 on a worked day, 0 on a Salary paid day off
     */
    record CreditRules(PayrollIngestionRequest request, LockedTerms terms, PreparedLaw law, EngineSettings engine,
                       MonthDays monthDays, UUID minimumWageRateId, BigDecimal minimumDailyWage,
                       WorkerPayrollProfile profile, int workerAge, StatutoryEligibilityService.Result eligibility,
                       BigDecimal hours, BigDecimal units, BigDecimal overtimeHours, boolean nightShift,
                       int daysInMonth, int workedShifts, ObjectMapper objectMapper) {

        /** The engine input for one credit of this day. */
        PayInput input(CreditKind kind, Map<UUID, BigDecimal> alreadyThisMonth) {
            PayInput.Credit credit = new PayInput.Credit(kind, request.payRate(), hours, units, daysInMonth,
                    kind == CreditKind.SALARY_DAY ? workedShifts : 1, minimumDailyWage, workerAge,
                    eligibility.notEligibleCategoryIds(), nightShift, alreadyThisMonth,
                    kind == CreditKind.OVERTIME ? overtimeHours : null);
            return new PayInput(law.forEngine(), credit, terms.companyValues(), law.law(), engine.settings(),
                    law.structureNotes());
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

        /** The credit's snapshot as JSON (plan §18 AI-20). */
        String snapshotJson(CreditKind kind, Map<UUID, BigDecimal> alreadyThisMonth) {
            PayrollIngestionRequest.Trial trial = request.trial();
            CreditSnapshot.Facts facts = new CreditSnapshot.Facts(request.payRate(), hours, units, daysInMonth,
                    kind == CreditKind.SALARY_DAY ? workedShifts : 1, nightShift, minimumDailyWage, workerAge,
                    profile.dateOfBirth() == null, kind == CreditKind.OVERTIME ? overtimeHours : null,
                    Map.copyOf(alreadyThisMonth), trial.inTrialWindow(), trial.paid(), trial.passed());
            CreditSnapshot snapshot = new CreditSnapshot(engine.settings(), monthDays, facts, law.versionsUsed(),
                    eligibility.decisions(), law.structureNotes());
            return objectMapper.writeValueAsString(snapshot);
        }
    }
}
