package in.anytimework.atwbackend.payroll.engine;

import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.settings.domain.CancellationWindow;
import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityPeriod;
import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityRule;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static in.anytimework.atwbackend.payroll.engine.PayrollSpecExamplesTest.dec;
import static in.anytimework.atwbackend.payroll.engine.PayrollSpecExamplesTest.defaultWindows;
import static in.anytimework.atwbackend.payroll.engine.PayrollSpecExamplesTest.money;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The engine's small pure calculators of step 1d: {@link StatutoryAge}, {@link StatutoryEligibility},
 * {@link SalaryMonth}, {@link CancellationCompensation} and {@link StatutoryArrears}. Their worked examples are in
 * {@link PayrollSpecExamplesTest}; these are the edges.
 */
class EngineRulesTest {

    // ---- StatutoryAge -----------------------------------------------------------------------------------------------

    @ParameterizedTest
    @CsvSource({
            // born,      credit,     age for the rules
            "1968-03-10, 2026-03-09, 57",
            "1968-03-10, 2026-03-31, 57",
            "1968-03-10, 2026-04-01, 58",
            "1968-03-01, 2026-03-01, 57",  // turning 58 on the 1st still waits for the next month
            "1968-03-01, 2026-04-01, 58",
            "1968-03-31, 2026-04-01, 58",  // a birthday on the last day counts for the next month
            "1968-04-01, 2026-04-30, 57",
            "2026-03-10, 2026-03-31, 0",   // not born by the end of the previous month
            "2026-03-10, 2026-05-01, 0",
    })
    void theAgeRuleAppliesFromTheFirstOfTheMonthAfterTheBirthday(LocalDate born, LocalDate credit, int age) {
        assertThat(StatutoryAge.forRules(born, credit)).isEqualTo(age);
    }

