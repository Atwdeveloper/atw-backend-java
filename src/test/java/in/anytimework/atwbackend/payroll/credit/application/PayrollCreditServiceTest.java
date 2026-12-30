package in.anytimework.atwbackend.payroll.credit.application;

import in.anytimework.atwbackend.payroll.application.lookup.DeductionAmount;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest.DayKind;
import in.anytimework.atwbackend.payroll.credit.application.CreditRulesLoader.CreditRules;
import in.anytimework.atwbackend.payroll.credit.domain.CreditType;
import in.anytimework.atwbackend.payroll.credit.domain.CreditedDay;
import in.anytimework.atwbackend.payroll.credit.domain.EarningLineKind;
import in.anytimework.atwbackend.payroll.credit.domain.ExitKind;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCredit;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditEarning;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditEarningRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditRepository.CompanyMonth;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatus;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatutory;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatutoryRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollExitRelease;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollExitReleaseRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollRunningTotal;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollRunningTotalRepository;
import in.anytimework.atwbackend.payroll.credit.domain.ReleaseKind;
import in.anytimework.atwbackend.payroll.domain.PayrollAnomaly;
import in.anytimework.atwbackend.payroll.domain.PayrollAnomalyRepository;
import in.anytimework.atwbackend.payroll.domain.PayrollAnomalyType;
import in.anytimework.atwbackend.payroll.domain.PayrollMonthCloseRepository;
import in.anytimework.atwbackend.payroll.domain.PayrollMonthCloseState;
import in.anytimework.atwbackend.payroll.engine.BenefitPayout;
import in.anytimework.atwbackend.payroll.engine.CreditKind;
import in.anytimework.atwbackend.payroll.engine.EngineFixtures;
import in.anytimework.atwbackend.payroll.engine.PayCalculator;
import in.anytimework.atwbackend.payroll.engine.PayDestination;
import in.anytimework.atwbackend.payroll.engine.PayInput;
import in.anytimework.atwbackend.payroll.engine.PayResult;
import in.anytimework.atwbackend.payroll.engine.StatutoryLaw;
import in.anytimework.atwbackend.payroll.paystructure.PayStructureSeedSpecs;
import in.anytimework.atwbackend.payroll.paystructure.application.PayRulesReader.LockedTerms;
import in.anytimework.atwbackend.payroll.paystructure.application.PayRulesReader.PreparedLaw;
import in.anytimework.atwbackend.payroll.paystructure.application.PayStructureSettingsReader.EngineSettings;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.PaySection;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.settings.domain.MonthDays;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryEligibilityService;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryRateReader;
import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityPeriod;
import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityRule;
import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.worker.application.lookup.WorkerPayrollProfile;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.MockedStatic;
import org.springframework.beans.BeanUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.math.MathContext;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyIterable;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link PayrollCreditService}: writes a worked day's (or a Salary paid day off's) credits from the new payroll engine
 * (plan §9; design §20; AI choices AI-9 to AI-32) in the money state of the start rule (plan §18 AJ-19 to AJ-21),
 * releases or forfeits a trial's HELD credits, and releases a Salary assignment's PENDING pay at the worker's exit.
 *
 * <p>How the test is wired: the repositories, the {@link CreditRulesLoader} and the {@link CreditDeductions} are
 * Mockito mocks; the {@link CreditRules} are real records built from small real values; {@link RunningTotals} is the
 * real class (wrapped in a Mockito spy, so the test can see whether it locked or only peeked) over a mocked
 * repository; {@link PayrollMonths} is the real class (a spy too) over a mocked {@link PayrollMonthCloseRepository},
 * where a month with no stubbed close row is open, so the work month is the payroll month unless a test closes it
 * ({@link #monthIs}); the assignment's exit marker repository is a mock with no marker unless a test gives one
 * ({@link #exitMarker}); and the engine ({@link PayCalculator#calculate}, a static method) is replaced per test with
 * {@code Mockito.mockStatic}, so each credit kind gets a hand-made {@link PayResult} whose numbers are easy to add up.
 * The last test runs the real engine once, end to end, on the seeded Salary structure. No Spring, no database.</p>
 */
class PayrollCreditServiceTest {

    /** A Tuesday in November 2026 (30 days). */
    private static final LocalDate DATE = LocalDate.of(2026, 11, 10);
    private static final LocalDate FIRST_OF_NOVEMBER = LocalDate.of(2026, 11, 1);
    private static final LocalDate FIRST_OF_OCTOBER = LocalDate.of(2026, 10, 1);
    private static final LocalDate FIRST_OF_DECEMBER = LocalDate.of(2026, 12, 1);
    private static final YearMonth NOVEMBER = YearMonth.of(2026, 11);
    private static final YearMonth OCTOBER = YearMonth.of(2026, 10);
    private static final YearMonth DECEMBER = YearMonth.of(2026, 12);
    private static final Instant NOW = Instant.parse("2026-11-11T00:30:00Z");
    private static final ZoneOffset IST = ZoneOffset.ofHoursMinutes(5, 30);

    private static final UUID APPLICATION = id("vacancy application");
    private static final UUID VACANCY = id("vacancy");
    private static final UUID WORKER = id("worker");
    private static final UUID COMPANY = id("company");
    private static final UUID DESIGNATION = id("designation");
    private static final UUID ADDRESS = id("company address");
    private static final UUID ATTENDANCE = id("attendance");
    private static final UUID VACANCY_PAY_STRUCTURE = id("vacancy pay structure");
    private static final UUID PAY_STRUCTURE_VERSION = id("pay structure version");
    private static final UUID MINIMUM_WAGE_RATE = id("minimum wage rate");
    private static final LocalDate DATE_OF_BIRTH = LocalDate.of(1990, 5, 15);

    private static final UUID BASIC = id("Basic Pay");
    private static final UUID HRA = id("House Rent Allowance");
    private static final UUID BONUS = id("Bonus");
    private static final UUID EARNED_LEAVE = id("Earned Leave");
    private static final UUID NIGHT = id("Night Allowance");
    private static final UUID WEEK_OFF_PAY = id("Week-off Work Pay");
    private static final UUID OVERTIME_PAY = id("Overtime Pay");

    private static final UUID EPF = id("category EPF");
    private static final UUID ESIC = id("category ESIC");
    private static final UUID EMPLOYEE_PF = id("Employee PF");
    private static final UUID EMPLOYER_EPF = id("Employer EPF");
    private static final UUID EMPLOYEE_ESIC = id("Employee ESIC");
    private static final UUID EMPLOYER_ESIC = id("Employer ESIC");
    /** EPF for everyone (only Employee PF has a monthly ceiling) and ESIC with a wage limit. */
    private static final StatutoryLaw LAW = new StatutoryLaw(List.of(
            new StatutoryLaw.Category(EPF, "EPF", "EPF", true, true, true, EligibilityRule.EVERYONE,
                    EligibilityPeriod.MONTH, List.of(
                    lawRow(EMPLOYEE_PF, "Employee PF", PaidBy.WORKER, "12", "15000"),
                    lawRow(EMPLOYER_EPF, "Employer EPF", PaidBy.COMPANY, "3.67", null))),
            new StatutoryLaw.Category(ESIC, "ESIC", "ESIC", true, true, true, EligibilityRule.WAGE_LIMIT,
                    EligibilityPeriod.HALF_YEAR, List.of(
                    lawRow(EMPLOYEE_ESIC, "Employee ESIC", PaidBy.WORKER, "0.75", null),
                    lawRow(EMPLOYER_ESIC, "Employer ESIC", PaidBy.COMPANY, "3.25", null)))));
    /** Each statutory row's rate row on the date (what a saved statutory line points at). */
    private static final Map<UUID, UUID> RATE_IDS = Map.of(
            EMPLOYEE_PF, id("rate Employee PF"),
            EMPLOYER_EPF, id("rate Employer EPF"),
            EMPLOYEE_ESIC, id("rate Employee ESIC"),
            EMPLOYER_ESIC, id("rate Employer ESIC"));
    private static final DeductionAmount CANTEEN = new DeductionAmount(id("canteen deduction"), id("Canteen"),
            "Canteen", new BigDecimal("100"), true, "Canteen");

    private final PayrollCreditRepository credits = mock(PayrollCreditRepository.class);
    private final PayrollCreditEarningRepository earnings = mock(PayrollCreditEarningRepository.class);
    private final PayrollCreditStatutoryRepository statutoryLines = mock(PayrollCreditStatutoryRepository.class);
    private final CreditRulesLoader rulesLoader = mock(CreditRulesLoader.class);
    private final PayrollRunningTotalRepository totalsRepository = mock(PayrollRunningTotalRepository.class);
    private final RunningTotals runningTotals = spy(new RunningTotals(totalsRepository));
    private final PayrollMonthCloseRepository monthCloses = mock(PayrollMonthCloseRepository.class);
    private final PayrollMonths payrollMonths = spy(new PayrollMonths(monthCloses));
    private final PayrollExitReleaseRepository exitReleases = mock(PayrollExitReleaseRepository.class);
    private final CreditDeductions deductions = mock(CreditDeductions.class);
    private final PayrollAnomalyRepository anomalies = mock(PayrollAnomalyRepository.class);
    private final MonthNetCheck monthNetCheck = mock(MonthNetCheck.class);
    private final StatutoryRateReader statutoryRates = mock(StatutoryRateReader.class);
    private final JsonMapper json = new JsonMapper();
    private final PayrollCreditService service = new PayrollCreditService(credits, earnings, statutoryLines,
            rulesLoader, runningTotals, payrollMonths, exitReleases, deductions, anomalies, monthNetCheck,
            statutoryRates, mock(MonthEndAdjuster.class), mock(ReleasedPayWatch.class),
            Clock.fixed(NOW, ZoneOffset.UTC));

    /** What the service saved, in order. */
    private final List<PayrollCredit> savedCredits = new ArrayList<>();
    private final List<PayrollCreditEarning> savedEarnings = new ArrayList<>();
    private final List<PayrollCreditStatutory> savedStatutory = new ArrayList<>();
    /** What the engine was asked, in order. */
    private final List<PayInput> engineInputs = new ArrayList<>();
    private MockedStatic<PayCalculator> engine;

    @BeforeEach
    void recordWhatIsSaved() {
        when(credits.save(any(PayrollCredit.class))).thenAnswer(invocation -> {
            PayrollCredit credit = invocation.getArgument(0);
            ReflectionTestUtils.setField(credit, "id", id("credit " + (savedCredits.size() + 1)));
            savedCredits.add(credit);
            return credit;
        });
        when(earnings.saveAll(anyIterable())).thenAnswer(invocation -> {
            Iterable<PayrollCreditEarning> rows = invocation.getArgument(0);
            rows.forEach(savedEarnings::add);
            return List.of();
        });
        when(statutoryLines.saveAll(anyIterable())).thenAnswer(invocation -> {
            Iterable<PayrollCreditStatutory> rows = invocation.getArgument(0);
            rows.forEach(savedStatutory::add);
            return List.of();
        });
        when(deductions.take(any(), any(), any(), any(), any())).thenReturn(CreditDeductions.Applied.NONE);
    }

    @AfterEach
    void putTheRealEngineBack() {
        if (engine != null) {
            engine.close();
        }
        TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(null);
    }

    // =================================================================================================================
    // Fixtures
    // =================================================================================================================

    private static UUID id(String name) {
        return UUID.nameUUIDFromBytes(("payroll-credit-service-test:" + name).getBytes(StandardCharsets.UTF_8));
    }

    private static StatutoryLaw.Row lawRow(UUID componentId, String name, PaidBy paidBy, String rate, String ceiling) {
        return new StatutoryLaw.Row(componentId, name, paidBy, true, new BigDecimal(rate),
                ceiling == null ? null : new BigDecimal(ceiling), null, null);
    }

    private static BigDecimal sum(Stream<BigDecimal> amounts) {
        return amounts.reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** A request for {@code type}: ₹9,000 a month on Salary, ₹700 a day otherwise; shift 09:00-18:00, unpaid lunch. */
    private static PayrollIngestionRequest request(PayStructureType type, PayrollIngestionRequest.Trial trial,
                                                   PayrollIngestionRequest.Day day, boolean overtimeAllowed) {
        BigDecimal payRate = type == PayStructureType.SALARY ? new BigDecimal("9000") : new BigDecimal("700");
        return new PayrollIngestionRequest(APPLICATION, VACANCY, WORKER, COMPANY, DESIGNATION, ADDRESS, type, payRate,
                new PayrollIngestionRequest.Shift(LocalTime.of(9, 0), LocalTime.of(18, 0), 60, false), overtimeAllowed,
                trial, day);
    }

    /** A Daily day outside any trial, on a vacancy that allows overtime. */
    private static PayrollIngestionRequest daily(PayrollIngestionRequest.Day day) {
        return request(PayStructureType.DAILY, PayrollIngestionRequest.Trial.NONE, day, true);
    }

    /** A Salary day outside any trial, on a vacancy that allows overtime. */
    private static PayrollIngestionRequest salary(PayrollIngestionRequest.Day day) {
        return request(PayStructureType.SALARY, PayrollIngestionRequest.Trial.NONE, day, true);
    }

    /**
     * A worked day on {@link #DATE}, 09:00-18:00 IST: the whole shift. A worked week-off's Week-off Work is payable
     * (approved, or the week-off mode is Auto).
     */
    private static PayrollIngestionRequest.Day worked(boolean weekOff, Integer overtimeMinutes) {
        return new PayrollIngestionRequest.Day(DATE, DayKind.WORKED, weekOff, ATTENDANCE,
                DATE.atTime(9, 0).toInstant(IST), DATE.atTime(18, 0).toInstant(IST), overtimeMinutes, null, 540,
                weekOff);
    }

    /**
     * A worked week-off on {@link #DATE}, the whole shift, whose Week-off Work isn't payable: an approver rejected it
     * (AL-3), or its decision still waits (the day is sent again once it is decided).
     */
    private static PayrollIngestionRequest.Day weekOffWorkNotPayable(Integer overtimeMinutes) {
        return new PayrollIngestionRequest.Day(DATE, DayKind.WORKED, true, ATTENDANCE,
                DATE.atTime(9, 0).toInstant(IST), DATE.atTime(18, 0).toInstant(IST), overtimeMinutes, null, 540, false);
    }

    private static PayrollIngestionRequest.Day workedDay() {
        return worked(false, null);
    }

    private static WorkerPayrollProfile profile(boolean hasUan, boolean hasEsic, LocalDate dateOfBirth) {
        return new WorkerPayrollProfile(WORKER, dateOfBirth, hasUan, hasEsic);
    }

    private static WorkerPayrollProfile everythingOnFile() {
        return profile(true, true, DATE_OF_BIRTH);
    }

    /** Stubs the rules loader to return the small test law for {@code request}. */
    private CreditRules stubRules(PayrollIngestionRequest request, WorkerPayrollProfile profile) {
        CreditRules rules = rules(request, profile, new PayStructureSpec(request.vacancyType(), List.of(), Map.of()),
                LAW, RATE_IDS);
        when(rulesLoader.load(request)).thenReturn(rules);
        return rules;
    }

    /** Gives the company's {@code month} a close row in {@code state}; a month without one is open. */
    private void monthIs(YearMonth month, PayrollMonthCloseState state, UUID closeId) {
        PayrollMonthCloseRepository.MonthCloseStatus status = new PayrollMonthCloseRepository.MonthCloseStatus() {
            @Override
            public UUID getId() {
                return closeId;
            }

            @Override
            public PayrollMonthCloseState getState() {
                return state;
            }
        };
        when(monthCloses.findStatusByCompanyIdAndPeriodMonth(COMPANY, month.atDay(1))).thenReturn(Optional.of(status));
    }

    /** The rules {@link CreditRulesLoader} would load: 8 paid hours (none on Salary), minimum wage ₹283 a day. */
    private CreditRules rules(PayrollIngestionRequest request, WorkerPayrollProfile profile, PayStructureSpec spec,
                              StatutoryLaw law, Map<UUID, UUID> rateIds) {
        return rules(request, profile, spec, law, rateIds, null);
    }

    /** {@link #rules} for a day of {@code festival} (step 2f); {@code null} for a day of no festival. */
    private CreditRules rules(PayrollIngestionRequest request, WorkerPayrollProfile profile, PayStructureSpec spec,
                              StatutoryLaw law, Map<UUID, UUID> rateIds, CreditRulesLoader.FestivalPay festival) {
        PayrollIngestionRequest.Day day = request.day();
        BigDecimal overtimeHours = day.overtimeMinutes() == null ? BigDecimal.ZERO
                : BigDecimal.valueOf(day.overtimeMinutes()).divide(BigDecimal.valueOf(60), MathContext.DECIMAL64);
        return new CreditRules(request,
                new LockedTerms(VACANCY_PAY_STRUCTURE, PAY_STRUCTURE_VERSION, 1, spec, List.of(), Map.of()),
                new PreparedLaw(spec, List.of(), law, List.of(), rateIds, List.of()),
                new EngineSettings(EngineFixtures.settings(), List.of()), MonthDays.CALENDAR, MINIMUM_WAGE_RATE,
                new BigDecimal("283"), profile, profile.dateOfBirth() == null ? 0 : 36,
                new StatutoryEligibilityService.Result(Set.of(), List.of()),
                request.vacancyType() == PayStructureType.SALARY ? null : new BigDecimal("8"), null, overtimeHours,
                false, day.date().lengthOfMonth(), day.kind() == DayKind.WORKED ? 1 : 0, BigDecimal.ONE, festival, json);
    }

    /** Replaces the engine for this test: each credit kind gets its result, and every input is recorded. */
    private void engineReturns(Map<CreditKind, PayResult> results) {
        engine = mockStatic(PayCalculator.class);
        engine.when(() -> PayCalculator.calculate(any(PayInput.class))).thenAnswer(invocation -> {
            PayInput input = invocation.getArgument(0);
            engineInputs.add(input);
            PayResult result = results.get(input.credit().kind());
            if (result == null) {
                throw new AssertionError("The test gave no engine result for a " + input.credit().kind() + " credit");
            }
            return result;
        });
    }

    /** A worker's running total for one statutory row (the entity has no public constructor: JPA creates it). */
    private static PayrollRunningTotal runningTotal(UUID componentId, LocalDate periodMonth, String baseUsed,
                                                    String amountUsed) {
        PayrollRunningTotal total = BeanUtils.instantiateClass(PayrollRunningTotal.class);
        ReflectionTestUtils.setField(total, "id", UUID.randomUUID());
        ReflectionTestUtils.setField(total, "workerId", WORKER);
        ReflectionTestUtils.setField(total, "periodMonth", periodMonth);
        ReflectionTestUtils.setField(total, "statutoryComponentId", componentId);
        ReflectionTestUtils.setField(total, "baseUsed", new BigDecimal(baseUsed));
        ReflectionTestUtils.setField(total, "amountUsed", new BigDecimal(amountUsed));
        return total;
    }

    /** A saved HELD Daily credit of an unpaid trial, provisionally in its work month. */
    private static PayrollCredit heldCredit(LocalDate date) {
        return held(date, CreditType.DAY, PayStructureType.DAILY);
    }

    /** A saved HELD Salary credit of an unpaid trial, provisionally in its work month. */
    private static PayrollCredit heldSalaryCredit(LocalDate date) {
        return held(date, CreditType.SALARY_DAY, PayStructureType.SALARY);
    }

    private static PayrollCredit held(LocalDate date, CreditType creditType, PayStructureType vacancyType) {
        PayrollCredit credit = new PayrollCredit(new PayrollCredit.Draft(APPLICATION, WORKER, COMPANY, ATTENDANCE,
                date, YearMonth.from(date), creditType, true, VACANCY_PAY_STRUCTURE, PAY_STRUCTURE_VERSION,
                MINIMUM_WAGE_RATE, "{}", new BigDecimal("700"), new BigDecimal("84"), new BigDecimal("25.69"),
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, false, null, vacancyType, true, false, false,
                NOW.minusSeconds(86_400)));
        ReflectionTestUtils.setField(credit, "id", id("held credit " + date));
        return credit;
    }

    /** Gives the assignment an exit marker: {@code null} = it ended (every day), else days up to the vacancy's end. */
    private PayrollExitRelease exitMarker(LocalDate releasedThrough) {
        PayrollExitRelease marker = PayrollExitRelease.of(APPLICATION, releasedThrough);
        when(exitReleases.findByVacancyApplicationId(APPLICATION)).thenReturn(Optional.of(marker));
        return marker;
    }

    /** One row of {@link PayrollCreditRepository#findPendingMonthsOfAssignment}: the company and a payroll month. */
    private static CompanyMonth companyMonth(YearMonth month) {
        return new CompanyMonth() {
            @Override
            public UUID getCompanyId() {
                return COMPANY;
            }

            @Override
            public LocalDate getPayrollMonth() {
                return month.atDay(1);
            }
        };
    }

    private static PayrollCreditStatutory statutoryLine(PayrollCredit credit, UUID componentId, PaidBy paidBy,
                                                        String base, String amount) {
        return new PayrollCreditStatutory(credit.getId(), componentId, RATE_IDS.get(componentId), paidBy,
                new BigDecimal(base), new BigDecimal(amount), null);
    }

    /** What the worker had paid on Employee PF this month when the credit was worked out, from its snapshot. */
    private BigDecimal pfAlreadyInSnapshot(PayrollCredit credit) {
        return json.readTree(credit.getSettingsSnapshot()).path("facts").path("alreadyThisMonth")
                .path(EMPLOYEE_PF.toString()).decimalValue();
    }

    /** A Daily day: ₹700 of Basic Pay; Employee PF ₹84 and Employer EPF ₹25.69 on it. */
    private static PayResult dailyDay() {
        return result()
                .wallet(BASIC, "Basic Pay", PaySection.PAY_RATE_BREAKUP, ComponentKind.BASIC_PAY, "700")
                .statutory(EMPLOYEE_PF, PaidBy.WORKER, "700", "84")
                .statutory(EMPLOYER_EPF, PaidBy.COMPANY, "700", "25.69")
                .build();
    }

    /** A week-off work credit: ₹350 of Week-off Work Pay, which counts for PF. */
    private static PayResult weekOffWork() {
        return result()
                .wallet(WEEK_OFF_PAY, "Week-off Work Pay", PaySection.EXTRA_PAY, ComponentKind.WEEK_OFF_WORK_PAY, "350")
                .statutory(EMPLOYEE_PF, PaidBy.WORKER, "350", "42")
                .build();
    }

    /** An overtime credit: ₹75 of Overtime Pay, with no statutory base. */
    private static PayResult overtime() {
        return result()
                .wallet(OVERTIME_PAY, "Overtime Pay", PaySection.EXTRA_PAY, ComponentKind.OVERTIME_PAY, "75")
                .build();
    }

    /**
     * A Salary ₹9,000 day in a 30-day month, split as the seeded Salary structure splits it: the ₹300 day rate is
     * Basic ₹283 (lifted to the minimum wage) and HRA ₹17 (cut to what is left), and the Bonus (8.33% of Basic) and
     * Earned Leave (1.25 days a month) go into the funds on top. The statutory rows are made up but easy to add. The
     * engine's own total is 0.000001 off, as rounding can leave it, to show the credit adds up its own lines.
     */
    private static PayResult salary9000Day() {
        return result()
                .wallet(BASIC, "Basic Pay", PaySection.PAY_RATE_BREAKUP, ComponentKind.BASIC_PAY, "283")
                .wallet(HRA, "House Rent Allowance", PaySection.PAY_RATE_BREAKUP, ComponentKind.ALLOWANCE, "17")
                .fund(BONUS, "Bonus", ComponentKind.STATUTORY_BONUS, "23.5739")
                .fund(EARNED_LEAVE, "Earned Leave", ComponentKind.EARNED_LEAVE, "12.5")
                .statutory(EMPLOYEE_PF, PaidBy.WORKER, "283", "33.96")
                .statutory(EMPLOYER_EPF, PaidBy.COMPANY, "283", "10.3861")
                .statutory(EMPLOYEE_ESIC, PaidBy.WORKER, "300", "2.25")
                .statutory(EMPLOYER_ESIC, PaidBy.COMPANY, "300", "9.75")
                .engineTotal("336.073901")
                .build();
    }

    /** The worker's ₹100 canteen deduction, cut to ₹17.00 by the minimum-wage wall (see {@link CreditDeductionsTest}). */
    private static CreditDeductions.Applied cappedCanteen() {
        return new CreditDeductions.Applied(List.of(CANTEEN), new BigDecimal("100"), new BigDecimal("17.00"),
                "minimum-wage/50%-of-wages wall");
    }

    private static ResultBuilder result() {
        return new ResultBuilder();
    }

    /** Builds a hand-made engine result; the totals are worked out from the lines unless {@link #engineTotal} is set. */
    private static final class ResultBuilder {

        private final List<PayResult.Line> lines = new ArrayList<>();
        private final List<PayResult.StatutoryRow> rows = new ArrayList<>();
        private String error;
        private boolean belowZero;
        private boolean lowDay;
        private BigDecimal topUp = BigDecimal.ZERO;
        private BigDecimal engineTotal;

        ResultBuilder wallet(UUID componentId, String name, PaySection section, ComponentKind kind, String amount) {
            return line(componentId, name, section, kind, amount, PayDestination.WALLET);
        }

        ResultBuilder fund(UUID componentId, String name, ComponentKind kind, String amount) {
            return line(componentId, name, PaySection.BENEFITS, kind, amount, PayDestination.FUND);
        }

        private ResultBuilder line(UUID componentId, String name, PaySection section, ComponentKind kind,
                                   String amount, PayDestination goesTo) {
            lines.add(new PayResult.Line(componentId, name, name, section, kind, new BigDecimal(amount),
                    name + " formula", section == PaySection.PAY_RATE_BREAKUP, true, goesTo,
                    section == PaySection.EXTRA_PAY));
            return this;
        }

        ResultBuilder statutory(UUID componentId, PaidBy paidBy, String base, String amount, String note) {
            boolean epf = componentId.equals(EMPLOYEE_PF) || componentId.equals(EMPLOYER_EPF);
            rows.add(new PayResult.StatutoryRow(epf ? EPF : ESIC, epf ? "EPF" : "ESIC", epf ? "EPF" : "ESIC",
                    componentId, "row", paidBy, new BigDecimal(base), new BigDecimal(epf ? "12" : "0.75"),
                    new BigDecimal(amount), note));
            return this;
        }

        ResultBuilder statutory(UUID componentId, PaidBy paidBy, String base, String amount) {
            return statutory(componentId, paidBy, base, amount, null);
        }

        ResultBuilder error(String message) {
            this.error = message;
            return this;
        }

        ResultBuilder belowZero() {
            this.belowZero = true;
            return this;
        }

        /** A day below the minimum wage, with this top-up ({@code null}: the engine gave none). */
        ResultBuilder lowDay(String topUp) {
            this.lowDay = true;
            this.topUp = topUp == null ? null : new BigDecimal(topUp);
            return this;
        }

        ResultBuilder engineTotal(String total) {
            this.engineTotal = new BigDecimal(total);
            return this;
        }

        PayResult build() {
            BigDecimal total = engineTotal != null ? engineTotal : sum(lines.stream().map(PayResult.Line::amount));
            BigDecimal fund = sum(lines.stream().filter(l -> l.goesTo() == PayDestination.FUND)
                    .map(PayResult.Line::amount));
            BigDecimal worker = sum(rows.stream().filter(r -> r.paidBy() == PaidBy.WORKER)
                    .map(PayResult.StatutoryRow::amount));
            BigDecimal company = sum(rows.stream().filter(r -> r.paidBy() == PaidBy.COMPANY)
                    .map(PayResult.StatutoryRow::amount));
            BigDecimal zero = BigDecimal.ZERO;
            PayResult.Totals totals = new PayResult.Totals(total, total.subtract(fund), zero, worker, company, fund,
                    total.subtract(fund).subtract(worker), total.add(company), zero, total.add(company), zero,
                    total.add(company));
            return new PayResult(error, total, new BigDecimal("283.000000"), topUp, lowDay, belowZero,
                    BenefitPayout.WITH_EACH_CREDIT, lines, rows, totals, null, List.of(), List.of());
        }
    }

    // =================================================================================================================
    // plan(): which credits a day gets
    // =================================================================================================================

    @Test
    void plan_aDailyWorkedDay_isOneDayCredit() {
        assertThat(PayrollCreditService.plan(daily(workedDay()))).containsExactly(CreditType.DAY);
    }

    @Test
    void plan_aSalaryWorkedDay_isOneSalaryDayCredit() {
        assertThat(PayrollCreditService.plan(salary(workedDay()))).containsExactly(CreditType.SALARY_DAY);
    }

    @Test
    void plan_aWorkedWeekOff_addsAWeekOffWorkCredit() {
        assertThat(PayrollCreditService.plan(daily(worked(true, null))))
                .containsExactly(CreditType.DAY, CreditType.WEEK_OFF_WORK);
        assertThat(PayrollCreditService.plan(salary(worked(true, null))))
                .containsExactly(CreditType.SALARY_DAY, CreditType.WEEK_OFF_WORK);
    }

    @Test
    void plan_overtime_onlyWhenTheVacancyAllowsIt_andThereAreOvertimeMinutes() {
        PayrollIngestionRequest notAllowed = request(PayStructureType.DAILY, PayrollIngestionRequest.Trial.NONE,
                worked(false, 90), false);

        assertThat(PayrollCreditService.plan(daily(worked(false, 90))))
                .containsExactly(CreditType.DAY, CreditType.OVERTIME);
        assertThat(PayrollCreditService.plan(notAllowed)).containsExactly(CreditType.DAY);
        assertThat(PayrollCreditService.plan(daily(worked(false, 0)))).containsExactly(CreditType.DAY);
        assertThat(PayrollCreditService.plan(daily(worked(false, null)))).containsExactly(CreditType.DAY);
        assertThat(PayrollCreditService.plan(salary(worked(true, 60))))
                .containsExactly(CreditType.SALARY_DAY, CreditType.WEEK_OFF_WORK, CreditType.OVERTIME);
    }

    @Test
    void plan_aWorkedDayWithNoMinuteInTheShift_hasNoDayOrWeekOffCredit_onlyItsOvertime() {
        // In at 19:00 and out at 21:00 after an 18:00 shift end: nothing earned for the day (share 0, plan §18 AJ-8).
        assertThat(PayrollCreditService.plan(daily(afterTheShift(true, 120)))).containsExactly(CreditType.OVERTIME);
        assertThat(PayrollCreditService.plan(salary(afterTheShift(false, 120)))).containsExactly(CreditType.OVERTIME);
        assertThat(PayrollCreditService.plan(daily(afterTheShift(false, null)))).isEmpty();
    }

    @Test
    void plan_aSalaryWeekOffWorkedOnlyAfterTheShift_keepsItsWholeSalaryDay_butNoWeekOffWork() {
        // A Salary week-off is paid whole whether or not the worker came (AI-3), so coming in after the shift never pays
        // less than staying home; no minute of the shift was worked, so there is no Week-off Work to pay.
        assertThat(PayrollCreditService.plan(salary(afterTheShift(true, 120))))
                .containsExactly(CreditType.SALARY_DAY, CreditType.OVERTIME);
    }

    @Test
    void plan_aPieceRateDayMadeOutsideTheShift_stillPaysItsUnits() {
        // Piece Rate is paid per approved unit, whenever they were made (plan §18 AM-3).
        PayrollIngestionRequest.Day units = new PayrollIngestionRequest.Day(DATE, DayKind.WORKED, true, ATTENDANCE,
                DATE.atTime(19, 0).toInstant(IST), DATE.atTime(22, 0).toInstant(IST), null, new BigDecimal("40"), 0,
                true);

        assertThat(PayrollCreditService.plan(request(PayStructureType.PIECE_RATE, PayrollIngestionRequest.Trial.NONE,
                units, false))).containsExactly(CreditType.DAY, CreditType.WEEK_OFF_WORK);
    }

    /**
     * In at 19:00 and out at 21:00 on {@link #DATE}, after the 18:00 shift end: no minute inside the shift. A worked
     * week-off's Week-off Work is payable, so only the missing minute keeps it out.
     */
    private static PayrollIngestionRequest.Day afterTheShift(boolean weekOff, Integer overtimeMinutes) {
        return new PayrollIngestionRequest.Day(DATE, DayKind.WORKED, weekOff, ATTENDANCE,
                DATE.atTime(19, 0).toInstant(IST), DATE.atTime(21, 0).toInstant(IST), overtimeMinutes, null, 0,
                weekOff);
    }

    @Test
    void plan_aWorkedWeekOffWhoseWeekOffPayWasRejected_paysTheDaysTimeButNoWeekOffWork() {
        // Plan §18 AJ-14, AL-3: a rejected week-off extra isn't paid, the hours are; the overtime has its own decision.
        // A week-off extra still waiting for its decision is sent the same way, and comes again once it is decided.
        assertThat(PayrollCreditService.plan(daily(weekOffWorkNotPayable(null)))).containsExactly(CreditType.DAY);
        assertThat(PayrollCreditService.plan(salary(weekOffWorkNotPayable(null))))
                .containsExactly(CreditType.SALARY_DAY);
        assertThat(PayrollCreditService.plan(daily(weekOffWorkNotPayable(60))))
                .containsExactly(CreditType.DAY, CreditType.OVERTIME);
    }

    @Test
    void plan_aSalaryPaidDayOff_isOnlyASalaryDay() {
        // A paid day off is a day off (week-off), but nothing was worked: no week-off work, no overtime.
        assertThat(PayrollCreditService.plan(salary(PayrollIngestionRequest.Day.paidDayOff(DATE))))
                .containsExactly(CreditType.SALARY_DAY);
    }

    @Test
    void plan_aPaidDayOffOnANonSalaryVacancy_isRefused_beforeAnythingIsLocked() {
        PayrollIngestionRequest request = daily(PayrollIngestionRequest.Day.paidDayOff(DATE));

        assertThatThrownBy(() -> PayrollCreditService.plan(request)).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Only a Salary vacancy pays a day off");
        assertThatThrownBy(() -> service.ingestDay(request)).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(credits, rulesLoader, monthCloses);
    }

    @Test
    void plan_anAbsence_getsNoCredit_onEveryVacancyType() {
        // Only a correction sends an absence (plan §18 AS): the day pays nothing, so every credit it had is reversed.
        PayrollIngestionRequest.Day absent = PayrollIngestionRequest.Day.absent(DATE, false, ATTENDANCE);

        assertThat(PayrollCreditService.plan(daily(absent))).isEmpty();
        assertThat(PayrollCreditService.plan(salary(absent))).isEmpty();
        assertThat(PayrollCreditService.plan(request(PayStructureType.PIECE_RATE, PayrollIngestionRequest.Trial.NONE,
                absent, true))).isEmpty();
        assertThat(PayrollCreditService.plan(request(PayStructureType.HOURLY, PayrollIngestionRequest.Trial.NONE,
                absent, true))).isEmpty();
        // A Daily week-off the worker didn't come on pays nothing either (its attendance row is optional).
        assertThat(PayrollCreditService.plan(daily(PayrollIngestionRequest.Day.absent(DATE, true, null)))).isEmpty();
    }

    @Test
    void plan_anAbsenceOnASalaryWeekOff_isRefused_becauseTheWeekOffIsPaidAnyway() {
        // AI-3: a Salary week-off is paid whether or not the worker came, so its corrected facts are a paid day off.
        PayrollIngestionRequest request = salary(PayrollIngestionRequest.Day.absent(DATE, true, ATTENDANCE));

        assertThatThrownBy(() -> PayrollCreditService.plan(request)).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("A Salary week-off or festival is paid whether or not the worker came: send it as a paid"
                        + " day off, not as an absence");
        assertThatThrownBy(() -> service.ingestDay(request)).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(credits, rulesLoader, monthCloses);
    }

    @Test
    void ingestDay_anAbsence_makesNothing() {
        PayrollIngestionRequest request = daily(PayrollIngestionRequest.Day.absent(DATE, false, ATTENDANCE));

        assertThat(service.ingestDay(request)).isZero();

        // Checked under the assignment's lock like any day; nothing is planned, so nothing else is read or written.
        verify(credits).lockAssignment(PayrollCreditService.lockKey(APPLICATION));
        verify(credits, never()).save(any(PayrollCredit.class));
        verifyNoInteractions(rulesLoader, monthCloses, exitReleases, totalsRepository, anomalies);
    }

    // =================================================================================================================
    // The lock, and credits that already exist
    // =================================================================================================================

    @Test
    void lockKey_foldsTheTwoHalvesOfTheAssignmentId() {
        assertThat(PayrollCreditService.lockKey(new UUID(0x0123456789ABCDEFL, 0x1111111111111111L)))
                .isEqualTo(0x0123456789ABCDEFL ^ 0x1111111111111111L);
        assertThat(PayrollCreditService.lockKey(new UUID(42L, 42L))).isZero();
    }

    @Test
    void ingestDay_locksTheAssignment_beforeCheckingWhatExists_andBeforeLoadingTheRules() {
        PayrollIngestionRequest request = daily(workedDay());
        stubRules(request, everythingOnFile());
        engineReturns(Map.of(CreditKind.DAY, dailyDay()));

        assertThat(service.ingestDay(request)).isEqualTo(1);

        InOrder order = inOrder(credits, rulesLoader);
        order.verify(credits).lockAssignment(PayrollCreditService.lockKey(APPLICATION));
        order.verify(credits).findCreditTypes(APPLICATION, DATE);
        order.verify(rulesLoader).load(request);
        order.verify(credits).save(any(PayrollCredit.class));
    }

    @Test
    void creditTypesAlreadySavedForTheDay_areSkipped() {
        PayrollIngestionRequest request = daily(worked(true, null));
        stubRules(request, everythingOnFile());
        when(credits.findCreditTypes(APPLICATION, DATE)).thenReturn(List.of(CreditType.DAY));
        engineReturns(Map.of(CreditKind.WEEK_OFF_WORK, weekOffWork()));

        assertThat(service.ingestDay(request)).isEqualTo(1);

        assertThat(savedCredits).extracting(PayrollCredit::getCreditType).containsExactly(CreditType.WEEK_OFF_WORK);
        assertThat(engineInputs).extracting(input -> input.credit().kind()).containsExactly(CreditKind.WEEK_OFF_WORK);
    }

    @Test
    void whenEveryPlannedCreditExists_nothingIsLoadedWorkedOutOrSaved() {
        PayrollIngestionRequest request = daily(worked(true, null));
        when(credits.findCreditTypes(APPLICATION, DATE)).thenReturn(List.of(CreditType.WEEK_OFF_WORK, CreditType.DAY));
        engineReturns(Map.of());

        assertThat(service.ingestDay(request)).isZero();

        verify(credits).lockAssignment(PayrollCreditService.lockKey(APPLICATION));
        verify(credits, never()).save(any());
        // Nothing left to make: not even the payroll month is locked, nor the exit marker read.
        verifyNoInteractions(rulesLoader, totalsRepository, deductions, earnings, statutoryLines, anomalies,
                monthCloses, exitReleases);
        verify(runningTotals, never()).lock(any(), any(), any());
        verify(runningTotals, never()).peek(any(), any(), any());
        engine.verifyNoInteractions();
    }

    @Test
    void ingestDay_takesItsLocksInTheGlobalOrder() {
        // Plan §18 AP-6 (the global lock order): the assignment, then the payroll month (shared), then the rules (the eligibility rows),
        // then the running totals, then the worker's deductions; never out of order.
        PayrollIngestionRequest request = daily(workedDay());
        stubRules(request, everythingOnFile());
        engineReturns(Map.of(CreditKind.DAY, dailyDay()));

        assertThat(service.ingestDay(request)).isEqualTo(1);

        InOrder order = inOrder(credits, monthCloses, rulesLoader, totalsRepository, monthNetCheck);
        order.verify(credits).lockAssignment(PayrollCreditService.lockKey(APPLICATION));
        order.verify(credits).findCreditTypes(APPLICATION, DATE);
        order.verify(monthCloses).lockMonthForCredit(COMPANY, NOVEMBER);
        order.verify(monthCloses).findStatusByCompanyIdAndPeriodMonth(COMPANY, FIRST_OF_NOVEMBER);
        order.verify(rulesLoader).load(request);
        order.verify(totalsRepository).lockAll(WORKER, FIRST_OF_NOVEMBER, List.of(EMPLOYEE_PF));
        order.verify(credits).lockAssignment(PayrollCreditService.workerLockKey(WORKER));
        order.verify(credits).save(any(PayrollCredit.class));
        // Last, after every lock: the payroll month's net, with the credit saved (plan §18 AS-62).
        order.verify(monthNetCheck).checkPosted(savedCredits);
        // Only Salary pay waits for an exit: a Daily day never reads the exit marker.
        verifyNoInteractions(exitReleases);
    }

    @Test
    void ingestDay_ofASalaryDay_readsTheExitMarker_underTheAssignmentLock_beforeTheMonthLock() {
        // Step 1i lock order: the assignment lock -> the exit marker -> the payroll month (shared) -> the rules -> the
        // running totals -> the worker's deductions. The marker is only ever written under the assignment lock, so this
        // credit and an exit release of the assignment can't miss each other.
        PayrollIngestionRequest request = salary(workedDay());
        stubRules(request, everythingOnFile());
        engineReturns(Map.of(CreditKind.SALARY_DAY, salary9000Day()));

        assertThat(service.ingestDay(request)).isEqualTo(1);

        InOrder order = inOrder(credits, exitReleases, monthCloses, rulesLoader, totalsRepository);
        order.verify(credits).lockAssignment(PayrollCreditService.lockKey(APPLICATION));
        order.verify(credits).findCreditTypes(APPLICATION, DATE);
        order.verify(exitReleases).findByVacancyApplicationId(APPLICATION);
        order.verify(monthCloses).lockMonthForCredit(COMPANY, NOVEMBER);
        order.verify(monthCloses).findStatusByCompanyIdAndPeriodMonth(COMPANY, FIRST_OF_NOVEMBER);
        order.verify(rulesLoader).load(request);
        order.verify(credits).save(any(PayrollCredit.class));
        verify(exitReleases, never()).save(any());
    }

    @Test
    void ingestDay_ofASalaryDayWithNothingLeftToMake_readsNoExitMarker() {
        PayrollIngestionRequest request = salary(workedDay());
        when(credits.findCreditTypes(APPLICATION, DATE)).thenReturn(List.of(CreditType.SALARY_DAY));

        assertThat(service.ingestDay(request)).isZero();

        verifyNoInteractions(exitReleases, monthCloses, rulesLoader);
    }

    @Test
    void ingestDay_aDaySentAgainOnceItsOvertimeIsApproved_makesOnlyTheOvertimeCredit() {
        // Spec §3.3: the day was credited at check-out while its overtime waited; the approval sends the day again and
        // only the missing credit is made. The day credit is not worked out again, and no deduction is taken again.
        PayrollIngestionRequest request = daily(worked(false, 60));
        stubRules(request, everythingOnFile());
        when(credits.findCreditTypes(APPLICATION, DATE)).thenReturn(List.of(CreditType.DAY));
        engineReturns(Map.of(CreditKind.OVERTIME, overtime()));

        assertThat(service.ingestDay(request)).isEqualTo(1);

        assertThat(savedCredits).extracting(PayrollCredit::getCreditType).containsExactly(CreditType.OVERTIME);
        assertThat(savedCredits.get(0).getOvertimeMinutes()).isEqualTo(60);
        assertThat(engineInputs).extracting(input -> input.credit().kind()).containsExactly(CreditKind.OVERTIME);
        verify(deductions, never()).take(any(), any(), any(), any(), any());
    }

    @Test
    void ingestDay_aWeekOffSentWhileItsWeekOffWorkWaits_thenAgainOnceApproved_getsEachCreditOnce() {
        PayrollIngestionRequest waiting = daily(weekOffWorkNotPayable(null));
        PayrollIngestionRequest approved = daily(worked(true, null));
        stubRules(waiting, everythingOnFile());
        stubRules(approved, everythingOnFile());
        engineReturns(Map.of(CreditKind.DAY, dailyDay(), CreditKind.WEEK_OFF_WORK, weekOffWork()));

        assertThat(service.ingestDay(waiting)).isEqualTo(1);
        when(credits.findCreditTypes(APPLICATION, DATE)).thenReturn(List.of(CreditType.DAY));
        assertThat(service.ingestDay(approved)).isEqualTo(1);

        assertThat(savedCredits).extracting(PayrollCredit::getCreditType)
                .containsExactly(CreditType.DAY, CreditType.WEEK_OFF_WORK);
        assertThat(engineInputs).extracting(input -> input.credit().kind())
                .containsExactly(CreditKind.DAY, CreditKind.WEEK_OFF_WORK);
    }

    // =================================================================================================================
    // Running totals: lock and add, or only peek (HELD)
    // =================================================================================================================

    @Test
    void aHeldTrialCredit_onlyPeeksAtTheRunningTotals_andAddsNothingToThem() {
        PayrollIngestionRequest request = request(PayStructureType.DAILY,
                new PayrollIngestionRequest.Trial(true, false, false), workedDay(), false);
        stubRules(request, everythingOnFile());
        PayrollRunningTotal pf = runningTotal(EMPLOYEE_PF, FIRST_OF_NOVEMBER, "14583.33", "1750");
        when(totalsRepository.findByWorkerIdAndPeriodMonthAndStatutoryComponentIdIn(WORKER, FIRST_OF_NOVEMBER,
                Set.of(EMPLOYEE_PF))).thenReturn(List.of(pf));
        engineReturns(Map.of(CreditKind.DAY, dailyDay()));

        assertThat(service.ingestDay(request)).isEqualTo(1);

        verify(runningTotals).peek(WORKER, NOVEMBER, List.of(EMPLOYEE_PF));
        verify(runningTotals, never()).lock(any(), any(), any());
        verify(totalsRepository, never()).insertIfMissing(any(), any(), any());
        verify(totalsRepository, never()).lockAll(any(), any(), any());
        // The engine still caps against what the worker already paid this month...
        assertThat(engineInputs.get(0).credit().alreadyThisMonth(EMPLOYEE_PF)).isEqualByComparingTo("1750");
        // ...but a HELD credit adds nothing until the trial is released (AI-14).
        assertThat(pf.getAmountUsed()).isEqualByComparingTo("1750");
        assertThat(pf.getBaseUsed()).isEqualByComparingTo("14583.33");
        assertThat(savedCredits.get(0).getStatus()).isEqualTo(PayrollCreditStatus.HELD);
        assertThat(savedCredits.get(0).isTrial()).isTrue();
    }

    @Test
    void aPayableCredit_locksTheRunningTotals_andAddsItsCappedRows() {
        PayrollIngestionRequest request = daily(workedDay());
        stubRules(request, everythingOnFile());
        PayrollRunningTotal pf = runningTotal(EMPLOYEE_PF, FIRST_OF_NOVEMBER, "12000", "1440");
        when(totalsRepository.lockAll(WORKER, FIRST_OF_NOVEMBER, List.of(EMPLOYEE_PF))).thenReturn(List.of(pf));
        engineReturns(Map.of(CreditKind.DAY, dailyDay()));

        assertThat(service.ingestDay(request)).isEqualTo(1);

        InOrder order = inOrder(totalsRepository);
        order.verify(totalsRepository).insertIfMissing(WORKER, FIRST_OF_NOVEMBER, EMPLOYEE_PF);
        order.verify(totalsRepository).lockAll(WORKER, FIRST_OF_NOVEMBER, List.of(EMPLOYEE_PF));
        verify(runningTotals, never()).peek(any(), any(), any());
        assertThat(engineInputs.get(0).credit().alreadyThisMonth(EMPLOYEE_PF)).isEqualByComparingTo("1440");
        // Only Employee PF has a ceiling, so only its row grows: 1,440 + 84, on 12,000 + 700.
        assertThat(pf.getAmountUsed()).isEqualByComparingTo("1524");
        assertThat(pf.getBaseUsed()).isEqualByComparingTo("12700");
        assertThat(savedCredits.get(0).getStatus()).isEqualTo(PayrollCreditStatus.RELEASED);
        assertThat(savedCredits.get(0).isTrial()).isFalse();
    }

    @Test
    void theDaysSecondCredit_isWorkedOutAfterTheFirstOnesPf_underOneLock() {
        PayrollIngestionRequest request = daily(worked(true, null));
        stubRules(request, everythingOnFile());
        PayrollRunningTotal pf = runningTotal(EMPLOYEE_PF, FIRST_OF_NOVEMBER, "8000", "960");
        when(totalsRepository.lockAll(WORKER, FIRST_OF_NOVEMBER, List.of(EMPLOYEE_PF))).thenReturn(List.of(pf));
        engineReturns(Map.of(CreditKind.DAY, dailyDay(), CreditKind.WEEK_OFF_WORK, weekOffWork()));

        assertThat(service.ingestDay(request)).isEqualTo(2);

        assertThat(engineInputs).extracting(input -> input.credit().alreadyThisMonth(EMPLOYEE_PF))
                .usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("960"), new BigDecimal("1044"));
        assertThat(pf.getAmountUsed()).isEqualByComparingTo("1086");
        verify(totalsRepository, times(1)).lockAll(any(), any(), any());
        // Each credit's snapshot keeps what had been paid before it.
        assertThat(pfAlreadyInSnapshot(savedCredits.get(0))).isEqualByComparingTo("960");
        assertThat(pfAlreadyInSnapshot(savedCredits.get(1))).isEqualByComparingTo("1044");
    }

    @Test
    void aPaidTrialDay_isMarkedTrial_butIsPayableAndCounted() {
        PayrollIngestionRequest request = request(PayStructureType.DAILY,
                new PayrollIngestionRequest.Trial(true, true, false), workedDay(), false);
        stubRules(request, everythingOnFile());
        PayrollRunningTotal pf = runningTotal(EMPLOYEE_PF, FIRST_OF_NOVEMBER, "0", "0");
        when(totalsRepository.lockAll(WORKER, FIRST_OF_NOVEMBER, List.of(EMPLOYEE_PF))).thenReturn(List.of(pf));
        engineReturns(Map.of(CreditKind.DAY, dailyDay()));

        service.ingestDay(request);

        assertThat(savedCredits.get(0).isTrial()).isTrue();
        assertThat(savedCredits.get(0).getStatus()).isEqualTo(PayrollCreditStatus.RELEASED);
        assertThat(savedCredits.get(0).getReleaseKind()).isEqualTo(ReleaseKind.AT_ONCE);
        assertThat(pf.getAmountUsed()).isEqualByComparingTo("84");
    }

    // =================================================================================================================
    // The payroll month (plan §18 AJ-17, AL-9)
    // =================================================================================================================

    @Test
    void ingestDay_whenTheWorkMonthIsOpen_paysTheCreditInTheWorkMonth() {
        PayrollIngestionRequest request = daily(workedDay());
        stubRules(request, everythingOnFile());
        engineReturns(Map.of(CreditKind.DAY, dailyDay()));

        assertThat(service.ingestDay(request)).isEqualTo(1);

        verify(payrollMonths).lockOpenMonth(COMPANY, NOVEMBER);
        verify(monthCloses).lockMonthForCredit(COMPANY, NOVEMBER);
        verify(monthCloses, never()).lockMonthForCredit(COMPANY, DECEMBER);
        PayrollCredit credit = savedCredits.get(0);
        assertThat(credit.getPayrollYearMonth()).isEqualTo(NOVEMBER);
        assertThat(credit.getVacancyType()).isEqualTo(PayStructureType.DAILY);
        assertThat(credit.getStatus()).isEqualTo(PayrollCreditStatus.RELEASED);
        assertThat(credit.getReleaseKind()).isEqualTo(ReleaseKind.AT_ONCE);
        assertThat(credit.getReleasedAt()).isEqualTo(NOW);
    }

    @Test
    void ingestDay_whenTheWorkMonthIsFullyClosed_paysTheCreditInTheNextMonth_andCountsItThere() {
        // A November day approved after November's full close keeps its work date (its rates and terms) but is paid in
        // December: capped against what the worker already took in December, and added to December.
        monthIs(NOVEMBER, PayrollMonthCloseState.FULLY_CLOSED, id("November's close"));
        PayrollIngestionRequest request = daily(workedDay());
        stubRules(request, everythingOnFile());
        PayrollRunningTotal decemberPf = runningTotal(EMPLOYEE_PF, FIRST_OF_DECEMBER, "5000", "600");
        when(totalsRepository.lockAll(WORKER, FIRST_OF_DECEMBER, List.of(EMPLOYEE_PF))).thenReturn(List.of(decemberPf));
        engineReturns(Map.of(CreditKind.DAY, dailyDay()));

        assertThat(service.ingestDay(request)).isEqualTo(1);

        InOrder order = inOrder(monthCloses, runningTotals);
        order.verify(monthCloses).lockMonthForCredit(COMPANY, NOVEMBER);
        order.verify(monthCloses).findStatusByCompanyIdAndPeriodMonth(COMPANY, FIRST_OF_NOVEMBER);
        order.verify(monthCloses).lockMonthForCredit(COMPANY, DECEMBER);
        order.verify(monthCloses).findStatusByCompanyIdAndPeriodMonth(COMPANY, FIRST_OF_DECEMBER);
        order.verify(runningTotals).lock(WORKER, DECEMBER, List.of(EMPLOYEE_PF));
        verify(totalsRepository, never()).lockAll(eq(WORKER), eq(FIRST_OF_NOVEMBER), any());
        PayrollCredit credit = savedCredits.get(0);
        assertThat(credit.getCreditDate()).isEqualTo(DATE);
        assertThat(credit.getPayrollYearMonth()).isEqualTo(DECEMBER);
        assertThat(credit.getStatus()).isEqualTo(PayrollCreditStatus.RELEASED);
        assertThat(engineInputs.get(0).credit().alreadyThisMonth(EMPLOYEE_PF)).isEqualByComparingTo("600");
        assertThat(decemberPf.getAmountUsed()).isEqualByComparingTo("684");
    }

    // =================================================================================================================
    // The money state (plan §18 AJ-19 to AJ-21, AR-1 to AR-3)
    // =================================================================================================================

    @Test
    void ingestDay_aSalaryDay_inAnOpenMonth_withNoExit_startsPending() {
        PayrollIngestionRequest request = salary(workedDay());
        stubRules(request, everythingOnFile());
        engineReturns(Map.of(CreditKind.SALARY_DAY, salary9000Day()));

        assertThat(service.ingestDay(request)).isEqualTo(1);

        PayrollCredit credit = savedCredits.get(0);
        assertThat(credit.getVacancyType()).isEqualTo(PayStructureType.SALARY);
        assertThat(credit.getPayrollYearMonth()).isEqualTo(NOVEMBER);
        assertThat(credit.getStatus()).isEqualTo(PayrollCreditStatus.PENDING);
        assertThat(credit.getReleaseKind()).isNull();
        assertThat(credit.getReleasedAt()).isNull();
    }

    @Test
    void ingestDay_aSalaryDay_inAReleasedMonth_startsReleasedWithItsMonth() {
        // Approved after November's release, before its full close: it still counts in November, and since November's
        // Salary pay was already released it starts RELEASED too, never Pending in a released month (AR-3).
        monthIs(NOVEMBER, PayrollMonthCloseState.EARNINGS_CLOSED, id("November's close"));
        PayrollIngestionRequest request = salary(workedDay());
        stubRules(request, everythingOnFile());
        engineReturns(Map.of(CreditKind.SALARY_DAY, salary9000Day()));

        assertThat(service.ingestDay(request)).isEqualTo(1);

        PayrollCredit credit = savedCredits.get(0);
        assertThat(credit.getPayrollYearMonth()).isEqualTo(NOVEMBER);
        assertThat(credit.getStatus()).isEqualTo(PayrollCreditStatus.RELEASED);
        assertThat(credit.getReleaseKind()).isEqualTo(ReleaseKind.MONTH_RELEASE);
        assertThat(credit.getReleasedAt()).isEqualTo(NOW);
        verify(monthCloses, never()).lockMonthForCredit(COMPANY, DECEMBER);
    }

    @Test
    void ingestDay_aDailyDay_inAReleasedMonth_isStillReleasedAtOnce() {
        monthIs(NOVEMBER, PayrollMonthCloseState.EARNINGS_CLOSED, id("November's close"));
        PayrollIngestionRequest request = daily(workedDay());
        stubRules(request, everythingOnFile());
        engineReturns(Map.of(CreditKind.DAY, dailyDay()));

        assertThat(service.ingestDay(request)).isEqualTo(1);

        assertThat(savedCredits.get(0).getStatus()).isEqualTo(PayrollCreditStatus.RELEASED);
        assertThat(savedCredits.get(0).getReleaseKind()).isEqualTo(ReleaseKind.AT_ONCE);
    }

    @Test
    void ingestDay_aSalaryDay_afterTheAssignmentEnded_startsReleasedAtTheExit() {
        // A forgotten check-out approved after the worker left: the exit already released everything the assignment
        // earns, so this day isn't left Pending until the month's release.
        exitMarker(null);
        PayrollIngestionRequest request = salary(workedDay());
        stubRules(request, everythingOnFile());
        engineReturns(Map.of(CreditKind.SALARY_DAY, salary9000Day()));

        assertThat(service.ingestDay(request)).isEqualTo(1);

        assertThat(savedCredits.get(0).getStatus()).isEqualTo(PayrollCreditStatus.RELEASED);
        assertThat(savedCredits.get(0).getReleaseKind()).isEqualTo(ReleaseKind.EXIT);
        assertThat(savedCredits.get(0).getReleasedAt()).isEqualTo(NOW);
        verify(exitReleases, never()).save(any());
    }

    @Test
    void ingestDay_aSalaryDay_onOrBeforeAPassedVacancyEndDate_startsReleasedAtTheExit_afterItPending() {
        PayrollIngestionRequest onTheEndDate = salary(workedDay());
        stubRules(onTheEndDate, everythingOnFile());
        engineReturns(Map.of(CreditKind.SALARY_DAY, salary9000Day()));

        exitMarker(DATE);
        assertThat(service.ingestDay(onTheEndDate)).isEqualTo(1);
        exitMarker(DATE.minusDays(1));
        assertThat(service.ingestDay(onTheEndDate)).isEqualTo(1);

        assertThat(savedCredits).extracting(PayrollCredit::getStatus)
                .containsExactly(PayrollCreditStatus.RELEASED, PayrollCreditStatus.PENDING);
        assertThat(savedCredits).extracting(PayrollCredit::getReleaseKind).containsExactly(ReleaseKind.EXIT, null);
    }

    @Test
    void ingestDay_aSalaryDay_inAReleasedMonth_afterTheExit_isReleasedWithItsMonth() {
        // Both releases cover the day: the month's release wins (AR-3), so the month's reports count it with the month.
        monthIs(NOVEMBER, PayrollMonthCloseState.EARNINGS_CLOSED, id("November's close"));
        exitMarker(null);
        PayrollIngestionRequest request = salary(workedDay());
        stubRules(request, everythingOnFile());
        engineReturns(Map.of(CreditKind.SALARY_DAY, salary9000Day()));

        assertThat(service.ingestDay(request)).isEqualTo(1);

        assertThat(savedCredits.get(0).getStatus()).isEqualTo(PayrollCreditStatus.RELEASED);
        assertThat(savedCredits.get(0).getReleaseKind()).isEqualTo(ReleaseKind.MONTH_RELEASE);
    }

    @Test
    void ingestDay_aHeldCredit_inAReleasedMonth_orAfterTheExit_staysHeld() {
        monthIs(NOVEMBER, PayrollMonthCloseState.EARNINGS_CLOSED, id("November's close"));
        exitMarker(null);
        PayrollIngestionRequest request = request(PayStructureType.SALARY,
                new PayrollIngestionRequest.Trial(true, false, false), workedDay(), false);
        stubRules(request, everythingOnFile());
        engineReturns(Map.of(CreditKind.SALARY_DAY, salary9000Day()));

        assertThat(service.ingestDay(request)).isEqualTo(1);

        PayrollCredit credit = savedCredits.get(0);
        assertThat(credit.getStatus()).isEqualTo(PayrollCreditStatus.HELD);
        assertThat(credit.getReleaseKind()).isNull();
        assertThat(credit.getReleasedAt()).isNull();
        assertThat(credit.getPayrollYearMonth()).isEqualTo(NOVEMBER);
    }

    @Test
    void ingestDay_aHeldCredit_peeksAtItsPayrollMonth_plusTheTrialsHeldCreditsOfThatMonth() {
        // November is fully closed, so the held day's provisional payroll month is December: it is worked out against
        // December's PF plus what the trial's earlier held credits of December already took.
        monthIs(NOVEMBER, PayrollMonthCloseState.FULLY_CLOSED, id("November's close"));
        PayrollIngestionRequest request = request(PayStructureType.DAILY,
                new PayrollIngestionRequest.Trial(true, false, false), workedDay(), false);
        stubRules(request, everythingOnFile());
        when(totalsRepository.findByWorkerIdAndPeriodMonthAndStatutoryComponentIdIn(WORKER, FIRST_OF_DECEMBER,
                Set.of(EMPLOYEE_PF))).thenReturn(List.of(runningTotal(EMPLOYEE_PF, FIRST_OF_DECEMBER, "1000", "120")));
        when(statutoryLines.sumHeldByComponent(APPLICATION, FIRST_OF_DECEMBER, List.of(EMPLOYEE_PF)))
                .thenReturn(List.<Object[]>of(new Object[] {EMPLOYEE_PF, new BigDecimal("84")}));
        engineReturns(Map.of(CreditKind.DAY, dailyDay()));

        assertThat(service.ingestDay(request)).isEqualTo(1);

        verify(runningTotals).peek(WORKER, DECEMBER, List.of(EMPLOYEE_PF));
        verify(statutoryLines).sumHeldByComponent(APPLICATION, FIRST_OF_DECEMBER, List.of(EMPLOYEE_PF));
        assertThat(engineInputs.get(0).credit().alreadyThisMonth(EMPLOYEE_PF)).isEqualByComparingTo("204");
        assertThat(savedCredits.get(0).getStatus()).isEqualTo(PayrollCreditStatus.HELD);
        assertThat(savedCredits.get(0).getPayrollYearMonth()).isEqualTo(DECEMBER);
    }

    /**
     * Review MONTH-1: a payable credit made once the unpaid trial is passed, while some of the trial's credits are still
     * HELD in its payroll month (their release follows and adds them as saved), is capped against them too, so that
     * release still fits under the ceiling (plan §18 AP-2, AI-14).
     */
    @Test
    void ingestDay_aPayableCreditOfAPassedTrial_isCappedAgainstTheTrialsCreditsStillHeldInItsMonth() {
        PayrollIngestionRequest request = request(PayStructureType.DAILY,
                new PayrollIngestionRequest.Trial(true, false, true), workedDay(), false);
        stubRules(request, everythingOnFile());
        PayrollRunningTotal pf = runningTotal(EMPLOYEE_PF, FIRST_OF_NOVEMBER, "12000", "1440");
        when(totalsRepository.lockAll(WORKER, FIRST_OF_NOVEMBER, List.of(EMPLOYEE_PF))).thenReturn(List.of(pf));
        when(statutoryLines.sumHeldByComponent(APPLICATION, FIRST_OF_NOVEMBER, List.of(EMPLOYEE_PF)))
                .thenReturn(List.<Object[]>of(new Object[] {EMPLOYEE_PF, new BigDecimal("300")}));
        engineReturns(Map.of(CreditKind.DAY, dailyDay()));

        assertThat(service.ingestDay(request)).isEqualTo(1);

        verify(runningTotals).lock(WORKER, NOVEMBER, List.of(EMPLOYEE_PF));
        assertThat(engineInputs.get(0).credit().alreadyThisMonth(EMPLOYEE_PF)).isEqualByComparingTo("1740");
        assertThat(savedCredits.get(0).getStatus()).isEqualTo(PayrollCreditStatus.RELEASED);
    }

    /** Without an unpaid trial nothing is ever held, so a payable credit never asks for held amounts. */
    @Test
    void ingestDay_withoutAnUnpaidTrial_neverReadsHeldAmounts() {
        PayrollIngestionRequest request = daily(workedDay());
        stubRules(request, everythingOnFile());
        engineReturns(Map.of(CreditKind.DAY, dailyDay()));

        assertThat(service.ingestDay(request)).isEqualTo(1);

        verify(statutoryLines, never()).sumHeldByComponent(any(), any(), any());
    }

    // =================================================================================================================
    // What is saved, and what stops the day
    // =================================================================================================================

    @Test
    void anExtraPayCreditThatComesToZero_isNotSaved() {
        PayrollIngestionRequest request = daily(worked(true, null));
        stubRules(request, everythingOnFile());
        engineReturns(Map.of(CreditKind.DAY, dailyDay(), CreditKind.WEEK_OFF_WORK, result().build()));

        assertThat(service.ingestDay(request)).isEqualTo(1);

        assertThat(engineInputs).hasSize(2);
        assertThat(savedCredits).extracting(PayrollCredit::getCreditType).containsExactly(CreditType.DAY);
    }

    @Test
    void aWorkedWeekOffWhoseWeekOffPayWasRejected_savesOnlyItsDayCredit() {
        // Plan §18 AJ-14: the day's hours are paid; its Week-off Work is never worked out (the engine has no result for
        // it, so asking would fail the test).
        PayrollIngestionRequest request = daily(weekOffWorkNotPayable(null));
        stubRules(request, everythingOnFile());
        engineReturns(Map.of(CreditKind.DAY, dailyDay()));

        assertThat(service.ingestDay(request)).isEqualTo(1);

        assertThat(engineInputs).extracting(input -> input.credit().kind()).containsExactly(CreditKind.DAY);
        assertThat(savedCredits).extracting(PayrollCredit::getCreditType).containsExactly(CreditType.DAY);
    }

    @Test
    void anEngineError_stopsTheDay_namingTheCreditAndTheDate() {
        PayrollIngestionRequest request = salary(workedDay());
        stubRules(request, everythingOnFile());
        engineReturns(Map.of(CreditKind.SALARY_DAY, result().error(PayCalculator.ERROR_NO_BASIC).build()));

        assertThatThrownBy(() -> service.ingestDay(request)).isInstanceOf(BusinessRuleException.class)
                .hasMessage("Can't work out the Salary day credit for 10-Nov-2026: This version needs its built-in"
                        + " Basic Pay.");
        verify(credits, never()).save(any());
        verifyNoInteractions(deductions, earnings, statutoryLines, anomalies);
    }

    @Test
    void aPayLineBelowZero_stopsTheDay() {
        PayrollIngestionRequest request = daily(workedDay());
        stubRules(request, everythingOnFile());
        engineReturns(Map.of(CreditKind.DAY, result()
                .wallet(BASIC, "Basic Pay", PaySection.PAY_RATE_BREAKUP, ComponentKind.BASIC_PAY, "700")
                .belowZero().build()));

        assertThatThrownBy(() -> service.ingestDay(request)).isInstanceOf(BusinessRuleException.class)
                .hasMessage("Can't work out the day credit for 10-Nov-2026: a pay line comes out below zero. Check the"
                        + " vacancy's Pay Structure.");
        verify(credits, never()).save(any());
    }

    @Test
    void anErrorOnALaterCredit_namesThatCredit() {
        // The day credit is already saved by then; the exception rolls the whole day back (one transaction).
        PayrollIngestionRequest request = daily(worked(false, 30));
        stubRules(request, everythingOnFile());
        engineReturns(Map.of(CreditKind.DAY, dailyDay(),
                CreditKind.OVERTIME, result().error("The engine's reason.").build()));

        assertThatThrownBy(() -> service.ingestDay(request)).isInstanceOf(BusinessRuleException.class)
                .hasMessage("Can't work out the overtime credit for 10-Nov-2026: The engine's reason.");
    }

    @Test
    void theCreditKeepsItsAssignmentTermsAndASnapshotOfTheFacts() {
        PayrollIngestionRequest request = salary(workedDay());
        stubRules(request, everythingOnFile());
        PayrollRunningTotal pf = runningTotal(EMPLOYEE_PF, FIRST_OF_NOVEMBER, "12000", "1440");
        when(totalsRepository.lockAll(WORKER, FIRST_OF_NOVEMBER, List.of(EMPLOYEE_PF))).thenReturn(List.of(pf));
        engineReturns(Map.of(CreditKind.SALARY_DAY, salary9000Day()));

        service.ingestDay(request);

        PayrollCredit credit = savedCredits.get(0);
        assertThat(credit.getVacancyApplicationId()).isEqualTo(APPLICATION);
        assertThat(credit.getWorkerId()).isEqualTo(WORKER);
        assertThat(credit.getCompanyId()).isEqualTo(COMPANY);
        assertThat(credit.getAttendanceId()).isEqualTo(ATTENDANCE);
        assertThat(credit.getCreditDate()).isEqualTo(DATE);
        assertThat(credit.getCreditType()).isEqualTo(CreditType.SALARY_DAY);
        assertThat(credit.getVacancyPayStructureId()).isEqualTo(VACANCY_PAY_STRUCTURE);
        assertThat(credit.getPayStructureVersionId()).isEqualTo(PAY_STRUCTURE_VERSION);
        assertThat(credit.getMinimumWageRateId()).isEqualTo(MINIMUM_WAGE_RATE);
        assertThat(credit.getOvertimeMinutes()).isNull();
        assertThat(credit.isBelowMinimumWage()).isFalse();
        assertThat(credit.getMinWageTopUp()).isEqualByComparingTo("0");
        JsonNode facts = json.readTree(credit.getSettingsSnapshot()).path("facts");
        assertThat(facts.path("payRate").decimalValue()).isEqualByComparingTo("9000");
        assertThat(facts.path("daysInMonth").asInt()).isEqualTo(30);
        assertThat(facts.path("workedShifts").asInt()).isEqualTo(1);
        // What the worker had paid before this credit, not after it.
        assertThat(pfAlreadyInSnapshot(credit)).isEqualByComparingTo("1440");
    }

    @Test
    void aDayBelowTheMinimumWage_keepsItsTopUp() {
        PayrollIngestionRequest request = daily(workedDay());
        stubRules(request, everythingOnFile());
        engineReturns(Map.of(CreditKind.DAY, result()
                .wallet(BASIC, "Basic Pay", PaySection.PAY_RATE_BREAKUP, ComponentKind.BASIC_PAY, "283")
                .lowDay("33").build()));

        service.ingestDay(request);

        assertThat(savedCredits.get(0).isBelowMinimumWage()).isTrue();
        assertThat(savedCredits.get(0).getMinWageTopUp()).isEqualByComparingTo("33");
    }

    @Test
    void noTopUpFromTheEngine_isSavedAsZero() {
        PayrollIngestionRequest request = daily(workedDay());
        stubRules(request, everythingOnFile());
        engineReturns(Map.of(CreditKind.DAY, result()
                .wallet(BASIC, "Basic Pay", PaySection.PAY_RATE_BREAKUP, ComponentKind.BASIC_PAY, "250")
                .lowDay(null).build()));

        service.ingestDay(request);

        assertThat(savedCredits.get(0).getMinWageTopUp()).isEqualByComparingTo("0");
    }

    // =================================================================================================================
    // Totals and deductions
    // =================================================================================================================

    @Test
    void theCreditsTotals_areTheSumsOfItsLines_andTheNetIsWhatReachesTheWallet() {
        PayrollIngestionRequest request = salary(workedDay());
        stubRules(request, everythingOnFile());
        engineReturns(Map.of(CreditKind.SALARY_DAY, salary9000Day()));
        CreditDeductions.Applied capped = cappedCanteen();
        when(deductions.take(any(), any(), any(), any(), any())).thenReturn(capped);

        assertThat(service.ingestDay(request)).isEqualTo(1);

        PayrollCredit credit = savedCredits.get(0);
        assertThat(credit.getGrossAmount()).isEqualByComparingTo("336.0739");            // 283 + 17 + 23.5739 + 12.5
        assertThat(credit.getFundTotal()).isEqualByComparingTo("36.0739");               // Bonus + Earned Leave
        assertThat(credit.getWorkerStatutoryTotal()).isEqualByComparingTo("36.21");      // 33.96 + 2.25
        assertThat(credit.getCompanyStatutoryTotal()).isEqualByComparingTo("20.1361");   // 10.3861 + 9.75
        assertThat(credit.getTotalDeductionsApplied()).isEqualByComparingTo("17.00");
        // Net = gross - worker statutory - the fund part - deductions = 336.0739 - 36.21 - 36.0739 - 17.00 (AI-10).
        assertThat(credit.getNetAmount()).isEqualByComparingTo("246.79");
        // The walls are measured on what reaches the wallet (336.0739 - 36.0739 = 300) and the engine's floor (AI-9).
        verify(deductions).take(eq(APPLICATION), eq(WORKER), eq(DATE),
                argThat(wages -> wages.compareTo(new BigDecimal("300")) == 0),
                argThat(floor -> floor.compareTo(new BigDecimal("283")) == 0));
        verify(deductions).save(credit.getId(), capped);
    }

    @Test
    void deductionsAreTakenOnlyOnTheDayCreditOfAWorkedDay() {
        PayrollIngestionRequest request = salary(worked(true, 60));
        stubRules(request, everythingOnFile());
        engineReturns(Map.of(CreditKind.SALARY_DAY, salary9000Day(), CreditKind.WEEK_OFF_WORK, weekOffWork(),
                CreditKind.OVERTIME, overtime()));
        CreditDeductions.Applied capped = cappedCanteen();
        when(deductions.take(any(), any(), any(), any(), any())).thenReturn(capped);

        assertThat(service.ingestDay(request)).isEqualTo(3);

        assertThat(savedCredits).extracting(PayrollCredit::getCreditType)
                .containsExactly(CreditType.SALARY_DAY, CreditType.WEEK_OFF_WORK, CreditType.OVERTIME);
        verify(deductions, times(1)).take(any(), any(), any(), any(), any());
        assertThat(savedCredits).extracting(PayrollCredit::getTotalDeductionsApplied)
                .usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("17.00"), BigDecimal.ZERO, BigDecimal.ZERO);
        verify(deductions).save(savedCredits.get(0).getId(), capped);
        verify(deductions).save(savedCredits.get(1).getId(), CreditDeductions.Applied.NONE);
        verify(deductions).save(savedCredits.get(2).getId(), CreditDeductions.Applied.NONE);
        // Only the overtime credit keeps the overtime minutes.
        assertThat(savedCredits).extracting(PayrollCredit::getOvertimeMinutes).containsExactly(null, null, 60);
    }

    @Test
    void aSalaryPaidDayOff_takesNoDeductions_andHasNoAttendance() {
        PayrollIngestionRequest request = salary(PayrollIngestionRequest.Day.paidDayOff(DATE));
        stubRules(request, everythingOnFile());
        engineReturns(Map.of(CreditKind.SALARY_DAY, result()
                .wallet(BASIC, "Basic Pay", PaySection.PAY_RATE_BREAKUP, ComponentKind.BASIC_PAY, "300").build()));

        assertThat(service.ingestDay(request)).isEqualTo(1);

        verify(deductions, never()).take(any(), any(), any(), any(), any());
        verify(deductions).save(savedCredits.get(0).getId(), CreditDeductions.Applied.NONE);
        assertThat(savedCredits.get(0).getCreditType()).isEqualTo(CreditType.SALARY_DAY);
        assertThat(savedCredits.get(0).getAttendanceId()).isNull();
        assertThat(savedCredits.get(0).getTotalDeductionsApplied()).isEqualByComparingTo("0");
        assertThat(engineInputs.get(0).credit().workedShifts()).isZero();
    }

    // =================================================================================================================
    // The lines
    // =================================================================================================================

    @Test
    void earningLinesOfZero_areNotSaved() {
        PayrollIngestionRequest request = daily(workedDay());
        stubRules(request, everythingOnFile());
        engineReturns(Map.of(CreditKind.DAY, result()
                .wallet(BASIC, "Basic Pay", PaySection.PAY_RATE_BREAKUP, ComponentKind.BASIC_PAY, "500")
                .wallet(HRA, "House Rent Allowance", PaySection.PAY_RATE_BREAKUP, ComponentKind.ALLOWANCE, "0")
                .fund(EARNED_LEAVE, "Earned Leave", ComponentKind.EARNED_LEAVE, "0.000000")
                .wallet(NIGHT, "Night Allowance", PaySection.EXTRA_PAY, ComponentKind.NIGHT_ALLOWANCE, "200")
                .build()));

        service.ingestDay(request);

        UUID creditId = savedCredits.get(0).getId();
        assertThat(savedEarnings).extracting(PayrollCreditEarning::getPayComponentId).containsExactly(BASIC, NIGHT);
        assertThat(savedEarnings).allSatisfy(line -> {
            assertThat(line.getPayrollCreditId()).isEqualTo(creditId);
            assertThat(line.getLineKind()).isEqualTo(EarningLineKind.COMPONENT);
        });
        PayrollCreditEarning night = savedEarnings.get(1);
        assertThat(night.getSection()).isEqualTo(PaySection.EXTRA_PAY);
        assertThat(night.isExtraPayPart()).isTrue();
        assertThat(night.isInsidePayRate()).isFalse();
        assertThat(night.getGoesTo()).isEqualTo(PayDestination.WALLET);
        assertThat(night.getAmount()).isEqualByComparingTo("200");
        assertThat(savedCredits.get(0).getGrossAmount()).isEqualByComparingTo("700");
    }

    @Test
    void statutoryRowsWithNothingToExplain_areNotSaved_butACappedRowWithItsNoteIs() {
        PayrollIngestionRequest request = daily(workedDay());
        stubRules(request, profile(true, false, DATE_OF_BIRTH));   // no ESIC number on file
        String capNote = "Capped at the monthly ceiling";
        engineReturns(Map.of(CreditKind.DAY, result()
                .wallet(BASIC, "Basic Pay", PaySection.PAY_RATE_BREAKUP, ComponentKind.BASIC_PAY, "700")
                .statutory(EMPLOYEE_PF, PaidBy.WORKER, "700", "0", capNote)
                .statutory(EMPLOYER_EPF, PaidBy.COMPANY, "700", "25.69")
                .statutory(EMPLOYEE_ESIC, PaidBy.WORKER, "0", "0")
                .statutory(EMPLOYER_ESIC, PaidBy.COMPANY, "0", "0")
                .build()));

        service.ingestDay(request);

        UUID creditId = savedCredits.get(0).getId();
        assertThat(savedStatutory).extracting(PayrollCreditStatutory::getStatutoryComponentId)
                .containsExactly(EMPLOYEE_PF, EMPLOYER_EPF);
        PayrollCreditStatutory pf = savedStatutory.get(0);
        assertThat(pf.getPayrollCreditId()).isEqualTo(creditId);
        assertThat(pf.getStatutoryComponentRateId()).isEqualTo(RATE_IDS.get(EMPLOYEE_PF));
        assertThat(pf.getPaidBy()).isEqualTo(PaidBy.WORKER);
        assertThat(pf.getBaseAmount()).isEqualByComparingTo("700");
        assertThat(pf.getAmount()).isEqualByComparingTo("0");
        assertThat(pf.getNote()).isEqualTo(capNote);
        PayrollCreditStatutory employer = savedStatutory.get(1);
        assertThat(employer.getStatutoryComponentRateId()).isEqualTo(RATE_IDS.get(EMPLOYER_EPF));
        assertThat(employer.getPaidBy()).isEqualTo(PaidBy.COMPANY);
        assertThat(employer.getAmount()).isEqualByComparingTo("25.69");
        assertThat(savedCredits.get(0).getWorkerStatutoryTotal()).isEqualByComparingTo("0");
        assertThat(savedCredits.get(0).getCompanyStatutoryTotal()).isEqualByComparingTo("25.69");
        // No ESIC line was saved, so the missing ESIC number does not matter for this credit.
        verify(anomalies, never()).raiseWorkerLevelOnce(any(), any(), eq("MISSING_ESIC"), any(), any());
    }

    @Test
    void aStatutoryRowWithoutARateRowInTheLaw_isAnError() {
        PayrollIngestionRequest request = daily(workedDay());
        when(rulesLoader.load(request)).thenReturn(rules(request, everythingOnFile(),
                new PayStructureSpec(PayStructureType.DAILY, List.of(), Map.of()), LAW,
                Map.of(EMPLOYEE_PF, RATE_IDS.get(EMPLOYEE_PF))));
        engineReturns(Map.of(CreditKind.DAY, dailyDay()));   // it has an Employer EPF row

        assertThatThrownBy(() -> service.ingestDay(request)).isInstanceOf(IllegalStateException.class)
                .hasMessage("No rate row for statutory component " + EMPLOYER_EPF + " in the law used");
    }

    // =================================================================================================================
    // Anomalies
    // =================================================================================================================

    @Test
    void cappedDeductions_raiseADeductionCappedAnomalyOnTheCredit() {
        PayrollIngestionRequest request = salary(workedDay());
        stubRules(request, everythingOnFile());
        engineReturns(Map.of(CreditKind.SALARY_DAY, salary9000Day()));
        when(deductions.take(any(), any(), any(), any(), any())).thenReturn(cappedCanteen());

        service.ingestDay(request);

        ArgumentCaptor<PayrollAnomaly> anomaly = ArgumentCaptor.forClass(PayrollAnomaly.class);
        verify(anomalies).save(anomaly.capture());
        assertThat(anomaly.getValue().getAnomalyType()).isEqualTo(PayrollAnomalyType.DEDUCTION_CAPPED);
        assertThat(anomaly.getValue().getWorkerId()).isEqualTo(WORKER);
        assertThat(anomaly.getValue().getCompanyId()).isEqualTo(COMPANY);
        assertThat(anomaly.getValue().getPayrollCreditId()).isEqualTo(savedCredits.get(0).getId());
        assertThat(anomaly.getValue().getDetectedAt()).isEqualTo(NOW);
        assertThat(anomaly.getValue().getDetails())
                .isEqualTo("Requested deductions of ₹100.00 capped to ₹17.00 by the minimum-wage/50%-of-wages wall.");
    }

    @Test
    void aNegativeNet_raisesANegativeNetAnomalyOnTheCredit() {
        PayrollIngestionRequest request = salary(workedDay());
        stubRules(request, everythingOnFile());
        // Made-up numbers: ₹90 of the ₹100 goes into the funds, but PF is worked out on all ₹100: 100 - 12 - 90 = -2.
        engineReturns(Map.of(CreditKind.SALARY_DAY, result()
                .wallet(BASIC, "Basic Pay", PaySection.PAY_RATE_BREAKUP, ComponentKind.BASIC_PAY, "10")
                .fund(BONUS, "Bonus", ComponentKind.STATUTORY_BONUS, "90")
                .statutory(EMPLOYEE_PF, PaidBy.WORKER, "100", "12")
                .build()));

        service.ingestDay(request);

        assertThat(savedCredits.get(0).getNetAmount()).isEqualByComparingTo("-2");
        ArgumentCaptor<PayrollAnomaly> anomaly = ArgumentCaptor.forClass(PayrollAnomaly.class);
        verify(anomalies).save(anomaly.capture());
        assertThat(anomaly.getValue().getAnomalyType()).isEqualTo(PayrollAnomalyType.NEGATIVE_NET);
        assertThat(anomaly.getValue().getPayrollCreditId()).isEqualTo(savedCredits.get(0).getId());
        assertThat(anomaly.getValue().getDetectedAt()).isEqualTo(NOW);
        assertThat(anomaly.getValue().getDetails()).isEqualTo("Net amount for this credit is negative: \u2212₹2.00");
    }

    @Test
    void noUan_isRaisedOnceForTheWorker_whenAnEpfLineWasSaved() {
        PayrollIngestionRequest request = daily(worked(true, null));
        stubRules(request, profile(false, true, DATE_OF_BIRTH));
        engineReturns(Map.of(CreditKind.DAY, dailyDay(), CreditKind.WEEK_OFF_WORK, weekOffWork()));

        assertThat(service.ingestDay(request)).isEqualTo(2);

        verify(anomalies).raiseWorkerLevelOnce(WORKER, COMPANY, "MISSING_UAN", NOW,
                "No UAN number on file for this worker.");
        verify(anomalies, times(1)).raiseWorkerLevelOnce(any(), any(), any(), any(), any());
    }

    @Test
    void noEsicNumber_isRaisedWhenAnEsicLineWasSaved_andNoUanIsNotRaisedWithoutAnEpfLine() {
        PayrollIngestionRequest request = daily(workedDay());
        stubRules(request, profile(false, false, DATE_OF_BIRTH));
        engineReturns(Map.of(CreditKind.DAY, result()
                .wallet(BASIC, "Basic Pay", PaySection.PAY_RATE_BREAKUP, ComponentKind.BASIC_PAY, "700")
                .statutory(EMPLOYEE_ESIC, PaidBy.WORKER, "700", "5.25")
                .statutory(EMPLOYER_ESIC, PaidBy.COMPANY, "700", "22.75")
                .build()));

        service.ingestDay(request);

        verify(anomalies).raiseWorkerLevelOnce(WORKER, COMPANY, "MISSING_ESIC", NOW,
                "No ESIC number on file for this worker.");
        verify(anomalies, never()).raiseWorkerLevelOnce(any(), any(), eq("MISSING_UAN"), any(), any());
    }

    @Test
    void noDateOfBirth_raisesMissingDob() {
        PayrollIngestionRequest request = daily(workedDay());
        stubRules(request, profile(true, true, null));
        engineReturns(Map.of(CreditKind.DAY, dailyDay()));

        service.ingestDay(request);

        verify(anomalies).raiseWorkerLevelOnce(WORKER, COMPANY, "MISSING_DOB", NOW, "No date of birth on file for"
                + " this worker, so the statutory age rules (e.g. EPS stops at 58) used age 0.");
        verify(anomalies, times(1)).raiseWorkerLevelOnce(any(), any(), any(), any(), any());
    }

    @Test
    void whenNoCreditIsSaved_noWorkerAnomalyIsRaised() {
        PayrollIngestionRequest request = daily(worked(true, null));
        stubRules(request, profile(false, false, null));
        when(credits.findCreditTypes(APPLICATION, DATE)).thenReturn(List.of(CreditType.DAY));
        engineReturns(Map.of(CreditKind.WEEK_OFF_WORK, result().build()));   // the week-off work comes to ₹0

        assertThat(service.ingestDay(request)).isZero();

        verify(rulesLoader).load(request);
        verify(credits, never()).save(any());
        verify(anomalies, never()).raiseWorkerLevelOnce(any(), any(), any(), any(), any());
        verifyNoInteractions(monthNetCheck);
    }

    @Test
    void withEverythingOnFile_noAnomalyIsRaised() {
        PayrollIngestionRequest request = salary(workedDay());
        stubRules(request, everythingOnFile());
        engineReturns(Map.of(CreditKind.SALARY_DAY, salary9000Day()));

        service.ingestDay(request);

        verifyNoInteractions(anomalies);
    }

    // =================================================================================================================
    // Trial: release and forfeit
    // =================================================================================================================

    @Test
    void release_addsEachMonthsCappedLinesInMonthOrder_thenReleasesTheCredits() {
        PayrollCredit october30 = heldCredit(LocalDate.of(2026, 10, 30));
        PayrollCredit october31 = heldCredit(LocalDate.of(2026, 10, 31));
        PayrollCredit november2 = heldCredit(LocalDate.of(2026, 11, 2));
        when(credits.findByVacancyApplicationIdAndStatusOrderByCreditDateAsc(APPLICATION, PayrollCreditStatus.HELD))
                .thenReturn(List.of(october30, october31, november2));
        when(statutoryLines.findByPayrollCreditIdIn(any())).thenReturn(List.of(
                statutoryLine(october30, EMPLOYEE_PF, PaidBy.WORKER, "600", "72"),
                statutoryLine(october30, EMPLOYER_EPF, PaidBy.COMPANY, "600", "22.02"),
                statutoryLine(october31, EMPLOYEE_PF, PaidBy.WORKER, "600", "72"),
                statutoryLine(november2, EMPLOYEE_PF, PaidBy.WORKER, "500", "60"),
                statutoryLine(november2, EMPLOYEE_ESIC, PaidBy.WORKER, "500", "3.75")));
        List<UUID> askedRateIds = new ArrayList<>();
        when(statutoryRates.ceilingComponentIds(any())).thenAnswer(invocation -> {
            Collection<UUID> rateIds = invocation.getArgument(0);
            askedRateIds.addAll(rateIds);
            return List.of(EMPLOYEE_PF);
        });
        PayrollRunningTotal octoberPf = runningTotal(EMPLOYEE_PF, FIRST_OF_OCTOBER, "10000", "1200");
        PayrollRunningTotal novemberPf = runningTotal(EMPLOYEE_PF, FIRST_OF_NOVEMBER, "0", "0");
        when(totalsRepository.lockAll(WORKER, FIRST_OF_OCTOBER, List.of(EMPLOYEE_PF))).thenReturn(List.of(octoberPf));
        when(totalsRepository.lockAll(WORKER, FIRST_OF_NOVEMBER, List.of(EMPLOYEE_PF))).thenReturn(List.of(novemberPf));

        service.releaseHeldCredits(APPLICATION);

        // Every payroll month is locked (oldest first) before any running total (plan §18 AP-6).
        InOrder order = inOrder(credits, monthCloses, runningTotals);
        order.verify(credits).lockAssignment(PayrollCreditService.lockKey(APPLICATION));
        order.verify(credits).findByVacancyApplicationIdAndStatusOrderByCreditDateAsc(APPLICATION,
                PayrollCreditStatus.HELD);
        order.verify(monthCloses).lockMonthForCredit(COMPANY, OCTOBER);
        order.verify(monthCloses).lockMonthForCredit(COMPANY, NOVEMBER);
        order.verify(runningTotals).lock(WORKER, OCTOBER, List.of(EMPLOYEE_PF));
        order.verify(runningTotals).lock(WORKER, NOVEMBER, List.of(EMPLOYEE_PF));
        // The rows with a ceiling come from the rate rows the saved lines point at.
        assertThat(askedRateIds).containsExactlyInAnyOrder(RATE_IDS.get(EMPLOYEE_PF), RATE_IDS.get(EMPLOYER_EPF),
                RATE_IDS.get(EMPLOYEE_ESIC));
        // October: 1,200 + 72 + 72 (Employer EPF has no ceiling, so it is not counted). November: 60.
        assertThat(octoberPf.getAmountUsed()).isEqualByComparingTo("1344");
        assertThat(octoberPf.getBaseUsed()).isEqualByComparingTo("11200");
        assertThat(novemberPf.getAmountUsed()).isEqualByComparingTo("60");
        assertThat(novemberPf.getBaseUsed()).isEqualByComparingTo("500");
        // Daily pay: released at once, at one moment.
        assertThat(List.of(october30, october31, november2)).extracting(PayrollCredit::getStatus)
                .containsOnly(PayrollCreditStatus.RELEASED);
        assertThat(List.of(october30, october31, november2)).extracting(PayrollCredit::getReleaseKind)
                .containsOnly(ReleaseKind.AT_ONCE);
        assertThat(List.of(october30, october31, november2)).extracting(PayrollCredit::getReleasedAt)
                .containsOnly(NOW);
        // A Daily trial never reads the exit marker.
        verifyNoInteractions(exitReleases);
        // Both months are open, so each credit stays in its own.
        assertThat(List.of(october30, october31, november2)).extracting(PayrollCredit::getPayrollYearMonth)
                .containsExactly(OCTOBER, OCTOBER, NOVEMBER);
        // Last, each month released into has its net checked (plan §18 AS-62); nothing fell short, so no
        // RELEASE_SHORTFALL.
        verify(monthNetCheck).checkPosted(List.of(october30, october31, november2));
        verifyNoInteractions(anomalies);
    }

    /**
     * The 2a-2 review: a HELD refund of a capped Employee PF line carries its wages and no amount, so released alone
     * into a month with nothing on the row it falls short only on the wages. The running total's wages feed no figure,
     * so no RELEASE_SHORTFALL is raised (the WARN log keeps it, plan §18 AS-63); the refund is still released.
     */
    @Test
    void release_whoseRefundFallsShortOnlyOnTheWages_raisesNoReleaseShortfall() {
        PayrollCredit refund = heldCredit(LocalDate.of(2026, 11, 2));
        when(credits.findByVacancyApplicationIdAndStatusOrderByCreditDateAsc(APPLICATION, PayrollCreditStatus.HELD))
                .thenReturn(List.of(refund));
        when(statutoryLines.findByPayrollCreditIdIn(any()))
                .thenReturn(List.of(statutoryLine(refund, EMPLOYEE_PF, PaidBy.WORKER, "-500", "0")));
        when(statutoryRates.ceilingComponentIds(any())).thenReturn(List.of(EMPLOYEE_PF));
        PayrollRunningTotal novemberPf = runningTotal(EMPLOYEE_PF, FIRST_OF_NOVEMBER, "0", "0");
        when(totalsRepository.lockAll(WORKER, FIRST_OF_NOVEMBER, List.of(EMPLOYEE_PF))).thenReturn(List.of(novemberPf));

        service.releaseHeldCredits(APPLICATION);

        assertThat(novemberPf.getBaseUsed()).as("the total stays at zero").isEqualByComparingTo("0");
        assertThat(novemberPf.getAmountUsed()).isEqualByComparingTo("0");
        assertThat(refund.getStatus()).isEqualTo(PayrollCreditStatus.RELEASED);
        verify(anomalies, never()).save(any());
    }

    /**
     * With an amount that fell short too, the RELEASE_SHORTFALL names the component with that amount (₹60.00), never
     * its wages (plan §18 AS-63).
     */
    @Test
    void release_whoseRefundFallsShortOnTheAmount_raisesReleaseShortfallNamingTheAmount() {
        PayrollCredit refund = heldCredit(LocalDate.of(2026, 11, 2));
        when(credits.findByVacancyApplicationIdAndStatusOrderByCreditDateAsc(APPLICATION, PayrollCreditStatus.HELD))
                .thenReturn(List.of(refund));
        when(statutoryLines.findByPayrollCreditIdIn(any()))
                .thenReturn(List.of(statutoryLine(refund, EMPLOYEE_PF, PaidBy.WORKER, "-500", "-60")));
        when(statutoryRates.ceilingComponentIds(any())).thenReturn(List.of(EMPLOYEE_PF));
        UUID pfRate = RATE_IDS.get(EMPLOYEE_PF);
        when(statutoryRates.details(any())).thenReturn(Map.of(pfRate, new StatutoryRateReader.RateDetail(pfRate,
                EMPLOYEE_PF, null, null, null, "Employee PF", PaidBy.WORKER, null, null, null, null)));
        PayrollRunningTotal novemberPf = runningTotal(EMPLOYEE_PF, FIRST_OF_NOVEMBER, "0", "0");
        when(totalsRepository.lockAll(WORKER, FIRST_OF_NOVEMBER, List.of(EMPLOYEE_PF))).thenReturn(List.of(novemberPf));

        service.releaseHeldCredits(APPLICATION);

        ArgumentCaptor<PayrollAnomaly> anomaly = ArgumentCaptor.forClass(PayrollAnomaly.class);
        verify(anomalies).save(anomaly.capture());
        assertThat(anomaly.getValue().getAnomalyType()).isEqualTo(PayrollAnomalyType.RELEASE_SHORTFALL);
        assertThat(anomaly.getValue().getPayrollCreditId()).isEqualTo(refund.getId());
        assertThat(anomaly.getValue().getDetails()).isEqualTo("Releasing 1 trial credit(s) into November 2026 couldn't "
                + "take Employee PF: ₹60.00 off the month's running totals; they stay at zero. Check that month's "
                + "PF/ESIC figures.");
    }

    @Test
    void release_withNoCappedLines_onlyReleases() {
        PayrollCredit held = heldCredit(DATE);
        when(credits.findByVacancyApplicationIdAndStatusOrderByCreditDateAsc(APPLICATION, PayrollCreditStatus.HELD))
                .thenReturn(List.of(held));
        when(statutoryLines.findByPayrollCreditIdIn(any()))
                .thenReturn(List.of(statutoryLine(held, EMPLOYEE_ESIC, PaidBy.WORKER, "700", "5.25")));
        when(statutoryRates.ceilingComponentIds(any())).thenReturn(List.of());

        service.releaseHeldCredits(APPLICATION);

        assertThat(held.getStatus()).isEqualTo(PayrollCreditStatus.RELEASED);
        verify(runningTotals, never()).lock(any(), any(), any());
        verifyNoInteractions(totalsRepository);
    }

    @Test
    void release_withNothingHeld_onlyLocksTheAssignment() {
        when(credits.findByVacancyApplicationIdAndStatusOrderByCreditDateAsc(APPLICATION, PayrollCreditStatus.HELD))
                .thenReturn(List.of());

        service.releaseHeldCredits(APPLICATION);

        verify(credits).lockAssignment(PayrollCreditService.lockKey(APPLICATION));
        verifyNoInteractions(statutoryLines, statutoryRates, totalsRepository, monthCloses, exitReleases,
                monthNetCheck);
    }

    @Test
    void release_ofAHeldCorrection_appliesItsNegativeLinesNettedWithItsOriginals() {
        // A HELD correction (plan §18 AS) is released with its original, and its lines may be negative. They are netted
        // per row, so the order of the credits never matters: −24 and +84 make +60 on a zero total, never "stay at 0,
        // then +84".
        PayrollCredit original = heldCredit(DATE);
        PayrollCredit correction = PayrollCredit.correction(original, id("correction header"), NOVEMBER,
                new PayrollCredit.CorrectionAmounts(new BigDecimal("-200"), new BigDecimal("-24"),
                        new BigDecimal("-7.34"), BigDecimal.ZERO, BigDecimal.ZERO, false),
                "{}", true, false, NOW.minusSeconds(3_600));
        ReflectionTestUtils.setField(correction, "id", id("held correction"));
        when(credits.findByVacancyApplicationIdAndStatusOrderByCreditDateAsc(APPLICATION, PayrollCreditStatus.HELD))
                .thenReturn(List.of(correction, original));
        when(statutoryLines.findByPayrollCreditIdIn(any())).thenReturn(List.of(
                PayrollCreditStatutory.correction(correction.getId(), EMPLOYEE_PF, RATE_IDS.get(EMPLOYEE_PF),
                        PaidBy.WORKER, new BigDecimal("-200"), new BigDecimal("-24"), null),
                statutoryLine(original, EMPLOYEE_PF, PaidBy.WORKER, "700", "84")));
        when(statutoryRates.ceilingComponentIds(any())).thenReturn(List.of(EMPLOYEE_PF));
        PayrollRunningTotal novemberPf = runningTotal(EMPLOYEE_PF, FIRST_OF_NOVEMBER, "0", "0");
        when(totalsRepository.lockAll(WORKER, FIRST_OF_NOVEMBER, List.of(EMPLOYEE_PF))).thenReturn(List.of(novemberPf));

        service.releaseHeldCredits(APPLICATION);

        assertThat(novemberPf.getAmountUsed()).isEqualByComparingTo("60");
        assertThat(novemberPf.getBaseUsed()).isEqualByComparingTo("500");
        assertThat(List.of(original, correction)).extracting(PayrollCredit::getStatus)
                .containsOnly(PayrollCreditStatus.RELEASED);
        assertThat(correction.getReleaseKind()).isEqualTo(ReleaseKind.AT_ONCE);
        assertThat(correction.getPayrollYearMonth()).isEqualTo(NOVEMBER);
    }

    @Test
    void release_whenTheHeldMonthIsFullyClosed_movesTheCreditsIntoTheNextOpenMonth_andCountsThemThere() {
        // The trial passed after October was fully closed: October's held day is paid in November (AJ-17) and added to
        // November's PF as saved, together with November's own held day.
        monthIs(OCTOBER, PayrollMonthCloseState.FULLY_CLOSED, id("October's close"));
        PayrollCredit october31 = heldCredit(LocalDate.of(2026, 10, 31));
        PayrollCredit november2 = heldCredit(LocalDate.of(2026, 11, 2));
        when(credits.findByVacancyApplicationIdAndStatusOrderByCreditDateAsc(APPLICATION, PayrollCreditStatus.HELD))
                .thenReturn(List.of(october31, november2));
        when(statutoryLines.findByPayrollCreditIdIn(any())).thenReturn(List.of(
                statutoryLine(october31, EMPLOYEE_PF, PaidBy.WORKER, "600", "72"),
                statutoryLine(november2, EMPLOYEE_PF, PaidBy.WORKER, "500", "60")));
        when(statutoryRates.ceilingComponentIds(any())).thenReturn(List.of(EMPLOYEE_PF));
        PayrollRunningTotal novemberPf = runningTotal(EMPLOYEE_PF, FIRST_OF_NOVEMBER, "1000", "120");
        when(totalsRepository.lockAll(WORKER, FIRST_OF_NOVEMBER, List.of(EMPLOYEE_PF))).thenReturn(List.of(novemberPf));

        service.releaseHeldCredits(APPLICATION);

        InOrder order = inOrder(monthCloses, runningTotals);
        order.verify(monthCloses).lockMonthForCredit(COMPANY, OCTOBER);
        order.verify(monthCloses).lockMonthForCredit(COMPANY, NOVEMBER);
        order.verify(runningTotals).lock(WORKER, NOVEMBER, List.of(EMPLOYEE_PF));
        verify(runningTotals, times(1)).lock(any(), any(), any());
        verify(totalsRepository, never()).lockAll(eq(WORKER), eq(FIRST_OF_OCTOBER), any());
        // November: 120 + 72 + 60, on 1,000 + 600 + 500.
        assertThat(novemberPf.getAmountUsed()).isEqualByComparingTo("252");
        assertThat(novemberPf.getBaseUsed()).isEqualByComparingTo("2100");
        assertThat(List.of(october31, november2)).extracting(PayrollCredit::getPayrollYearMonth)
                .containsOnly(NOVEMBER);
        assertThat(List.of(october31, november2)).extracting(PayrollCredit::getStatus)
                .containsOnly(PayrollCreditStatus.RELEASED);
        assertThat(october31.getCreditDate()).isEqualTo(LocalDate.of(2026, 10, 31));
    }

    @Test
    void release_ofSalaryCredits_intoAnOpenMonth_withNoExit_makesThemPending() {
        PayrollCredit held = heldSalaryCredit(DATE);
        when(credits.findByVacancyApplicationIdAndStatusOrderByCreditDateAsc(APPLICATION, PayrollCreditStatus.HELD))
                .thenReturn(List.of(held));
        when(statutoryRates.ceilingComponentIds(any())).thenReturn(List.of());

        service.releaseHeldCredits(APPLICATION);

        assertThat(held.getStatus()).isEqualTo(PayrollCreditStatus.PENDING);
        assertThat(held.getReleaseKind()).isNull();
        assertThat(held.getReleasedAt()).isNull();
        assertThat(held.getPayrollYearMonth()).isEqualTo(NOVEMBER);
    }

    @Test
    void release_ofSalaryCredits_intoAReleasedMonth_releasesThemWithTheirMonth() {
        monthIs(NOVEMBER, PayrollMonthCloseState.EARNINGS_CLOSED, id("November's close"));
        PayrollCredit held = heldSalaryCredit(DATE);
        when(credits.findByVacancyApplicationIdAndStatusOrderByCreditDateAsc(APPLICATION, PayrollCreditStatus.HELD))
                .thenReturn(List.of(held));
        when(statutoryRates.ceilingComponentIds(any())).thenReturn(List.of());

        service.releaseHeldCredits(APPLICATION);

        assertThat(held.getStatus()).isEqualTo(PayrollCreditStatus.RELEASED);
        assertThat(held.getReleaseKind()).isEqualTo(ReleaseKind.MONTH_RELEASE);
        assertThat(held.getReleasedAt()).isEqualTo(NOW);
        assertThat(held.getPayrollYearMonth()).isEqualTo(NOVEMBER);
    }

    @Test
    void release_ofSalaryCredits_appliesTheExitMarkerToEachCreditsOwnDay_readUnderTheAssignmentLock() {
        // The vacancy ended on 9 November and that date has passed: the day up to it is released at the exit, the day
        // after it (worked on an extension not yet ended) waits for its month's release.
        exitMarker(LocalDate.of(2026, 11, 9));
        PayrollCredit november9 = heldSalaryCredit(LocalDate.of(2026, 11, 9));
        PayrollCredit november10 = heldSalaryCredit(DATE);
        when(credits.findByVacancyApplicationIdAndStatusOrderByCreditDateAsc(APPLICATION, PayrollCreditStatus.HELD))
                .thenReturn(List.of(november9, november10));
        when(statutoryRates.ceilingComponentIds(any())).thenReturn(List.of());

        service.releaseHeldCredits(APPLICATION);

        InOrder order = inOrder(credits, exitReleases, monthCloses);
        order.verify(credits).lockAssignment(PayrollCreditService.lockKey(APPLICATION));
        order.verify(credits).findByVacancyApplicationIdAndStatusOrderByCreditDateAsc(APPLICATION,
                PayrollCreditStatus.HELD);
        order.verify(exitReleases).findByVacancyApplicationId(APPLICATION);
        order.verify(monthCloses).lockMonthForCredit(COMPANY, NOVEMBER);
        verify(exitReleases, times(1)).findByVacancyApplicationId(any());
        verify(exitReleases, never()).save(any());
        assertThat(november9.getStatus()).isEqualTo(PayrollCreditStatus.RELEASED);
        assertThat(november9.getReleaseKind()).isEqualTo(ReleaseKind.EXIT);
        assertThat(november10.getStatus()).isEqualTo(PayrollCreditStatus.PENDING);
        assertThat(november10.getReleaseKind()).isNull();
    }

    @Test
    void forfeit_locksTheAssignment_thenForfeitsEveryHeldCredit() {
        PayrollCredit first = heldCredit(LocalDate.of(2026, 11, 9));
        PayrollCredit second = heldCredit(DATE);
        when(credits.findByVacancyApplicationIdAndStatusOrderByCreditDateAsc(APPLICATION, PayrollCreditStatus.HELD))
                .thenReturn(List.of(first, second));

        service.forfeitHeldCredits(APPLICATION);

        InOrder order = inOrder(credits);
        order.verify(credits).lockAssignment(PayrollCreditService.lockKey(APPLICATION));
        order.verify(credits).findByVacancyApplicationIdAndStatusOrderByCreditDateAsc(APPLICATION,
                PayrollCreditStatus.HELD);
        assertThat(first.getStatus()).isEqualTo(PayrollCreditStatus.FORFEITED);
        assertThat(second.getStatus()).isEqualTo(PayrollCreditStatus.FORFEITED);
        // A forfeited credit's deduction lines no longer count as taken (plan §18 AX): a one-time deduction they had
        // fully recovered is owed again. Nothing is counted in the running totals, and no month is locked: a
        // forfeited credit is never paid in any month.
        verify(deductions).reopenAfterForfeit(List.of(first.getId(), second.getId()));
        verifyNoMoreInteractions(deductions);
        verifyNoInteractions(totalsRepository, statutoryLines, monthCloses);
    }

    @Test
    void forfeit_withNothingHeld_reopensNothing() {
        when(credits.findByVacancyApplicationIdAndStatusOrderByCreditDateAsc(APPLICATION, PayrollCreditStatus.HELD))
                .thenReturn(List.of());

        service.forfeitHeldCredits(APPLICATION);

        verifyNoInteractions(deductions);
    }

    // =================================================================================================================
    // The release at the worker's exit (plan §18 AJ-21, AR-10, AR-11)
    // =================================================================================================================

    @Test
    void releaseAtExit_whenTheAssignmentEnded_recordsTheExit_locksItsPendingMonthsOldestFirst_thenReleasesInOneUpdate() {
        when(credits.findPendingMonthsOfAssignment(APPLICATION, null))
                .thenReturn(List.of(companyMonth(OCTOBER), companyMonth(NOVEMBER)));
        when(credits.releasePendingOfAssignment(APPLICATION, null, NOW, "system")).thenReturn(3);

        assertThat(service.releaseAtExit(APPLICATION, null)).isEqualTo(3);

        ArgumentCaptor<PayrollExitRelease> saved = ArgumentCaptor.forClass(PayrollExitRelease.class);
        InOrder order = inOrder(credits, exitReleases, monthCloses);
        order.verify(credits).lockAssignment(PayrollCreditService.lockKey(APPLICATION));
        order.verify(exitReleases).findByVacancyApplicationId(APPLICATION);
        order.verify(exitReleases).save(saved.capture());
        order.verify(credits).findPendingMonthsOfAssignment(APPLICATION, null);
        order.verify(monthCloses).lockMonthForCredit(COMPANY, OCTOBER);
        order.verify(monthCloses).lockMonthForCredit(COMPANY, NOVEMBER);
        order.verify(credits).releasePendingOfAssignment(APPLICATION, null, NOW, "system");
        assertThat(saved.getValue().getVacancyApplicationId()).isEqualTo(APPLICATION);
        assertThat(saved.getValue().getExitKind()).isEqualTo(ExitKind.ENDED);
        assertThat(saved.getValue().getReleasedThrough()).isNull();
        // The month's own state is never read or changed, and no month is locked exclusively.
        verify(monthCloses, never()).findStatusByCompanyIdAndPeriodMonth(any(), any());
        verify(monthCloses, never()).lockMonthForClose(any(), any());
        verifyNoInteractions(totalsRepository, statutoryLines, deductions, rulesLoader);
    }

    @Test
    void releaseAtExit_whenAVacancyEndDatePassed_recordsThatDate_andReleasesTheDaysUpToIt() {
        LocalDate endDate = LocalDate.of(2026, 11, 9);
        when(credits.findPendingMonthsOfAssignment(APPLICATION, endDate)).thenReturn(List.of(companyMonth(NOVEMBER)));
        when(credits.releasePendingOfAssignment(APPLICATION, endDate, NOW, "system")).thenReturn(2);

        assertThat(service.releaseAtExit(APPLICATION, endDate)).isEqualTo(2);

        ArgumentCaptor<PayrollExitRelease> saved = ArgumentCaptor.forClass(PayrollExitRelease.class);
        verify(exitReleases).save(saved.capture());
        assertThat(saved.getValue().getExitKind()).isEqualTo(ExitKind.VACANCY_END_DATE);
        assertThat(saved.getValue().getReleasedThrough()).isEqualTo(endDate);
        verify(monthCloses).lockMonthForCredit(COMPANY, NOVEMBER);
    }

    @Test
    void releaseAtExit_whenTheExitIsAlreadyRecorded_changesNothing_andReturnsZero() {
        // A repeat, an outbox retry, or the exit listener and the walk racing each other.
        exitMarker(null);

        assertThat(service.releaseAtExit(APPLICATION, null)).isZero();
        assertThat(service.releaseAtExit(APPLICATION, LocalDate.of(2026, 11, 30))).isZero();

        verify(credits, times(2)).lockAssignment(PayrollCreditService.lockKey(APPLICATION));
        verify(exitReleases, never()).save(any());
        verify(credits, never()).findPendingMonthsOfAssignment(any(), any());
        verify(credits, never()).releasePendingOfAssignment(any(), any(), any(), any());
        verifyNoInteractions(monthCloses);
    }

    @Test
    void releaseAtExit_neverNarrowsARecordedEndDate() {
        LocalDate november30 = LocalDate.of(2026, 11, 30);
        PayrollExitRelease marker = exitMarker(november30);

        assertThat(service.releaseAtExit(APPLICATION, LocalDate.of(2026, 11, 15))).isZero();

        assertThat(marker.getExitKind()).isEqualTo(ExitKind.VACANCY_END_DATE);
        assertThat(marker.getReleasedThrough()).isEqualTo(november30);
        verify(exitReleases, never()).save(any());
        verify(credits, never()).releasePendingOfAssignment(any(), any(), any(), any());
        verifyNoInteractions(monthCloses);
    }

    @Test
    void releaseAtExit_aLaterEndDate_widensTheRecordedOne_andReleasesUpToTheNewDate() {
        // The vacancy was extended past its first end date, and the new date has now passed too.
        LocalDate november30 = LocalDate.of(2026, 11, 30);
        PayrollExitRelease marker = exitMarker(LocalDate.of(2026, 10, 31));
        when(credits.findPendingMonthsOfAssignment(APPLICATION, november30)).thenReturn(List.of(companyMonth(NOVEMBER)));
        when(credits.releasePendingOfAssignment(APPLICATION, november30, NOW, "system")).thenReturn(20);

        assertThat(service.releaseAtExit(APPLICATION, november30)).isEqualTo(20);

        assertThat(marker.getExitKind()).isEqualTo(ExitKind.VACANCY_END_DATE);
        assertThat(marker.getReleasedThrough()).isEqualTo(november30);
        verify(exitReleases).save(marker);
    }

    @Test
    void releaseAtExit_whenTheAssignmentEndsAfterAnEndDateRelease_widensTheMarkerToEnded() {
        PayrollExitRelease marker = exitMarker(LocalDate.of(2026, 10, 31));
        when(credits.findPendingMonthsOfAssignment(APPLICATION, null)).thenReturn(List.of(companyMonth(NOVEMBER)));
        when(credits.releasePendingOfAssignment(APPLICATION, null, NOW, "system")).thenReturn(1);

        assertThat(service.releaseAtExit(APPLICATION, null)).isEqualTo(1);

        assertThat(marker.getExitKind()).isEqualTo(ExitKind.ENDED);
        assertThat(marker.getReleasedThrough()).isNull();
        verify(exitReleases).save(marker);
    }

    @Test
    void releaseAtExit_withNothingPending_stillRecordsTheExit_butLocksNoMonth_andUpdatesNothing() {
        // A credit written after this commits (a late approval) reads the marker and starts RELEASED.
        assertThat(service.releaseAtExit(APPLICATION, null)).isZero();

        verify(exitReleases).save(any(PayrollExitRelease.class));
        verify(credits, never()).releasePendingOfAssignment(any(), any(), any(), any());
        verifyNoInteractions(monthCloses);
    }

    @Test
    void releaseAtExit_insideARepeatableReadTransaction_isRefused_beforeAnyLock() {
        TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(Connection.TRANSACTION_REPEATABLE_READ);

        assertThatThrownBy(() -> service.releaseAtExit(APPLICATION, null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("READ COMMITTED");
        verifyNoInteractions(credits, exitReleases, monthCloses);
    }

    @Test
    void hasHeldCredits_comesFromTheRepository() {
        when(credits.existsByVacancyApplicationIdAndStatus(APPLICATION, PayrollCreditStatus.HELD)).thenReturn(true);

        assertThat(service.hasHeldCredits(APPLICATION)).isTrue();
    }

    // =================================================================================================================
    // Credited days (the credited-day lock, plan §18 AJ-16)
    // =================================================================================================================

    @Test
    void hasCreditOn_isWhetherTheAssignmentHasAnyCreditOnTheDate() {
        when(credits.existsByVacancyApplicationIdAndCreditDate(APPLICATION, DATE)).thenReturn(true);

        assertThat(service.hasCreditOn(APPLICATION, DATE)).isTrue();
        assertThat(service.hasCreditOn(APPLICATION, DATE.plusDays(1))).isFalse();
    }

    @Test
    void creditedDates_groupsTheCreditedDaysByAssignment_inOneQuery() {
        UUID other = id("other vacancy application");
        UUID uncredited = id("vacancy application with no credit");
        List<UUID> ids = List.of(APPLICATION, other, uncredited);
        LocalDate to = LocalDate.of(2026, 11, 30);
        when(credits.findCreditedDays(ids, FIRST_OF_NOVEMBER, to)).thenReturn(List.of(
                new CreditedDay(APPLICATION, DATE), new CreditedDay(APPLICATION, DATE.plusDays(1)),
                new CreditedDay(other, DATE)));

        Map<UUID, Set<LocalDate>> dates = service.creditedDates(ids, FIRST_OF_NOVEMBER, to);

        assertThat(dates).containsOnlyKeys(APPLICATION, other);
        assertThat(dates.get(APPLICATION)).containsExactlyInAnyOrder(DATE, DATE.plusDays(1));
        assertThat(dates.get(other)).containsExactly(DATE);
        verify(credits, times(1)).findCreditedDays(any(), any(), any());
    }

    @Test
    void creditedDates_ofNoAssignment_isEmpty_withoutAQuery() {
        assertThat(service.creditedDates(List.of(), FIRST_OF_NOVEMBER, DATE)).isEmpty();

        verifyNoInteractions(credits);
    }

    // =================================================================================================================
    // The real engine, once
    // =================================================================================================================

    @Test
    void withTheRealEngine_aSalaryDaysCreditIsTheSumOfItsLines() {
        PayStructureSpec spec = PayStructureSeedSpecs.salary();
        StatutoryLaw law = EngineFixtures.law(spec);
        Map<UUID, UUID> rateIds = new HashMap<>();
        law.categories().forEach(c -> c.rows().forEach(r -> rateIds.put(r.componentId(), id("rate " + r.name()))));
        PayrollIngestionRequest request = salary(workedDay());
        CreditRules rules = rules(request, everythingOnFile(), spec, law, rateIds);
        when(rulesLoader.load(request)).thenReturn(rules);
        PayResult expected = PayCalculator.calculate(rules.input(CreditKind.SALARY_DAY, Map.of()));
        assertThat(expected.error()).isNull();

        assertThat(service.ingestDay(request)).isEqualTo(1);

        PayrollCredit credit = savedCredits.get(0);
        BigDecimal gross = sum(expected.lines().stream().map(PayResult.Line::amount));
        BigDecimal fund = sum(expected.lines().stream().filter(l -> l.goesTo() == PayDestination.FUND)
                .map(PayResult.Line::amount));
        BigDecimal worker = sum(expected.statutoryRows().stream().filter(r -> r.paidBy() == PaidBy.WORKER)
                .map(PayResult.StatutoryRow::amount));
        BigDecimal company = sum(expected.statutoryRows().stream().filter(r -> r.paidBy() == PaidBy.COMPANY)
                .map(PayResult.StatutoryRow::amount));
        assertThat(credit.getGrossAmount()).isEqualByComparingTo(gross);
        assertThat(credit.getFundTotal()).isEqualByComparingTo(fund);
        assertThat(credit.getWorkerStatutoryTotal()).isEqualByComparingTo(worker);
        assertThat(credit.getCompanyStatutoryTotal()).isEqualByComparingTo(company);
        assertThat(credit.getNetAmount()).isEqualByComparingTo(gross.subtract(worker).subtract(fund));
        assertThat(sum(savedEarnings.stream().map(PayrollCreditEarning::getAmount))).isEqualByComparingTo(gross);
        assertThat(savedEarnings).hasSize((int) expected.lines().stream().filter(l -> l.amount().signum() != 0).count());
        assertThat(savedStatutory).isNotEmpty().allSatisfy(line -> assertThat(line.getStatutoryComponentRateId())
                .isEqualTo(rateIds.get(line.getStatutoryComponentId())));
        // ₹9,000 a month is ₹300 a day: what reaches the wallet; the Benefits go into the funds on top.
        assertThat(credit.getGrossAmount().subtract(credit.getFundTotal())).isEqualByComparingTo("300");
        verify(deductions).take(eq(APPLICATION), eq(WORKER), eq(DATE),
                argThat(wages -> wages.compareTo(new BigDecimal("300")) == 0),
                argThat(floor -> floor.compareTo(new BigDecimal("283")) == 0));
    }

    // =================================================================================================================
    // Festivals (payroll redesign step 2f, plan §18 AY)
    // =================================================================================================================

    private static final UUID FESTIVAL = id("festival");
    private static final UUID FESTIVAL_PAY = id("Festival Pay");

    /** A worked festival on {@link #DATE}, the whole shift. */
    private static PayrollIngestionRequest.Day festivalWorked(boolean weekOff, boolean weekOffWorkPayable,
                                                              boolean festivalWorkPayable) {
        return new PayrollIngestionRequest.Day(DATE, DayKind.WORKED, weekOff, ATTENDANCE,
                DATE.atTime(9, 0).toInstant(IST), DATE.atTime(18, 0).toInstant(IST), null, null, 540,
                weekOffWorkPayable, FESTIVAL, festivalWorkPayable);
    }

    /** A festival credit: {@code amount} of Festival Pay, which counts for PF. */
    private static PayResult festivalWork(String amount) {
        return result()
                .wallet(FESTIVAL_PAY, "Festival Pay", PaySection.EXTRA_PAY, ComponentKind.FESTIVAL_PAY, amount)
                .build();
    }

    /** A week-off work credit of {@code amount}. */
    private static PayResult weekOffWork(String amount) {
        return result()
                .wallet(WEEK_OFF_PAY, "Week-off Work Pay", PaySection.EXTRA_PAY, ComponentKind.WEEK_OFF_WORK_PAY, amount)
                .build();
    }

    /** Diwali at {@code multiplier}× on terms whose Festival Pay allows {@code lower}× to {@code upper}×. */
    private static CreditRulesLoader.FestivalPay diwali(String multiplier, String lower, String upper) {
        return new CreditRulesLoader.FestivalPay(FESTIVAL, "Diwali", new BigDecimal(multiplier), FESTIVAL_PAY,
                new BigDecimal(lower), new BigDecimal(upper));
    }

    private void stubFestivalRules(PayrollIngestionRequest request, CreditRulesLoader.FestivalPay festival) {
        when(rulesLoader.load(request)).thenReturn(rules(request, everythingOnFile(),
                new PayStructureSpec(request.vacancyType(), List.of(), Map.of()), LAW, RATE_IDS, festival));
    }

    @Test
    void plan_aSalaryFestivalNotWorked_isAPaidDayOff_andNeverAnAbsence() {
        // AY-5: a Salary worker is paid a festival whether or not they come, like a week-off.
        assertThat(PayrollCreditService.plan(salary(PayrollIngestionRequest.Day.paidDayOff(DATE, null, false,
                FESTIVAL)))).containsExactly(CreditType.SALARY_DAY);
        assertThatThrownBy(() -> PayrollCreditService.plan(salary(PayrollIngestionRequest.Day.absent(DATE, false,
                FESTIVAL, null)))).isInstanceOf(IllegalArgumentException.class);
        // AY-7: any other worker who skips a festival has an unpaid day off.
        assertThat(PayrollCreditService.plan(daily(PayrollIngestionRequest.Day.absent(DATE, false, FESTIVAL, null))))
                .isEmpty();
    }

    @Test
    void plan_aWorkedFestival_addsFestivalWork_onlyWhenItIsPayable() {
        assertThat(PayrollCreditService.plan(daily(festivalWorked(false, false, true))))
                .containsExactly(CreditType.DAY, CreditType.FESTIVAL_WORK);
        assertThat(PayrollCreditService.plan(salary(festivalWorked(false, false, true))))
                .containsExactly(CreditType.SALARY_DAY, CreditType.FESTIVAL_WORK);
        // Waiting for a week-off decision on the same day: the day is sent again once it is decided.
        assertThat(PayrollCreditService.plan(daily(festivalWorked(true, false, false))))
                .containsExactly(CreditType.DAY);
        // Both payable: ingestDay pays only the higher (AY-8).
        assertThat(PayrollCreditService.plan(daily(festivalWorked(true, true, true))))
                .containsExactly(CreditType.DAY, CreditType.WEEK_OFF_WORK, CreditType.FESTIVAL_WORK);
    }

    @Test
    void aDay_refusesFestivalWorkWithoutAFestival_andAPaidDayOffThatIsNeitherAWeekOffNorAFestival() {
        assertThatThrownBy(() -> new PayrollIngestionRequest.Day(DATE, DayKind.WORKED, false, ATTENDANCE,
                DATE.atTime(9, 0).toInstant(IST), DATE.atTime(18, 0).toInstant(IST), null, null, 540, false, null, true))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PayrollIngestionRequest.Day.paidDayOff(DATE, null, false, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(PayrollIngestionRequest.Day.paidDayOff(DATE, null, false, FESTIVAL).dayOff()).isTrue();
    }

    @Test
    void ingestDay_aWorkedFestival_paysFestivalWorkAtTheFestivalsMultiplier_andPinsItInTheSnapshot() {
        PayrollIngestionRequest request = daily(festivalWorked(false, false, true));
        stubFestivalRules(request, diwali("2.5", "1", "3"));
        engineReturns(Map.of(CreditKind.DAY, dailyDay(), CreditKind.FESTIVAL_WORK, festivalWork("1050")));

        assertThat(service.ingestDay(request)).isEqualTo(2);

        assertThat(savedCredits).extracting(PayrollCredit::getCreditType)
                .containsExactly(CreditType.DAY, CreditType.FESTIVAL_WORK);
        // Only the festival credit replaces Festival Pay's value with the festival's multiplier (AY-3).
        assertThat(engineInputs.get(0).companyValues()).doesNotContainKey(FESTIVAL_PAY);
        assertThat(engineInputs.get(1).companyValues()).containsEntry(FESTIVAL_PAY, new BigDecimal("2.5"));
        JsonNode pinned = json.readTree(savedCredits.get(1).getSettingsSnapshot()).path("festival");
        assertThat(pinned.path("festivalId").asString()).isEqualTo(FESTIVAL.toString());
        assertThat(pinned.path("multiplier").decimalValue()).isEqualByComparingTo("2.5");
        assertThat(json.readTree(savedCredits.get(0).getSettingsSnapshot()).has("festival")).isFalse();
        verify(anomalies, never()).save(any());
    }

    @Test
    void ingestDay_aWorkedFestivalOnAWeekOff_paysOnlyTheHigherExtra_theFestivalOnATie() {
        PayrollIngestionRequest request = daily(festivalWorked(true, true, true));
        stubFestivalRules(request, diwali("2", "1", "3"));
        engineReturns(Map.of(CreditKind.DAY, dailyDay(), CreditKind.WEEK_OFF_WORK, weekOffWork("350"),
                CreditKind.FESTIVAL_WORK, festivalWork("700")));

        assertThat(service.ingestDay(request)).isEqualTo(2);
        assertThat(savedCredits).extracting(PayrollCredit::getCreditType)
                .containsExactly(CreditType.DAY, CreditType.FESTIVAL_WORK);
    }

    @Test
    void ingestDay_aWorkedFestivalOnAWeekOff_paysTheWeekOffExtra_whenItIsHigher() {
        PayrollIngestionRequest request = daily(festivalWorked(true, true, true));
        stubFestivalRules(request, diwali("1.25", "1", "3"));
        engineReturns(Map.of(CreditKind.DAY, dailyDay(), CreditKind.WEEK_OFF_WORK, weekOffWork("350"),
                CreditKind.FESTIVAL_WORK, festivalWork("175")));

        assertThat(service.ingestDay(request)).isEqualTo(2);
        assertThat(savedCredits).extracting(PayrollCredit::getCreditType)
                .containsExactly(CreditType.DAY, CreditType.WEEK_OFF_WORK);
    }

    @Test
    void ingestDay_aTieBetweenTheExtras_goesToTheFestival() {
        PayrollIngestionRequest request = daily(festivalWorked(true, true, true));
        stubFestivalRules(request, diwali("1.5", "1", "3"));
        engineReturns(Map.of(CreditKind.DAY, dailyDay(), CreditKind.WEEK_OFF_WORK, weekOffWork("350"),
                CreditKind.FESTIVAL_WORK, festivalWork("350")));

        service.ingestDay(request);
        assertThat(savedCredits).extracting(PayrollCredit::getCreditType)
                .containsExactly(CreditType.DAY, CreditType.FESTIVAL_WORK);
    }

    @Test
    void ingestDay_neverAddsTheSecondExtra_onceOneIsCredited() {
        PayrollIngestionRequest request = daily(festivalWorked(true, true, true));
        when(credits.findCreditTypes(APPLICATION, DATE)).thenReturn(List.of(CreditType.DAY, CreditType.WEEK_OFF_WORK));

        assertThat(service.ingestDay(request)).isZero();
        assertThat(savedCredits).isEmpty();
        verify(rulesLoader, never()).load(any());
    }

    @Test
    void ingestDay_aFestivalOutsideThePayTermsLimits_paysNoFestivalPay_andRaisesTheAnomalyOnceOnTheDayCredit() {
        PayrollIngestionRequest request = daily(festivalWorked(false, false, true));
        stubFestivalRules(request, diwali("2.5", "1", "2"));
        engineReturns(Map.of(CreditKind.DAY, dailyDay()));
        ArgumentCaptor<PayrollAnomaly> raised = ArgumentCaptor.forClass(PayrollAnomaly.class);

        assertThat(service.ingestDay(request)).isEqualTo(1);

        assertThat(savedCredits).extracting(PayrollCredit::getCreditType).containsExactly(CreditType.DAY);
        verify(anomalies).save(raised.capture());
        assertThat(raised.getValue().getAnomalyType()).isEqualTo(PayrollAnomalyType.FESTIVAL_OUTSIDE_LIMITS);
        assertThat(raised.getValue().getPayrollCreditId()).isEqualTo(savedCredits.get(0).getId());
        assertThat(raised.getValue().getDetails()).contains("Diwali", "2.5×", "1× to 2×");

        // Sent again on a later event: the day credit exists, the anomaly too, so nothing is saved or raised again.
        when(credits.findCreditTypes(APPLICATION, DATE)).thenReturn(List.of(CreditType.DAY));
        when(credits.findDayChain(APPLICATION, DATE)).thenReturn(List.of(savedCredits.get(0)));
        when(anomalies.existsByPayrollCreditIdAndAnomalyType(savedCredits.get(0).getId(),
                PayrollAnomalyType.FESTIVAL_OUTSIDE_LIMITS)).thenReturn(true);

        assertThat(service.ingestDay(request)).isZero();
        verify(anomalies, times(1)).save(any());
    }

    @Test
    void weekOffWorkPaysMoreThanFestival_comparesTheTwoExtras_andAsksOnAnyFailure() {
        PayrollIngestionRequest request = daily(festivalWorked(true, true, true));
        stubFestivalRules(request, diwali("2", "1", "3"));
        engineReturns(Map.of(CreditKind.WEEK_OFF_WORK, weekOffWork("350"), CreditKind.FESTIVAL_WORK,
                festivalWork("700")));
        assertThat(service.weekOffWorkPaysMoreThanFestival(request)).isFalse();

        // Outside the limits the festival pays nothing, so the week-off decision is asked.
        stubFestivalRules(request, diwali("2.5", "1", "2"));
        assertThat(service.weekOffWorkPaysMoreThanFestival(request)).isTrue();

        when(rulesLoader.load(request)).thenThrow(new BusinessRuleException("No minimum wage"));
        assertThat(service.weekOffWorkPaysMoreThanFestival(request)).isTrue();
    }
}
