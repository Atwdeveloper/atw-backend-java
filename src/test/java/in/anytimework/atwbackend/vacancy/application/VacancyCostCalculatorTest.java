package in.anytimework.atwbackend.vacancy.application;

import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Plain JUnit tests (no mocks, no Spring context - pure arithmetic) for {@link VacancyCostCalculator}.
 */
class VacancyCostCalculatorTest {

    private static final BigDecimal STANDARD_MONTH_DAYS = new BigDecimal("26");
    private static final BigDecimal NORMAL_WORKING_DAY_HOURS = new BigDecimal("8");

    // ---- calculate(): basic chain, no bonus/EL, well under the PF ceiling -----------------------------

    @Test
    void calculate_basicCase_computesEveryStepOfTheChainCorrectly() {
        VacancyCostBreakdown breakdown = VacancyCostCalculator.calculate(VacancyType.SALARY, new BigDecimal("10000.00"),
                null, null, new BigDecimal("13.00"), new BigDecimal("3.25"), new BigDecimal("4.81"),
                new BigDecimal("15000.00"), STANDARD_MONTH_DAYS, NORMAL_WORKING_DAY_HOURS);

        assertThat(breakdown.rate()).isEqualByComparingTo("10000.00");
        assertThat(breakdown.bonus()).isEqualByComparingTo("0.00");
        assertThat(breakdown.el()).isEqualByComparingTo("0.00");
        assertThat(breakdown.employerPf()).isEqualByComparingTo("1300.00");
        assertThat(breakdown.employerEsi()).isEqualByComparingTo("325.00");
        assertThat(breakdown.gratuity()).isEqualByComparingTo("481.00");
        assertThat(breakdown.subtotal()).isEqualByComparingTo("12106.00");
    }

    @Test
    void calculate_bonusAndElSet_areIncludedInTheSubtotal() {
        VacancyCostBreakdown breakdown = VacancyCostCalculator.calculate(VacancyType.SALARY, new BigDecimal("10000.00"),
                new BigDecimal("10.00"), new BigDecimal("500.00"), new BigDecimal("13.00"), new BigDecimal("3.25"),
                new BigDecimal("4.81"), new BigDecimal("15000.00"), STANDARD_MONTH_DAYS, NORMAL_WORKING_DAY_HOURS);

        assertThat(breakdown.bonus()).isEqualByComparingTo("1000.00");
        assertThat(breakdown.el()).isEqualByComparingTo("500.00");
        // PF/ESI/gratuity bases stay payRate alone (not bonus/EL-inclusive) - see VacancyCostCalculator's own Javadoc.
        assertThat(breakdown.employerPf()).isEqualByComparingTo("1300.00");
        assertThat(breakdown.employerEsi()).isEqualByComparingTo("325.00");
        assertThat(breakdown.gratuity()).isEqualByComparingTo("481.00");
        assertThat(breakdown.subtotal()).isEqualByComparingTo("13606.00");
    }

    @Test
    void calculate_zeroPercentsAndUnsetBonusEl_subtotalEqualsRateOnly() {
        VacancyCostBreakdown breakdown = VacancyCostCalculator.calculate(VacancyType.SALARY, new BigDecimal("500.00"),
                null, null, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("15000.00"),
                STANDARD_MONTH_DAYS, NORMAL_WORKING_DAY_HOURS);

        assertThat(breakdown.employerPf()).isEqualByComparingTo("0.00");
        assertThat(breakdown.employerEsi()).isEqualByComparingTo("0.00");
        assertThat(breakdown.gratuity()).isEqualByComparingTo("0.00");
        assertThat(breakdown.subtotal()).isEqualByComparingTo("500.00");
    }

    // ---- calculate(): the PF wage ceiling, for a type whose own period IS the monthly ceiling's period -