    @Test
    void theAgeNeedsBothDates() {
        assertThatThrownBy(() -> StatutoryAge.forRules(null, LocalDate.of(2026, 1, 1)))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> StatutoryAge.forRules(LocalDate.of(1990, 1, 1), null))
                .isInstanceOf(NullPointerException.class);
    }

    // ---- StatutoryEligibility -----------------------------------------------------------------------------------

    @ParameterizedTest
    @CsvSource({
            "2026-04-01, 2026-04-01, 2026-09-30",
            "2026-09-30, 2026-04-01, 2026-09-30",
            "2026-10-01, 2026-10-01, 2027-03-31",
            "2026-12-31, 2026-10-01, 2027-03-31",
            "2027-01-01, 2026-10-01, 2027-03-31",
            "2027-03-31, 2026-10-01, 2027-03-31",
    })
    void halfYearsRunAprilToSeptemberAndOctoberToMarch(LocalDate date, LocalDate start, LocalDate end) {
        StatutoryEligibility.EligibilityWindow period = StatutoryEligibility.periodOf(EligibilityPeriod.HALF_YEAR, date);
        assertThat(period).isEqualTo(new StatutoryEligibility.EligibilityWindow(start, end));
        assertThat(period.contains(date)).isTrue();
        assertThat(period.contains(start.minusDays(1))).isFalse();
        assertThat(period.contains(end.plusDays(1))).isFalse();
    }

    @Test
    void aMonthlyPeriodIsTheCalendarMonth() {
        assertThat(StatutoryEligibility.periodOf(EligibilityPeriod.MONTH, LocalDate.of(2028, 2, 15)))
                .isEqualTo(new StatutoryEligibility.EligibilityWindow(LocalDate.of(2028, 2, 1), LocalDate.of(2028, 2, 29)));
    }

    @Test
    void aWageLimitIncludesTheLimitItself_andEveryoneIsAlwaysEligible() {
        BigDecimal limit = dec("21000");
        assertThat(StatutoryEligibility.eligible(EligibilityRule.WAGE_LIMIT, limit, dec("21000"))).isTrue();
        assertThat(StatutoryEligibility.eligible(EligibilityRule.WAGE_LIMIT, limit, dec("21000.01"))).isFalse();
        assertThat(StatutoryEligibility.eligible(EligibilityRule.EVERYONE, null, null)).isTrue();
        assertThatThrownBy(() -> StatutoryEligibility.eligible(EligibilityRule.WAGE_LIMIT, limit, null))
                .isInstanceOf(NullPointerException.class);
    }

    // ---- SalaryMonth ------------------------------------------------------------------------------------------------

    @Test
    void fixedModeNeverTakesTheMonthBelowZero() {
        // 30 unpaid absences in a 31-day month, Fixed 26: 20,000 − 30 × 20,000 ÷ 26 is below 0.
        SalaryMonth.Result r = SalaryMonth.calculate(dec("20000"), 31, 31, 30, 26);
        assertThat(r.monthTotal()).isZero();
        assertThat(money(r.creditsTotal())).isEqualByComparingTo("645.16");
        assertThat(r.adjustment()).isEqualByComparingTo(r.creditsTotal().negate());
    }

    @Test
    void anNAboveTheDaysInTheMonth_cutsLessThanTheCredits_soTheAdjustmentIsPositive() {
        // February, 28 days, Fixed 30, one unpaid absence: credits 27,000; formula 28,000 − 28,000 ÷ 30.
        SalaryMonth.Result r = SalaryMonth.calculate(dec("28000"), 28, 28, 1, 30);
        assertThat(money(r.creditsTotal())).isEqualByComparingTo("27000.00");
        assertThat(money(r.adjustment())).isEqualByComparingTo("66.67");
        assertThat(money(r.monthTotal())).isEqualByComparingTo("27066.67");
    }

    @Test
    void theSalaryMonthRefusesCountsThatCantHappen() {
        assertThatThrownBy(() -> SalaryMonth.calculate(dec("-1"), 30, 30, 0, 30)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SalaryMonth.calculate(dec("1"), 30, 31, 0, 30)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SalaryMonth.calculate(dec("1"), 30, 10, 11, 30)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SalaryMonth.calculate(dec("1"), 30, 30, 0, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThat(SalaryMonth.calculate(BigDecimal.ZERO, 30, 30, 2, 26).monthTotal()).isZero();
    }

    // ---- CancellationCompensation -------------------------------------------------------------------------------

    @ParameterizedTest
    @CsvSource({
            "24.01, 0", "24, 25", "12.5, 25", "12, 50", "3.01, 50", "3, 100", "0, 100", "-2, 100",
    })
    void withinXHoursMeansXHoursOrLess(String hoursLeft, String percent) {
        assertThat(CancellationCompensation.windowPercent(defaultWindows(), dec(hoursLeft)))
                .isEqualByComparingTo(percent);
    }

    @Test
    void oneDayWagePerType() {
        assertThat(CancellationCompensation.oneDayWage(PayStructureType.DAILY, dec("1000"), null, 0, null))
                .isEqualByComparingTo("1000");
        assertThat(CancellationCompensation.oneDayWage(PayStructureType.HOURLY, dec("100"), dec("7.5"), 0, null))
                .isEqualByComparingTo("750");
        assertThat(money(CancellationCompensation.oneDayWage(PayStructureType.SALARY, dec("30000"), null, 31, null)))
                .isEqualByComparingTo("967.74");
        // Piece Rate uses the setting, never the piece rate (a cancelled day has no pieces).
        assertThat(CancellationCompensation.oneDayWage(PayStructureType.PIECE_RATE, dec("12"), null, 0, dec("300")))
                .isEqualByComparingTo("300");
        assertThatThrownBy(() -> CancellationCompensation.oneDayWage(PayStructureType.SALARY, dec("1"), null, 0, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> CancellationCompensation.oneDayWage(PayStructureType.HOURLY, dec("1"), null, 0, null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> CancellationCompensation.windowPercent(List.<CancellationWindow>of(), dec("1")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // ---- StatutoryArrears ---------------------------------------------------------------------------------------

    @Test
    void anUnchangedRateGivesNoCorrection() {
        assertThat(StatutoryArrears.correction(dec("12345.67"), dec("3.25"), dec("3.25"))).isZero();
    }
}
