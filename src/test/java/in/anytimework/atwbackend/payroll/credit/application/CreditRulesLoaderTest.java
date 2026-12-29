package in.anytimework.atwbackend.payroll.credit.application;

import in.anytimework.atwbackend.masterdata.application.lookup.MinimumWageRateSummary;
import in.anytimework.atwbackend.payroll.application.lookup.FestivalLookup;
import in.anytimework.atwbackend.payroll.application.lookup.NightShiftWindow;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest.DayKind;
import in.anytimework.atwbackend.payroll.credit.application.CreditRulesLoader.CreditRules;
import in.anytimework.atwbackend.payroll.engine.CreditKind;
import in.anytimework.atwbackend.payroll.engine.EngineFixtures;
import in.anytimework.atwbackend.payroll.engine.PayInput;
import in.anytimework.atwbackend.payroll.engine.StatutoryLaw;
import in.anytimework.atwbackend.payroll.paystructure.application.PayRulesReader;
import in.anytimework.atwbackend.payroll.paystructure.application.PayRulesReader.LockedTerms;
import in.anytimework.atwbackend.payroll.paystructure.application.PayRulesReader.MinimumWage;
import in.anytimework.atwbackend.payroll.paystructure.application.PayRulesReader.PreparedLaw;
import in.anytimework.atwbackend.payroll.paystructure.application.PayStructureSettingsReader;
import in.anytimework.atwbackend.payroll.paystructure.application.PayStructureSettingsReader.EngineSettings;
import in.anytimework.atwbackend.payroll.paystructure.PayStructureSeedSpecs;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.settings.application.PayrollSettingReader;
import in.anytimework.atwbackend.payroll.settings.domain.MonthDays;
import in.anytimework.atwbackend.payroll.settings.domain.MonthDaysMode;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryEligibilityService;
import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityPeriod;
import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityRule;
import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;
import in.anytimework.atwbackend.shared.api.ApiError;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.worker.application.lookup.WorkerLookupService;
import in.anytimework.atwbackend.worker.application.lookup.WorkerPayrollProfile;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link CreditRulesLoader}: everything a day's credits are worked out from, read once per day (plan §9.2; design
 * §20.3): the vacancy's locked pay terms, the Payroll Settings, the statutory law, the minimum wage, the worker's age
 * and eligibility, and the day's hours, units and overtime. Anything missing stops the day with a plain-English
 * {@link BusinessRuleException} (HTTP 422) that the attendance sweep shows to the admin. Also covers the
 * {@link CreditRules} helpers the credit writer uses. The readers are Mockito mocks; the paid-hours rule
 * ({@link PayRulesReader#paidHours}) and the age rule run for real.
 */
class CreditRulesLoaderTest {

    /** A Tuesday in November 2026 (30 days). */
    private static final LocalDate DATE = LocalDate.of(2026, 11, 10);
    private static final ZoneOffset IST = ZoneOffset.ofHoursMinutes(5, 30);
    private static final UUID APPLICATION = id("application");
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
    private static final UUID EPF = id("category EPF");
    private static final UUID ESIC = id("category ESIC");
    private static final UUID EMPLOYEE_PF = id("Employee PF");
    private static final UUID EMPLOYER_EPF = id("Employer EPF");
    private static final UUID EMPLOYEE_ESIC = id("Employee ESIC");
    private static final StatutoryLaw LAW = new StatutoryLaw(List.of(epf(true, true), esic()));
    private static final PayrollIngestionRequest.Shift DAY_SHIFT =
            new PayrollIngestionRequest.Shift(LocalTime.of(9, 0), LocalTime.of(18, 0), 60, false);
    private static final NightShiftWindow NIGHT_WINDOW = new NightShiftWindow(LocalTime.of(22, 0), LocalTime.of(6, 0));

    private final PayRulesReader payRules = mock(PayRulesReader.class);
    private final PayStructureSettingsReader engineSettings = mock(PayStructureSettingsReader.class);
    private final PayrollSettingReader settings = mock(PayrollSettingReader.class);
    private final WorkerLookupService workers = mock(WorkerLookupService.class);
    private final StatutoryEligibilityService eligibility = mock(StatutoryEligibilityService.class);
    private final JsonMapper json = new JsonMapper();
    private final FestivalLookup festivals = mock(FestivalLookup.class);
    private final CreditRulesLoader loader = new CreditRulesLoader(payRules, engineSettings, settings, workers,
            eligibility, json, festivals);

    private final StatutoryEligibilityService.Result decided = new StatutoryEligibilityService.Result(Set.of(),
            List.of(new StatutoryEligibilityService.Decision(ESIC, "ESIC", LocalDate.of(2026, 10, 1),
                    LocalDate.of(2027, 3, 31), true, LocalDate.of(2026, 10, 2), true)));

    @BeforeEach
    void everythingIsSetUp() {
        when(payRules.lockedTerms(any(), any(), any()))
                .thenAnswer(invocation -> Optional.of(terms(invocation.getArgument(1))));
        when(engineSettings.engineSettings(any(), any()))
                .thenReturn(new EngineSettings(EngineFixtures.settings(), List.of()));
        when(settings.nightShiftWindow(any())).thenReturn(Optional.of(NIGHT_WINDOW));
        when(settings.monthDays(any())).thenReturn(Optional.of(MonthDays.CALENDAR));
        when(payRules.law(any(), any(), any())).thenAnswer(invocation -> preparedLaw(invocation.getArgument(0)));
        when(payRules.minimumWage(any(), any(), any(), any())).thenReturn(new MinimumWage(
                new MinimumWageRateSummary(MINIMUM_WAGE_RATE, new BigDecimal("283"), LocalDate.of(2026, 10, 1)), null));
        when(workers.payrollProfile(any())).thenReturn(new WorkerPayrollProfile(WORKER, DATE_OF_BIRTH, true, true));
        when(eligibility.decide(any(), any(), any())).thenReturn(decided);
    }

    // ---- fixtures -----------------------------------------------------------------------------------------------

    private static UUID id(String name) {
        return UUID.nameUUIDFromBytes(("credit-rules-loader-test:" + name).getBytes(StandardCharsets.UTF_8));
    }

    private static StatutoryLaw.Category epf(boolean activeInLaw, boolean enabledHere) {
        if (!activeInLaw) {
            return StatutoryLaw.Category.notInForce(EPF, "EPF", "EPF", enabledHere);
        }
        return new StatutoryLaw.Category(EPF, "EPF", "EPF", true, enabledHere, true, EligibilityRule.EVERYONE,
                EligibilityPeriod.MONTH, List.of(
                new StatutoryLaw.Row(EMPLOYEE_PF, "Employee PF", PaidBy.WORKER, true, new BigDecimal("12"),
                        new BigDecimal("15000"), null, null),
                new StatutoryLaw.Row(EMPLOYER_EPF, "Employer EPF", PaidBy.COMPANY, true, new BigDecimal("3.67"),
                        null, null, null)));
    }

    private static StatutoryLaw.Category esic() {
        return new StatutoryLaw.Category(ESIC, "ESIC", "ESIC", true, true, true, EligibilityRule.WAGE_LIMIT,
                EligibilityPeriod.HALF_YEAR, List.of(new StatutoryLaw.Row(EMPLOYEE_ESIC, "Employee ESIC",
                PaidBy.WORKER, true, new BigDecimal("0.75"), null, null, null)));
    }

    private static LockedTerms terms(PayStructureType type) {
        return new LockedTerms(VACANCY_PAY_STRUCTURE, PAY_STRUCTURE_VERSION, 1, new PayStructureSpec(type, List.of(),
                Map.of()), List.of(), Map.of());
    }

    private static PreparedLaw preparedLaw(PayStructureSpec spec) {
        return new PreparedLaw(spec, List.of("A note from the rule checker"), LAW, List.of(),
                Map.of(EMPLOYEE_PF, id("rate Employee PF")), List.of());
    }

    private static PayrollIngestionRequest request(PayStructureType type, PayrollIngestionRequest.Shift shift,
                                                   PayrollIngestionRequest.Day day) {
        BigDecimal payRate = switch (type) {
            case SALARY -> new BigDecimal("9000");
            case DAILY -> new BigDecimal("700");
            case HOURLY -> new BigDecimal("90");
            case PIECE_RATE -> new BigDecimal("5");
        };
        return new PayrollIngestionRequest(APPLICATION, VACANCY, WORKER, COMPANY, DESIGNATION, ADDRESS, type, payRate,
                shift, false, PayrollIngestionRequest.Trial.NONE, day);
    }

    private static PayrollIngestionRequest request(PayStructureType type, PayrollIngestionRequest.Day day) {
        return request(type, DAY_SHIFT, day);
    }

    /**
     * A worked day with these check-in and check-out times (IST) on {@code date}, and the minutes inside the 9:00-18:00
     * shift attendance would send for them (no grace here: attendance applies it before payroll sees the day).
     */
    private static PayrollIngestionRequest.Day worked(LocalDate date, LocalTime checkIn, LocalTime checkOut,
                                                      Integer overtimeMinutes, BigDecimal units) {
        LocalTime from = checkIn.isBefore(LocalTime.of(9, 0)) ? LocalTime.of(9, 0) : checkIn;
        LocalTime to = checkOut.isAfter(LocalTime.of(18, 0)) ? LocalTime.of(18, 0) : checkOut;
        int minutesInShift = (int) Math.max(0, java.time.Duration.between(from, to).toMinutes());
        return new PayrollIngestionRequest.Day(date, DayKind.WORKED, false, ATTENDANCE,
                date.atTime(checkIn).toInstant(IST), date.atTime(checkOut).toInstant(IST), overtimeMinutes, units,
                minutesInShift, false);
    }

    private static PayrollIngestionRequest.Day worked(LocalTime checkIn, LocalTime checkOut) {
        return worked(DATE, checkIn, checkOut, null, null);
    }

    private static PayrollIngestionRequest.Day fullDay() {
        return worked(LocalTime.of(9, 0), LocalTime.of(18, 0));
    }

    // ---- hours --------------------------------------------------------------------------------------------------

    @Test
    void daily_hoursAreTheShiftsPaidHours_andAPartDayIsItsShareOfTheShift() {
        // 09:00-18:00 with an unpaid hour of lunch is 8 paid hours; the worker came late and left early: 150 of the 540
        // shift minutes (plan §18 AJ-8).
        CreditRules rules = loader.load(request(PayStructureType.DAILY, worked(LocalTime.of(9, 30), LocalTime.of(12, 0))));

        assertThat(rules.hours()).isEqualByComparingTo("8");
        assertThat(rules.share()).isEqualByComparingTo(DAY_SHIFT.share(150));
    }

    @Test
    void hourly_hoursAreTheShiftsPaidHours_andTheTimeWorkedIsTheShare() {
        CreditRules rules = loader.load(request(PayStructureType.HOURLY, worked(LocalTime.of(9, 0), LocalTime.of(13, 30))));

        assertThat(rules.hours()).isEqualByComparingTo("8");
        assertThat(rules.share()).isEqualByComparingTo("0.5"); // 270 of 540 minutes = 4 paid hours
    }

    @Test
    void hourly_timeBeforeTheShift_isNotPaid() {
        // 22 Dec bug: 7:00-11:00 used to pay 4 hours. Only 9:00-11:00 is inside the shift: 120 of 540 minutes.
        CreditRules rules = loader.load(request(PayStructureType.HOURLY, worked(LocalTime.of(7, 0), LocalTime.of(11, 0))));

        assertThat(rules.hours()).isEqualByComparingTo("8");
        assertThat(rules.share()).isEqualByComparingTo(DAY_SHIFT.share(120));
    }

    @Test
    void aWholeShiftOrAPaidDayOff_hasShare1() {
        assertThat(loader.load(request(PayStructureType.HOURLY, worked(LocalTime.of(8, 0), LocalTime.of(20, 0))))
                .share()).isEqualTo(BigDecimal.ONE);
        assertThat(loader.load(request(PayStructureType.SALARY, PayrollIngestionRequest.Day.paidDayOff(DATE)))
                .share()).isEqualTo(BigDecimal.ONE);
    }

    @Test
    void aWorkedDayWithNoMinuteInTheShift_hasShare0_whileItsOvertimeIsStillOnTheWholeDaysRate() {
        CreditRules rules = loader.load(request(PayStructureType.DAILY, worked(LocalTime.of(19, 0), LocalTime.of(21, 0))));

        assertThat(rules.share()).isEqualByComparingTo("0");
        assertThat(rules.shareOf(CreditKind.OVERTIME)).isEqualTo(BigDecimal.ONE);
        assertThat(rules.shareOf(CreditKind.DAY)).isEqualByComparingTo("0");
    }

    @Test
    void input_passesTheDaysShare_exceptToAnOvertimeCredit() {
        CreditRules rules = loader.load(request(PayStructureType.DAILY, worked(DATE, LocalTime.of(13, 0),
                LocalTime.of(20, 0), 120, null)));

        assertThat(rules.input(CreditKind.DAY, Map.of()).credit().share()).isEqualByComparingTo(DAY_SHIFT.share(300));
        assertThat(rules.input(CreditKind.WEEK_OFF_WORK, Map.of()).credit().share())
                .isEqualByComparingTo(DAY_SHIFT.share(300));
        assertThat(rules.input(CreditKind.OVERTIME, Map.of()).credit().share()).isEqualTo(BigDecimal.ONE);
    }

    // ---- festivals (step 2f) -------------------------------------------------------------------------------------

    private static final UUID FESTIVAL = id("festival");

    /** A festival worked from {@code checkIn} to 18:00 on {@link #DATE}: its Festival Work is payable. */
    private static PayrollIngestionRequest.Day festivalWorked(LocalTime checkIn, int minutesInShift) {
        return new PayrollIngestionRequest.Day(DATE, DayKind.WORKED, false, ATTENDANCE,
                DATE.atTime(checkIn).toInstant(IST), DATE.atTime(18, 0).toInstant(IST), null, null, minutesInShift,
                false, FESTIVAL, true);
    }

    private void festivalOnTheDate(UUID festivalId, String multiplier) {
        when(festivals.festivals(COMPANY, VACANCY, ADDRESS, DATE, DATE)).thenReturn(Map.of(DATE,
                new FestivalLookup.FestivalDay(festivalId, COMPANY, DATE, "Diwali", new BigDecimal(multiplier))));
    }

    @Test
    void aSalaryFestivalsOwnDay_isPaidWhole_andOnlyItsFestivalWorkUsesTheFestivalsMultiplier() {
        // AY-5: a Salary festival is a paid day off, so a part day still pays the whole day; Festival Work follows the
        // share and is worked out at the festival's multiplier (AY-3), pinned in that credit's snapshot alone.
        PayStructureSpec salary = PayStructureSeedSpecs.salary();
        UUID festivalPay = salary.components().stream()
                .filter(c -> c.kind() == ComponentKind.FESTIVAL_PAY).findFirst().orElseThrow().componentId();
        doReturn(Optional.of(new LockedTerms(VACANCY_PAY_STRUCTURE, PAY_STRUCTURE_VERSION, 1, salary, List.of(),
                Map.of()))).when(payRules).lockedTerms(any(), any(), any());
        festivalOnTheDate(FESTIVAL, "2.5");

        CreditRules rules = loader.load(request(PayStructureType.SALARY, festivalWorked(LocalTime.of(13, 0), 300)));

        assertThat(rules.input(CreditKind.SALARY_DAY, Map.of()).credit().share()).isEqualTo(BigDecimal.ONE);
        assertThat(rules.input(CreditKind.FESTIVAL_WORK, Map.of()).credit().share())
                .isEqualByComparingTo(DAY_SHIFT.share(300));
        assertThat(rules.input(CreditKind.FESTIVAL_WORK, Map.of()).companyValues())
                .containsEntry(festivalPay, new BigDecimal("2.5"));
        assertThat(rules.input(CreditKind.SALARY_DAY, Map.of()).companyValues()).doesNotContainKey(festivalPay);
        assertThat(rules.festival().outsideLimits()).isFalse();
        assertThat(json.readTree(rules.snapshotJson(CreditKind.FESTIVAL_WORK, Map.of())).path("festival")
                .path("multiplier").decimalValue()).isEqualByComparingTo("2.5");
        assertThat(json.readTree(rules.snapshotJson(CreditKind.SALARY_DAY, Map.of())).has("festival")).isFalse();
    }

    @Test
    void aFestivalOutsideTheTermsLimits_isMarkedSo() {
        doReturn(Optional.of(new LockedTerms(VACANCY_PAY_STRUCTURE, PAY_STRUCTURE_VERSION, 1,
                PayStructureSeedSpecs.daily(), List.of(), Map.of()))).when(payRules).lockedTerms(any(), any(), any());
        festivalOnTheDate(FESTIVAL, "3.5");

        CreditRules rules = loader.load(request(PayStructureType.DAILY, festivalWorked(LocalTime.of(9, 0), 540)));

        assertThat(rules.festival().outsideLimits()).isTrue();
    }

    @Test
    void aDaySentForAFestivalThatChangedSince_isRefused_soItIsSentAgain() {
        PayrollIngestionRequest request = request(PayStructureType.DAILY, festivalWorked(LocalTime.of(9, 0), 540));

        // Deleted since (no festival on the date), or replaced by another festival.
        assertThatThrownBy(() -> loader.load(request)).isInstanceOf(BusinessRuleException.class)
                .hasMessageStartingWith("The festival of 10-Nov-2026 changed after the day was sent");
        festivalOnTheDate(id("another festival"), "2");
        assertThatThrownBy(() -> loader.load(request)).isInstanceOf(BusinessRuleException.class)
                .hasMessageStartingWith("The festival of 10-Nov-2026 changed after the day was sent");
    }

    @Test
    void aSalaryWeekOffsOwnDay_isPaidWhole_whileItsWeekOffWorkFollowsTheShare() {
        // A Salary week-off is paid whole whether or not the worker came (AI-3), so its Salary day never shrinks; the
        // Week-off Work credit is worked out on the 300 of 540 minutes worked. A normal Salary day is its share.
        CreditRules weekOff = loader.load(request(PayStructureType.SALARY, weekOffWorked(LocalTime.of(13, 0),
                LocalTime.of(18, 0), 300)));
        CreditRules workingDay = loader.load(request(PayStructureType.SALARY, worked(LocalTime.of(13, 0),
                LocalTime.of(18, 0))));

        assertThat(weekOff.input(CreditKind.SALARY_DAY, Map.of()).credit().share()).isEqualTo(BigDecimal.ONE);
        assertThat(weekOff.input(CreditKind.WEEK_OFF_WORK, Map.of()).credit().share())
                .isEqualByComparingTo(DAY_SHIFT.share(300));
        assertThat(workingDay.input(CreditKind.SALARY_DAY, Map.of()).credit().share())
                .isEqualByComparingTo(DAY_SHIFT.share(300));
        assertThat(weekOff.workedShifts()).isEqualTo(1);
    }

    @Test
    void aSalaryWeekOffWorkedOnlyAfterTheShift_hasNoWorkedShift_soNoShiftExtraPay() {
        CreditRules rules = loader.load(request(PayStructureType.SALARY, weekOffWorked(LocalTime.of(19, 0),
                LocalTime.of(21, 0), 0)));

        assertThat(rules.workedShifts()).isZero();
        assertThat(rules.input(CreditKind.SALARY_DAY, Map.of()).credit().share()).isEqualTo(BigDecimal.ONE);
    }

    @Test
    void aPieceRateDayMadeOutsideTheShift_passesShare0_soItsUnitsArePaidWithNoFloor() {
        CreditRules rules = loader.load(request(PayStructureType.PIECE_RATE, worked(DATE, LocalTime.of(19, 0),
                LocalTime.of(22, 0), null, new BigDecimal("40"))));

        assertThat(rules.input(CreditKind.DAY, Map.of()).credit().share()).isEqualByComparingTo("0");
    }

    /**
     * A worked week-off on {@link #DATE} with these times (IST) and minutes inside the 9:00-18:00 shift, its Week-off
     * Work pay due (approved, or the week-off mode is Auto).
     */
    private static PayrollIngestionRequest.Day weekOffWorked(LocalTime checkIn, LocalTime checkOut, int minutesInShift) {
        return new PayrollIngestionRequest.Day(DATE, DayKind.WORKED, true, ATTENDANCE,
                DATE.atTime(checkIn).toInstant(IST), DATE.atTime(checkOut).toInstant(IST), null, null, minutesInShift,
                true);
    }

    @Test
    void aShiftWithNoPaidHours_isRefused() {
        PayrollIngestionRequest.Shift allLunch =
                new PayrollIngestionRequest.Shift(LocalTime.of(9, 0), LocalTime.of(10, 0), 60, false);

        assertThatThrownBy(() -> loader.load(request(PayStructureType.DAILY, allLunch, fullDay())))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("The vacancy's shift has no paid hours (its lunch break is as long as the shift).");
    }

    @Test
    void salary_hasNoHours_andOneWorkedShiftOnAWorkedDay() {
        CreditRules worked = loader.load(request(PayStructureType.SALARY, fullDay()));
        CreditRules dayOff = loader.load(request(PayStructureType.SALARY,
                PayrollIngestionRequest.Day.paidDayOff(DATE)));

        assertThat(worked.hours()).isNull();
        assertThat(worked.workedShifts()).isEqualTo(1);
        assertThat(dayOff.hours()).isNull();
        assertThat(dayOff.workedShifts()).isZero();
    }

    // ---- what stops the day -------------------------------------------------------------------------------------

    @Test
    void noLockedPayTerms_isRefused() {
        // doReturn: re-stubbing with when(...) would run the first stub's answer with null arguments.
        doReturn(Optional.empty()).when(payRules).lockedTerms(any(), any(), any());

        assertThatThrownBy(() -> loader.load(request(PayStructureType.DAILY, fullDay())))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("No locked pay terms for this vacancy on 10-Nov-2026: its pay terms start on the day it"
                        + " was published.");
        verifyNoInteractions(workers, eligibility);
    }

    @Test
    void incompletePayrollSettings_areRefusedWithTheMissingLabels() {
        when(engineSettings.engineSettings(any(), any()))
                .thenReturn(new EngineSettings(null, List.of("Normal working-day hours", "Bonus ceiling")));

        assertThatThrownBy(() -> loader.load(request(PayStructureType.DAILY, fullDay())))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("Payroll Settings are incomplete on 10-Nov-2026: set Normal working-day hours, Bonus"
                        + " ceiling.");
    }

    @Test
    void noNightShiftWindow_isRefused() {
        when(settings.nightShiftWindow(any())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> loader.load(request(PayStructureType.DAILY, fullDay())))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("The night shift window isn't set in Payroll Settings on 10-Nov-2026.");
    }

    @Test
    void aMinimumWageProblem_isRefusedWithTheProblem() {
        ApiError.FieldError problem = new ApiError.FieldError("designationId",
                "No minimum wage is set for this designation on 10-Nov-2026.");
        when(payRules.minimumWage(any(), any(), any(), any())).thenReturn(new MinimumWage(null, problem));

        assertThatThrownBy(() -> loader.load(request(PayStructureType.DAILY, fullDay())))
                .isInstanceOfSatisfying(BusinessRuleException.class, e -> {
                    assertThat(e.getMessage()).isEqualTo("No minimum wage is set for this designation on 10-Nov-2026.");
                    assertThat(e.getFieldErrors()).containsExactly(problem);
                });
        verifyNoInteractions(eligibility);
    }

    @Test
    void pieceRate_withoutApprovedUnits_isRefused() {
        assertThatThrownBy(() -> loader.load(request(PayStructureType.PIECE_RATE, fullDay())))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("The units for 10-Nov-2026 aren't approved yet.");
    }

    @Test
    void pieceRate_usesTheApprovedUnits() {
        CreditRules rules = loader.load(request(PayStructureType.PIECE_RATE,
                worked(DATE, LocalTime.of(9, 0), LocalTime.of(17, 0), null, new BigDecimal("120"))));

        assertThat(rules.units()).isEqualByComparingTo("120");
        assertThat(rules.hours()).isEqualByComparingTo("8");
    }

    @Test
    void pieceRate_rejectedUnits_loadAsZeroUnits() {
        // Plan §18 AN-4: rejected units aren't paid, but the day is still credited, with 0 units.
        CreditRules rules = loader.load(request(PayStructureType.PIECE_RATE,
                worked(DATE, LocalTime.of(9, 0), LocalTime.of(17, 0), null, BigDecimal.ZERO)));

        assertThat(rules.units()).isEqualByComparingTo("0");
    }

    // ---- the worker, the shift and the month --------------------------------------------------------------------

    @Test
    void noDateOfBirth_meansAge0() {
        when(workers.payrollProfile(any())).thenReturn(new WorkerPayrollProfile(WORKER, null, true, true));

        assertThat(loader.load(request(PayStructureType.DAILY, fullDay())).workerAge()).isZero();
    }

    @Test
    void theAge_isTheYearsReachedByTheEndOfTheMonthBefore() {
        // Born 15-May-1990: 36 by 31-Oct-2026.
        assertThat(loader.load(request(PayStructureType.DAILY, fullDay())).workerAge()).isEqualTo(36);
    }

    @Test
    void theNightShift_comesFromTheScheduledShift_notTheCheckInTimes() {
        PayrollIngestionRequest.Shift nightShift =
                new PayrollIngestionRequest.Shift(LocalTime.of(20, 0), LocalTime.of(4, 0), 60, false);

        CreditRules night = loader.load(request(PayStructureType.DAILY, nightShift, fullDay()));
        CreditRules day = loader.load(request(PayStructureType.DAILY, DAY_SHIFT,
                worked(LocalTime.of(22, 30), LocalTime.of(23, 30))));

        assertThat(night.nightShift()).isTrue();
        assertThat(day.nightShift()).isFalse();
    }

    @Test
    void daysInMonth_isAlwaysTheCalendarLength_andAFixedSettingIsOnlyKept() {
        when(settings.monthDays(any())).thenReturn(Optional.of(new MonthDays(MonthDaysMode.FIXED, 26)));
        LocalDate february = LocalDate.of(2026, 2, 10);

        CreditRules rules = loader.load(request(PayStructureType.SALARY,
                worked(february, LocalTime.of(9, 0), LocalTime.of(18, 0), null, null)));

        // Plan §16: the Fixed month-end adjustment is Phase 2, so credits use calendar days (AI-8).
        assertThat(rules.daysInMonth()).isEqualTo(28);
        assertThat(rules.monthDays()).isEqualTo(new MonthDays(MonthDaysMode.FIXED, 26));
    }

    @Test
    void noMonthDaysSetting_meansCalendar() {
        when(settings.monthDays(any())).thenReturn(Optional.empty());

        CreditRules rules = loader.load(request(PayStructureType.SALARY, fullDay()));

        assertThat(rules.monthDays()).isEqualTo(MonthDays.CALENDAR);
        assertThat(rules.daysInMonth()).isEqualTo(30);
    }

    @Test
    void overtimeHours_areTheOvertimeMinutesInHours() {
        CreditRules withOvertime = loader.load(request(PayStructureType.DAILY,
                worked(DATE, LocalTime.of(9, 0), LocalTime.of(19, 30), 90, null)));
        CreditRules without = loader.load(request(PayStructureType.DAILY, fullDay()));

        assertThat(withOvertime.overtimeHours()).isEqualByComparingTo("1.5");
        assertThat(without.overtimeHours()).isEqualByComparingTo("0");
    }

    @Test
    void theRules_carryWhatWasRead() {
        PayrollIngestionRequest request = request(PayStructureType.DAILY, fullDay());

        CreditRules rules = loader.load(request);

        assertThat(rules.request()).isSameAs(request);
        assertThat(rules.terms()).isEqualTo(terms(PayStructureType.DAILY));
        assertThat(rules.law().law()).isEqualTo(LAW);
        assertThat(rules.engine().settings()).isEqualTo(EngineFixtures.settings());
        assertThat(rules.minimumWageRateId()).isEqualTo(MINIMUM_WAGE_RATE);
        assertThat(rules.minimumDailyWage()).isEqualByComparingTo("283");
        assertThat(rules.profile().workerId()).isEqualTo(WORKER);
        assertThat(rules.eligibility()).isSameAs(decided);
        assertThat(rules.daysInMonth()).isEqualTo(30);
        assertThat(rules.workedShifts()).isEqualTo(1);
        verify(payRules).lockedTerms(VACANCY, PayStructureType.DAILY, DATE);
        verify(engineSettings).engineSettings(DATE, null);
        verify(payRules).law(terms(PayStructureType.DAILY).spec(), DESIGNATION, DATE);
        verify(payRules).minimumWage(DESIGNATION, COMPANY, ADDRESS, DATE);
        verify(workers).payrollProfile(WORKER);
        verify(eligibility).decide(WORKER, DATE, LAW);
    }

    // ---- CreditRules --------------------------------------------------------------------------------------------

    @Test
    void input_givesWorkedShiftsOnlyToASalaryDay_andOvertimeHoursOnlyToAnOvertimeCredit() {
        CreditRules rules = loader.load(request(PayStructureType.SALARY,
                worked(DATE, LocalTime.of(9, 0), LocalTime.of(19, 0), 60, null)));
        CreditRules dayOff = loader.load(request(PayStructureType.SALARY,
                PayrollIngestionRequest.Day.paidDayOff(DATE)));

        PayInput salaryDay = rules.input(CreditKind.SALARY_DAY, Map.of(EMPLOYEE_PF, new BigDecimal("1440")));
        PayInput overtime = rules.input(CreditKind.OVERTIME, Map.of());
        PayInput weekOffWork = rules.input(CreditKind.WEEK_OFF_WORK, Map.of());

        assertThat(salaryDay.credit().kind()).isEqualTo(CreditKind.SALARY_DAY);
        assertThat(salaryDay.credit().payRate()).isEqualByComparingTo("9000");
        assertThat(salaryDay.credit().daysInMonth()).isEqualTo(30);
        assertThat(salaryDay.credit().workedShifts()).isEqualTo(1);
        assertThat(salaryDay.credit().overtimeHours()).isNull();
        assertThat(salaryDay.credit().minimumDailyWage()).isEqualByComparingTo("283");
        assertThat(salaryDay.credit().workerAge()).isEqualTo(36);
        assertThat(salaryDay.credit().alreadyThisMonth(EMPLOYEE_PF)).isEqualByComparingTo("1440");
        assertThat(salaryDay.spec()).isEqualTo(terms(PayStructureType.SALARY).spec());
        assertThat(salaryDay.law()).isEqualTo(LAW);
        assertThat(salaryDay.settings()).isEqualTo(EngineFixtures.settings());
        assertThat(salaryDay.structureNotes()).containsExactly("A note from the rule checker");
        assertThat(overtime.credit().overtimeHours()).isEqualByComparingTo("1");
        assertThat(overtime.credit().workedShifts()).isEqualTo(1);
        assertThat(weekOffWork.credit().overtimeHours()).isNull();
        assertThat(dayOff.input(CreditKind.SALARY_DAY, Map.of()).credit().workedShifts()).isZero();
    }

    @Test
    void input_passesTheCategoriesTheWorkerIsNotEligibleFor() {
        when(eligibility.decide(any(), any(), any()))
                .thenReturn(new StatutoryEligibilityService.Result(Set.of(ESIC), List.of()));

        CreditRules rules = loader.load(request(PayStructureType.DAILY, fullDay()));

        assertThat(rules.input(CreditKind.DAY, Map.of()).credit().notEligibleCategoryIds()).containsExactly(ESIC);
    }

    @Test
    void cappedRowIds_areTheActiveCeilingRowsOfCategoriesThatApplyToTheWorker() {
        StatutoryLaw.Category epfWithOddRows = new StatutoryLaw.Category(EPF, "EPF", "EPF", true, true, true,
                EligibilityRule.EVERYONE, EligibilityPeriod.MONTH, List.of(
                new StatutoryLaw.Row(EMPLOYEE_PF, "Employee PF", PaidBy.WORKER, false, new BigDecimal("12"),
                        new BigDecimal("15000"), null, null),
                new StatutoryLaw.Row(EMPLOYER_EPF, "Employer EPF", PaidBy.COMPANY, true, new BigDecimal("3.67"),
                        BigDecimal.ZERO, null, null)));

        assertThat(CreditRules.cappedRowIds(LAW, Set.of())).containsExactly(EMPLOYEE_PF);
        assertThat(CreditRules.cappedRowIds(LAW, Set.of(EPF))).isEmpty();
        assertThat(CreditRules.cappedRowIds(new StatutoryLaw(List.of(epf(true, false), esic())), Set.of())).isEmpty();
        assertThat(CreditRules.cappedRowIds(new StatutoryLaw(List.of(epf(false, true))), Set.of())).isEmpty();
        // An inactive row, and a ceiling of 0, are not ceilings.
        assertThat(CreditRules.cappedRowIds(new StatutoryLaw(List.of(epfWithOddRows)), Set.of())).isEmpty();
    }

    @Test
    void rateIdOf_findsTheRateRowOfAStatutoryRow() {
        CreditRules rules = loader.load(request(PayStructureType.DAILY, fullDay()));

        assertThat(rules.rateIdOf(EMPLOYEE_PF)).contains(id("rate Employee PF"));
        assertThat(rules.rateIdOf(EMPLOYER_EPF)).isEmpty();
    }

    @Test
    void snapshotJson_keepsTheFactsTheCreditWasWorkedOutOn() {
        when(settings.monthDays(any())).thenReturn(Optional.of(new MonthDays(MonthDaysMode.FIXED, 26)));
        CreditRules rules = loader.load(request(PayStructureType.SALARY, fullDay()));

        JsonNode snapshot = json.readTree(rules.snapshotJson(CreditKind.SALARY_DAY,
                Map.of(EMPLOYEE_PF, new BigDecimal("1440"))));

        JsonNode facts = snapshot.path("facts");
        assertThat(facts.path("payRate").decimalValue()).isEqualByComparingTo("9000");
        assertThat(facts.path("daysInMonth").asInt()).isEqualTo(30);
        assertThat(facts.path("workedShifts").asInt()).isEqualTo(1);
        assertThat(facts.path("minimumDailyWage").decimalValue()).isEqualByComparingTo("283");
        assertThat(facts.path("workerAge").asInt()).isEqualTo(36);
        assertThat(facts.path("dateOfBirthMissing").asBoolean()).isFalse();
        assertThat(facts.path("nightShift").asBoolean()).isFalse();
        assertThat(facts.path("alreadyThisMonth").path(EMPLOYEE_PF.toString()).decimalValue())
                .isEqualByComparingTo("1440");
        assertThat(facts.path("inTrialWindow").asBoolean()).isFalse();
        assertThat(facts.path("trialPaid").asBoolean()).isTrue();
        assertThat(facts.path("trialPassed").asBoolean()).isTrue();
        assertThat(facts.path("minutesInShift").asInt()).isEqualTo(540);
        assertThat(facts.path("share").decimalValue()).isEqualByComparingTo("1");
        assertThat(snapshot.path("monthDays").path("mode").asString()).isEqualTo("FIXED");
        assertThat(snapshot.path("monthDays").path("days").asInt()).isEqualTo(26);
        assertThat(snapshot.path("settings").path("normalHours").decimalValue()).isEqualByComparingTo("8");
        assertThat(snapshot.path("eligibility").size()).isEqualTo(1);
        assertThat(snapshot.path("eligibility").path(0).path("categoryCode").asString()).isEqualTo("ESIC");
        assertThat(snapshot.path("structureNotes").path(0).asString()).isEqualTo("A note from the rule checker");
    }
}