    @Test
    void calculate_salaryAboveCeiling_cappedAtCeiling() {
        // 20000.00 > the 15000.00 ceiling (SALARY's own period IS monthly, so no conversion needed) -
        // employerPf must apply to 15000.00, not the raw 20000.00; employerEsi/gratuity stay uncapped.
        VacancyCostBreakdown breakdown = VacancyCostCalculator.calculate(VacancyType.SALARY, new BigDecimal("20000.00"),
                null, null, new BigDecimal("13.00"), new BigDecimal("3.25"), new BigDecimal("4.81"),
                new BigDecimal("15000.00"), STANDARD_MONTH_DAYS, NORMAL_WORKING_DAY_HOURS);

        assertThat(breakdown.employerPf()).isEqualByComparingTo("1950.00"); // 15000.00 x 13%
        assertThat(breakdown.employerEsi()).isEqualByComparingTo("650.00"); // 20000.00 x 3.25%, uncapped
        assertThat(breakdown.gratuity()).isEqualByComparingTo("962.00"); // 20000.00 x 4.81%, uncapped
        assertThat(breakdown.subtotal()).isEqualByComparingTo("23562.00");
    }

    @Test
    void calculate_dailyAboveCeiling_ceilingConvertedIntoDailyPeriodBeforeCapping() {
        // 700.00/day x 26 days = 18200.00 monthly-equivalent > the 15000.00 (monthly) ceiling, so the
        // ceiling itself is converted DOWN into DAILY's own period (15000.00 / 26 = 576.9230769231...)
        // before capping - NOT "convert 700 up to monthly, cap, convert back down" (mathematically
        // equivalent, but this is the simpler direction VacancyCostCalculator actually implements).
        VacancyCostBreakdown breakdown = VacancyCostCalculator.calculate(VacancyType.DAILY, new BigDecimal("700.00"),
                null, null, new BigDecimal("13.00"), new BigDecimal("3.25"), new BigDecimal("4.81"),
                new BigDecimal("15000.00"), STANDARD_MONTH_DAYS, NORMAL_WORKING_DAY_HOURS);

        // pfBase = 15000/26 = 576.9230769231 (10dp); x 13% = 75.00000000003 -> rounds to 75.00.
        assertThat(breakdown.employerPf()).isEqualByComparingTo("75.00");
        assertThat(breakdown.employerEsi()).isEqualByComparingTo("22.75"); // 700.00 x 3.25%, uncapped
        assertThat(breakdown.gratuity()).isEqualByComparingTo("33.67"); // 700.00 x 4.81%, uncapped
        assertThat(breakdown.subtotal()).isEqualByComparingTo("831.42");
    }

    @Test
    void calculate_belowCeiling_pfAppliesToTheRawWage() {
        VacancyCostBreakdown breakdown = VacancyCostCalculator.calculate(VacancyType.DAILY, new BigDecimal("400.00"),
                null, null, new BigDecimal("13.00"), BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("15000.00"),
                STANDARD_MONTH_DAYS, NORMAL_WORKING_DAY_HOURS);

        // 400.00 x 26 = 10400.00 monthly-equivalent, well under 15000.00 - no capping at all.
        assertThat(breakdown.employerPf()).isEqualByComparingTo("52.00"); // 400.00 x 13%
    }

    @Test
    void calculate_roundsHalfUp_exactMidpointRoundsAwayFromZero_notToEven() {
        // 100 x 12.345% = 12.345 exactly - an exact halfway point between 12.34 and 12.35. HALF_UP must
        // round this UP to 12.35; HALF_EVEN ("banker's rounding") would instead round it DOWN to 12.34.
        VacancyCostBreakdown breakdown = VacancyCostCalculator.calculate(VacancyType.SALARY, new BigDecimal("100.00"),
                null, null, new BigDecimal("12.345"), BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("100000.00"),
                STANDARD_MONTH_DAYS, NORMAL_WORKING_DAY_HOURS);

        assertThat(breakdown.employerPf()).isEqualByComparingTo("12.35");
        assertThat(breakdown.subtotal()).isEqualByComparingTo("112.35");
    }

    // ---- toHourlyEquivalent(): the per-type conversion the minimum-wage check relies on -----------------

