package in.anytimework.atwbackend.payroll.engine;

import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.PaySection;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.settings.domain.CancellationWindow;
import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityPeriod;
import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityRule;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;

import static in.anytimework.atwbackend.payroll.engine.EngineFixtures.*;
import static in.anytimework.atwbackend.payroll.paystructure.PayStructureSeedSpecs.ESIC;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.*;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The golden spec tests of step 1d (plan §15): every worked example of plan §6 through the engine and its pure
 * calculators, with the seeded Pay Structures ({@code PayStructureSeedSpecs}), V68's law and the mockup's settings
 * (8 normal hours, ceiling ₹7,000, service fee 8%, GST 18%).
 *
 * <p>Money is compared to the plan's 2 decimals where the plan gives 2 decimals, and exactly (6 decimals) where the
 * number was worked out by hand for this test. A month of Salary day credits is summed from the credits' own 6-decimal
 * amounts, as payroll will sum them (rounding once per worker at month end is Phase 2).</p>
 *
 * <p>Example 11 (trial HELD / release / forfeit) is about saving credits, not about working one out, so it is tested
 * with the credits in step 1f. Try it's own goldens (Examples 1-3, 5, 12 and 13's "Paid per event") stay in
 * {@link PayCalculatorTest}.</p>
 */
class PayrollSpecExamplesTest {

    // ---- Example 1 ----------------------------------------------------------------------------------------------

    @Test
    @DisplayName("Example 1: Hourly ₹100 nets ₹93.625; a Daily ₹1,000 day nets ₹936.25 and bills ₹1,398.65")
    void example1_hourly100_andDaily1000() {
        PayResult hour = run(hourly(), sample().rate("100").hours("1"));
        assertThat(hour.totals().wallet()).isEqualByComparingTo("93.625");
        assertThat(hour.totals().companyCost()).isEqualByComparingTo("110.53");
        assertThat(hour.totals().beforeGst()).isEqualByComparingTo("118.53");
        assertThat(money(hour.totals().grandTotal())).isEqualByComparingTo("139.87");

        PayResult day = run(daily(), sample().rate("1000"));
        assertThat(day.totals().wallet()).isEqualByComparingTo("936.25");
        assertThat(day.totals().companyCost()).isEqualByComparingTo("1105.30");
        assertThat(day.totals().fee()).isEqualByComparingTo("80");
        assertThat(money(day.totals().gst())).isEqualByComparingTo("213.35");
        assertThat(money(day.totals().grandTotal())).isEqualByComparingTo("1398.65");
    }

    // ---- Example 2 ----------------------------------------------------------------------------------------------

    @Test
    @DisplayName("Example 2: Salary ₹20,000 paid as 30 Salary day credits gives the month's numbers")
    void example2_salary20000_asThirtySalaryDays() {
        // 26 worked days and 4 week-offs: every employed day is a credit worth salary ÷ 30.
        List<PayResult> month = salaryMonth("20000", 30, 26, 4);

        assertThat(sumLine(month, BASIC_PAY)).isEqualByComparingTo("10000.00");
        assertThat(sumLine(month, ALLOWANCE)).isEqualByComparingTo("5000.00");
        assertThat(sumLine(month, BALANCE_OF_PAY_RATE)).isEqualByComparingTo("5000.00");
        assertThat(sumLine(month, STATUTORY_BONUS)).isEqualByComparingTo("833.00");
        assertThat(sumLine(month, EARNED_LEAVE)).isEqualByComparingTo("833.33");
        assertThat(sumRow(month, EMPLOYEE_PF)).isEqualByComparingTo("1299.98");
        assertThat(sumRow(month, EMPLOYEE_ESIC)).isEqualByComparingTo("81.25");
        assertThat(sum(month, r -> r.totals().addBack())).isEqualByComparingTo("833.17");
        assertThat(sum(month, r -> r.totals().wallet())).isEqualByComparingTo("18618.77");
        assertThat(sum(month, r -> r.totals().fund())).isEqualByComparingTo("1666.33");
        assertThat(sumRow(month, EMPLOYER_EPF)).isEqualByComparingTo("397.58");
        assertThat(sumRow(month, EMPLOYER_EPS)).isEqualByComparingTo("902.40");
        assertThat(sumRow(month, EDLI)).isEqualByComparingTo("54.17");
        assertThat(sumRow(month, ADMIN_CHARGES)).isEqualByComparingTo("54.17");
        assertThat(sumRow(month, EMPLOYER_ESIC)).isEqualByComparingTo("352.08");
        assertThat(sumRow(month, GRATUITY_ROW)).isEqualByComparingTo("521.08");
        assertThat(sum(month, r -> r.totals().companyCost())).isEqualByComparingTo("23947.80");
    }

