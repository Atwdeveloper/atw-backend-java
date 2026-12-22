package in.anytimework.atwbackend.payroll.engine;

import in.anytimework.atwbackend.payroll.paystructure.PayStructureSeedSpecs;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayEvent;
import in.anytimework.atwbackend.payroll.paystructure.domain.PaySection;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;
import org.assertj.core.data.Offset;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static in.anytimework.atwbackend.payroll.engine.EngineFixtures.*;
import static in.anytimework.atwbackend.payroll.engine.PayrollSpecExamplesTest.amounts;
import static in.anytimework.atwbackend.payroll.engine.PayrollSpecExamplesTest.line;
import static in.anytimework.atwbackend.payroll.engine.PayrollSpecExamplesTest.rowAmount;
import static in.anytimework.atwbackend.payroll.paystructure.PayStructureSeedSpecs.EPF;
import static in.anytimework.atwbackend.payroll.paystructure.PayStructureSeedSpecs.ESIC;
import static in.anytimework.atwbackend.payroll.paystructure.PayStructureSeedSpecs.GRATUITY;
import static in.anytimework.atwbackend.payroll.paystructure.domain.CalculationMethod.FLAT_AMOUNT;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The engine's real-credit kinds (step 1d, {@link CreditKind}): Salary day credits, the Extra Pay credits (overtime,
 * week-off work, festival work) and the per-row running totals. The worked examples themselves are in
 * {@link PayrollSpecExamplesTest}.
 */
class PayCalculatorCreditTest {

    /** Six decimals per credit, summed over a month: the sum may differ from the exact month by this much. */
    private static final BigDecimal MONTH_TOLERANCE = new BigDecimal("0.00005");

    // ---- which credit fits which structure ------------------------------------------------------------------------

