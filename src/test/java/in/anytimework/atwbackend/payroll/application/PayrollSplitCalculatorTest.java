package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.payroll.application.PayrollSplitCalculator.ComponentSplit;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pure-arithmetic tests for {@link PayrollSplitCalculator} - no Spring, no mocks, no DB. These are the
 * single most important correctness gate in this whole phase: every worked example quoted in the
 * governing spec is reproduced EXACTLY (to the stated 2dp display precision the spec's own examples use;
 * this class itself keeps 6dp internally - see its own Javadoc) before any service code is trusted to
 * build on top of it.
 */
class PayrollSplitCalculatorTest {

    private static BigDecimal twoDp(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_UP);
    }

    // ================================================================================================
    // Sec 2.1 - daily/hourly worked example: rate=100/hour, bonus 8.33%, EL 5% -> 50.000/25.000/18.335/
    // 4.165/2.500, summing back to the full 100.
    // ================================================================================================

    @Test
    void splitCarveOut_reproducesSec2_1WorkedExampleExactly() {
        ComponentSplit split = PayrollSplitCalculator.splitCarveOut(
                new BigDecimal("100"), BigDecimal.ZERO, new BigDecimal("8.33"), new BigDecimal("5"), null);

        assertThat(split.basic()).isEqualByComparingTo("50.000000");
        assertThat(split.hra()).isEqualByComparingTo("25.000000");
        assertThat(split.conveyance()).isEqualByComparingTo("18.335000");
        assertThat(split.bonus()).isEqualByComparingTo("4.165000");
        assertThat(split.el()).isEqualByComparingTo("2.500000");
        // Carved out of R - the five components sum back to the full rate, per the spec's own words.
        assertThat(split.totalRemuneration()).isEqualByComparingTo("100.000000");
    }

    @Test
    void splitCarveOut_basicFloorsAtMinimumWage_whenHigherThanHalfOfGrossEarning() {
        // 50% of 100 = 50, but the minimum-wage floor for this credit is higher (60) - Basic must use the floor.
        ComponentSplit split = PayrollSplitCalculator.splitCarveOut(
                new BigDecimal("100"), new BigDecimal("60"), new BigDecimal("8.33"), new BigDecimal("5"), null);

        assertThat(split.basic()).isEqualByComparingTo("60.000000");
    }

    @Test
    void splitCarveOut_treatsNullBonusAndElAsZero() {
        ComponentSplit split = PayrollSplitCalculator.splitCarveOut(new BigDecimal("100"), BigDecimal.ZERO, null, null, null);

        assertThat(split.bonus()).isEqualByComparingTo("0.000000");
        assertThat(split.el()).isEqualByComparingTo("0.000000");
        assertThat(split.basic()).isEqualByComparingTo("50.000000");
        assertThat(split.hra()).isEqualByComparingTo("25.000000");
        assertThat(split.conveyance()).isEqualByComparingTo("25.000000");
    }

    @Test
    void splitCarveOut_capsBonusBaseAtTheBonusCeiling_notBasicItself() {
        // Basic=50 but the bonus base ceiling (already daily-converted by the caller) is only 40 -
        // bonus must be 8.33% of 40, not of 50, while HRA/Conveyance still use the UNCAPPED Basic (50).
        ComponentSplit split = PayrollSplitCalculator.splitCarveOut(
                new BigDecimal("100"), BigDecimal.ZERO, new BigDecimal("8.33"), new BigDecimal("5"), new BigDecimal("40"));

        assertThat(split.basic()).isEqualByComparingTo("50.000000");
        assertThat(split.bonus()).isEqualByComparingTo(new BigDecimal("40").multiply(new BigDecimal("8.33"))
                .divide(new BigDecimal("100"), 6, RoundingMode.HALF_UP));
        // EL is unaffected by the bonus ceiling - still 5% of the uncapped Basic.
        assertThat(split.el()).isEqualByComparingTo("2.500000");
    }

    // ================================================================================================
    // Sec 2.2 - PIECE_RATE low-earning day: E=210 -> basic 185.30, bonus 15.44, EL 9.26 (spec's own 2dp
    // display values).
    // ================================================================================================

    @Test
    void splitLowEarning_reproducesSec2_2WorkedExampleAt2dp() {
        ComponentSplit split = PayrollSplitCalculator.splitLowEarning(new BigDecimal("210"), new BigDecimal("8.33"), new BigDecimal("5"));

        assertThat(twoDp(split.basic())).isEqualByComparingTo("185.30");
        assertThat(twoDp(split.bonus())).isEqualByComparingTo("15.44");
        assertThat(twoDp(split.el())).isEqualByComparingTo("9.26");
        assertThat(split.hra()).isEqualByComparingTo("0.000000");
        assertThat(split.conveyance()).isEqualByComparingTo("0.000000");
    }

    // ================================================================================================
    // Sec 2.3 - SALARY worked example: 20,000 salary, 30-day month -> Basic 10,000 / HRA 5,000 /
    // Conveyance 5,000 / Bonus 833 / EL 833 (monthly figures - see splitSalaryMonthly's own Javadoc on
    // why the worked example is monthly, not daily).
    // ================================================================================================

    @Test
    void splitSalaryMonthly_reproducesSec2_3WorkedExampleAt2dp() {
        // dailyMinimumWage chosen low enough (200*30=6000 < 10000) that the 50%-of-salary branch wins for
        // Basic; bonusBaseCeiling left uncapped (null) here deliberately - this test isolates the core
        // split from the SEPARATE bonus-ceiling-capping behavior (see the dedicated test below).
        ComponentSplit monthly = PayrollSplitCalculator.splitSalaryMonthly(
                new BigDecimal("20000"), new BigDecimal("200"), 30, new BigDecimal("8.33"), new BigDecimal("833"), null);

        assertThat(twoDp(monthly.basic())).isEqualByComparingTo("10000.00");
        assertThat(twoDp(monthly.hra())).isEqualByComparingTo("5000.00");
        assertThat(twoDp(monthly.conveyance())).isEqualByComparingTo("5000.00");
        assertThat(twoDp(monthly.bonus())).isEqualByComparingTo("833.00");
        assertThat(twoDp(monthly.el())).isEqualByComparingTo("833.00");
        // CRITICAL DIFFERENCE from Sec 2.1: bonus/EL are ADDITIONAL on top of basic+HRA+conveyance (= S),
        // not carved out of it.
        assertThat(twoDp(monthly.basic().add(monthly.hra()).add(monthly.conveyance()))).isEqualByComparingTo("20000.00");
    }

    @Test
    void splitSalaryMonthly_basicFloorsAtMinimumWageTimesDaysInMonth_whenHigher() {
        // 50% of 20,000 = 10,000, but dailyMinimumWage*daysInMonth = 400*30 = 12,000 is higher.
        ComponentSplit monthly = PayrollSplitCalculator.splitSalaryMonthly(
                new BigDecimal("20000"), new BigDecimal("400"), 30, new BigDecimal("8.33"), new BigDecimal("833"), null);

        assertThat(twoDp(monthly.basic())).isEqualByComparingTo("12000.00");
    }

    @Test
    void perDayShare_dividesTheMonthlySplitEvenlyAcrossRealCalendarDays() {
        ComponentSplit monthly = new ComponentSplit(new BigDecimal("10000.000000"), new BigDecimal("5000.000000"),
                new BigDecimal("5000.000000"), new BigDecimal("833.000000"), new BigDecimal("833.000000"));

        ComponentSplit perDay = PayrollSplitCalculator.perDayShare(monthly, 30);

        assertThat(perDay.basic()).isEqualByComparingTo(new BigDecimal("10000").divide(new BigDecimal("30"), 6, RoundingMode.HALF_UP));
        assertThat(perDay.hra()).isEqualByComparingTo(new BigDecimal("5000").divide(new BigDecimal("30"), 6, RoundingMode.HALF_UP));
        assertThat(perDay.bonus()).isEqualByComparingTo(new BigDecimal("833").divide(new BigDecimal("30"), 6, RoundingMode.HALF_UP));
    }

    // ================================================================================================
    // Sec 3.5 bonus-base ceiling: max(BONUS_BASE_CEILING, dailyMinimumWage * daysInMonth).
    // ================================================================================================

    @Test
    void monthlyBonusBaseCeiling_usesTheConstant_whenMinimumWageFloorIsLower() {
        BigDecimal ceiling = PayrollSplitCalculator.monthlyBonusBaseCeiling(new BigDecimal("7000"), new BigDecimal("200"), 30);
        // 200*30 = 6000 < 7000 -> the constant wins.
        assertThat(ceiling).isEqualByComparingTo("7000");
    }

    @Test
    void monthlyBonusBaseCeiling_usesTheMinimumWageFloor_whenHigherThanTheConstant() {
        BigDecimal ceiling = PayrollSplitCalculator.monthlyBonusBaseCeiling(new BigDecimal("7000"), new BigDecimal("300"), 30);
        // 300*30 = 9000 > 7000 -> the minimum-wage floor wins.
        assertThat(ceiling).isEqualByComparingTo("9000");
    }

    @Test
    void dailyBonusBaseCeiling_isTheMonthlyCeilingDividedByDaysInMonth() {
        BigDecimal ceiling = PayrollSplitCalculator.dailyBonusBaseCeiling(new BigDecimal("7000"), new BigDecimal("300"), 30);
        assertThat(ceiling).isEqualByComparingTo(new BigDecimal("9000").divide(new BigDecimal("30"), 6, RoundingMode.HALF_UP));
    }

    @Test
    void splitSalaryMonthly_capsBonusBaseAtTheCeiling_notBasicItself() {
        ComponentSplit monthly = PayrollSplitCalculator.splitSalaryMonthly(new BigDecimal("20000"), new BigDecimal("200"), 30,
                new BigDecimal("8.33"), new BigDecimal("833"), new BigDecimal("9000"));

        assertThat(twoDp(monthly.basic())).isEqualByComparingTo("10000.00"); // Basic itself is unaffected.
        assertThat(twoDp(monthly.bonus())).isEqualByComparingTo("749.70"); // 8.33% of the capped 9000 base, not of 10000.
    }

    // ================================================================================================
    // Sec 2.4 - 50%-wage-test statutory-base add-back.
    // ================================================================================================

    @Test
    void statutoryBase_addsBackTheExcess_whenExcludedComponentsExceedHalfOfTotalRemuneration() {
        // basic 40 + hra 10 + conveyance 10 + bonus 25 + el 15 = 100 total. Excluded (HRA+CONVEYANCE+BONUS+EL) = 60 > 50% of 100.
        ComponentSplit split = new ComponentSplit(new BigDecimal("40"), new BigDecimal("10"), new BigDecimal("10"),
                new BigDecimal("25"), new BigDecimal("15"));

        BigDecimal statutoryBase = PayrollSplitCalculator.statutoryBase(split, Set.of("HRA", "CONVEYANCE", "BONUS", "EL"));

        assertThat(statutoryBase).isEqualByComparingTo("50.000000"); // 40 + (60 - 50) excess add-back.
    }

    @Test
    void statutoryBase_isJustBasic_whenExcludedComponentsDoNotExceedHalf() {
        ComponentSplit split = new ComponentSplit(new BigDecimal("70"), new BigDecimal("10"), new BigDecimal("5"),
                new BigDecimal("10"), new BigDecimal("5"));

        BigDecimal statutoryBase = PayrollSplitCalculator.statutoryBase(split, Set.of("HRA", "CONVEYANCE", "BONUS", "EL"));

        assertThat(statutoryBase).isEqualByComparingTo("70.000000");
    }

    @Test
    void statutoryBase_onlySumsComponentsActuallyFlaggedExcluded() {
        ComponentSplit split = new ComponentSplit(new BigDecimal("40"), new BigDecimal("10"), new BigDecimal("10"),
                new BigDecimal("25"), new BigDecimal("15"));

        // Only BONUS flagged excluded this time (25), which alone does not exceed 50% of 100.
        BigDecimal statutoryBase = PayrollSplitCalculator.statutoryBase(split, Set.of("BONUS"));

        assertThat(statutoryBase).isEqualByComparingTo("40.000000");
    }

    @Test
    void statutoryBase_withNoExcludedCodesAtAll_isJustBasic() {
        ComponentSplit split = new ComponentSplit(new BigDecimal("40"), new BigDecimal("10"), new BigDecimal("10"),
                new BigDecimal("25"), new BigDecimal("15"));

        assertThat(PayrollSplitCalculator.statutoryBase(split, Set.of())).isEqualByComparingTo("40.000000");
    }
}