    // ---- Example 3 ----------------------------------------------------------------------------------------------

    @Test
    @DisplayName("Example 3: a Piece Rate ₹210 low day squeezes Basic to ₹185.30 and nets ₹186.37, with no top-up")
    void example3_piece210_lowDay() {
        PayResult r = run(piece(), sample().rate("210").units("1"));

        assertThat(r.lowDay()).isTrue();
        assertThat(r.minWageTopUp()).isZero();
        assertThat(money(line(r, BASIC_PAY))).isEqualByComparingTo("185.30");
        assertThat(money(line(r, STATUTORY_BONUS))).isEqualByComparingTo("15.44");
        assertThat(money(line(r, EARNED_LEAVE))).isEqualByComparingTo("9.26");
        assertThat(line(r, ALLOWANCE)).isZero();
        assertThat(line(r, BALANCE_OF_PAY_RATE)).isZero();
        assertThat(money(rowAmount(r, EMPLOYEE_PF))).isEqualByComparingTo("22.24");
        assertThat(money(rowAmount(r, EMPLOYEE_ESIC))).isEqualByComparingTo("1.39");
        assertThat(money(r.totals().wallet())).isEqualByComparingTo("186.37");
    }

    // ---- Example 4 ----------------------------------------------------------------------------------------------

    @Test
    @DisplayName("Example 4: Salary month, Calendar vs Fixed 26, through the formula and through the day credits")
    void example4_salaryMonth_calendarVsFixed() {
        BigDecimal salary = new BigDecimal("20000");
        // Full 31-day month: 20,000 in both modes (today's bug, which pays worked days only: 27 × 20,000 ÷ 31).
        assertThat(money(SalaryMonth.calculate(salary, 31, 31, 0, 31).monthTotal())).isEqualByComparingTo("20000.00");
        assertThat(money(SalaryMonth.calculate(salary, 31, 31, 0, 26).monthTotal())).isEqualByComparingTo("20000.00");
        assertThat(money(salary.multiply(BigDecimal.valueOf(27)).divide(BigDecimal.valueOf(31), 6, RoundingMode.HALF_UP)))
                .isEqualByComparingTo("17419.35");

        // 2 unpaid absences.
        SalaryMonth.Result calendar = SalaryMonth.calculate(salary, 31, 31, 2, 31);
        SalaryMonth.Result fixed = SalaryMonth.calculate(salary, 31, 31, 2, 26);
        assertThat(money(calendar.monthTotal())).isEqualByComparingTo("18709.68");
        assertThat(calendar.adjustment()).isZero();
        assertThat(money(fixed.creditsTotal())).isEqualByComparingTo("18709.68");
        assertThat(money(fixed.adjustment())).isEqualByComparingTo("-248.14");
        assertThat(money(fixed.monthTotal())).isEqualByComparingTo("18461.54");

        // Joins on the 15th: 17 employed days.
        assertThat(money(SalaryMonth.calculate(salary, 31, 17, 0, 31).monthTotal())).isEqualByComparingTo("10967.74");
        assertThat(money(SalaryMonth.calculate(salary, 31, 17, 0, 26).monthTotal())).isEqualByComparingTo("10967.74");

        // The engine's Salary day credits make the same month: the week-off fix (27 worked days + 4 week-offs).
        assertThat(sum(salaryMonth("20000", 31, 27, 4), PayrollSpecExamplesTest::payRateLines))
                .isEqualByComparingTo("20000.00");
        assertThat(sum(salaryMonth("20000", 31, 25, 4), PayrollSpecExamplesTest::payRateLines))
                .isEqualByComparingTo(money(calendar.creditsTotal()));
    }

    // ---- Example 5 ----------------------------------------------------------------------------------------------

    @Test
    @DisplayName("Example 5: with ₹1,750 of Employee PF already this month, a credit deducts ₹50, then ₹0")
    void example5_pfCapAcrossCompanies() {
        // Daily ₹4,000: Employee PF would be 12% × 2,000 = 240.
        assertThat(rowAmount(run(daily(), sample().rate("4000")), EMPLOYEE_PF)).isEqualByComparingTo("240");
        assertThat(rowAmount(run(daily(), sample().rate("4000").pfSoFar("1750")), EMPLOYEE_PF)).isEqualByComparingTo("50");
        assertThat(rowAmount(run(daily(), sample().rate("4000").pfSoFar("1800")), EMPLOYEE_PF)).isZero();
    }

