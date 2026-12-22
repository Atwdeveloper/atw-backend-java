package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayFacts;
import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayQuote;
import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayValue;
import in.anytimework.atwbackend.payroll.engine.EngineFixtures;
import in.anytimework.atwbackend.payroll.paystructure.PayStructureSeedSpecs;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.shared.api.ApiError;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.EARNED_LEAVE;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.FESTIVAL_PAY;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.NIGHT_ALLOWANCE;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.OVERTIME_PAY;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.STATUTORY_BONUS;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.WEEK_OFF_WORK_PAY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * The vacancy quote and its checks (payroll redesign step 1e), with the seeded Pay Structures
 * ({@link PayStructureSeedSpecs}), V68's law and the mockup's settings ({@link EngineFixtures}): 8 normal hours, service
 * fee 8%, GST 18%. Pure Java: no Spring, no database. The database side (version in force, minimum-wage lookup, the
 * lock) is {@code VacancyPayTermsIntegrationTest}'s.
 */
class VacancyPayQuoterTest {

    private static final LocalDate AS_OF = LocalDate.of(2026, 12, 21);
    /** ₹35.38 an hour at 8 normal hours: the minimum wage of plan §6.3's worked example. */
    private static final BigDecimal MIN_DAY_283_04 = new BigDecimal("283.04");
    private static final LegalLimits LIMITS = new LegalLimits(new BigDecimal("8.33"), new BigDecimal("7000"),
            new BigDecimal("2"), new BigDecimal("1.25"));

    // ---- fixtures -----------------------------------------------------------------------------------------------

    private static UUID id(PayStructureType type, ComponentKind kind) {
        return PayStructureSeedSpecs.id(type, kind);
    }