    @Test
    void toHourlyEquivalent_salary_dividesByBothMonthDaysAndDayHours() {
        BigDecimal hourly = VacancyCostCalculator.toHourlyEquivalent(new BigDecimal("20800.00"), VacancyType.SALARY,
                STANDARD_MONTH_DAYS, NORMAL_WORKING_DAY_HOURS);
        assertThat(hourly).isEqualByComparingTo("100.00"); // 20800 / 26 / 8
    }

    @Test
    void toHourlyEquivalent_daily_dividesByDayHoursOnly() {
        BigDecimal hourly = VacancyCostCalculator.toHourlyEquivalent(new BigDecimal("800.00"), VacancyType.DAILY,
                STANDARD_MONTH_DAYS, NORMAL_WORKING_DAY_HOURS);
        assertThat(hourly).isEqualByComparingTo("100.00"); // 800 / 8
    }

    @Test
    void toHourlyEquivalent_hourly_isUnchanged() {
        BigDecimal hourly = VacancyCostCalculator.toHourlyEquivalent(new BigDecimal("150.00"), VacancyType.HOURLY,
                STANDARD_MONTH_DAYS, NORMAL_WORKING_DAY_HOURS);
        assertThat(hourly).isEqualByComparingTo("150.00");
    }

    @Test
    void toHourlyEquivalent_pieceRate_isUnchanged_flaggedAssumption() {
        // No principled time basis for a per-piece rate - see class Javadoc. Treated as a 1:1 no-op.
        BigDecimal hourly = VacancyCostCalculator.toHourlyEquivalent(new BigDecimal("50.00"), VacancyType.PIECE_RATE,
                STANDARD_MONTH_DAYS, NORMAL_WORKING_DAY_HOURS);
        assertThat(hourly).isEqualByComparingTo("50.00");
    }

    // ---- monthlyAmountToOwnPeriod(): the inverse conversion the PF wage ceiling relies on -----------------

    @Test
    void monthlyAmountToOwnPeriod_salary_isUnchanged() {
        BigDecimal ownPeriod = VacancyCostCalculator.monthlyAmountToOwnPeriod(new BigDecimal("15000.00"), VacancyType.SALARY,
                STANDARD_MONTH_DAYS, NORMAL_WORKING_DAY_HOURS);
        assertThat(ownPeriod).isEqualByComparingTo("15000.00");
    }

    @Test
    void monthlyAmountToOwnPeriod_daily_dividesByMonthDays() {
        BigDecimal ownPeriod = VacancyCostCalculator.monthlyAmountToOwnPeriod(new BigDecimal("15600.00"), VacancyType.DAILY,
                STANDARD_MONTH_DAYS, NORMAL_WORKING_DAY_HOURS);
        assertThat(ownPeriod).isEqualByComparingTo("600.00"); // 15600 / 26
    }

    @Test
    void monthlyAmountToOwnPeriod_hourly_dividesByMonthDaysAndDayHours() {
        BigDecimal ownPeriod = VacancyCostCalculator.monthlyAmountToOwnPeriod(new BigDecimal("15600.00"), VacancyType.HOURLY,
                STANDARD_MONTH_DAYS, NORMAL_WORKING_DAY_HOURS);
        assertThat(ownPeriod).isEqualByComparingTo("75.00"); // 15600 / 26 / 8
    }

    @Test
    void monthlyAmountToOwnPeriod_pieceRate_isUnchanged_flaggedAssumption() {
        BigDecimal ownPeriod = VacancyCostCalculator.monthlyAmountToOwnPeriod(new BigDecimal("15600.00"), VacancyType.PIECE_RATE,
                STANDARD_MONTH_DAYS, NORMAL_WORKING_DAY_HOURS);
        assertThat(ownPeriod).isEqualByComparingTo("15600.00");
    }

    // ---- toDailyEquivalent(): the per-type conversion the gross-pay-cap check relies on -------------------

    @Test
    void toDailyEquivalent_salary_dividesByStandardMonthDays() {
        BigDecimal daily = VacancyCostCalculator.toDailyEquivalent(new BigDecimal("20800.00"), VacancyType.SALARY,
                STANDARD_MONTH_DAYS);
        assertThat(daily).isEqualByComparingTo("800.00"); // 20800 / 26
    }