    // ---- Example 6 ----------------------------------------------------------------------------------------------

    @Test
    @DisplayName("Example 6: a worker who turns 58 on 10 March pays no EPS from 1 April; EPF takes the 12%")
    void example6_epsAt58_fromTheFirstOfTheNextMonth() {
        LocalDate born = LocalDate.of(1968, 3, 10);
        int ageOn31March = StatutoryAge.forRules(born, LocalDate.of(2026, 3, 31));
        int ageOn1April = StatutoryAge.forRules(born, LocalDate.of(2026, 4, 1));
        assertThat(ageOn31March).isEqualTo(57);
        assertThat(ageOn1April).isEqualTo(58);

        // Daily ₹20,000: an EPF base of ₹10,000 (wages are exactly half, so no add-back).
        PayResult march = run(daily(), sample().rate("20000").age(ageOn31March));
        PayResult april = run(daily(), sample().rate("20000").age(ageOn1April));
        assertThat(statutory(march).get(0)).startsWith("EPF base 10000.000000: Employee PF 1200.000000,");
        assertThat(rowAmount(march, EMPLOYER_EPF)).isEqualByComparingTo("367");
        assertThat(rowAmount(march, EMPLOYER_EPS)).isEqualByComparingTo("833");
        assertThat(rowAmount(april, EMPLOYER_EPF)).isEqualByComparingTo("1200");
        assertThat(rowAmount(april, EMPLOYER_EPS)).isZero();
        assertThat(april.totals().companyStatutory()).isEqualByComparingTo(march.totals().companyStatutory());
    }

    // ---- Example 7 ----------------------------------------------------------------------------------------------

    @Test
    @DisplayName("Example 7: ESIC decided on 1 April holds until 30 September, then is checked again on 1 October")
    void example7_esicHalfYear() {
        BigDecimal limit = new BigDecimal("21000");
        StatutoryEligibility.EligibilityWindow aprToSep =
                StatutoryEligibility.periodOf(EligibilityPeriod.HALF_YEAR, LocalDate.of(2026, 4, 1));
        assertThat(aprToSep).isEqualTo(new StatutoryEligibility.EligibilityWindow(
                LocalDate.of(2026, 4, 1), LocalDate.of(2026, 9, 30)));
        assertThat(StatutoryEligibility.eligible(EligibilityRule.WAGE_LIMIT, limit, new BigDecimal("18000"))).isTrue();

        // July: wages are ₹23,000 now, but July is in the period decided on 1 April, so ESIC stays.
        assertThat(aprToSep.contains(LocalDate.of(2026, 7, 15))).isTrue();
        PayResult july = run(daily(), sample().rate("1000"));
        assertThat(july.statutoryRows()).extracting(PayResult.StatutoryRow::componentId)
                .contains(EMPLOYEE_ESIC, EMPLOYER_ESIC);

        // 1 October: a new period, decided on ₹23,000: not eligible, so no ESIC on any October credit.
        StatutoryEligibility.EligibilityWindow octToMar =
                StatutoryEligibility.periodOf(EligibilityPeriod.HALF_YEAR, LocalDate.of(2026, 10, 1));
        assertThat(octToMar.end()).isEqualTo(LocalDate.of(2027, 3, 31));
        assertThat(StatutoryEligibility.eligible(EligibilityRule.WAGE_LIMIT, limit, new BigDecimal("23000"))).isFalse();
        PayResult october = run(daily(), sample().rate("1000").notEligible(ESIC));
        assertThat(october.statutoryRows()).extracting(PayResult.StatutoryRow::componentId)
                .doesNotContain(EMPLOYEE_ESIC, EMPLOYER_ESIC);
        assertThat(notes(october)).contains("NOTE: ESIC: the worker is not eligible this half-year, so there is no ESIC.");
    }

    // ---- Example 8 ----------------------------------------------------------------------------------------------

