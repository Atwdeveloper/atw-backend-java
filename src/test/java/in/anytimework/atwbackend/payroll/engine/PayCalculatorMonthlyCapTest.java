package in.anytimework.atwbackend.payroll.engine;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static in.anytimework.atwbackend.payroll.engine.EngineFixtures.EMPLOYEE_PF;
import static in.anytimework.atwbackend.payroll.engine.EngineFixtures.daily;
import static in.anytimework.atwbackend.payroll.engine.EngineFixtures.run;
import static in.anytimework.atwbackend.payroll.engine.EngineFixtures.sample;
import static in.anytimework.atwbackend.payroll.engine.PayrollSpecExamplesTest.rowAmount;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link PayCalculator#monthlyCap}: the one formula for "the most a ceilinged statutory row takes in a month", shared
 * by the engine's own cap and a correction's cap (plan §18 AS, step 2a).
 */
class PayCalculatorMonthlyCapTest {

    @Test
    void employeePfAt12PercentOfThe15000Ceiling_is1800AMonth() {
        assertThat(PayCalculator.monthlyCap(new BigDecimal("15000.00"), new BigDecimal("12.0000")))
                .isEqualByComparingTo("1800");
    }

    @Test
    void anOddRate_isWorkedOutAtTheEnginesPrecision_notRounded() {
        assertThat(PayCalculator.monthlyCap(new BigDecimal("21000"), new BigDecimal("3.25")))
                .isEqualByComparingTo("682.5");
        // 1/3 % of ₹1,000 keeps its 34 significant digits: nothing is rounded to paise here.
        assertThat(PayCalculator.monthlyCap(new BigDecimal("1000"), new BigDecimal("0.3333333333333333333333333333333333")))
                .isEqualByComparingTo("3.333333333333333333333333333333333");
    }

    @Test
    void aZeroCeiling_capsAtZero() {
        assertThat(PayCalculator.monthlyCap(BigDecimal.ZERO, new BigDecimal("12"))).isEqualByComparingTo("0");
    }

    @Test
    void theEnginesOwnCap_stopsAtTheSameLimit() {
        // ₹1,000 Daily day: Employee PF would be ₹60 on its ₹500 base, but ₹1,750 of the ₹1,800 is already taken.
        PayResult result = run(daily(), sample().rate("1000").pfSoFar("1750"));

        BigDecimal cap = PayCalculator.monthlyCap(new BigDecimal("15000.00"), new BigDecimal("12.0000"));
        assertThat(rowAmount(result, EMPLOYEE_PF)).isEqualByComparingTo(cap.subtract(new BigDecimal("1750")));
    }

    @Test
    void aMissingValue_isRefused() {
        assertThatThrownBy(() -> PayCalculator.monthlyCap(null, BigDecimal.ONE))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("wageCeiling");
        assertThatThrownBy(() -> PayCalculator.monthlyCap(BigDecimal.ONE, null))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("ratePercent");
    }
}
