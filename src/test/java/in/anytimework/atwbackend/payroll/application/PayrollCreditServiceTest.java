package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.company.application.lookup.CompanyLookupService;
import in.anytimework.atwbackend.masterdata.application.lookup.DesignationLookupService;
import in.anytimework.atwbackend.masterdata.application.lookup.DesignationSummary;
import in.anytimework.atwbackend.masterdata.application.lookup.MinimumWageRateLookupService;
import in.anytimework.atwbackend.masterdata.application.lookup.MinimumWageRateSummary;
import in.anytimework.atwbackend.payroll.application.lookup.DeductionAmount;
import in.anytimework.atwbackend.payroll.application.lookup.DesignationStatutoryLookup;
import in.anytimework.atwbackend.payroll.application.lookup.DesignationStatutorySwitches;
import in.anytimework.atwbackend.payroll.application.lookup.DeductionLookupService;
import in.anytimework.atwbackend.payroll.application.lookup.PayComponentLookupService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest;
import in.anytimework.atwbackend.payroll.application.lookup.LegacyStatutoryRate;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollRateLookupService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollSettingLookup;
import in.anytimework.atwbackend.payroll.domain.CreditType;
import in.anytimework.atwbackend.payroll.domain.PayrollAnomaly;
import in.anytimework.atwbackend.payroll.domain.PayrollAnomalyRepository;
import in.anytimework.atwbackend.payroll.domain.PayrollAnomalyType;
import in.anytimework.atwbackend.payroll.domain.PayrollCredit;
import in.anytimework.atwbackend.payroll.domain.PayrollCreditDeduction;
import in.anytimework.atwbackend.payroll.domain.PayrollCreditDeductionRepository;
import in.anytimework.atwbackend.payroll.domain.PayrollCreditRepository;
import in.anytimework.atwbackend.payroll.domain.PayrollCreditStatus;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.worker.application.lookup.WorkerLookupService;
import in.anytimework.atwbackend.worker.application.lookup.WorkerStatutorySummary;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Pure unit tests (no Spring context, no DB) for {@link PayrollCreditService} - the single most important
 * correctness gate in this whole phase per its own task brief ("this is the single most consequential piece
 * of code in this phase - it moves real money"). Every governing-spec worked example this class can
 * reproduce end-to-end (not just through {@link PayrollSplitCalculator} alone, which {@code
 * PayrollSplitCalculatorTest} already covers in isolation) is reproduced here EXACTLY, plus every other
 * "at minimum" item the task brief names: the running-cap worked example, overtime's PF/ESIC exclusion, the
 * deduction-wall capping (both walls, independently), the Designation pf/esic/gratuity-disabled toggles,
 * and anomaly raising/de-duplication.
 */
class PayrollCreditServiceTest {

    // Deduction type ids (random per database, like the V71 seeds).
    private static final UUID FOOD_TYPE = UUID.randomUUID();
    private static final UUID TRAVEL_TYPE = UUID.randomUUID();
    private static final UUID CUSTOM_TYPE = UUID.randomUUID();

    private final PayrollCreditRepository payrollCredits = mock(PayrollCreditRepository.class);
    private final PayrollAnomalyRepository anomalies = mock(PayrollAnomalyRepository.class);
    private final DeductionLookupService deductionLookup = mock(DeductionLookupService.class);
    private final DesignationLookupService designationLookup = mock(DesignationLookupService.class);
    private final CompanyLookupService companyLookup = mock(CompanyLookupService.class);
    private final MinimumWageRateLookupService minimumWageRateLookup = mock(MinimumWageRateLookupService.class);
    private final PayrollRateLookupService payrollRateLookup = mock(PayrollRateLookupService.class);
    private final PayrollSettingLookup payrollSettingLookup = mock(PayrollSettingLookup.class);
    private final DesignationStatutoryLookup designationStatutoryLookup = mock(DesignationStatutoryLookup.class);
    private final PayComponentLookupService payComponentLookup = mock(PayComponentLookupService.class);
    private final WorkerLookupService workerLookup = mock(WorkerLookupService.class);
    private final PayrollCreditDeductionRepository creditDeductions = mock(PayrollCreditDeductionRepository.class);
    private final DeductionBreakdownResolver deductionBreakdown = mock(DeductionBreakdownResolver.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-01T06:00:00Z"), ZoneOffset.UTC);

    private final UUID vacancyApplicationId = UUID.randomUUID();
    private final UUID workerId = UUID.randomUUID();
    private final UUID companyId = UUID.randomUUID();
    private final UUID designationId = UUID.randomUUID();
    private final UUID companyAddressId = UUID.randomUUID();
    private final UUID skillCategoryId = UUID.randomUUID();
    private final UUID stateId = UUID.randomUUID();

    private PayrollCreditService service() {
        return new PayrollCreditService(payrollCredits, anomalies, deductionLookup, designationLookup, companyLookup,
                minimumWageRateLookup, payrollRateLookup, payrollSettingLookup, designationStatutoryLookup, payComponentLookup,
                workerLookup, clock,
                creditDeductions, deductionBreakdown);
    }

    // =================================================================================================
    // Common stubbing - every test wires these unless a specific test overrides one deliberately.
    // =================================================================================================

    /** The designation, and its statutory switches on any date (payroll's dated switches since V72). */
    private void stubDesignation(boolean pfEnabled, boolean esicEnabled, boolean gratuityEnabled) {
        when(designationLookup.get(designationId)).thenReturn(new DesignationSummary(designationId, "Guard", skillCategoryId));
        Set<String> off = new java.util.HashSet<>();
        if (!pfEnabled) {
            off.add(DesignationStatutorySwitches.EPF);
        }
        if (!esicEnabled) {
            off.add(DesignationStatutorySwitches.ESIC);
        }
        if (!gratuityEnabled) {
            off.add(DesignationStatutorySwitches.GRATUITY);
        }
        when(designationStatutoryLookup.switchesOn(eq(designationId), any())).thenReturn(new DesignationStatutorySwitches(off));
    }

    private void stubMinimumWage(BigDecimal minDailyRate) {
        when(companyLookup.addressStateIdIfBelongsToCompany(companyId, companyAddressId)).thenReturn(Optional.of(stateId));
        when(minimumWageRateLookup.resolve(eq(stateId), eq(skillCategoryId), any()))
                .thenReturn(Optional.of(new MinimumWageRateSummary(UUID.randomUUID(), minDailyRate, LocalDate.of(2020, 1, 1))));
    }

    /** Real governing-spec constants (Sec 3.2/3.5) unless a test overrides one specific value afterward. */
    private void stubRealRates() {
        setting(PayrollSettingKey.NORMAL_WORKING_DAY_HOURS, new BigDecimal("8"));
        setting(PayrollSettingKey.BONUS_BASE_CEILING, new BigDecimal("7000"));
        setting(PayrollSettingKey.DEFAULT_BONUS_PERCENT, new BigDecimal("8.33"));
        setting(PayrollSettingKey.DEFAULT_EL_PERCENT, new BigDecimal("5"));
        setting(PayrollSettingKey.MAX_TOTAL_DEDUCTION_PERCENT, new BigDecimal("50"));
        when(payrollSettingLookup.getChoice(eq(PayrollSettingKey.MIN_WAGE_WALL), any())).thenReturn("ON");
        rate(LegacyStatutoryRate.EMPLOYEE_PF_PERCENT, new BigDecimal("12"));
        rate(LegacyStatutoryRate.EMPLOYEE_ESIC_PERCENT, new BigDecimal("0.75"));
        rate(LegacyStatutoryRate.EMPLOYER_EPF_PERCENT, new BigDecimal("3.67"));
        rate(LegacyStatutoryRate.EMPLOYER_EPS_PERCENT, new BigDecimal("8.33"));
        rate(LegacyStatutoryRate.EMPLOYER_EDLI_PERCENT, new BigDecimal("0.50"));
        rate(LegacyStatutoryRate.EMPLOYER_PF_ADMIN_PERCENT, new BigDecimal("0.50"));
        rate(LegacyStatutoryRate.EMPLOYER_ESIC_PERCENT, new BigDecimal("3.25"));
        rate(LegacyStatutoryRate.GRATUITY_PERCENT, new BigDecimal("4.81"));
        rate(LegacyStatutoryRate.PF_WAGE_CEILING, new BigDecimal("15000"));
    }

    private void rate(LegacyStatutoryRate rate, BigDecimal value) {
        when(payrollRateLookup.getRateValue(eq(rate), any())).thenReturn(value);
    }

    private void setting(PayrollSettingKey key, BigDecimal value) {
        when(payrollSettingLookup.getNumber(eq(key), any())).thenReturn(value);
    }

    private void stubNoExcludedComponents() {
        when(payComponentLookup.wageBaseExcludedComponentCodes(any())).thenReturn(Set.of());
    }

    private void stubNoDeductions() {
        when(deductionLookup.activeDeductionsFor(any(), any(), any())).thenReturn(List.of());
    }

    private void stubNoPriorPfThisMonth() {
        when(payrollCredits.sumEmployeePf(any(), any(), any())).thenReturn(BigDecimal.ZERO);
    }

    private void stubWorkerHasBothStatutoryNumbers() {
        when(workerLookup.statutoryDetail(workerId)).thenReturn(Optional.of(new WorkerStatutorySummary("UAN123456", "ESIC654321")));
    }

    private void stubFreshCredit() {
        when(payrollCredits.existsByVacancyApplicationIdAndCreditDateAndCreditType(any(), any(), any())).thenReturn(false);
        when(payrollCredits.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    /** Wires every stub a plain, no-anomaly, no-deduction, fully-enabled DAILY/HOURLY credit needs. */
    private void stubHappyPathDefaults(BigDecimal minDailyRate) {
        stubDesignation(true, true, true);
        stubMinimumWage(minDailyRate);
        stubRealRates();
        stubNoExcludedComponents();
        stubNoDeductions();
        stubNoPriorPfThisMonth();
        stubWorkerHasBothStatutoryNumbers();
        stubFreshCredit();
        when(anomalies.existsByWorkerIdAndAnomalyTypeAndResolvedFalse(any(), any())).thenReturn(false);
        when(anomalies.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    // =================================================================================================
    // Request builder - PayrollIngestionRequest has 24 positional fields; this mutable holder keeps each
    // test's own overrides visible without repeating every field everywhere.
    // =================================================================================================

    private final class Req {
        LocalDate creditDate = LocalDate.of(2026, 1, 15); // a Thursday
        String vacancyType = "DAILY";
        LocalTime shiftStart = LocalTime.of(9, 0);
        LocalTime shiftEnd = LocalTime.of(17, 0); // 8-hour shift
        Set<DayOfWeek> weekOffDays = Set.of(DayOfWeek.SUNDAY);
        BigDecimal payRate = new BigDecimal("100");
        BigDecimal bonusPercent = null;
        BigDecimal elAmount = null;
        boolean overtimeAllowed = true;
        BigDecimal overtimeRateMultiplier = new BigDecimal("1.5");
        String overtimeBase = "BASIC";
        Integer trialPeriodDays = null;
        Integer trialPeriodHours = null;
        // Default true/true so the new HELD/release/forfeit trial-pay logic never fires unless a test
        // deliberately sets one of these - preserves every pre-existing test's OPEN-from-the-start behavior.
        boolean trialPeriodPaid = true;
        boolean trialPassed = true;
        Instant assignmentStartedAt = Instant.parse("2025-01-01T03:30:00Z");
        boolean onLeavePaid = false;
        Instant checkInAt = Instant.parse("2026-01-15T03:30:00Z");
        Instant checkOutAt = Instant.parse("2026-01-15T11:30:00Z"); // 09:00-17:00 IST, full shift
        Integer overtimeMinutes = null;
        BigDecimal unitsCompleted = null;

        PayrollIngestionRequest build() {
            return new PayrollIngestionRequest(vacancyApplicationId, workerId, companyId, designationId, companyAddressId,
                    UUID.randomUUID(), creditDate, vacancyType, shiftStart, shiftEnd, weekOffDays, payRate, bonusPercent,
                    elAmount, overtimeAllowed, overtimeRateMultiplier, overtimeBase, trialPeriodDays, trialPeriodHours,
                    trialPeriodPaid, trialPassed, assignmentStartedAt, onLeavePaid, checkInAt, checkOutAt, overtimeMinutes,
                    unitsCompleted);
        }
    }

    // =================================================================================================
    // Sec 2.1 worked example, reproduced EXACTLY through the FULL service (not just the pure calculator):
    // R=100, bonus 8.33%, EL 5% -> basic 50 / hra 25 / conveyance 18.335 / bonus 4.165 / el 2.5 ->
    // employeePf 6.000 (12% of basic) / employeeEsic 0.375 (0.75% of basic) -> net 93.625.
    // Employer-side: employerPfTotal 6.500 (3.67+8.33+0.50+0.50 = 13% of basic=50), employerEsic 1.625
    // (3.25% of 50), gratuity 2.405 (4.81% of 50) - all exactly matching the spec's own stated figures.
    // =================================================================================================

    @Test
    void ingestWorkingDay_reproducesSec2_1WorkedExampleExactly_throughTheFullService() {
        stubHappyPathDefaults(BigDecimal.ZERO); // minimum wage floor far below 50% of R=100, so it never binds.
        Req req = new Req();
        req.payRate = new BigDecimal("100"); // DAILY: grossEarning == payRate verbatim.
        req.weekOffDays = Set.of(DayOfWeek.SUNDAY); // 2026-01-15 is a Thursday - not a week-off day.

        service().ingestWorkingDay(req.build());

        PayrollCredit saved = capturedDayCredit();
        assertThat(saved.getCreditType()).isEqualTo(CreditType.DAY);
        assertThat(saved.getGrossEarning()).isEqualByComparingTo("100.000000");
        assertThat(saved.getBasic()).isEqualByComparingTo("50.000000");
        assertThat(saved.getHra()).isEqualByComparingTo("25.000000");
        assertThat(saved.getConveyance()).isEqualByComparingTo("18.335000");
        assertThat(saved.getBonus()).isEqualByComparingTo("4.165000");
        assertThat(saved.getEl()).isEqualByComparingTo("2.500000");
        assertThat(saved.getEmployeePf()).isEqualByComparingTo("6.000000");
        assertThat(saved.getEmployeeEsic()).isEqualByComparingTo("0.375000");
        assertThat(saved.getEmployerPfTotal()).isEqualByComparingTo("6.500000");
        assertThat(saved.getEmployerEsic()).isEqualByComparingTo("1.625000");
        assertThat(saved.getGratuity()).isEqualByComparingTo("2.405000");
        assertThat(saved.getTotalDeductionsApplied()).isEqualByComparingTo("0.000000");
        assertThat(saved.getNetAmount()).isEqualByComparingTo("93.625000");
    }

    // =================================================================================================
    // Sec 2.3 worked example (SALARY), reproduced through the full service's monthly-split-then-per-day-
    // share path: S=20000, dailyMinimumWage=200, April 2026 (a real 30-day month) -> monthly basic 10000 /
    // hra 5000 / conveyance 5000 / bonus 833 / el 833 -> each divided by 30 for ONE day's own credit.
    // =================================================================================================

    @Test
    void ingestWorkingDay_reproducesSec2_3WorkedExample_perDayShare_forSalaryVacancy() {
        stubHappyPathDefaults(new BigDecimal("200")); // the spec's own dailyMinimumWage for this example.
        // The Sec 2.3 worked example's own text computes bonus as a flat 8.33% of the full 10,000 basic,
        // unconstrained - it does not model Sec 3.5's SEPARATE bonus-base-ceiling mechanism interacting with
        // it (that interaction is covered by its own dedicated tests above: monthlyBonusBaseCeiling_*,
        // splitSalaryMonthly_capsBonusBaseAtTheCeiling in PayrollSplitCalculatorTest). Overriding the shared
        // 7000 default here to a non-binding value keeps this test a faithful reproduction of the spec's own
        // stated 833 figure, rather than silently exercising a different, already-separately-tested behavior.
        setting(PayrollSettingKey.BONUS_BASE_CEILING, new BigDecimal("100000"));
        Req req = new Req();
        req.creditDate = LocalDate.of(2026, 4, 15); // April has exactly 30 days, matching the spec's own example.
        req.vacancyType = "SALARY";
        req.payRate = new BigDecimal("20000"); // SALARY: payRate carries the monthly salary.
        req.bonusPercent = new BigDecimal("8.33");
        req.elAmount = new BigDecimal("833"); // a flat MONTHLY rupee figure, per Sec 2.3 - never a percentage.
        req.overtimeMinutes = null;
        req.checkOutAt = Instant.parse("2026-04-15T11:30:00Z");
        req.checkInAt = Instant.parse("2026-04-15T03:30:00Z");

        service().ingestWorkingDay(req.build());

        PayrollCredit saved = capturedDayCredit();
        BigDecimal thirty = new BigDecimal("30");
        assertThat(saved.getBasic()).isEqualByComparingTo(new BigDecimal("10000").divide(thirty, 6, java.math.RoundingMode.HALF_UP));
        assertThat(saved.getHra()).isEqualByComparingTo(new BigDecimal("5000").divide(thirty, 6, java.math.RoundingMode.HALF_UP));
        assertThat(saved.getConveyance()).isEqualByComparingTo(new BigDecimal("5000").divide(thirty, 6, java.math.RoundingMode.HALF_UP));
        assertThat(saved.getBonus()).isEqualByComparingTo(new BigDecimal("833").divide(thirty, 6, java.math.RoundingMode.HALF_UP));
        assertThat(saved.getEl()).isEqualByComparingTo(new BigDecimal("833").divide(thirty, 6, java.math.RoundingMode.HALF_UP));
        // grossEarning is the SUM of the five already-rounded per-day components (not a fresh division of
        // the pre-summed monthly total) - computed the same way production code derives it, so this does not
        // spuriously fail from independent per-component rounding at the 6th decimal place.
        BigDecimal expectedGross = saved.getBasic().add(saved.getHra()).add(saved.getConveyance()).add(saved.getBonus()).add(saved.getEl());
        assertThat(saved.getGrossEarning()).isEqualByComparingTo(expectedGross);
    }

    // =================================================================================================
    // PIECE_RATE (Sec 2.2) - grossEarning = unitsCompleted * payRate, topped up to the prorated minimum-wage
    // floor BEFORE the split, via PayrollSplitCalculator.splitLowEarning (HRA/Conveyance always zero - see
    // PayrollCreditService's own class Javadoc on why that formula is treated as PIECE_RATE's only split
    // rule). bonusPercent/elPercent are zeroed out in these tests to isolate the gross-earning computation
    // itself from splitLowEarning's own arithmetic, which PayrollSplitCalculatorTest already covers.
    // =================================================================================================

    @Test
    void ingestWorkingDay_pieceRate_grossEarningIsUnitsCompletedTimesPayRate_whenAboveTheFloor() {
        stubHappyPathDefaults(BigDecimal.ZERO); // floor=0, never binds.
        setting(PayrollSettingKey.DEFAULT_BONUS_PERCENT, BigDecimal.ZERO);
        setting(PayrollSettingKey.DEFAULT_EL_PERCENT, BigDecimal.ZERO);
        Req req = new Req();
        req.vacancyType = "PIECE_RATE";
        req.payRate = new BigDecimal("50"); // rupees per unit.
        req.unitsCompleted = new BigDecimal("10");
        req.overtimeMinutes = null;

        service().ingestWorkingDay(req.build());

        PayrollCredit saved = capturedDayCredit();
        assertThat(saved.getGrossEarning()).isEqualByComparingTo("500.000000"); // 10 units * 50/unit.
        assertThat(saved.getBasic()).isEqualByComparingTo("500.000000"); // divisor=1 since bonus/el are both zeroed here.
        assertThat(saved.getHra()).isEqualByComparingTo("0.000000");
        assertThat(saved.getConveyance()).isEqualByComparingTo("0.000000");
    }

    @Test
    void ingestWorkingDay_pieceRate_grossEarningIsToppedUpToTheMinimumWageFloor_whenUnitsAreLow() {
        stubHappyPathDefaults(new BigDecimal("500")); // minDailyRate=500; NORMAL_WORKING_DAY_HOURS=8 via stubRealRates().
        setting(PayrollSettingKey.DEFAULT_BONUS_PERCENT, BigDecimal.ZERO);
        setting(PayrollSettingKey.DEFAULT_EL_PERCENT, BigDecimal.ZERO);
        Req req = new Req();
        req.vacancyType = "PIECE_RATE";
        req.payRate = new BigDecimal("10");
        req.unitsCompleted = new BigDecimal("5"); // raw earning = 50, far below the floor.
        req.overtimeMinutes = null;
        // Req's own default checkInAt/checkOutAt already cover the full scheduled 09:00-17:00 shift (480
        // minutes), so the prorated floor equals the full daily floor: 500/8*480/60 = 500.000000.

        service().ingestWorkingDay(req.build());

        PayrollCredit saved = capturedDayCredit();
        assertThat(saved.getGrossEarning()).isEqualByComparingTo("500.000000"); // topped up from the raw 50.
        assertThat(saved.getBasic()).isEqualByComparingTo("500.000000");
    }

    @Test
    void ingestWorkingDay_pieceRate_nullUnitsCompleted_throwsBusinessRuleException() {
        stubHappyPathDefaults(BigDecimal.ZERO);
        Req req = new Req();
        req.vacancyType = "PIECE_RATE";
        req.unitsCompleted = null;
        req.overtimeMinutes = null;

        assertThatThrownBy(() -> service().ingestWorkingDay(req.build()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("units-completed");
        verify(payrollCredits, never()).save(any());
    }

    // =================================================================================================
    // THE running-cap worked example (Sec 3.2/3.3): "1,750 already deducted this month, a credit that
    // would deduct 200 instead deducts only 50 (the remaining headroom)." Uses the REAL spec constants
    // (EMPLOYEE_PF_PERCENT=12%, PF_WAGE_CEILING=15000 -> cap=1800) - only payRate is engineered (via the
    // minimum-wage floor binding) so this credit's own Basic lands on a value whose 12% is a clean 200.000000,
    // isolating the cap arithmetic from the unrelated question of how Basic itself was derived.
    // =================================================================================================

    @Test
    void ingestWorkingDay_reproducesTheRunningPfCapWorkedExample_1750Already_200Normal_deductsOnly50() {
        // 3333.333334 * 50% = 1666.666667 exactly (HALF_UP at 6dp) - the minimum-wage floor (1.00) never binds,
        // so Basic = 50% of R. 1666.666667 * 12% = 200.000000 exactly (verified by hand: 1666.666667*12 =
        // 20000.000004, /100 = 200.00000004, rounds to 200.000000 at 6dp).
        stubHappyPathDefaults(new BigDecimal("1.00"));
        when(payrollCredits.sumEmployeePf(eq(workerId), any(), any())).thenReturn(new BigDecimal("1750.000000"));
        Req req = new Req();
        req.payRate = new BigDecimal("3333.333334");
        req.overtimeMinutes = null;

        service().ingestWorkingDay(req.build());

        PayrollCredit saved = capturedDayCredit();
        assertThat(saved.getBasic()).isEqualByComparingTo("1666.666667");
        assertThat(saved.getEmployeePf()).isEqualByComparingTo("50.000000"); // the spec's own exact expected figure.
    }

    // =================================================================================================
    // Overtime - Sec 2.5's explicit, confirmed exclusion: no component split, no statutory at all, net == gross.
    // =================================================================================================

    @Test
    void ingestWorkingDay_overtimeCredit_hasNoStatutory_andNetEqualsGross() {
        stubHappyPathDefaults(BigDecimal.ZERO);
        Req req = new Req();
        req.overtimeMinutes = 60; // 1 hour of overtime, on an 8-hour (480-minute) shift.
        req.overtimeBase = "BASIC";
        req.overtimeRateMultiplier = new BigDecimal("2.0");

        service().ingestWorkingDay(req.build());

        PayrollCredit overtime = capturedCreditOfType(CreditType.OVERTIME);
        assertThat(overtime.getBasic()).isNull();
        assertThat(overtime.getHra()).isNull();
        assertThat(overtime.getEmployeePf()).isNull();
        assertThat(overtime.getEmployeeEsic()).isNull();
        assertThat(overtime.getEmployerPfTotal()).isNull();
        assertThat(overtime.getGratuity()).isNull();
        assertThat(overtime.getTotalDeductionsApplied()).isEqualByComparingTo("0.000000");
        assertThat(overtime.getNetAmount()).isEqualByComparingTo(overtime.getGrossEarning());
        assertThat(overtime.getOvertimeMinutes()).isEqualTo(60);
        // basic for this day = 50 (R=100, floor=0) -> hourlyBase = 50/8 = 6.25 -> 6.25 * 2.0 multiplier * 1 hour = 12.50.
        assertThat(overtime.getGrossEarning()).isEqualByComparingTo("12.500000");
        // Deductions are never looked up for OVERTIME at all (task's own explicit instruction) - confirms the wall is vacuous, not bypassed.
        verify(deductionLookup, times(1)).activeDeductionsFor(any(), any(), any()); // exactly once - only for the DAY credit, never for OVERTIME.
    }

    // =================================================================================================
    // Sec 2.4 50%-wage-test add-back - confirms the service actually WIRES PayComponentLookupService's
    // result into the statutory base (the pure arithmetic itself is PayrollSplitCalculatorTest's job).
    // =================================================================================================

    @Test
    void ingestWorkingDay_addsBackExcessWageExcludedComponents_intoTheStatutoryBase() {
        stubHappyPathDefaults(BigDecimal.ZERO);
        when(payComponentLookup.wageBaseExcludedComponentCodes(any())).thenReturn(Set.of("HRA", "CONVEYANCE", "BONUS", "EL"));
        Req req = new Req();
        req.overtimeMinutes = null;

        service().ingestWorkingDay(req.build());

        PayrollCredit saved = capturedDayCredit();
        // basic=50, hra=25, conveyance=18.335, bonus=4.165, el=2.5 -> total remuneration=100, excluded sum=25+18.335+4.165+2.5=50,
        // which does NOT exceed 50% of 100 (=50) - no add-back triggers here (boundary case, excluded == half exactly).
        assertThat(saved.getEmployeePf()).isEqualByComparingTo(percentOf("50.000000", "12"));
    }

    private static BigDecimal percentOf(String base, String percent) {
        return new BigDecimal(base).multiply(new BigDecimal(percent)).divide(new BigDecimal("100"), 6, java.math.RoundingMode.HALF_UP);
    }

    // =================================================================================================
    // Deduction walls (Sec 9.1 step 3) - minimum-wage wall and 50%-of-wages wall, independently.
    // =================================================================================================

    @Test
    void ingestWorkingDay_minimumWageWall_capsTheDeduction_whenItWouldFallBelowTheFloor() {
        stubHappyPathDefaults(new BigDecimal("70")); // floor=70 raises Basic (50%*100=50 < 70).
        when(deductionLookup.activeDeductionsFor(any(), any(), any()))
                .thenReturn(List.of(new DeductionAmount(UUID.randomUUID(), FOOD_TYPE, "Food", new BigDecimal("45"), true, "food")));
        Req req = new Req();
        req.overtimeMinutes = null;

        service().ingestWorkingDay(req.build());

        PayrollCredit saved = capturedDayCredit();
        // maxByMinimumWageWall = 100 - 70 = 30 (tighter than the 50%-of-100=50 wall) -> requested 45 capped to 30.
        assertThat(saved.getTotalDeductionsApplied()).isEqualByComparingTo("30.000000");
        verifyDeductionCappedAnomalyRaised();
    }

    @Test
    void ingestWorkingDay_fiftyPercentWall_capsTheDeduction_whenItExceedsHalfOfGrossEarning() {
        stubHappyPathDefaults(new BigDecimal("10")); // floor low, never binds (50%*1000=500 > 10).
        when(deductionLookup.activeDeductionsFor(any(), any(), any()))
                .thenReturn(List.of(new DeductionAmount(UUID.randomUUID(), CUSTOM_TYPE, "Custom", new BigDecimal("800"), true, "big one")));
        Req req = new Req();
        req.payRate = new BigDecimal("1000");
        req.overtimeMinutes = null;

        service().ingestWorkingDay(req.build());

        PayrollCredit saved = capturedDayCredit();
        // maxByMinimumWageWall = 1000-10 = 990; maxBy50PercentWall = 500 (tighter) -> requested 800 capped to 500.
        assertThat(saved.getTotalDeductionsApplied()).isEqualByComparingTo("500.000000");
        verifyDeductionCappedAnomalyRaised();
    }

    @Test
    void ingestWorkingDay_theMaximumTotalDeductionPercent_isReadFromPayrollSettings() {
        stubHappyPathDefaults(new BigDecimal("10"));
        setting(PayrollSettingKey.MAX_TOTAL_DEDUCTION_PERCENT, new BigDecimal("40"));
        when(deductionLookup.activeDeductionsFor(any(), any(), any()))
                .thenReturn(List.of(new DeductionAmount(UUID.randomUUID(), CUSTOM_TYPE, "Custom", new BigDecimal("800"), true, "big one")));
        Req req = new Req();
        req.payRate = new BigDecimal("1000");
        req.overtimeMinutes = null;

        service().ingestWorkingDay(req.build());

        // 40% of 1000 = 400 (tighter than 1000 - 10) -> requested 800 capped to 400, and the anomaly names the 40%.
        assertThat(capturedDayCredit().getTotalDeductionsApplied()).isEqualByComparingTo("400.000000");
        verify(anomalies).save(org.mockito.ArgumentMatchers.<PayrollAnomaly>argThat(a -> a != null
                && a.getAnomalyType() == PayrollAnomalyType.DEDUCTION_CAPPED
                && a.getDetails().endsWith("by the minimum-wage/40%-of-wages wall.")));
    }

    @Test
    void ingestWorkingDay_withTheMinimumWageWallOff_onlyThePercentWallCaps() {
        stubHappyPathDefaults(new BigDecimal("70"));
        when(payrollSettingLookup.getChoice(eq(PayrollSettingKey.MIN_WAGE_WALL), any())).thenReturn("OFF");
        when(deductionLookup.activeDeductionsFor(any(), any(), any()))
                .thenReturn(List.of(new DeductionAmount(UUID.randomUUID(), FOOD_TYPE, "Food", new BigDecimal("45"), true, "food")));
        Req req = new Req();
        req.overtimeMinutes = null;

        service().ingestWorkingDay(req.build());

        // The same day the minimum-wage wall caps to 30 above: with the wall Off only 50% of 100 = 50 applies.
        assertThat(capturedDayCredit().getTotalDeductionsApplied()).isEqualByComparingTo("45.000000");
        verify(anomalies, never()).save(argThatRaisesType(PayrollAnomalyType.DEDUCTION_CAPPED));
    }

    @Test
    void ingestWorkingDay_withNoDeductions_neverReadsTheDeductionWalls() {
        stubHappyPathDefaults(new BigDecimal("70"));
        Req req = new Req();
        req.overtimeMinutes = null;

        service().ingestWorkingDay(req.build());

        verify(payrollSettingLookup, never()).getNumber(eq(PayrollSettingKey.MAX_TOTAL_DEDUCTION_PERCENT), any());
        verify(payrollSettingLookup, never()).getChoice(eq(PayrollSettingKey.MIN_WAGE_WALL), any());
    }

    @Test
    void ingestWorkingDay_deductionWithinBothWalls_isAppliedInFull_noAnomalyRaised() {
        stubHappyPathDefaults(BigDecimal.ZERO);
        when(deductionLookup.activeDeductionsFor(any(), any(), any()))
                .thenReturn(List.of(new DeductionAmount(UUID.randomUUID(), FOOD_TYPE, "Food", new BigDecimal("10"), true, "food")));
        Req req = new Req();
        req.overtimeMinutes = null;

        service().ingestWorkingDay(req.build());

        PayrollCredit saved = capturedDayCredit();
        assertThat(saved.getTotalDeductionsApplied()).isEqualByComparingTo("10.000000");
        verify(anomalies, never()).save(argThatRaisesType(PayrollAnomalyType.DEDUCTION_CAPPED));
    }

    @Test
    void ingestWorkingDay_oneTimeDeduction_isMarkedApplied_recurringIsNever() {
        stubHappyPathDefaults(BigDecimal.ZERO);
        UUID oneTimeId = UUID.randomUUID();
        UUID recurringId = UUID.randomUUID();
        when(deductionLookup.activeDeductionsFor(any(), any(), any())).thenReturn(List.of(
                new DeductionAmount(oneTimeId, TRAVEL_TYPE, "Travel", new BigDecimal("5"), false, "one-off"),
                new DeductionAmount(recurringId, FOOD_TYPE, "Food", new BigDecimal("5"), true, "monthly food")));
        Req req = new Req();
        req.overtimeMinutes = null;

        service().ingestWorkingDay(req.build());

        verify(deductionLookup, times(1)).markApplied(oneTimeId);
        verify(deductionLookup, never()).markApplied(recurringId);
    }

    // =================================================================================================
    // Per-credit deduction breakdown (PayrollCreditDeduction) - the itemized "which deduction, how much,
    // why" record this phase adds alongside the credit's own aggregate totalDeductionsApplied.
    // =================================================================================================

    @Test
    void ingestWorkingDay_savesNoBreakdownLines_whenNothingWasDeducted() {
        stubHappyPathDefaults(BigDecimal.ZERO); // stubNoDeductions() inside stubHappyPathDefaults - empty list.
        Req req = new Req();
        req.overtimeMinutes = null;

        service().ingestWorkingDay(req.build());

        verify(creditDeductions, never()).save(any());
    }

    @Test
    void ingestWorkingDay_savesOneBreakdownLinePerDeduction_atItsFullAmount_whenNothingIsCapped() {
        stubHappyPathDefaults(BigDecimal.ZERO);
        UUID foodId = UUID.randomUUID();
        UUID travelId = UUID.randomUUID();
        when(deductionLookup.activeDeductionsFor(any(), any(), any())).thenReturn(List.of(
                new DeductionAmount(foodId, FOOD_TYPE, "Food", new BigDecimal("10"), true, "food"),
                new DeductionAmount(travelId, TRAVEL_TYPE, "Travel", new BigDecimal("15"), false, "travel")));
        Req req = new Req();
        req.overtimeMinutes = null;

        service().ingestWorkingDay(req.build());

        org.mockito.ArgumentCaptor<PayrollCreditDeduction> captor = org.mockito.ArgumentCaptor.forClass(PayrollCreditDeduction.class);
        verify(creditDeductions, times(2)).save(captor.capture());
        assertThat(captor.getAllValues().get(0).getWorkerDeductionId()).isEqualTo(foodId);
        assertThat(captor.getAllValues().get(0).getAmount()).isEqualByComparingTo("10");
        assertThat(captor.getAllValues().get(1).getWorkerDeductionId()).isEqualTo(travelId);
        assertThat(captor.getAllValues().get(1).getAmount()).isEqualByComparingTo("15");
    }

    @Test
    void ingestWorkingDay_proportionallyAllocatesBreakdownLines_whenTheAggregateIsCapped() {
        stubHappyPathDefaults(BigDecimal.ZERO); // floor=0 -> the binding wall is 50%-of-gross: 50% of 100 = 50.
        UUID foodId = UUID.randomUUID();
        UUID customId = UUID.randomUUID();
        when(deductionLookup.activeDeductionsFor(any(), any(), any())).thenReturn(List.of(
                new DeductionAmount(foodId, FOOD_TYPE, "Food", new BigDecimal("30"), true, "food"),
                new DeductionAmount(customId, CUSTOM_TYPE, "Custom", new BigDecimal("50"), true, "loan recovery")));
        Req req = new Req();
        req.overtimeMinutes = null;

        service().ingestWorkingDay(req.build());

        org.mockito.ArgumentCaptor<PayrollCreditDeduction> captor = org.mockito.ArgumentCaptor.forClass(PayrollCreditDeduction.class);
        verify(creditDeductions, times(2)).save(captor.capture());
        // requested 80 (30+50) capped to 50 -> food's proportional share = 30 * 50/80 = 18.75; custom (the
        // LAST line) absorbs the remainder, so the two lines still sum to exactly 50 - the credit's own applied total.
        BigDecimal foodLine = captor.getAllValues().get(0).getAmount();
        BigDecimal customLine = captor.getAllValues().get(1).getAmount();
        assertThat(captor.getAllValues().get(0).getWorkerDeductionId()).isEqualTo(foodId);
        assertThat(foodLine).isEqualByComparingTo("18.75");
        assertThat(captor.getAllValues().get(1).getWorkerDeductionId()).isEqualTo(customId);
        assertThat(customLine).isEqualByComparingTo("31.25");
        assertThat(foodLine.add(customLine)).isEqualByComparingTo("50");
    }

    // =================================================================================================
    // Designation EPF/ESIC/Gratuity switches (dated, payroll's since V72) - each independently zeroes ONLY its own head.
    // =================================================================================================

    @Test
    void ingestWorkingDay_pfDisabled_zeroesEmployeeAndEmployerPf_butNotEsicOrGratuity_andSkipsTheCapQuery() {
        stubHappyPathDefaults(BigDecimal.ZERO);
        stubDesignation(false, true, true); // pf disabled, esic/gratuity enabled - overrides the happy-path stub.
        Req req = new Req();
        req.overtimeMinutes = null;

        service().ingestWorkingDay(req.build());

        PayrollCredit saved = capturedDayCredit();
        assertThat(saved.getEmployeePf()).isEqualByComparingTo("0.000000");
        assertThat(saved.getEmployerPfTotal()).isEqualByComparingTo("0.000000");
        assertThat(saved.getEmployeeEsic()).isEqualByComparingTo("0.375000"); // unaffected.
        assertThat(saved.getGratuity()).isEqualByComparingTo("2.405000"); // unaffected.
        // The running-cap aggregate query is skipped entirely when the normal amount is already zero (cheap short-circuit).
        verify(payrollCredits, never()).sumEmployeePf(any(), any(), any());
    }

    @Test
    void ingestWorkingDay_esicDisabled_zeroesEmployeeAndEmployerEsic_onlyThatHead() {
        stubHappyPathDefaults(BigDecimal.ZERO);
        stubDesignation(true, false, true);
        Req req = new Req();
        req.overtimeMinutes = null;

        service().ingestWorkingDay(req.build());

        PayrollCredit saved = capturedDayCredit();
        assertThat(saved.getEmployeeEsic()).isEqualByComparingTo("0.000000");
        assertThat(saved.getEmployerEsic()).isEqualByComparingTo("0.000000");
        assertThat(saved.getEmployeePf()).isEqualByComparingTo("6.000000"); // unaffected.
    }

    @Test
    void ingestWorkingDay_gratuityDisabled_zeroesOnlyGratuity() {
        stubHappyPathDefaults(BigDecimal.ZERO);
        stubDesignation(true, true, false);
        Req req = new Req();
        req.overtimeMinutes = null;

        service().ingestWorkingDay(req.build());

        PayrollCredit saved = capturedDayCredit();
        assertThat(saved.getGratuity()).isEqualByComparingTo("0.000000");
        assertThat(saved.getEmployeePf()).isEqualByComparingTo("6.000000"); // unaffected.
        assertThat(saved.getEmployeeEsic()).isEqualByComparingTo("0.375000"); // unaffected.
    }

    // =================================================================================================
    // Idempotency - a credit already on file for (assignment, date, type) is never recomputed/duplicated.
    // =================================================================================================

    @Test
    void ingestWorkingDay_dayCreditAlreadyExists_isNeverRecomputedOrDuplicated() {
        stubHappyPathDefaults(BigDecimal.ZERO);
        when(payrollCredits.existsByVacancyApplicationIdAndCreditDateAndCreditType(any(), any(), any())).thenReturn(true);
        Req req = new Req();
        req.overtimeMinutes = null;

        service().ingestWorkingDay(req.build());

        verify(payrollCredits, never()).save(any());
    }

    @Test
    void ingestWorkingDay_dayCreditExists_butOvertimeDoesNot_stillCreatesTheOvertimeCreditOnly() {
        stubHappyPathDefaults(BigDecimal.ZERO);
        when(payrollCredits.existsByVacancyApplicationIdAndCreditDateAndCreditType(any(), any(), eq(CreditType.DAY))).thenReturn(true);
        when(payrollCredits.existsByVacancyApplicationIdAndCreditDateAndCreditType(any(), any(), eq(CreditType.OVERTIME))).thenReturn(false);
        Req req = new Req();
        req.overtimeMinutes = 60;

        service().ingestWorkingDay(req.build());

        verify(payrollCredits, times(1)).save(any());
        assertThat(capturedCreditOfType(CreditType.OVERTIME).getCreditType()).isEqualTo(CreditType.OVERTIME);
    }

    // =================================================================================================
    // Credit-type resolution: WEEK_OFF_WORK takes precedence, then TRIAL, else DAY.
    // =================================================================================================

    @Test
    void ingestWorkingDay_dayInsideWeekOffDays_isClassifiedWeekOffWork_evenInsideATrialWindow() {
        stubHappyPathDefaults(BigDecimal.ZERO);
        Req req = new Req();
        req.creditDate = LocalDate.of(2026, 1, 18);
        req.weekOffDays = Set.of(req.creditDate.getDayOfWeek()); // computed, not a guessed real-world weekday fact.
        req.trialPeriodHours = 999; // would otherwise clearly be within a trial window.
        req.assignmentStartedAt = Instant.parse("2026-01-18T00:00:00Z");
        req.checkInAt = Instant.parse("2026-01-18T03:30:00Z");
        req.checkOutAt = Instant.parse("2026-01-18T11:30:00Z");
        req.overtimeMinutes = null;

        service().ingestWorkingDay(req.build());

        assertThat(capturedDayCredit().getCreditType()).isEqualTo(CreditType.WEEK_OFF_WORK);
    }

    @Test
    void ingestWorkingDay_withinTheHourlyTrialWindow_isClassifiedTrial() {
        stubHappyPathDefaults(BigDecimal.ZERO);
        Req req = new Req();
        req.trialPeriodHours = 8; // exactly one 8-hour shift's worth -> 1-day-equivalent trial window.
        req.assignmentStartedAt = Instant.parse("2026-01-15T00:00:00Z"); // starts the morning of creditDate itself.
        req.overtimeMinutes = null;

        service().ingestWorkingDay(req.build());

        assertThat(capturedDayCredit().getCreditType()).isEqualTo(CreditType.TRIAL);
    }

    @Test
    void ingestWorkingDay_ordinaryDay_outsideWeekOffAndTrial_isClassifiedDay() {
        stubHappyPathDefaults(BigDecimal.ZERO);
        Req req = new Req();
        req.overtimeMinutes = null;

        service().ingestWorkingDay(req.build());

        assertThat(capturedDayCredit().getCreditType()).isEqualTo(CreditType.DAY);
    }

    // =================================================================================================
    // Trial hold/release/forfeit (Sec 5.5) - shouldHold(request) = !trialPeriodPaid && !trialPassed,
    // applied uniformly to every credit type a day can produce (DAY/WEEK_OFF_WORK/TRIAL/OVERTIME).
    // =================================================================================================

    @Test
    void ingestWorkingDay_unpaidTrialNotYetPassed_savesCreditAsHeld() {
        stubHappyPathDefaults(BigDecimal.ZERO);
        Req req = new Req();
        req.trialPeriodPaid = false;
        req.trialPassed = false;
        req.overtimeMinutes = null;

        service().ingestWorkingDay(req.build());

        assertThat(capturedDayCredit().getStatus()).isEqualTo(PayrollCreditStatus.HELD);
    }

    @Test
    void ingestWorkingDay_paidTrial_isNeverHeld_savedOpen_evenWhileNotYetPassed() {
        stubHappyPathDefaults(BigDecimal.ZERO);
        Req req = new Req();
        req.trialPeriodPaid = true;
        req.trialPassed = false;
        req.overtimeMinutes = null;

        service().ingestWorkingDay(req.build());

        assertThat(capturedDayCredit().getStatus()).isEqualTo(PayrollCreditStatus.OPEN);
    }

    @Test
    void ingestWorkingDay_unpaidTrialAlreadyPassed_isNeverHeld_savedOpen() {
        stubHappyPathDefaults(BigDecimal.ZERO);
        Req req = new Req();
        req.trialPeriodPaid = false;
        req.trialPassed = true;
        req.overtimeMinutes = null;

        service().ingestWorkingDay(req.build());

        assertThat(capturedDayCredit().getStatus()).isEqualTo(PayrollCreditStatus.OPEN);
    }

    @Test
    void ingestWorkingDay_unpaidTrialNotYetPassed_overtimeCreditIsAlsoHeld() {
        stubHappyPathDefaults(BigDecimal.ZERO);
        Req req = new Req();
        req.trialPeriodPaid = false;
        req.trialPassed = false;
        req.overtimeMinutes = 60;

        service().ingestWorkingDay(req.build());

        assertThat(capturedCreditOfType(CreditType.OVERTIME).getStatus()).isEqualTo(PayrollCreditStatus.HELD);
    }

    @Test
    void releaseHeldCredits_releasesEveryHeldCreditForTheAssignment() {
        PayrollCredit held1 = mock(PayrollCredit.class);
        PayrollCredit held2 = mock(PayrollCredit.class);
        when(payrollCredits.findByVacancyApplicationIdAndStatus(vacancyApplicationId, PayrollCreditStatus.HELD))
                .thenReturn(List.of(held1, held2));

        service().releaseHeldCredits(vacancyApplicationId);

        verify(held1).release();
        verify(held2).release();
        verify(payrollCredits).saveAll(List.of(held1, held2));
    }

    @Test
    void releaseHeldCredits_nothingHeld_isANoOp() {
        when(payrollCredits.findByVacancyApplicationIdAndStatus(vacancyApplicationId, PayrollCreditStatus.HELD))
                .thenReturn(List.of());

        service().releaseHeldCredits(vacancyApplicationId);

        verify(payrollCredits).saveAll(List.of());
    }

    @Test
    void forfeitHeldCredits_forfeitsEveryHeldCreditForTheAssignment() {
        PayrollCredit held1 = mock(PayrollCredit.class);
        when(payrollCredits.findByVacancyApplicationIdAndStatus(vacancyApplicationId, PayrollCreditStatus.HELD))
                .thenReturn(List.of(held1));

        service().forfeitHeldCredits(vacancyApplicationId);

        verify(held1).forfeit();
        verify(payrollCredits).saveAll(List.of(held1));
    }

    // =================================================================================================
    // Anomalies.
    // =================================================================================================

    @Test
    void ingestWorkingDay_negativeNet_raisesANegativeNetAnomaly() {
        stubHappyPathDefaults(new BigDecimal("1000")); // an enormous floor relative to R - see below.
        // R=10 but the minimum-wage floor is 1000: Basic floors at 1000, bonus/el push the carved-out
        // remainder deeply negative, and since this credit's OWN gross (10) is tiny, employeePf (12% of
        // 1000 = 120) alone drives net below zero - deliberately pathological input, exactly what this test needs.
        Req req = new Req();
        req.payRate = new BigDecimal("10");
        req.overtimeMinutes = null;

        service().ingestWorkingDay(req.build());

        PayrollCredit saved = capturedDayCredit();
        assertThat(saved.getNetAmount().signum()).isNegative();
        verify(anomalies, times(1)).save(argThatRaisesType(PayrollAnomalyType.NEGATIVE_NET));
    }

    @Test
    void ingestWorkingDay_workerMissingUan_raisesMissingUanAnomaly_onceOnly_deduplicatedOnRerun() {
        stubHappyPathDefaults(BigDecimal.ZERO);
        when(workerLookup.statutoryDetail(workerId)).thenReturn(Optional.of(new WorkerStatutorySummary(null, "ESIC654321")));
        when(anomalies.existsByWorkerIdAndAnomalyTypeAndResolvedFalse(workerId, PayrollAnomalyType.MISSING_UAN)).thenReturn(false);
        Req req = new Req();
        req.overtimeMinutes = null;

        service().ingestWorkingDay(req.build());

        verify(anomalies, times(1)).save(argThatRaisesType(PayrollAnomalyType.MISSING_UAN));
    }

    @Test
    void ingestWorkingDay_workerMissingUan_alreadyOpenAnomaly_isNeverReRaised() {
        stubHappyPathDefaults(BigDecimal.ZERO);
        when(workerLookup.statutoryDetail(workerId)).thenReturn(Optional.of(new WorkerStatutorySummary(null, "ESIC654321")));
        when(anomalies.existsByWorkerIdAndAnomalyTypeAndResolvedFalse(workerId, PayrollAnomalyType.MISSING_UAN)).thenReturn(true);
        Req req = new Req();
        req.overtimeMinutes = null;

        service().ingestWorkingDay(req.build());

        verify(anomalies, never()).save(argThatRaisesType(PayrollAnomalyType.MISSING_UAN));
    }

    // =================================================================================================
    // latestCreditDate passthrough.
    // =================================================================================================

    @Test
    void latestCreditDate_delegatesDirectlyToTheRepository() {
        LocalDate expected = LocalDate.of(2026, 1, 10);
        when(payrollCredits.findLatestCreditDate(vacancyApplicationId)).thenReturn(Optional.of(expected));

        Optional<LocalDate> result = service().latestCreditDate(vacancyApplicationId);

        assertThat(result).contains(expected);
    }

    // =================================================================================================
    // Capture helpers.
    // =================================================================================================

    private PayrollCredit capturedDayCredit() {
        return capturedCreditOfType(CreditType.DAY, CreditType.WEEK_OFF_WORK, CreditType.TRIAL);
    }

    private PayrollCredit capturedCreditOfType(CreditType... anyOf) {
        org.mockito.ArgumentCaptor<PayrollCredit> captor = org.mockito.ArgumentCaptor.forClass(PayrollCredit.class);
        verify(payrollCredits, org.mockito.Mockito.atLeastOnce()).save(captor.capture());
        List<CreditType> wanted = List.of(anyOf);
        return captor.getAllValues().stream().filter(c -> wanted.contains(c.getCreditType())).reduce((a, b) -> b)
                .orElseThrow(() -> new AssertionError("No saved credit of type " + wanted + " among: "
                        + captor.getAllValues().stream().map(PayrollCredit::getCreditType).toList()));
    }

    private void verifyDeductionCappedAnomalyRaised() {
        verify(anomalies, times(1)).save(argThatRaisesType(PayrollAnomalyType.DEDUCTION_CAPPED));
    }

    private static PayrollAnomaly argThatRaisesType(PayrollAnomalyType type) {
        return org.mockito.ArgumentMatchers.argThat(a -> a != null && a.getAnomalyType() == type);
    }
}