    @Test
    void toDailyEquivalent_daily_isUnchanged() {
        BigDecimal daily = VacancyCostCalculator.toDailyEquivalent(new BigDecimal("650.00"), VacancyType.DAILY,
                STANDARD_MONTH_DAYS);
        assertThat(daily).isEqualByComparingTo("650.00");
    }

    @Test
    void toDailyEquivalent_hourly_throwsIllegalArgument_callerMustGateByTypeFirst() {
        // The gross-pay-cap check never applies to HOURLY at all (see VacancyService.publish) - this
        // method is deliberately undefined for it rather than returning a meaningless "equivalent".
        assertThatThrownBy(() -> VacancyCostCalculator.toDailyEquivalent(new BigDecimal("150.00"), VacancyType.HOURLY,
                STANDARD_MONTH_DAYS))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void toDailyEquivalent_pieceRate_throwsIllegalArgument_callerMustGateByTypeFirst() {
        assertThatThrownBy(() -> VacancyCostCalculator.toDailyEquivalent(new BigDecimal("50.00"), VacancyType.PIECE_RATE,
                STANDARD_MONTH_DAYS))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // ---- hourlyEquivalentWageBase(): the minimum-wage comparison base, data-driven by excluded codes ------

    @Test
    void hourlyEquivalentWageBase_excludesBonusAndEl_whenBothCodesReturned() {
        BigDecimal base = VacancyCostCalculator.hourlyEquivalentWageBase(VacancyType.DAILY, new BigDecimal("800.00"),
                new BigDecimal("10.00"), new BigDecimal("40.00"), Set.of("BONUS", "EL"), STANDARD_MONTH_DAYS, NORMAL_WORKING_DAY_HOURS);

        // hourly wage = 800/8 = 100.00; hourly bonus = (800 x 10%)/8 = 80/8 = 10.00; hourly EL = 40/8 = 5.00
        assertThat(base).isEqualByComparingTo("85.00");
    }

    @Test
    void hourlyEquivalentWageBase_unmappedCode_isANoOp() {
        // "NIGHT_ALLOWANCE" has no corresponding vacancy field mapped here - a no-op, by design, so a
        // newly-ticked component needs no code change unless a field is actually added for it.
        BigDecimal base = VacancyCostCalculator.hourlyEquivalentWageBase(VacancyType.DAILY, new BigDecimal("800.00"),
                new BigDecimal("10.00"), new BigDecimal("40.00"), Set.of("NIGHT_ALLOWANCE"), STANDARD_MONTH_DAYS, NORMAL_WORKING_DAY_HOURS);

        assertThat(base).isEqualByComparingTo("100.00");
    }

    @Test
    void hourlyEquivalentWageBase_bonusPercentUnset_bonusExclusionIsANoOp() {
        // bonusPercent null ("not set") - excluding "BONUS" contributes nothing to subtract, even though
        // the code is present in the excluded set; "EL" still subtracts normally.
        BigDecimal base = VacancyCostCalculator.hourlyEquivalentWageBase(VacancyType.DAILY, new BigDecimal("800.00"),
                null, new BigDecimal("40.00"), Set.of("BONUS", "EL"), STANDARD_MONTH_DAYS, NORMAL_WORKING_DAY_HOURS);

        assertThat(base).isEqualByComparingTo("95.00"); // 100.00 - 5.00 (EL only)
    }

    @Test
    void hourlyEquivalentWageBase_noExclusions_equalsPlainHourlyEquivalent() {
        BigDecimal base = VacancyCostCalculator.hourlyEquivalentWageBase(VacancyType.HOURLY, new BigDecimal("120.00"),
                new BigDecimal("10.00"), new BigDecimal("40.00"), Set.of(), STANDARD_MONTH_DAYS, NORMAL_WORKING_DAY_HOURS);

        assertThat(base).isEqualByComparingTo("120.00");
    }
}