    @Test
    @DisplayName("Example 8: Salary ₹31,000 festival work = ₹1,000 day + ₹1,000 Festival Pay (2 days, never 3)")
    void example8_festival_salary() {
        PayResult day = run(salary(), sample().rate("31000").dim(31).kind(CreditKind.SALARY_DAY).shifts(1));
        PayResult festival = run(salary(), sample().rate("31000").dim(31).kind(CreditKind.FESTIVAL_WORK));

        assertThat(payRateLines(day)).isEqualByComparingTo("1000");
        assertThat(line(festival, FESTIVAL_PAY)).isEqualByComparingTo("1000");
        assertThat(payRateLines(day).add(line(festival, FESTIVAL_PAY))).isEqualByComparingTo("2000");
        // Absent on the festival: the Salary day credit is still paid (it is an employed day).
        PayResult absent = run(salary(), sample().rate("31000").dim(31).kind(CreditKind.SALARY_DAY).shifts(0));
        assertThat(payRateLines(absent)).isEqualByComparingTo("1000");
        // Festival Pay is ticked for PF / ESIC / Gratuity.
        assertThat(statutory(festival)).contains("GRATUITY base 1000.000000: Gratuity 48.100000");
        assertThat(rowAmount(festival, EMPLOYEE_PF)).isEqualByComparingTo("120");
    }

    @Test
    @DisplayName("Example 8: Daily ₹800 festival work = ₹800 + Festival Pay on the day pay (₹800 when no benefit is inside)")
    void example8_festival_daily() {
        // The plan's "₹800 + ₹800" holds when the day pay is the whole rate, i.e. no benefit is Included.
        PayStructureSpec noIncluded = edit(daily(), STATUTORY_BONUS).active(false).into(daily());
        noIncluded = edit(noIncluded, EARNED_LEAVE).active(false).into(noIncluded);
        PayResult plain = run(noIncluded, sample().rate("800").kind(CreditKind.FESTIVAL_WORK));
        assertThat(line(plain, FESTIVAL_PAY)).isEqualByComparingTo("800");

        // With the seeds, the day pay is the Breakup rows (Example 13): 800 × 933.35 ÷ 1,000 = 746.68.
        PayResult seeded = run(daily(), sample().rate("800").kind(CreditKind.FESTIVAL_WORK));
        assertThat(line(seeded, FESTIVAL_PAY)).isEqualByComparingTo("746.68");
    }

    // ---- Example 9 ----------------------------------------------------------------------------------------------

    @Test
    @DisplayName("Example 9: ESIC 0.75% → 1% from 1 April, notified 20 May: an April base of ₹10,000 gives ₹25 in May")
    void example9_arrears() {
        assertThat(StatutoryArrears.correction(new BigDecimal("10000"), new BigDecimal("0.75"), new BigDecimal("1")))
                .isEqualByComparingTo("25");
        assertThat(StatutoryArrears.correction(new BigDecimal("10000"), new BigDecimal("1"), new BigDecimal("0.75")))
                .isEqualByComparingTo("-25");
    }

    // ---- Example 10 ---------------------------------------------------------------------------------------------

    @Test
    @DisplayName("Example 10: a rate below minimum wage gets a top-up (not Piece Rate while Off); Extra Pay credits never repeat it")
    void example10_minimumWageTopUp() {
        PayResult day = run(daily(), sample().rate("250"));
        assertThat(day.minWageTopUp()).isPositive();
        assertThat(line(day, BASIC_PAY)).isEqualByComparingTo("283");
        assertThat(notes(day)).anyMatch(n -> n.startsWith("WARN: The pay rate can’t cover minimum wage"));

        // The week-off work on that day pays on the topped-up day (Basic 283, nothing left for HRA or the balance),
        // but the top-up itself belongs to the day credit.
        PayResult weekOff = run(daily(), sample().rate("250").kind(CreditKind.WEEK_OFF_WORK));
        assertThat(line(weekOff, WEEK_OFF_WORK_PAY)).isEqualByComparingTo("283");
        assertThat(weekOff.minWageTopUp()).isZero();
        assertThat(notes(weekOff)).noneMatch(n -> n.contains("minimum wage"));

        assertThat(run(piece(), sample().rate("210").units("1")).minWageTopUp()).isZero();
    }

    // ---- Example 12 ---------------------------------------------------------------------------------------------

    @Test
    @DisplayName("Example 12: an Included bonus on Basic + HRA: 50 / 25 / 6.2475 / 2.5 / 16.2525")
    void example12_includedBonusOnTwoRows() {
        PayStructureSpec spec = edit(hourly(), STATUTORY_BONUS)
                .base(id(hourly(), BASIC_PAY), id(hourly(), ALLOWANCE)).into(hourly());
        PayResult r = run(spec, sample().rate("100").hours("1"));

        assertThat(line(r, BASIC_PAY)).isEqualByComparingTo("50");
        assertThat(line(r, ALLOWANCE)).isEqualByComparingTo("25");
        assertThat(line(r, STATUTORY_BONUS)).isEqualByComparingTo("6.2475");
        assertThat(line(r, EARNED_LEAVE)).isEqualByComparingTo("2.5");
        assertThat(line(r, BALANCE_OF_PAY_RATE)).isEqualByComparingTo("16.2525");
        assertThat(r.totals().total()).isEqualByComparingTo("100");
    }