    private static VacancyPayFacts facts(PayStructureType type, String payRate, LocalTime start, LocalTime end,
                                         int lunchMinutes, boolean lunchPaid, Set<DayOfWeek> weekOffDays,
                                         boolean overtimeAllowed, List<VacancyPayValue> values) {
        return new VacancyPayFacts(type, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), new BigDecimal(payRate),
                start, end, lunchMinutes, lunchPaid, weekOffDays, overtimeAllowed, values, null, null);
    }

    /** A shift of exactly {@code hours} paid hours from 09:00, lunch paid, Sunday off, no overtime. */
    private static VacancyPayFacts shift(PayStructureType type, String payRate, int hours, List<VacancyPayValue> values) {
        return facts(type, payRate, LocalTime.of(9, 0), LocalTime.of(9 + hours, 0), 0, true, Set.of(DayOfWeek.SUNDAY),
                false, values);
    }

    private static VacancyPayQuote quote(VacancyPayFacts facts, BigDecimal minimumDailyWage, LegalLimits limits,
                                         boolean nightShift) {
        return quoteOn(PayStructureSeedSpecs.of(facts.vacancyType()), facts, minimumDailyWage, limits, nightShift);
    }

    /** Like {@link #quote(VacancyPayFacts, BigDecimal, LegalLimits, boolean)} on a changed copy of the seed. */
    private static VacancyPayQuote quoteOn(PayStructureSpec seeded, VacancyPayFacts facts, BigDecimal minimumDailyWage,
                                           LegalLimits limits, boolean nightShift) {
        EnginePreparation prepared = PayStructureRules.prepareForEngine(seeded);
        PayStructureSpec spec = prepared.sanitizedSpec();
        BigDecimal hours = VacancyPayQuoter.payableHours(facts.shiftStartTime(), facts.shiftEndTime(),
                facts.lunchDurationMinutes(), facts.lunchPaid());
        BigDecimal checkDays = facts.vacancyType() == PayStructureType.SALARY ? new BigDecimal("26") : null;
        return VacancyPayQuoter.quote(new VacancyPayQuoter.Context(UUID.randomUUID(), 1, AS_OF, spec,
                prepared.structureNotes(), EngineFixtures.law(spec), EngineFixtures.settings(), facts, minimumDailyWage,
                nightShift, hours, checkDays, limits, VacancyPayQuoter.valuesInForce(spec, facts.payValues()), List.of()));
    }

    private static VacancyPayQuote quote(VacancyPayFacts facts, BigDecimal minimumDailyWage) {
        return quote(facts, minimumDailyWage, LIMITS, false);
    }

    private static List<String> fields(List<ApiError.FieldError> problems) {
        return problems.stream().map(ApiError.FieldError::field).toList();
    }

    private static BigDecimal money(BigDecimal amount) {
        return amount.setScale(2, RoundingMode.HALF_UP);
    }

    // ---- the minimum-wage check (spec §6.3) ---------------------------------------------------------------------

    @Test
    @DisplayName("§6.3 example: a 4-hour ₹200 Daily shift is ₹45.28 an hour after its Benefits, above ₹35.38")
    void minimumWage_daily200_fourHours_passesAt45_28() {
        VacancyPayQuote q = quote(shift(PayStructureType.DAILY, "200", 4, List.of()), MIN_DAY_283_04);

        assertThat(q.minimumWage().applies()).isTrue();
        assertThat(q.minimumWage().passed()).isTrue();
        assertThat(q.minimumWage().hourlyWageAfterBenefits()).isEqualByComparingTo("45.28");
        assertThat(q.minimumWage().minimumHourlyWage()).isEqualByComparingTo("35.38");
        assertThat(q.minimumWage().minimumPayRate()).isNull();
        assertThat(q.blocks()).isEmpty();
        assertThat(q.payableHours()).isEqualByComparingTo("4");
    }

    @Test
    void minimumWage_dailyBelowTheFloor_blocks_andNamesTheLowestPassingRate() {
        // Basic must reach the floor 141.52 (4 h of 283.04 / 8 h) with Bonus 8.33% and EL 5% of it inside the rate:
        // 141.52 x 1.1333 = 160.384616, so the lowest passing rate is ₹160.39 a day.
        VacancyPayQuote q = quote(shift(PayStructureType.DAILY, "150", 4, List.of()), MIN_DAY_283_04);

        assertThat(q.minimumWage().passed()).isFalse();
        assertThat(q.minimumWage().minimumPayRate()).isEqualByComparingTo("160.39");
        assertThat(q.minimumWage().hourlyWageAfterBenefits()).isLessThan(new BigDecimal("35.38"));
        assertThat(q.blocks()).singleElement().asString()
                .contains("below minimum wage").contains("160.39").contains("a day");
    }

    @Test
    void minimumWage_salary_isCheckedOnTheSettingsMonthOfDays() {
        // 26 days x 8 h = 208 h; the whole ₹20,000 is the Pay Rate Breakup (Salary Benefits are on top).
        VacancyPayQuote q = quote(shift(PayStructureType.SALARY, "20000", 9, List.of()), MIN_DAY_283_04);

        assertThat(q.minimumWage().passed()).isTrue();
        assertThat(q.minimumWage().hourlyWageAfterBenefits()).isEqualByComparingTo("96.15"); // 20000 / 208
        assertThat(q.payableHours()).isNull();
        assertThat(q.assumptions().workedShifts()).isEqualTo(VacancyPayQuoter.DEFAULT_WORKED_SHIFTS);
    }

    @Test
    void minimumWage_pieceRate_isNotChecked() {
        VacancyPayQuote q = quote(shift(PayStructureType.PIECE_RATE, "1", 8, List.of()), MIN_DAY_283_04);

        assertThat(q.minimumWage().applies()).isFalse();
        assertThat(q.minimumWage().passed()).isTrue();
        assertThat(q.blocks()).isEmpty();
        assertThat(q.assumptions().units()).isEqualByComparingTo("1");
        assertThat(q.quotedFor()).contains("making 1 piece");
    }

    // ---- the company's values -----------------------------------------------------------------------------------

    @Test
    void valueProblems_validPicks_none() {
        PayStructureSpec salary = PayStructureSeedSpecs.salary();
        List<VacancyPayValue> picks = List.of(
                new VacancyPayValue(id(PayStructureType.SALARY, STATUTORY_BONUS), new BigDecimal("12.5"), null),
                new VacancyPayValue(id(PayStructureType.SALARY, OVERTIME_PAY), new BigDecimal("2"), 3));

        assertThat(VacancyPayQuoter.valueProblems(salary, picks)).isEmpty();
    }

    @Test
    void valueProblems_eachMistake_isAFieldErrorOnItsOwnIndex() {
        PayStructureSpec salary = PayStructureSeedSpecs.salary();
        UUID bonus = id(PayStructureType.SALARY, STATUTORY_BONUS);
        UUID overtime = id(PayStructureType.SALARY, OVERTIME_PAY);
        List<VacancyPayValue> picks = java.util.Arrays.asList(
                new VacancyPayValue(bonus, new BigDecimal("25"), null),                          // 0: above 20%
                new VacancyPayValue(UUID.randomUUID(), BigDecimal.ONE, null),                    // 1: unknown
                new VacancyPayValue(id(PayStructureType.SALARY, NIGHT_ALLOWANCE), BigDecimal.ZERO, null), // 2: fixed
                new VacancyPayValue(bonus, new BigDecimal("10"), null),                          // 3: sent twice
                new VacancyPayValue(id(PayStructureType.SALARY, FESTIVAL_PAY), new BigDecimal("1.00001"), null), // 4
                new VacancyPayValue(id(PayStructureType.SALARY, EARNED_LEAVE), null, null),      // 5: no value
                new VacancyPayValue(overtime, new BigDecimal("2"), 5),                           // 6: starts after 5 h
                null);                                                                           // 7: empty row

        List<ApiError.FieldError> problems = VacancyPayQuoter.valueProblems(salary, picks);

        assertThat(problems).extracting(ApiError.FieldError::field, ApiError.FieldError::message).containsExactly(
                tuple("payValues[0].value", "Bonus must be between 8.33% and 20%."),
                tuple("payValues[1].componentId", picks.get(1).componentId()
                        + " is not a company choice in the Salary Pay Structure in force."),
                tuple("payValues[2].componentId", id(PayStructureType.SALARY, NIGHT_ALLOWANCE)
                        + " is not a company choice in the Salary Pay Structure in force."),
                tuple("payValues[3].componentId", "Bonus is sent twice."),
                tuple("payValues[4].value", "Festival Pay can have at most 4 decimals."),
                tuple("payValues[5].value", "Enter a value for Earned Leave."),
                tuple("payValues[6].startsAfterHours", "Overtime must start after 0 to 4 hours."),
                tuple("payValues[7].componentId", "Choose a component."));
    }

    @Test
    void valueProblems_startsAfterOnANonOvertimeComponent_isRefused() {
        PayStructureSpec salary = PayStructureSeedSpecs.salary();

        List<ApiError.FieldError> problems = VacancyPayQuoter.valueProblems(salary, List.of(
                new VacancyPayValue(id(PayStructureType.SALARY, STATUTORY_BONUS), new BigDecimal("10"), 2)));

        assertThat(fields(problems)).containsExactly("payValues[0].startsAfterHours");
        assertThat(problems.get(0).message()).contains("Only Overtime Pay");
    }

    @Test
    void valueProblems_dailyBonusIsFixed_soItIsNotACompanyChoice() {
        PayStructureSpec daily = PayStructureSeedSpecs.daily();

        List<ApiError.FieldError> problems = VacancyPayQuoter.valueProblems(daily, List.of(
                new VacancyPayValue(id(PayStructureType.DAILY, STATUTORY_BONUS), new BigDecimal("8.33"), null)));

        assertThat(fields(problems)).containsExactly("payValues[0].componentId");
    }

    @Test
    void valuesInForce_everyBenefitAndExtraPayWithAValue_picksMarkedChosen_overtimeCarriesItsStartsAfter() {
        PayStructureSpec salary = PayStructureSeedSpecs.salary();
        UUID bonus = id(PayStructureType.SALARY, STATUTORY_BONUS);

        List<VacancyPayQuoter.InForce> inForce = VacancyPayQuoter.valuesInForce(salary, List.of(
                new VacancyPayValue(bonus, new BigDecimal("10"), null)));

        // No Pay Rate Breakup and no Cancellation Compensation (it has no value: Payroll Settings decide it).
        assertThat(inForce).extracting(v -> v.component().kind(), VacancyPayQuoter.InForce::value,
                VacancyPayQuoter.InForce::startsAfterHours, VacancyPayQuoter.InForce::chosen).containsExactlyInAnyOrder(
                tuple(STATUTORY_BONUS, new BigDecimal("10"), null, true),
                tuple(EARNED_LEAVE, new BigDecimal("1.2500"), null, false),
                tuple(OVERTIME_PAY, new BigDecimal("2.0000"), 1, false),
                tuple(NIGHT_ALLOWANCE, new BigDecimal("0.0000"), null, false),
                tuple(WEEK_OFF_WORK_PAY, new BigDecimal("1.0000"), null, false),
                tuple(FESTIVAL_PAY, new BigDecimal("2.0000"), null, false));
    }

    // ---- legal limits (spec §2.3, §2.5) -------------------------------------------------------------------------

    @Test
    void legal_bonusBelowTheLegalMinimum_blocks() {
        LegalLimits higherBonus = new LegalLimits(new BigDecimal("10"), null, new BigDecimal("2"), new BigDecimal("1.25"));

        VacancyPayQuote q = quote(shift(PayStructureType.SALARY, "20000", 9, List.of()), MIN_DAY_283_04, higherBonus, false);

        assertThat(q.blocks()).containsExactly("Bonus 8.33% is below the legal minimum 10% (§2.3).");
    }

    @Test
    void legal_salaryEarnedLeaveBelowTheFloor_blocks() {
        LegalLimits higherEl = new LegalLimits(new BigDecimal("8.33"), null, new BigDecimal("2"), new BigDecimal("1.5"));

        VacancyPayQuote q = quote(shift(PayStructureType.SALARY, "20000", 9, List.of()), MIN_DAY_283_04, higherEl, false);

        assertThat(q.blocks()).containsExactly("Earned Leave 1.25 days is below the EL floor 1.5 days.");
    }

    @Test
    void legal_overtimeBelowTheLegalMultiplier_onlyWarns_andOnlyWhenOvertimeIsAllowed() {
        List<VacancyPayValue> lowOvertime = List.of(
                new VacancyPayValue(id(PayStructureType.DAILY, OVERTIME_PAY), new BigDecimal("1.5"), null));
        VacancyPayFacts allowed = facts(PayStructureType.DAILY, "1000", LocalTime.of(9, 0), LocalTime.of(17, 0), 0, true,
                Set.of(DayOfWeek.SUNDAY), true, lowOvertime);
        VacancyPayFacts notAllowed = facts(PayStructureType.DAILY, "1000", LocalTime.of(9, 0), LocalTime.of(17, 0), 0,
                true, Set.of(DayOfWeek.SUNDAY), false, lowOvertime);

        VacancyPayQuote withOvertime = quote(allowed, MIN_DAY_283_04);
        VacancyPayQuote withoutOvertime = quote(notAllowed, MIN_DAY_283_04);

        assertThat(withOvertime.blocks()).isEmpty();
        assertThat(withOvertime.warnings()).singleElement().asString()
                .startsWith("Overtime Pay 1.5× is below the legal minimum 2× (§2.5).");
        assertThat(withOvertime.overtime()).isNotNull();
        assertThat(withOvertime.overtime().multiplier()).isEqualByComparingTo("1.5");
        assertThat(withOvertime.overtime().startsAfterHours()).isEqualTo(1);
        assertThat(withoutOvertime.warnings()).isEmpty();
        assertThat(withoutOvertime.overtime()).isNull();
    }

    @Test
    @DisplayName("§18 AJ-5: a vacancy may allow overtime only when its version has an active Overtime Pay")
    void overtime_allowedWithoutAnActiveOvertimePay_blocks_pieceRateNeverOffersIt() {
        assertThat(java.util.Arrays.stream(PayStructureType.values())
                .filter(t -> VacancyPayQuoter.overtimeOffered(PayStructureSeedSpecs.of(t))))
                .containsExactly(PayStructureType.SALARY, PayStructureType.DAILY, PayStructureType.HOURLY);

        VacancyPayFacts pieceWithOvertime = facts(PayStructureType.PIECE_RATE, "25", LocalTime.of(9, 0),
                LocalTime.of(17, 0), 0, true, Set.of(DayOfWeek.SUNDAY), true, List.of());
        VacancyPayFacts pieceWithout = facts(PayStructureType.PIECE_RATE, "25", LocalTime.of(9, 0),
                LocalTime.of(17, 0), 0, true, Set.of(DayOfWeek.SUNDAY), false, List.of());
        assertThat(quote(pieceWithOvertime, MIN_DAY_283_04).blocks()).containsExactly("Overtime can’t be allowed: the "
                + "Piece Rate Pay Structure in force has no active Overtime Pay. Turn overtime off.");
        assertThat(quote(pieceWithout, MIN_DAY_283_04).blocks()).isEmpty();

        PayStructureSpec daily = PayStructureSeedSpecs.of(PayStructureType.DAILY);
        PayStructureSpec dailyOvertimeOff = daily.withComponent(
                daily.byId(id(PayStructureType.DAILY, OVERTIME_PAY)).orElseThrow().withActive(false));
        VacancyPayFacts dailyWithOvertime = facts(PayStructureType.DAILY, "1000", LocalTime.of(9, 0),
                LocalTime.of(17, 0), 0, true, Set.of(DayOfWeek.SUNDAY), true, List.of());
        assertThat(VacancyPayQuoter.overtimeOffered(dailyOvertimeOff)).isFalse();
        assertThat(quoteOn(dailyOvertimeOff, dailyWithOvertime, MIN_DAY_283_04, LIMITS, false).blocks())
                .containsExactly("Overtime can’t be allowed: the Daily Pay Structure in force has no active Overtime "
                        + "Pay. Turn overtime off.");
        assertThat(quote(dailyWithOvertime, MIN_DAY_283_04).blocks()).as("the seed's Overtime Pay is active").isEmpty();
    }

    @Test
    void legal_missingLimits_blockWithTheSettingName() {
        VacancyPayQuote q = quote(facts(PayStructureType.SALARY, "20000", LocalTime.of(9, 0), LocalTime.of(18, 0), 0,
                true, Set.of(DayOfWeek.SUNDAY), true, List.of()), MIN_DAY_283_04, LegalLimits.none(), false);

        assertThat(q.blocks()).hasSize(3).allSatisfy(b -> assertThat(b).startsWith("No value for “"));
    }

    // ---- the quote's numbers ------------------------------------------------------------------------------------

    @Test
    @DisplayName("Example 1 through the quote: a Daily ₹1,000 day of 8 h bills ₹1,398.65; gross pay per day is ₹1,000")
    void example1_daily1000_throughTheQuote() {
        VacancyPayQuote q = quote(shift(PayStructureType.DAILY, "1000", 8, List.of()), new BigDecimal("283"));

        assertThat(q.totals().wallet()).isEqualByComparingTo("936.25");
        assertThat(q.totals().companyCost()).isEqualByComparingTo("1105.30");
        assertThat(money(q.totals().grandTotal())).isEqualByComparingTo("1398.65");
        assertThat(q.grossPayPerDay()).isEqualByComparingTo("1000"); // Bonus and EL are inside the Daily rate
        assertThat(q.quotedFor()).isEqualTo("One day: a shift of 8 h");
        assertThat(q.statutoryRows()).extracting(VacancyPayQuote.StatutoryRow::categoryCode).contains("EPF", "ESIC");
    }

    @Test
    @DisplayName("Example 1 through the quote: an Hourly ₹100 shift of 1 h bills ₹139.87; no gross pay per day")
    void example1_hourly100_throughTheQuote() {
        VacancyPayQuote q = quote(shift(PayStructureType.HOURLY, "100", 1, List.of()), new BigDecimal("283"));

        assertThat(q.totals().wallet()).isEqualByComparingTo("93.625");
        assertThat(money(q.totals().grandTotal())).isEqualByComparingTo("139.87");
        assertThat(q.grossPayPerDay()).isNull();
    }

    @Test
    void salary_grossPayPerDay_isTheCheckMonthsGrossOverItsDays() {
        // Check month of 26 days: ₹20,000 + Bonus 8.33% of Basic 10,000 (833) + EL 1.25 days of pay (20000 x 1.25 / 26).
        VacancyPayQuote q = quote(shift(PayStructureType.SALARY, "20000", 9, List.of()), MIN_DAY_283_04);

        BigDecimal el = new BigDecimal("20000").multiply(new BigDecimal("1.25")).divide(new BigDecimal("26"), 34,
                RoundingMode.HALF_UP);
        BigDecimal expected = new BigDecimal("20833").add(el).divide(new BigDecimal("26"), 6, RoundingMode.HALF_UP);
        assertThat(q.grossPayPerDay()).isEqualByComparingTo(expected);
    }

    @Test
    void paidPerEvent_eventsTheVacancyCannotHave_areMarkedNotUsed() {
        VacancyPayFacts noWeekOffNoOvertimeDayShift = facts(PayStructureType.DAILY, "1000", LocalTime.of(9, 0),
                LocalTime.of(17, 0), 0, true, Set.of(), false, List.of());

        VacancyPayQuote q = quote(noWeekOffNoOvertimeDayShift, MIN_DAY_283_04);

        assertThat(q.paidPerEvent()).filteredOn(e -> !e.used()).extracting(VacancyPayQuote.EventPay::note)
                .containsExactlyInAnyOrder("Not used: this vacancy has no week-off days.",
                        "Not used: overtime is not allowed on this vacancy.",
                        "Not used: this shift is not a night shift.");
        assertThat(q.paidPerEvent()).filteredOn(VacancyPayQuote.EventPay::used).isNotEmpty();
    }

    @Test
    void paidPerEvent_nightShift_marksTheNightRowUsed() {
        VacancyPayQuote q = quote(facts(PayStructureType.DAILY, "1000", LocalTime.of(22, 0), LocalTime.of(6, 0), 30,
                false, Set.of(DayOfWeek.SUNDAY), true, List.of()), MIN_DAY_283_04, LIMITS, true);

        assertThat(q.nightShift()).isTrue();
        assertThat(q.paidPerEvent()).filteredOn(e -> !e.used()).isEmpty();
    }

    @Test
    void valuesUsed_reportTheCompanysPick() {
        UUID festival = id(PayStructureType.DAILY, FESTIVAL_PAY);

        VacancyPayQuote q = quote(shift(PayStructureType.DAILY, "1000", 8, List.of(
                new VacancyPayValue(festival, new BigDecimal("3"), null))), MIN_DAY_283_04);

        assertThat(q.valuesUsed()).filteredOn(v -> v.componentId().equals(festival)).singleElement()
                .satisfies(v -> {
                    assertThat(v.value()).isEqualByComparingTo("3");
                    assertThat(v.chosen()).isTrue();
                });
        assertThat(q.valuesUsed()).filteredOn(v -> !v.componentId().equals(festival))
                .allSatisfy(v -> assertThat(v.chosen()).isFalse());
    }

    // ---- the shift ----------------------------------------------------------------------------------------------

    @Test
    void payableHours_subtractsAnUnpaidLunch_andWrapsOvernight() {
        assertThat(VacancyPayQuoter.payableHours(LocalTime.of(9, 0), LocalTime.of(17, 0), 30, false))
                .isEqualByComparingTo("7.5");
        assertThat(VacancyPayQuoter.payableHours(LocalTime.of(9, 0), LocalTime.of(17, 0), 30, true))
                .isEqualByComparingTo("8");
        assertThat(VacancyPayQuoter.payableHours(LocalTime.of(22, 0), LocalTime.of(6, 0), 30, false))
                .isEqualByComparingTo("7.5");
        assertThat(VacancyPayQuoter.payableHours(LocalTime.of(9, 0), LocalTime.of(9, 0), 0, true))
                .isEqualByComparingTo("24");
        assertThat(VacancyPayQuoter.payableHours(LocalTime.of(9, 0), LocalTime.of(9, 20), 45, false))
                .isNegative();
    }

    @Test
    void paidMinutes_areTheWholeMinutesThePayableHoursAreBuiltFrom() {
        // The vacancy's trial-fit check compares these exactly; 7 h 40 min in hours is 7.666...667 (rounded up).
        assertThat(VacancyPayQuoter.paidMinutes(LocalTime.of(9, 0), LocalTime.of(17, 10), 30, false)).isEqualTo(460);
        assertThat(VacancyPayQuoter.payableHours(LocalTime.of(9, 0), LocalTime.of(17, 10), 30, false))
                .isEqualByComparingTo("7.666666666666666666666666666666667");
        assertThat(VacancyPayQuoter.paidMinutes(LocalTime.of(9, 0), LocalTime.of(17, 0), 30, true)).isEqualTo(480);
        assertThat(VacancyPayQuoter.paidMinutes(LocalTime.of(22, 0), LocalTime.of(6, 0), 30, false)).isEqualTo(450);
        assertThat(VacancyPayQuoter.paidMinutes(LocalTime.of(9, 0), LocalTime.of(9, 0), 0, true)).isEqualTo(1440);
        assertThat(VacancyPayQuoter.paidMinutes(LocalTime.of(9, 0), LocalTime.of(9, 20), 45, false)).isEqualTo(-25);
    }
}