    @Test
    void aCreditKindMustFitTheStructuresType() {
        assertThatThrownBy(() -> run(daily(), sample().rate("1000").kind(CreditKind.SALARY_DAY)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("A SALARY_DAY credit does not fit a Daily Pay Structure");
        assertThatThrownBy(() -> run(hourly(), sample().rate("100").kind(CreditKind.SALARY_MONTH)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> run(salary(), sample().rate("30000").kind(CreditKind.DAY)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("A DAY credit does not fit a Salary Pay Structure");
    }

    @ParameterizedTest
    @EnumSource(PayStructureType.class)
    void everyExtraPayCreditFitsEveryType(PayStructureType type) {
        PayStructureSpec spec = PayStructureSeedSpecs.of(type);
        for (CreditKind kind : List.of(CreditKind.OVERTIME, CreditKind.WEEK_OFF_WORK, CreditKind.FESTIVAL_WORK)) {
            PayResult r = run(spec, sample().rate("500").units("2").kind(kind).otHours("1"));
            assertThat(r.hasError()).isFalse();
            assertThat(r.lines()).allSatisfy(l -> assertThat(l.section()).isNotEqualTo(PaySection.PAY_RATE_BREAKUP));
            // The event's own Extra Pay line is there exactly when the structure has an item for it (Piece Rate has no
            // Overtime Pay, so its overtime credit pays nothing).
            boolean hasItem = spec.section(PaySection.EXTRA_PAY).stream()
                    .anyMatch(c -> c.active() && PayUnits.eventOf(c) == kind.event());
            assertThat(r.lines().stream().anyMatch(l -> l.section() == PaySection.EXTRA_PAY))
                    .as(type + " " + kind).isEqualTo(hasItem);
        }
    }

    @Test
    void theCreditRefusesValuesNothingCanComputeWith() {
        assertThatThrownBy(() -> sample().rate("30000").kind(CreditKind.SALARY_DAY).shifts(2).build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("A Salary day has 0 or 1 worked shift, not 2");
        assertThatThrownBy(() -> sample().rate("1000").kind(CreditKind.OVERTIME).build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("An overtime credit needs its hours (0 or more)");
        assertThatThrownBy(() -> sample().rate("1000").kind(CreditKind.OVERTIME).otHours("-1").build())
                .isInstanceOf(IllegalArgumentException.class);
    }

    // ---- Salary day credits ---------------------------------------------------------------------------------------

    @Test
    void thirtySalaryDays_addUpToTryItsSalaryMonth_lineByLineAndRowByRow() {
        // A site allowance per shift checks the shift events too: 30 worked days = 30 shifts.
        PayStructureSpec spec = siteAllowance(7).into(salary());
        PayResult month = run(spec, sample().rate("20000").shifts(30));
        List<PayResult> days = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            days.add(run(spec, sample().rate("20000").kind(CreditKind.SALARY_DAY).shifts(1)));
        }

        Map<String, BigDecimal> summed = new HashMap<>();
        days.forEach(d -> d.lines().forEach(l -> summed.merge(l.name() + (l.extraPayPart() ? " part" : ""),
                l.amount(), BigDecimal::add)));
        month.lines().forEach(l -> assertThat(summed.get(l.name() + (l.extraPayPart() ? " part" : "")))
                .as(l.name()).isCloseTo(l.amount(), Offset.offset(MONTH_TOLERANCE)));
        month.statutoryRows().forEach(r -> assertThat(days.stream().map(d -> rowAmount(d, r.componentId()))
                .reduce(BigDecimal.ZERO, BigDecimal::add))
                .as(r.name()).isCloseTo(r.amount(), Offset.offset(MONTH_TOLERANCE)));
        assertThat(days.stream().map(d -> d.totals().companyCost()).reduce(BigDecimal.ZERO, BigDecimal::add))
                .isCloseTo(month.totals().companyCost(), Offset.offset(MONTH_TOLERANCE));
        assertThat(line(month, OTHER_EXTRA_PAY)).isEqualByComparingTo("1500");
    }

    @Test
    void aSalaryDayIsSalaryOverDaysInMonth_withOneDaysMinimumWageAsItsFloor() {
        PayResult r = run(salary(), sample().rate("31000").dim(31).kind(CreditKind.SALARY_DAY).shifts(1));
        assertThat(r.earning()).isEqualByComparingTo("1000");
        assertThat(r.minimumWageFloor()).isEqualByComparingTo("283");
        // EL is 1.25 days of pay a month: one day's share is 1.25 × 1,000 ÷ 31.
        assertThat(line(r, EARNED_LEAVE)).isEqualByComparingTo("40.322581");
    }

    @Test
    void aSalaryDayWithoutAShift_paysTheDayButNoShiftExtraPay() {
        PayStructureSpec spec = siteAllowance(7).into(salary());
        PayResult weekOff = run(spec, sample().rate("30000").kind(CreditKind.SALARY_DAY).shifts(0).night(true));
        PayResult worked = run(spec, sample().rate("30000").kind(CreditKind.SALARY_DAY).shifts(1));

        assertThat(weekOff.earning()).isEqualByComparingTo("1000");
        assertThat(line(weekOff, OTHER_EXTRA_PAY)).isZero();
        assertThat(notes(weekOff)).noneMatch(n -> n.contains("Night shift"));
        assertThat(line(worked, OTHER_EXTRA_PAY)).isEqualByComparingTo("50");
    }

    @Test
    void aMonthlyFlatAmountBenefit_isSpreadOverTheSalaryDays() {
        PayStructureSpec spec = create(OTHER_BENEFIT, "Phone Benefit").order(8).method(FLAT_AMOUNT).value("500")
                .into(salary());
        PayResult day = run(spec, sample().rate("30000").kind(CreditKind.SALARY_DAY).shifts(1));
        assertThat(line(day, OTHER_BENEFIT)).isEqualByComparingTo("16.666667");
        assertThat(line(run(spec, sample().rate("30000")), OTHER_BENEFIT)).isEqualByComparingTo("500");
    }

    // ---- Extra Pay credits ----------------------------------------------------------------------------------------

    @Test
    void anExtraPayCredit_paysOnlyItsOwnEvent_neverTheShiftOrNightExtraPay() {
        PayStructureSpec spec = siteAllowance(7).into(daily());
        spec = edit(spec, NIGHT_ALLOWANCE).value("100").into(spec);
        PayResult r = run(spec, sample().rate("1000").kind(CreditKind.WEEK_OFF_WORK).night(true));

        assertThat(amounts(r)).containsExactly("[extra] Week-off Work Pay 933.350000", "[on top] Bonus 77.748055");
        assertThat(r.minWageTopUp()).isZero();
        assertThat(r.lowDay()).isFalse();
    }

    @Test
    void anOtherExtraPaySetToAnEvent_isAnExtraLineOnThatEventsCredit() {
        PayStructureSpec spec = create(OTHER_EXTRA_PAY, "Sunday Bonus").order(7).method(FLAT_AMOUNT).value("100")
                .paidWhen(PayEvent.WEEK_OFF_WORKED).into(daily());
        spec = create(OTHER_EXTRA_PAY, "Festival Sweets").order(8).method(FLAT_AMOUNT).value("40")
                .paidWhen(PayEvent.FESTIVAL_WORKED).into(spec);

        PayResult weekOff = run(spec, sample().rate("1000").kind(CreditKind.WEEK_OFF_WORK));
        PayResult festival = run(spec, sample().rate("1000").kind(CreditKind.FESTIVAL_WORK));
        PayResult day = run(spec, sample().rate("1000"));

        assertThat(amounts(weekOff)).contains("[extra] Sunday Bonus 100.000000").noneMatch(a -> a.contains("Sweets"));
        // Only Festival Pay itself is "(multiplier − 1)": any other item set to festival worked pays its full value.
        assertThat(amounts(festival)).contains("[extra] Festival Sweets 40.000000").noneMatch(a -> a.contains("Sunday"));
        assertThat(line(day, OTHER_EXTRA_PAY)).isZero();
    }

    @Test
    void onAnExtraPayCredit_onlyPercentBenefitsOnThePaidExtraPayPay_daysOfPayAndFlatPayNothing() {
        // Salary seeds: Bonus 8.33% of Basic + Week-off Work Pay + Festival Pay, on top; EL 1.25 days of pay.
        PayStructureSpec spec = create(OTHER_BENEFIT, "Phone Benefit").order(8).method(FLAT_AMOUNT).value("500")
                .into(salary());
        PayResult r = run(spec, sample().rate("30000").kind(CreditKind.WEEK_OFF_WORK));

        assertThat(amounts(r)).containsExactly(
                "[extra] Week-off Work Pay 1000.000000",
                "[on top] Bonus 83.300000");
        assertThat(r.earning()).isEqualByComparingTo("1000");
    }

    @Test
    void overtimeCredits_payTheHoursOnTheDaysHourlyRate_forSalaryToo() {
        PayResult daily = run(daily(), sample().rate("1000").kind(CreditKind.OVERTIME).otHours("1.5"));
        assertThat(line(daily, OVERTIME_PAY)).isEqualByComparingTo("187.5");
        assertThat(daily.lines().get(0).formulaText())
                .isEqualTo("2 × hourly rate of Basic Pay (₹125.00 an hour) × 1.5 h");

        // Salary ₹30,000 / 30 days: a day's Basic is 500, over the 8 normal hours, × 2 = 125 an hour.
        PayResult salary = run(salary(), sample().rate("30000").kind(CreditKind.OVERTIME).otHours("2"));
        assertThat(line(salary, OVERTIME_PAY)).isEqualByComparingTo("250");
        assertThat(run(salary(), sample().rate("30000")).overtimePerHour()).isEqualByComparingTo("125");

        PayResult none = run(daily(), sample().rate("1000").kind(CreditKind.OVERTIME).otHours("0"));
        assertThat(line(none, OVERTIME_PAY)).isZero();
    }

    // ---- part days: the share of the shift (plan §18 AJ-8) ------------------------------------------------------

    /** Every line and statutory row of a part day is the whole day's × the share (the engine is linear in it). */
    private static void assertScaled(PayResult part, PayResult whole, BigDecimal share) {
        Offset<BigDecimal> rounding = Offset.offset(new BigDecimal("0.000002"));
        assertThat(part.lines()).hasSameSizeAs(whole.lines());
        for (int i = 0; i < whole.lines().size(); i++) {
            assertThat(part.lines().get(i).amount()).as(whole.lines().get(i).name())
                    .isCloseTo(whole.lines().get(i).amount().multiply(share), rounding);
        }
        whole.statutoryRows().forEach(r -> assertThat(rowAmount(part, r.componentId())).as(r.name())
                .isCloseTo(r.amount().multiply(share), rounding));
    }

    private static BigDecimal rupees(BigDecimal amount) {
        return amount.setScale(2, java.math.RoundingMode.HALF_UP);
    }

    @Test
    void thePlansPartDayExamples_onADaily800AndASalaryDayOf1000() {
        // 9:00-18:00 with a 1-hour unpaid lunch = 540 shift minutes.
        assertThat(rupees(run(daily(), sample().rate("800").share(300, 540)).earning())).isEqualByComparingTo("444.44");
        assertThat(rupees(run(daily(), sample().rate("800").share(524, 540)).earning())).isEqualByComparingTo("776.30");
        assertThat(rupees(run(daily(), sample().rate("800").share(480, 540)).earning())).isEqualByComparingTo("711.11");
        PayResult salaryDay = run(salary(), sample().rate("30000").kind(CreditKind.SALARY_DAY).shifts(1).share(300, 540));
        assertThat(rupees(salaryDay.earning())).isEqualByComparingTo("555.56");
    }

    @Test
    void aPartDailyDay_isTheWholeDayScaledByTheShare_floorIncluded() {
        BigDecimal share = new BigDecimal(300).divide(new BigDecimal(540), PayCalculator.MC);
        PayResult whole = run(daily(), sample().rate("800"));
        PayResult part = run(daily(), sample().rate("800").share(300, 540));

        assertScaled(part, whole, share);
        assertThat(part.minimumWageFloor()).isCloseTo(whole.minimumWageFloor().multiply(share),
                Offset.offset(new BigDecimal("0.000001")));
    }

    @Test
    void aPartSalaryDay_isTheWholeSalaryDayScaledByTheShare() {
        BigDecimal share = new BigDecimal(270).divide(new BigDecimal(540), PayCalculator.MC);
        PayResult whole = run(salary(), sample().rate("31000").dim(31).kind(CreditKind.SALARY_DAY).shifts(1));
        PayResult part = run(salary(), sample().rate("31000").dim(31).kind(CreditKind.SALARY_DAY).shifts(1)
                .share(270, 540));

        assertScaled(part, whole, share);
        assertThat(part.minimumWageFloor()).isEqualByComparingTo("141.5"); // one day's 283 × 1/2
    }

    @Test
    void anHourlyPartDay_paysTheRateTimesTheShiftsPaidHoursTimesTheShare() {
        // ₹100 an hour, 8 paid hours, present 270 of 540 minutes = 4 paid hours.
        PayResult r = run(hourly(), sample().rate("100").share(270, 540));

        assertThat(r.earning()).isEqualByComparingTo("400");
        assertThat(r.minimumWageFloor()).isEqualByComparingTo("141.5");
    }

    @Test
    void aPieceRatePartDay_stillEarnsPerUnit_onlyItsFloorShrinks() {
        PayResult whole = run(piece(), sample().rate("5").units("40"));
        PayResult part = run(piece(), sample().rate("5").units("40").share(270, 540));

        assertThat(part.earning()).isEqualByComparingTo(whole.earning()).isEqualByComparingTo("200");
        assertThat(part.minimumWageFloor()).isEqualByComparingTo("141.5");
        assertThat(whole.minimumWageFloor()).isEqualByComparingTo("283");
    }

    @Test
    void theMinimumWageTopUpOfAPartDay_isTheWholeDaysTopUpTimesTheShare() {
        PayResult whole = run(daily(), sample().rate("300"));
        PayResult part = run(daily(), sample().rate("300").share(270, 540));

        assertThat(whole.minWageTopUp()).isPositive();
        assertThat(part.minWageTopUp()).isCloseTo(whole.minWageTopUp().divide(new BigDecimal("2")),
                Offset.offset(new BigDecimal("0.000001")));
    }

    @Test
    void aPartDaysOvertimeHourlyRate_isTheWholeDays() {
        assertThat(run(daily(), sample().rate("1000").share(270, 540)).overtimePerHour())
                .isEqualByComparingTo(run(daily(), sample().rate("1000")).overtimePerHour())
                .isEqualByComparingTo("125");
        assertThat(run(salary(), sample().rate("30000").kind(CreditKind.SALARY_DAY).shifts(1).share(270, 540))
                .overtimePerHour()).isEqualByComparingTo("125");
    }

    @Test
    void aWeekOffWorkCreditOnAPartDay_isWorkedOutOnThePartDaysPay() {
        BigDecimal share = new BigDecimal(300).divide(new BigDecimal(540), PayCalculator.MC);
        PayResult whole = run(daily(), sample().rate("1000").kind(CreditKind.WEEK_OFF_WORK));
        PayResult part = run(daily(), sample().rate("1000").kind(CreditKind.WEEK_OFF_WORK).share(300, 540));

        assertThat(line(whole, WEEK_OFF_WORK_PAY)).isPositive();
        assertScaled(part, whole, share);
    }

    @Test
    void aPieceRateDayOutsideTheShift_share0_stillEarnsItsUnits_withNoFloorAndNoShiftExtraPay() {
        // Units made after the shift ended (plan §18 AM-3): paid per unit; no minute of the shift, so no minimum-wage
        // floor and no per-shift Extra Pay.
        PayStructureSpec spec = create(OTHER_EXTRA_PAY, "Shift Meal").order(9).method(FLAT_AMOUNT).value("50")
                .paidWhen(PayEvent.EVERY_SHIFT).into(piece());
        PayResult inShift = run(spec, sample().rate("5").units("40"));
        PayResult outside = run(spec, sample().rate("5").units("40").share(0, 540));

        assertThat(outside.hasError()).isFalse();
        assertThat(outside.earning()).isEqualByComparingTo(inShift.earning()).isEqualByComparingTo("200");
        assertThat(outside.minimumWageFloor()).isZero();
        assertThat(line(inShift, OTHER_EXTRA_PAY)).isEqualByComparingTo("50");
        assertThat(outside.lines()).noneMatch(l -> l.section() == PaySection.EXTRA_PAY);
    }

    @Test
    void anHourlyFlatAmountBenefit_isPerPaidHourWorked_soAPartDayGetsItsShare() {
        // ₹10 per paid hour on 8 paid hours = ₹80 a whole day; present 9:00-11:00 (120 of 540 minutes) = 1.78 hours.
        PayStructureSpec spec = create(OTHER_BENEFIT, "Tool Benefit").order(8).method(FLAT_AMOUNT).value("10")
                .into(hourly());

        assertThat(line(run(spec, sample().rate("100")), OTHER_BENEFIT)).isEqualByComparingTo("80");
        assertThat(line(run(spec, sample().rate("100").share(120, 540)), OTHER_BENEFIT))
                .isEqualByComparingTo("17.777778");
    }

    @Test
    void aDailyFlatAmountBenefit_isPerDay_soAPartDayGetsItWhole() {
        // Plan §18 AM-6, for review: a flat amount per day or per shift is paid whole on a part day.
        PayStructureSpec spec = create(OTHER_BENEFIT, "Tea Benefit").order(8).method(FLAT_AMOUNT).value("20")
                .into(daily());

        assertThat(line(run(spec, sample().rate("800").share(300, 540)), OTHER_BENEFIT)).isEqualByComparingTo("20");
    }

    @Test
    void theShareMustBeFrom0To1_andAnOvertimeCreditsIsAlways1() {
        assertThatThrownBy(() -> sample().rate("800").share(-1, 540).build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("share must be from 0 to 1, not -0.00185");
        assertThatThrownBy(() -> sample().rate("800").share(541, 540).build())
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(sample().rate("800").share(0, 540).build().share()).isZero();
        assertThatThrownBy(() -> sample().rate("800").kind(CreditKind.OVERTIME).otHours("1").share(270, 540).build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("An overtime credit is paid per hour on the whole day's rate, so its share is 1, not 0.5");
        assertThat(sample().rate("800").build().share()).isEqualTo(BigDecimal.ONE);
    }

    @Test
    void anOvertimeLineTickedForEpf_getsEpfOnTheLineOnly_neverTheAddBack() {
        PayStructureSpec spec = edit(daily(), OVERTIME_PAY).ticks(EPF).into(daily());
        PayResult r = run(spec, sample().rate("1000").kind(CreditKind.OVERTIME).otHours("1"));

        assertThat(r.totals().addBack()).isZero();
        assertThat(statutory(r).get(0)).startsWith("EPF base 125.000000: Employee PF 15.000000,");
        assertThat(statutory(r)).contains("ESIC base 0.000000: Employee ESIC 0.000000, Employer ESIC 0.000000");
    }

    @Test
    void aLowDaysExtraPayCredit_neverRepeatsTheLowDayFlagOrItsNote() {
        PayResult r = run(piece(), sample().rate("210").units("1").kind(CreditKind.WEEK_OFF_WORK));
        assertThat(r.lowDay()).isFalse();
        assertThat(notes(r)).noneMatch(n -> n.contains("Low-earning day"));
        // The day pay is the squeezed day: Basic 210 ÷ 1.1333 = 185.30, nothing for HRA or the balance.
        assertThat(line(r, WEEK_OFF_WORK_PAY)).isEqualByComparingTo("185.299568");
    }

    @ParameterizedTest
    @EnumSource(PayStructureType.class)
    void tryItsPaidPerEventAmounts_areWhatTheExtraPayCreditsPay(PayStructureType type) {
        PayStructureSpec spec = PayStructureSeedSpecs.of(type);
        String rate = type == PayStructureType.SALARY ? "26000" : type == PayStructureType.HOURLY ? "120" : "900";
        PayResult preview = run(spec, sample().rate(rate).units("1").hours("8"));

        Map<PayEvent, CreditKind> credits = Map.of(PayEvent.OVERTIME_HOURS, CreditKind.OVERTIME,
                PayEvent.WEEK_OFF_WORKED, CreditKind.WEEK_OFF_WORK, PayEvent.FESTIVAL_WORKED, CreditKind.FESTIVAL_WORK);
        for (PayResult.EventRow event : preview.eventRows()) {
            CreditKind kind = credits.get(event.event());
            if (kind == null) {
                continue;
            }
            PayResult credit = run(spec, sample().rate(rate).units("1").hours("8").kind(kind).otHours("1"));
            BigDecimal paid = credit.lines().stream().filter(l -> l.componentId().equals(event.componentId()))
                    .map(PayResult.Line::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
            assertThat(paid).as(type + " " + event.name()).isEqualByComparingTo(event.amount());
        }
    }

    // ---- running totals ---------------------------------------------------------------------------------------------

    @Test
    void everyRowWithACeiling_usesItsOwnRunningTotal_companyRowsToo() {
        StatutoryLaw.Category esicWithCeiling = withRows(esic(true),
                row(EMPLOYER_ESIC, "Employer ESIC", PaidBy.COMPANY, "3.2500", "21000.00", null, null));
        StatutoryLaw law = new StatutoryLaw(List.of(epf(true), esicWithCeiling, gratuity(true)));

        // Employer ESIC would be 16.25; it already took 680 of its 682.50 this month, so it takes 2.50.
        PayResult r = run(daily(), sample().rate("1000").already(EMPLOYER_ESIC, "680"), law);
        assertThat(rowAmount(r, EMPLOYER_ESIC)).isEqualByComparingTo("2.5");
        assertThat(rowAmount(r, EMPLOYEE_PF)).isEqualByComparingTo("60");
        // A row without a ceiling ignores any running total passed for it.
        PayResult noCeiling = run(daily(), sample().rate("1000").already(EMPLOYER_EPF, "100000"));
        assertThat(rowAmount(noCeiling, EMPLOYER_EPF)).isEqualByComparingTo("18.35");
    }

    @Test
    void theCreditCopiesItsSetsAndMaps_andDropsNulls() {
        Map<UUID, BigDecimal> already = new HashMap<>();
        already.put(EMPLOYEE_PF, new BigDecimal("10"));
        already.put(EDLI, null);
        Set<UUID> notEligible = new HashSet<>(Arrays.asList(ESIC, null));
        PayInput.Credit credit = new PayInput.Credit(CreditKind.DAY, BigDecimal.TEN, BigDecimal.ONE, null, 30, 1,
                BigDecimal.ONE, 30, notEligible, false, already, null);
        already.put(GRATUITY_ROW, BigDecimal.ONE);

        assertThat(credit.alreadyThisMonth()).containsOnlyKeys(EMPLOYEE_PF);
        assertThat(credit.alreadyThisMonth(EDLI)).isZero();
        assertThat(credit.notEligibleCategoryIds()).containsExactly(ESIC);
        assertThat(credit.notEligibleCategoryIds()).doesNotContain(GRATUITY);
    }
}