    // ---- Example 13 ---------------------------------------------------------------------------------------------

    @Test
    @DisplayName("Example 13: Daily ₹1,000 week-off work pays ₹933.35, festival work ₹933.35, one overtime hour ₹125.00")
    void example13_weekOffFestivalAndOvertimeCredits() {
        PayResult weekOff = run(daily(), sample().rate("1000").kind(CreditKind.WEEK_OFF_WORK));
        assertThat(amounts(weekOff)).containsExactly(
                "[extra] Week-off Work Pay 933.350000",
                // Decision F: the Included Bonus's base holds Week-off Work Pay, so its part is added on top.
                "[on top] Bonus 77.748055");
        assertThat(statutory(weekOff)).containsExactly(
                "EPF base 933.350000: Employee PF 112.002000, Employer EPF 34.253945, Employer EPS 77.748055, EDLI 4.666750, Admin Charges 4.666750",
                "ESIC base 933.350000: Employee ESIC 7.000125, Employer ESIC 30.333875",
                "GRATUITY base 933.350000: Gratuity 44.894135");
        assertThat(weekOff.earning()).isEqualByComparingTo("933.35");
        assertThat(weekOff.totals().addBack()).isZero();
        assertThat(weekOff.totals().wallet()).isEqualByComparingTo("892.09593");

        PayResult festival = run(daily(), sample().rate("1000").kind(CreditKind.FESTIVAL_WORK));
        assertThat(amounts(festival)).containsExactly(
                "[extra] Festival Pay 933.350000",
                "[on top] Bonus 77.748055");
        assertThat(festival.lines().get(0).formulaText()).isEqualTo(
                "(multiplier 2 − 1) × day pay, on top of that day’s pay (Basic Pay + House Rent Allowance + Conveyance Allowance)");

        PayResult overtime = run(daily(), sample().rate("1000").kind(CreditKind.OVERTIME).otHours("1"));
        assertThat(amounts(overtime)).containsExactly("[extra] Overtime Pay 125.000000");
        assertThat(overtime.lines().get(0).formulaText())
                .isEqualTo("2 × hourly rate of Basic Pay (₹125.00 an hour) × 1 h");
        // Spec §2.5: no statutory on overtime; the 50% rule adds nothing back on an overtime credit.
        assertThat(overtime.totals().addBack()).isZero();
        assertThat(overtime.totals().workerStatutory()).isZero();
        assertThat(overtime.totals().wallet()).isEqualByComparingTo("125");

        // Preview = payroll: Try it's "Paid per event" amounts are exactly what these credits pay.
        List<String> paidPerEvent = events(run(daily(), sample().rate("1000")));
        assertThat(paidPerEvent).anyMatch(e -> e.startsWith("Overtime Pay 125.000000"))
                .anyMatch(e -> e.startsWith("Week-off Work Pay 933.350000"))
                .anyMatch(e -> e.startsWith("Festival Pay 933.350000"));
    }

    // ---- Example 14 ---------------------------------------------------------------------------------------------

    @Test
    @DisplayName("Example 14 and §4.7: Cancellation Compensation by window, one-day wage per type")
    void example14_cancellationCompensation() {
        List<CancellationWindow> windows = defaultWindows();
        // Daily ₹1,000, 5 booked workers, 10 h before: 50% → ₹500 each, ₹2,500.00.
        BigDecimal percent = CancellationCompensation.windowPercent(windows, BigDecimal.TEN);
        BigDecimal daily = CancellationCompensation.oneDayWage(PayStructureType.DAILY, dec("1000"), null, 30, null);
        assertThat(percent).isEqualByComparingTo("50");
        assertThat(CancellationCompensation.share(daily, percent)).isEqualByComparingTo("500");
        assertThat(CancellationCompensation.share(daily, percent).multiply(BigDecimal.valueOf(5)))
                .isEqualByComparingTo("2500.00");

        // §4.7's table.
        BigDecimal hourly = CancellationCompensation.oneDayWage(PayStructureType.HOURLY, dec("100"), dec("8"), 30, null);
        assertThat(CancellationCompensation.share(hourly, CancellationCompensation.windowPercent(windows, dec("2"))))
                .isEqualByComparingTo("800");
        BigDecimal salary = CancellationCompensation.oneDayWage(PayStructureType.SALARY, dec("30000"), null, 30, null);
        assertThat(CancellationCompensation.share(salary, CancellationCompensation.windowPercent(windows, dec("12")))
                .multiply(BigDecimal.valueOf(2))).isEqualByComparingTo("1000");
        BigDecimal piece = CancellationCompensation.oneDayWage(PayStructureType.PIECE_RATE, dec("12"), null, 30,
                dec("300"));
        assertThat(CancellationCompensation.share(piece, CancellationCompensation.windowPercent(windows, dec("3")))
                .multiply(BigDecimal.valueOf(4))).isEqualByComparingTo("1200");
        assertThat(CancellationCompensation.windowPercent(windows, dec("30"))).isZero();
        // Shortening at 14:00 to today: the first removed day starts in 19 h (25%) → 5 × ₹250 = ₹1,250.00, also with
        // an extra "within 48 h: 10%" window, because only the first removed day counts.
        assertThat(CancellationCompensation.share(daily, CancellationCompensation.windowPercent(windows, dec("19")))
                .multiply(BigDecimal.valueOf(5))).isEqualByComparingTo("1250");
        List<CancellationWindow> with48 = List.of(new CancellationWindow(null, dec("0")),
                new CancellationWindow(dec("48"), dec("10")), windows.get(1), windows.get(2), windows.get(3));
        assertThat(CancellationCompensation.windowPercent(with48, dec("19"))).isEqualByComparingTo("25");
        assertThat(CancellationCompensation.windowPercent(with48, dec("43"))).isEqualByComparingTo("10");
    }

    // ---- helpers ------------------------------------------------------------------------------------------------

    /** The seeded windows (V70): 0% (none / over 24 h), 25% within 24 h, 50% within 12 h, 100% within 3 h. */
    static List<CancellationWindow> defaultWindows() {
        return List.of(new CancellationWindow(null, dec("0")), new CancellationWindow(dec("24"), dec("25")),
                new CancellationWindow(dec("12"), dec("50")), new CancellationWindow(dec("3"), dec("100")));
    }

    /** A Salary month as payroll pays it: one Salary day credit per worked day and per week-off. */
    static List<PayResult> salaryMonth(String salary, int dim, int workedDays, int weekOffs) {
        List<PayResult> credits = new ArrayList<>();
        for (int i = 0; i < workedDays + weekOffs; i++) {
            credits.add(run(salary(), sample().rate(salary).dim(dim).kind(CreditKind.SALARY_DAY)
                    .shifts(i < workedDays ? 1 : 0)));
        }
        return credits;
    }

    /** The Pay Rate Breakup lines of one credit (what the pay rate itself pays). */
    static BigDecimal payRateLines(PayResult r) {
        return r.lines().stream()
                .filter(l -> l.section() == PaySection.PAY_RATE_BREAKUP)
                .map(PayResult.Line::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** The amount of the line(s) of one component kind in one credit (0 when it has none). */
    static BigDecimal line(PayResult r, ComponentKind kind) {
        return r.lines().stream().filter(l -> l.kind() == kind).map(PayResult.Line::amount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** The amount of one statutory row in one credit (0 when it has none). */
    static BigDecimal rowAmount(PayResult r, UUID rowId) {
        return r.statutoryRows().stream().filter(s -> s.componentId().equals(rowId)).map(PayResult.StatutoryRow::amount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static BigDecimal sumLine(List<PayResult> credits, ComponentKind kind) {
        return sum(credits, r -> line(r, kind));
    }

    private static BigDecimal sumRow(List<PayResult> credits, UUID rowId) {
        return sum(credits, r -> rowAmount(r, rowId));
    }

    /** The month's sum of the credits' own 6-decimal amounts, shown to 2 decimals. */
    private static BigDecimal sum(List<PayResult> credits, Function<PayResult, BigDecimal> amount) {
        return money(credits.stream().map(amount).reduce(BigDecimal.ZERO, BigDecimal::add));
    }

    /** One text per line, without the formula: {@code [tag] name amount}. */
    static List<String> amounts(PayResult r) {
        return lines(r).stream().map(text -> text.substring(0, text.indexOf(" | "))).toList();
    }

    static BigDecimal money(BigDecimal amount) {
        return amount.setScale(2, RoundingMode.HALF_UP);
    }

    static BigDecimal dec(String value) {
        return new BigDecimal(value);
    }
}
