package in.anytimework.atwbackend.payroll.engine;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import in.anytimework.atwbackend.payroll.paystructure.domain.CalculationMethod;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayEvent;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.paystructure.domain.PaySection;
import in.anytimework.atwbackend.payroll.paystructure.domain.StartsAfter;
import in.anytimework.atwbackend.payroll.settings.domain.CancellationWindow;
import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityPeriod;
import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityRule;
import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import static in.anytimework.atwbackend.payroll.engine.EngineFixtures.*;
import static in.anytimework.atwbackend.payroll.paystructure.PayStructureSeedSpecs.EPF;
import static in.anytimework.atwbackend.payroll.paystructure.PayStructureSeedSpecs.ESIC;
import static in.anytimework.atwbackend.payroll.paystructure.PayStructureSeedSpecs.GRATUITY;
import static in.anytimework.atwbackend.payroll.paystructure.domain.CalculationMethod.*;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.*;
import static in.anytimework.atwbackend.payroll.paystructure.domain.PayEvent.*;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Unit tests (no Spring, no database) for {@link PayCalculator}: the contract of design §7.1 and every golden of
 * design §7.3 (mockup-engine §5, selftest E1-E6 and the flows' engine parts).
 *
 * <p><b>Where the expected numbers come from:</b> the golden scenarios further down were worked out with an exact
 * decimal re-implementation of the mockup's {@code calc} under policy A (step 1b scratch tooling, not in the repo),
 * rounded once to 6 dp HALF_UP, and their texts are the ones the mockup itself printed when run headless on the same
 * inputs. Before use, the re-implementation was compared with the mockup's own output on 1,609 values: they agree on
 * all but one, the Employer EPS tie explained below. Each golden asserts every line, statutory row, total, event row
 * and note at 6 dp, so a change anywhere in the algorithm shows up as a failed string with the exact difference.</p>
 *
 * <p>Where policy A and the mockup's doubles disagree, the exact value is asserted: in
 * {@link #flowF08_includedBonusOnNight100_paysTheExtraPayPartOnTop()} Employer EPS is 129.165 × 8.33% =
 * 10.7594445 exactly, so HALF_UP gives 10.759445 (the mockup's double prints 10.759444).</p>
 *
 * <p>The scenarios added after the engine review (the 50% rule off, a Company row's wage ceiling, an age move with no
 * target, a 31-day month on Daily, Daily flat amounts, overtime without "starts after", the Salary Extra Pay part and
 * the {@code belowZero} cases) lock branches the first goldens never ran. Their amounts come from a second,
 * independent exact-decimal port of the mockup (the reviewer's scratch tooling) and were checked by hand; the mockup
 * was not re-run for them, so their texts are the templates the other goldens already prove.</p>
 */
class PayCalculatorTest {

    // ---- the error contract (design §7.1 "Odd structures") ----------------------------------------------------

    @Test
    void noActiveBasicPay_givesTheMockupErrorAndNothingElse() {
        PayStructureSpec spec = edit(daily(), BASIC_PAY).active(false).into(daily());

        PayResult r = run(spec, sample().rate("1000"), Map.of(), settings(), List.of("A structure note."));

        assertThat(r.error()).isEqualTo("This version needs its built-in Basic Pay.");
        assertThat(r.hasError()).isTrue();
        assertNothingWorkedOut(r);
        // The mockup computes the earning and the floor before it checks (L598-602), so they are still there.
        assertThat(r.earning()).isEqualByComparingTo("1000");
        assertThat(r.minimumWageFloor()).isEqualByComparingTo("283");
    }

    @Test
    void noBalanceOfPayRate_givesTheMockupError() {
        PayStructureSpec spec = daily().without(id(daily(), BALANCE_OF_PAY_RATE));

        PayResult r = run(spec, sample().rate("1000"));

        assertThat(r.error()).isEqualTo(
                "This version needs its built-in Balance of Pay Rate (it takes whatever is left of the rate).");
        assertNothingWorkedOut(r);
    }

    @Test
    void missingBasicIsReportedBeforeAMissingBalance() {
        PayStructureSpec spec = daily().without(id(daily(), BASIC_PAY)).without(id(daily(), BALANCE_OF_PAY_RATE));

        assertThat(run(spec, sample().rate("1000")).error()).isEqualTo(PayCalculator.ERROR_NO_BASIC);
    }

    @Test
    void aWorkingStructureHasNoError() {
        PayResult r = run(daily(), sample().rate("1000"));

        assertThat(r.error()).isNull();
        assertThat(r.hasError()).isFalse();
    }

    private static void assertNothingWorkedOut(PayResult r) {
        assertThat(r.lines()).isEmpty();
        assertThat(r.statutoryRows()).isEmpty();
        assertThat(r.eventRows()).isEmpty();
        assertThat(r.notes()).isEmpty();
        assertThat(r.overtime()).isNull();
        assertThat(r.overtimePerHour()).isNull();
        assertThat(r.minWageTopUp()).isEqualByComparingTo("0");
        assertThat(r.lowDay()).isFalse();
        assertThat(r.belowZero()).isFalse();
        PayResult.Totals t = r.totals();
        assertThat(Stream.of(t.total(), t.wages(), t.addBack(), t.workerStatutory(), t.companyStatutory(), t.fund(),
                t.wallet(), t.companyCost(), t.fee(), t.beforeGst(), t.gst(), t.grandTotal()))
                .allSatisfy(amount -> assertThat(amount).isEqualTo(new BigDecimal("0.000000")));
    }

    // ---- lines: ids, flags and where the money goes -------------------------------------------------------------

    @Test
    void lines_carryTheComponentIdentity_andInsidePayRateFollowsTheSection() {
        PayResult r = run(daily(), sample().rate("1000"));

        PayResult.Line basic = r.lines().get(0);
        assertThat(basic.componentId()).isEqualTo(id(daily(), BASIC_PAY));
        assertThat(basic.kind()).isEqualTo(BASIC_PAY);
        assertThat(basic.payslipName()).isEqualTo("Basic");
        assertThat(basic.section()).isEqualTo(PaySection.PAY_RATE_BREAKUP);
        assertThat(basic.countsAsWages()).isTrue();
        assertThat(basic.goesTo()).isEqualTo(PayDestination.WALLET);
        assertThat(basic.extraPayPart()).isFalse();
        PayResult.Line hra = r.lines().get(1);
        assertThat(hra.countsAsWages()).isFalse();
        PayResult.Line bonus = r.lines().get(3);
        assertThat(bonus.componentId()).isEqualTo(id(daily(), STATUTORY_BONUS));
        assertThat(bonus.payslipName()).isEqualTo("Advance bonus");
        assertThat(bonus.section()).isEqualTo(PaySection.BENEFITS);
        // Breakup rows and Included benefits are inside the rate (design D17).
        assertThat(r.lines()).allSatisfy(line -> assertThat(line.insidePayRate()).isTrue());
        assertThat(r.benefitPayout()).isEqualTo(BenefitPayout.WITH_EACH_CREDIT);
    }

    @Test
    void extraPayPart_isASecondOnTopLineOfTheSameBenefit_andExtraPayIsNeverInsideTheRate() {
        PayStructureSpec spec = siteAllowance(6).into(hourly());
        UUID night = id(hourly(), NIGHT_ALLOWANCE);
        spec = edit(spec, STATUTORY_BONUS)
                .base(id(hourly(), BASIC_PAY), night, id(hourly(), WEEK_OFF_WORK_PAY), id(hourly(), FESTIVAL_PAY))
                .into(spec);

        PayResult r = run(spec, sample().rate("100").hours("1").night(true), Map.of(night, new BigDecimal("100")));

        PayResult.Line insideBonus = r.lines().get(3);
        PayResult.Line nightLine = r.lines().get(5);
        PayResult.Line extraPart = r.lines().get(7);
        assertThat(nightLine.section()).isEqualTo(PaySection.EXTRA_PAY);
        assertThat(nightLine.insidePayRate()).isFalse();
        assertThat(extraPart.componentId()).isEqualTo(insideBonus.componentId());
        assertThat(extraPart.kind()).isEqualTo(STATUTORY_BONUS);
        assertThat(extraPart.section()).isEqualTo(PaySection.BENEFITS);
        assertThat(extraPart.extraPayPart()).isTrue();
        assertThat(extraPart.insidePayRate()).isFalse();
        assertThat(insideBonus.extraPayPart()).isFalse();
        assertThat(insideBonus.insidePayRate()).isTrue();
        // The inside lines still add up to the pay rate (F08(g)).
        BigDecimal inside = r.lines().stream().filter(PayResult.Line::insidePayRate).map(PayResult.Line::amount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(inside).isEqualByComparingTo("100");
    }

    @Test
    void salaryBenefitsGoToTheirFunds_whenTheSettingSaysIntoTheFund() {
        PayResult r = run(salary(), sample().rate("20000").shifts(26));

        assertThat(r.benefitPayout()).isEqualTo(BenefitPayout.INTO_FUND);
        assertThat(r.lines()).extracting(PayResult.Line::name, PayResult.Line::goesTo).containsExactly(
                org.assertj.core.groups.Tuple.tuple("Basic Pay", PayDestination.WALLET),
                org.assertj.core.groups.Tuple.tuple("House Rent Allowance", PayDestination.WALLET),
                org.assertj.core.groups.Tuple.tuple("Conveyance Allowance", PayDestination.WALLET),
                org.assertj.core.groups.Tuple.tuple("Bonus", PayDestination.FUND),
                org.assertj.core.groups.Tuple.tuple("Earned Leave", PayDestination.FUND));
        assertThat(r.lines()).filteredOn(l -> l.section() == PaySection.BENEFITS)
                .allSatisfy(l -> assertThat(l.insidePayRate()).isFalse());
    }

    @Test
    void thePayoutSettingDecidesTheFundAndTheWallet() {
        PaySettings salaryWithEachCredit = new PaySettings(new BigDecimal("8"), new BigDecimal("7000"), false,
                BenefitPayout.WITH_EACH_CREDIT, BenefitPayout.WITH_EACH_CREDIT, new BigDecimal("18"), new BigDecimal("8"));
        PaySettings dailyIntoTheFund = new PaySettings(new BigDecimal("8"), new BigDecimal("7000"), false,
                BenefitPayout.INTO_FUND, BenefitPayout.INTO_FUND, new BigDecimal("18"), new BigDecimal("8"));

        PayResult salary = run(salary(), sample().rate("20000").shifts(26), Map.of(), salaryWithEachCredit, List.of());
        PayResult daily = run(daily(), sample().rate("1000"), Map.of(), dailyIntoTheFund, List.of());

        assertThat(salary.totals().fund()).isEqualTo(new BigDecimal("0.000000"));
        assertThat(salary.totals().wallet()).isEqualTo(new BigDecimal("20285.104583"));
        assertThat(salary.lines()).allSatisfy(l -> assertThat(l.goesTo()).isEqualTo(PayDestination.WALLET));
        assertThat(daily.totals().fund()).isEqualTo(new BigDecimal("66.650000"));
        assertThat(daily.totals().wallet()).isEqualTo(new BigDecimal("869.600000"));
        assertThat(daily.lines()).filteredOn(l -> l.section() == PaySection.BENEFITS)
                .allSatisfy(l -> assertThat(l.goesTo()).isEqualTo(PayDestination.FUND));
    }

    // ---- statutory ------------------------------------------------------------------------------------------------

    @Test
    void statutoryRows_carryTheCategoryAndRowIdentity() {
        PayResult r = run(daily(), sample().rate("1000"));

        PayResult.StatutoryRow pf = r.statutoryRows().get(0);
        assertThat(pf.categoryId()).isEqualTo(EPF);
        assertThat(pf.categoryCode()).isEqualTo("EPF");
        assertThat(pf.categoryName()).isEqualTo("EPF");
        assertThat(pf.componentId()).isEqualTo(EMPLOYEE_PF);
        assertThat(pf.name()).isEqualTo("Employee PF");
        assertThat(pf.paidBy()).isEqualTo(PaidBy.WORKER);
        assertThat(pf.ratePercent()).isEqualTo(new BigDecimal("12.0000"));
        assertThat(pf.base()).isEqualTo(new BigDecimal("500.000000"));
        assertThat(pf.amount()).isEqualTo(new BigDecimal("60.000000"));
        assertThat(pf.note()).isNull();
        PayResult.StatutoryRow gratuity = r.statutoryRows().get(7);
        assertThat(gratuity.categoryId()).isEqualTo(GRATUITY);
        assertThat(gratuity.categoryName()).isEqualTo("Gratuity");
        assertThat(gratuity.componentId()).isEqualTo(GRATUITY_ROW);
        assertThat(gratuity.paidBy()).isEqualTo(PaidBy.COMPANY);
    }

    @Test
    void aCategoryInactiveInLaw_isSkippedWithoutANote() {
        StatutoryLaw law = new StatutoryLaw(List.of(epf(true), esic(true),
                StatutoryLaw.Category.notInForce(GRATUITY, "GRATUITY", "Gratuity", true)));

        PayResult r = PayCalculator.calculate(
                new PayInput(daily(), sample().rate("1000").build(), Map.of(), law, settings(), List.of()));

        assertThat(statutory(r)).containsExactly(
                "EPF base 500.000000: Employee PF 60.000000, Employer EPF 18.350000, Employer EPS 41.650000, EDLI 2.500000, Admin Charges 2.500000",
                "ESIC base 500.000000: Employee ESIC 3.750000, Employer ESIC 16.250000");
        assertThat(r.notes()).isEmpty();
    }

    @Test
    void flowF17_aNewCategoryNotInTheSwitchRow_isSwitchedOff() {
        UUID lwf = UUID.nameUUIDFromBytes("LWF".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        StatutoryLaw.Category labourWelfare = new StatutoryLaw.Category(lwf, "LWF", "Labour Welfare Fund", true,
                hourly().switchedOn(lwf), true, EligibilityRule.EVERYONE, EligibilityPeriod.MONTH, List.of(
                row(UUID.randomUUID(), "Employee LWF", PaidBy.WORKER, "0.2000", null, null, null),
                row(UUID.randomUUID(), "Employer LWF", PaidBy.COMPANY, "0.4000", null, null, null)));
        List<StatutoryLaw.Category> categories = new ArrayList<>(law(hourly()).categories());
        categories.add(labourWelfare);

        PayResult r = PayCalculator.calculate(new PayInput(hourly(), sample().rate("100").hours("1").build(), Map.of(),
                new StatutoryLaw(categories), settings(), List.of()));

        assertThat(r.statutoryRows()).noneMatch(row -> row.categoryId().equals(lwf));
        assertThat(r.totals().wallet()).isEqualTo(new BigDecimal("93.625000"));
        assertThat(notes(r)).containsExactly("NOTE: Labour Welfare Fund is switched off for this vacancy type.");
    }

    @Test
    void notEligibleCategories_skipOnlyTheNamedWageLimitCategories_withTheirOwnPeriod() {
        UUID other = UUID.nameUUIDFromBytes("OTHER".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        StatutoryLaw.Category monthly = new StatutoryLaw.Category(other, "MWL", "Monthly Fund", true, true, false,
                EligibilityRule.WAGE_LIMIT, EligibilityPeriod.MONTH, List.of(
                row(UUID.randomUUID(), "Employee MWL", PaidBy.WORKER, "1.0000", null, null, null)));
        StatutoryLaw law = new StatutoryLaw(List.of(epf(true), esic(true), gratuity(true), monthly));

        // EPF is named too, but an EVERYONE category ignores the set (Try it names every WAGE_LIMIT category).
        PayResult r = PayCalculator.calculate(new PayInput(daily(), sample().rate("1000").notEligible(ESIC, other, EPF)
                .build(), Map.of(), law, settings(), List.of()));

        assertThat(r.statutoryRows()).extracting(PayResult.StatutoryRow::categoryId).containsOnly(EPF, GRATUITY);
        assertThat(notes(r)).containsExactly(
                "NOTE: ESIC: the worker is not eligible this half-year, so there is no ESIC.",
                "NOTE: Monthly Fund: the worker is not eligible this month, so there is no Monthly Fund.");
    }

    @Test
    void anInactiveStatutoryRow_isSkipped() {
        StatutoryLaw.Category epfWithoutEdli = new StatutoryLaw.Category(EPF, "EPF", "EPF", true, true, true,
                EligibilityRule.EVERYONE, EligibilityPeriod.MONTH, epf(true).rows().stream()
                .map(r -> r.componentId().equals(EDLI)
                        ? new StatutoryLaw.Row(r.componentId(), r.name(), r.paidBy(), false, r.ratePercent(),
                        r.wageCeiling(), r.stopAtAge(), r.moveToComponentId())
                        : r)
                .toList());

        PayResult r = PayCalculator.calculate(new PayInput(daily(), sample().rate("1000").build(), Map.of(),
                new StatutoryLaw(List.of(epfWithoutEdli)), settings(), List.of()));

        assertThat(statutory(r)).containsExactly(
                "EPF base 500.000000: Employee PF 60.000000, Employer EPF 18.350000, Employer EPS 41.650000, Admin Charges 2.500000");
    }

    @Test
    void theAgeRule_movesFromTheStopAgeOn_notBefore() {
        assertThat(statutory(run(daily(), sample().rate("1000").age(57))).get(0)).isEqualTo(
                "EPF base 500.000000: Employee PF 60.000000, Employer EPF 18.350000, Employer EPS 41.650000, EDLI 2.500000, Admin Charges 2.500000");
        assertThat(statutory(run(daily(), sample().rate("1000").age(58))).get(0)).isEqualTo(
                "EPF base 500.000000: Employee PF 60.000000, Employer EPF 60.000000 (includes Employer EPS (worker is 58+)), Employer EPS 0.000000 (worker is 58+: moved to Employer EPF), EDLI 2.500000, Admin Charges 2.500000");
    }

    @Test
    void theWageCeilingCap_leavesNothingWhenTheMonthIsFull() {
        PayResult r = run(daily(), sample().rate("1000").pfSoFar("1800"));

        assertThat(statutory(r).get(0)).isEqualTo(
                "EPF base 500.000000: Employee PF 0.000000 (capped: ₹1,800.00 already this month (all companies), max ₹1,800.00 a month), Employer EPF 18.350000, Employer EPS 41.650000, EDLI 2.500000, Admin Charges 2.500000");
        assertThat(r.totals().wallet()).isEqualTo(new BigDecimal("996.250000"));
    }

    @Test
    void flowF20_esicSwitchedOff_andEarnedLeaveInactive() {
        PayStructureSpec spec = salary().withCategorySwitches(Map.of(EPF, true, ESIC, false, GRATUITY, true));
        spec = edit(spec, EARNED_LEAVE).active(false).into(spec);

        PayResult r = run(spec, sample().rate("20000").shifts(26));

        assertThat(r.lines()).extracting(PayResult.Line::name)
                .containsExactly("Basic Pay", "House Rent Allowance", "Conveyance Allowance", "Bonus");
        assertThat(r.statutoryRows()).noneMatch(row -> row.categoryId().equals(ESIC));
        assertThat(notes(r)).containsExactly(
                "NOTE: 50% rule (§2.4): the non-wage part is 52.0% of ₹20,833.00, so ₹416.50 is added back to every statutory base automatically. CA to confirm.",
                "NOTE: ESIC is switched off for this vacancy type.");
        assertThat(summary(r)).containsExactly(
                "earning 20000.000000 · floor 8490.000000 · topUp 0.000000 · lowDay false",
                "total 20833.000000 · wages 10000.000000 · addBack 416.500000",
                "worker 1249.980000 · company 1855.178650 · fund 833.000000 · wallet 18750.020000",
                "companyCost 22688.178650 · fee 1666.640000 · beforeGst 24354.818650 · gst 4383.867357 · grand 28738.686007 · overtime 83.333333");
    }

    @Test
    void aCategoryWithoutTheFiftyPercentRule_leavesTheAddBackOutOfItsOwnBaseOnly() {
        // F08 (Site Allowance ₹50 a shift on Hourly ₹100) has a ₹25 add-back; here EPF does not apply the 50% rule.
        StatutoryLaw.Category epfWithoutAddBack = new StatutoryLaw.Category(EPF, "EPF", "EPF", true, true, false,
                EligibilityRule.EVERYONE, EligibilityPeriod.MONTH, epf(true).rows());

        PayResult r = run(siteAllowance(6).into(hourly()), sample().rate("100").hours("1"),
                new StatutoryLaw(List.of(epfWithoutAddBack, esic(true), gratuity(true))));

        assertThat(summary(r)).containsExactly(
                "earning 100.000000 · floor 35.375000 · topUp 0.000000 · lowDay false",
                "total 150.000000 · wages 50.000000 · addBack 25.000000",
                "worker 6.562500 · company 12.545000 · fund 0.000000 · wallet 143.437500",
                "companyCost 162.545000 · fee 12.000000 · beforeGst 174.545000 · gst 31.418100 · grand 205.963100 · overtime 100.000000");
        assertThat(statutory(r)).containsExactly(
                "EPF base 50.000000: Employee PF 6.000000, Employer EPF 1.835000, Employer EPS 4.165000, EDLI 0.250000, Admin Charges 0.250000",
                "ESIC base 75.000000: Employee ESIC 0.562500, Employer ESIC 2.437500",
                "GRATUITY base 75.000000: Gratuity 3.607500");
        // The note is the mockup's text, whatever each category does with the add-back.
        assertThat(notes(r)).containsExactly(
                "NOTE: 50% rule (§2.4): the non-wage part is 66.7% of ₹150.00, so ₹25.00 is added back to every statutory base automatically. CA to confirm.");
    }

    @Test
    void aCompanyRowWithAWageCeiling_isCapped_andNeverCountsWhatTheWorkerPaidElsewhere() {
        // Salary ₹50,000 (e11) with a ₹21,000 ceiling on Employer ESIC and ₹100 of Employee PF already this month: the
        // Worker row counts the ₹100, the Company row counts nothing (mockup L725: already = Worker ? pfSoFar : 0).
        StatutoryLaw.Category esicWithCeiling = withRows(esic(true),
                row(EMPLOYER_ESIC, "Employer ESIC", PaidBy.COMPANY, "3.2500", "21000.00", null, null));

        PayResult r = run(salary(), sample().rate("50000").shifts(26).pfSoFar("100"),
                new StatutoryLaw(List.of(epf(true), esicWithCeiling, gratuity(true))));

        assertThat(summary(r)).containsExactly(
                "earning 50000.000000 · floor 8490.000000 · topUp 0.000000 · lowDay false",
                "total 54165.833333 · wages 25000.000000 · addBack 2082.916667",
                "worker 1903.121875 · company 5505.967458 · fund 4165.833333 · wallet 48096.878125",
                "companyCost 59671.800792 · fee 4333.266667 · beforeGst 64005.067458 · gst 11520.912143 · grand 75525.979601 · overtime 208.333333");
        assertThat(statutory(r)).containsExactly(
                "EPF base 27082.916667: Employee PF 1700.000000 (capped: ₹100.00 already this month (all companies), max ₹1,800.00 a month), Employer EPF 993.943042, Employer EPS 2256.006958, EDLI 135.414583, Admin Charges 135.414583",
                "ESIC base 27082.916667: Employee ESIC 203.121875, Employer ESIC 682.500000 (capped: ₹0.00 already this month (all companies), max ₹682.50 a month)",
                "GRATUITY base 27082.916667: Gratuity 1302.688292");
    }

    @Test
    void anAgeMoveToARowThatIsMissingOrSwitchedOff_paysNothingForTheMovedRow() {
        // 1a's rules never allow either law (the target must be an active row of the same category); the engine
        // copies the mockup, which looks the target up among the active rows only (L714, L717), so nothing receives
        // the moved amount.
        UUID notARow = UUID.nameUUIDFromBytes("engine-test-statutory:not a row".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        StatutoryLaw.Category missingTarget = withRows(epf(true),
                row(EMPLOYER_EPS, "Employer EPS", PaidBy.COMPANY, "8.3300", null, 58, notARow));
        StatutoryLaw.Category inactiveTarget = withRows(epf(true), new StatutoryLaw.Row(EMPLOYER_EPF, "Employer EPF",
                PaidBy.COMPANY, false, new BigDecimal("3.6700"), null, null, null));

        PayResult missing = run(daily(), sample().rate("1000").age(60),
                new StatutoryLaw(List.of(missingTarget, esic(true), gratuity(true))));
        PayResult inactive = run(daily(), sample().rate("1000").age(60),
                new StatutoryLaw(List.of(inactiveTarget, esic(true), gratuity(true))));

        // The law stores the target's id, not its name, so a target that is not in the category prints "—".
        assertThat(statutory(missing).get(0)).isEqualTo(
                "EPF base 500.000000: Employee PF 60.000000, Employer EPF 18.350000, Employer EPS 0.000000 (worker is 58+: moved to —), EDLI 2.500000, Admin Charges 2.500000");
        assertThat(summary(missing).get(2)).isEqualTo("worker 63.750000 · company 63.650000 · fund 0.000000 · wallet 936.250000");
        assertThat(statutory(inactive).get(0)).isEqualTo(
                "EPF base 500.000000: Employee PF 60.000000, Employer EPS 0.000000 (worker is 58+: moved to Employer EPF), EDLI 2.500000, Admin Charges 2.500000");
        assertThat(summary(inactive).get(2)).isEqualTo("worker 63.750000 · company 45.300000 · fund 0.000000 · wallet 936.250000");
    }

    // ---- settings come only from PaySettings -----------------------------------------------------------------------

    @Test
    void normalWorkingHours_comeFromTheSettings_notTheMockupsEight() {
        PaySettings nineHours = new PaySettings(new BigDecimal("9"), new BigDecimal("7000"), false,
                BenefitPayout.INTO_FUND, BenefitPayout.WITH_EACH_CREDIT, new BigDecimal("18"), new BigDecimal("8"));
        PaySettings tenHours = new PaySettings(new BigDecimal("10"), new BigDecimal("7000"), false,
                BenefitPayout.INTO_FUND, BenefitPayout.WITH_EACH_CREDIT, new BigDecimal("18"), new BigDecimal("8"));

        // Daily ₹300, 8 h: the floor is 283 × 8 ÷ 9, so Basic covers it without a top-up.
        PayResult daily = run(daily(), sample().rate("300"), Map.of(), nineHours, List.of());
        // Salary overtime per hour is the day's Basic over the normal hours: 10,000 ÷ 30 ÷ 10 × 2.
        PayResult salary = run(salary(), sample().rate("20000").shifts(26), Map.of(), tenHours, List.of());

        assertThat(summary(daily).get(0)).isEqualTo("earning 300.000000 · floor 251.555556 · topUp 0.000000 · lowDay false");
        assertThat(lines(daily)).containsExactly(
                "[breakup] Basic Pay 251.555556 | 50% of Pay Rate, never below minimum wage",
                "[breakup] House Rent Allowance 14.912089 | 50% of Basic Pay, limited to what is left",
                "[breakup] Conveyance Allowance 0.000000 | Whatever is left of the Pay Rate (always last)",
                "[inside] Bonus 20.954578 | 8.33% of Basic Pay (inside the rate) + 8.33% of Week-off Work Pay + Festival Pay (on top, when paid)",
                "[inside] Earned Leave 12.577778 | 5% of Basic Pay");
        assertThat(daily.overtimePerHour()).isEqualTo(new BigDecimal("62.888889"));
        assertThat(salary.overtimePerHour()).isEqualTo(new BigDecimal("66.666667"));
    }

    @Test
    void theBonusCeiling_comesFromTheSettings_inTheAmountAndInTheTexts() {
        PaySettings ceiling10000 = new PaySettings(new BigDecimal("8"), new BigDecimal("10000"), false,
                BenefitPayout.INTO_FUND, BenefitPayout.WITH_EACH_CREDIT, new BigDecimal("18"), new BigDecimal("8"));
        PayStructureSpec spec = edit(daily(), STATUTORY_BONUS).ceiling(true).into(daily());

        PayResult r = run(spec, sample().rate("1000"), Map.of(), ceiling10000, List.of());

        // max(₹10,000, 283 × 30) = ₹10,000 a month, so ₹333.33 a day.
        assertThat(lines(r).get(3)).isEqualTo("[inside] Bonus 27.766667 | 8.33% of Basic Pay (inside the rate) + 8.33% of"
                + " Week-off Work Pay + Festival Pay (on top, when paid), base capped at max(₹10,000, minimum wage × days in month)");
        assertThat(lines(r).get(2)).isEqualTo("[breakup] Conveyance Allowance 197.233333 | Whatever is left of the Pay Rate (always last)");
        assertThat(notes(r)).containsExactly("NOTE: Bonus: the government ceiling caps the base at ₹333.33.");
    }

    @Test
    void serviceFeeAndGst_comeFromTheSettings() {
        PaySettings fee10Gst0 = new PaySettings(new BigDecimal("8"), new BigDecimal("7000"), false,
                BenefitPayout.INTO_FUND, BenefitPayout.WITH_EACH_CREDIT, BigDecimal.ZERO, new BigDecimal("10"));

        PayResult r = run(daily(), sample().rate("1000"), Map.of(), fee10Gst0, List.of());

        assertThat(summary(r).get(3)).isEqualTo(
                "companyCost 1105.300000 · fee 100.000000 · beforeGst 1205.300000 · gst 0.000000 · grand 1205.300000 · overtime 125.000000");
    }

    // ---- notes order and company values -----------------------------------------------------------------------------

    @Test
    void structureNotesComeFirst_thenIncludedNonPercent_thenTheTopUp() {
        PayStructureSpec spec = edit(daily(), EARNED_LEAVE).method(DAYS_OF_PAY).value("1.25").base().into(daily());

        PayResult r = run(spec, sample().rate("300"), Map.of(), settings(),
                List.of("Some base problem. That part counts as ₹0 here, and Activate will block it."));

        assertThat(notes(r)).containsExactly(
                "WARN: Some base problem. That part counts as ₹0 here, and Activate will block it.",
                "WARN: Earned Leave is Included but uses “Days of Pay”. An Included benefit may use % only, so it counts as ₹0 here, and Activate will block it.",
                "WARN: The pay rate can’t cover minimum wage, so a Minimum-wage top-up of ₹6.57 is added and billed to the company, and the vacancy shows on the minimum-wage report (exact top-up formula: CA to confirm).");
        // Only Bonus loads Basic now (EL counts as ₹0): 283 × 1.0833 − 300.
        assertThat(r.minWageTopUp()).isEqualTo(new BigDecimal("6.573900"));
    }

    @Test
    void companyValues_replaceTheDefault_andANullValueMeansNoChoice() {
        Map<UUID, BigDecimal> withNull = new HashMap<>();
        withNull.put(id(daily(), OVERTIME_PAY), null);

        PayResult chosen = run(daily(), sample().rate("1000"), Map.of(id(daily(), OVERTIME_PAY), new BigDecimal("3")));
        PayResult none = run(daily(), sample().rate("1000"), withNull);

        assertThat(chosen.overtime().multiplier()).isEqualByComparingTo("3");
        assertThat(chosen.overtimePerHour()).isEqualTo(new BigDecimal("187.500000"));
        assertThat(events(chosen).get(0)).isEqualTo("Overtime Pay 187.500000 [own credit] | 3 × hourly rate of Basic Pay, after 1 h");
        assertThat(none.overtimePerHour()).isEqualTo(new BigDecimal("125.000000"));
    }

    @Test
    void flowF10_anUpperLimitDoesNotChangePayroll_whichUsesTheValue() {
        PayStructureSpec spec = edit(hourly(), STATUTORY_BONUS).limits("8.33", "20").into(hourly());

        assertThat(lines(run(spec, sample().rate("100").hours("1"))).get(2))
                .isEqualTo("[breakup] Conveyance Allowance 18.335000 | Whatever is left of the Pay Rate (always last)");
    }

    // ---- overtime and event rows ----------------------------------------------------------------------------------

    @Test
    void overtime_carriesItsComponentMultiplierBaseAndStartsAfter() {
        PayResult.Overtime o = run(daily(), sample().rate("1000")).overtime();

        assertThat(o.componentId()).isEqualTo(id(daily(), OVERTIME_PAY));
        assertThat(o.perHour()).isEqualTo(new BigDecimal("125.000000"));
        assertThat(o.multiplier()).isEqualByComparingTo("2");
        assertThat(o.baseNames()).isEqualTo("Basic Pay");
        assertThat(o.startsAfterHours()).isEqualTo(1);
    }

    @Test
    void noActiveOvertimePay_meansNoOvertime() {
        PayResult piece = run(piece(), sample().rate("3").units("70"));
        PayResult inactive = run(edit(daily(), OVERTIME_PAY).active(false).into(daily()), sample().rate("1000"));

        assertThat(piece.overtime()).isNull();
        assertThat(piece.overtimePerHour()).isNull();
        assertThat(inactive.overtime()).isNull();
        assertThat(inactive.eventRows()).extracting(PayResult.EventRow::name).doesNotContain("Overtime Pay");
    }

    @Test
    void eventRows_carryTheComponentAndTheEvent_inDisplayOrder() {
        PayResult r = run(daily(), sample().rate("1000"));

        assertThat(r.eventRows()).extracting(PayResult.EventRow::componentId).containsExactly(
                id(daily(), OVERTIME_PAY), id(daily(), NIGHT_ALLOWANCE), id(daily(), WEEK_OFF_WORK_PAY),
                id(daily(), FESTIVAL_PAY), id(daily(), CANCELLATION_COMPENSATION));
        assertThat(r.eventRows()).extracting(PayResult.EventRow::event).containsExactly(
                OVERTIME_HOURS, NIGHT_SHIFT, WEEK_OFF_WORKED, FESTIVAL_WORKED, LATE_CANCELLATION);
        assertThat(r.eventRows()).extracting(PayResult.EventRow::inSample)
                .containsExactly(false, true, false, false, false);
        assertThat(r.eventRows().get(4).amount()).isNull();
    }

    @Test
    void flowF21_theOvertimeFormulaInWords() {
        PayStructureSpec spec = edit(daily(), OVERTIME_PAY).base(id(daily(), BASIC_PAY), id(daily(), ALLOWANCE)).into(daily());
        ComponentSpec overtime = spec.byId(id(daily(), OVERTIME_PAY)).orElseThrow();

        assertThat(PayFormulaText.formulaText(overtime, null, spec, new BigDecimal("7000")))
                .isEqualTo("2 × hourly rate of Basic Pay + House Rent Allowance, per overtime hour, starts after 1 h");
        assertThat(run(spec, sample().rate("1000")).overtime().baseNames()).isEqualTo("Basic Pay + House Rent Allowance");
    }

    @Test
    void overtimeStartsAfterItsDefaultHours_orOneHourWhenItHasNone() {
        PayResult three = run(edit(daily(), OVERTIME_PAY).startsAfter(new StartsAfter(3, 0, 4)).into(daily()),
                sample().rate("1000"));
        PayResult none = run(edit(daily(), OVERTIME_PAY).startsAfter(null).into(daily()), sample().rate("1000"));

        assertThat(three.overtime().startsAfterHours()).isEqualTo(3);
        assertThat(events(three).get(0)).isEqualTo("Overtime Pay 125.000000 [own credit] | 2 × hourly rate of Basic Pay, after 3 h");
        assertThat(none.overtime().startsAfterHours()).isEqualTo(1);
        assertThat(events(none).get(0)).isEqualTo("Overtime Pay 125.000000 [own credit] | 2 × hourly rate of Basic Pay, after 1 h");
    }

    // ---- the activation sample's "below 0" signal (design D10) -------------------------------------------------------

    @Test
    void belowZero_isJudgedOnTheExactAmounts_soATinyNegativeFestivalPayStillCounts() {
        // Festival Pay on a base worth ₹0.000849 a day (0.0001% of a ₹849 rate), at a company value of 0.9999 (a lower
        // limit the activation sample runs): (0.9999 − 1) × 0.000849 = −0.0000000849, which rounds to 0.000000.
        ComponentSpec tiny = create(ALLOWANCE, "Tiny Allowance").order(3).method(PCT_OF_PAY_RATE).value("0.0001").build();
        UUID festival = id(daily(), FESTIVAL_PAY);
        PayStructureSpec spec = daily().withComponent(tiny);
        spec = edit(spec, FESTIVAL_PAY).base(tiny.componentId()).limits("0.9999", "3").into(spec);
        Map<UUID, BigDecimal> lowerLimit = Map.of(festival, new BigDecimal("0.9999"));

        PayResult tinyNegative = run(spec, sample().rate("849"), lowerLimit);
        // Exactly −1E-9 is inside the mockup's guard ("< −1e-9"): (0.9999 − 1) × ₹0.00001 on a ₹10 rate.
        PayResult onTheGuard = run(spec, sample().rate("10").minDay("0"), lowerLimit);
        PayResult ordinary = run(daily(), sample().rate("1000"), Map.of(festival, new BigDecimal("0.5")));

        assertThat(events(tinyNegative)).contains(
                "Festival Pay 0.000000 [own credit] | (multiplier 0.9999 − 1) × day pay, on top of that day’s pay");
        assertThat(tinyNegative.belowZero()).isTrue();
        assertThat(events(onTheGuard)).contains(
                "Festival Pay 0.000000 [own credit] | (multiplier 0.9999 − 1) × day pay, on top of that day’s pay");
        assertThat(onTheGuard.belowZero()).isFalse();
        assertThat(events(ordinary)).contains(
                "Festival Pay -466.675000 [own credit] | (multiplier 0.5 − 1) × day pay, on top of that day’s pay");
        assertThat(ordinary.belowZero()).isTrue();
        assertThat(run(daily(), sample().rate("1000")).belowZero()).isFalse();
    }

    @Test
    void belowZero_alsoCoversEarningLines() {
        // The engine never checks company values (design §7.1), so a line can go below 0 too. An on-top benefit has no
        // "Paid per event" row, so this checks the line alone: −0.0000001 × 1 day rounds to 0.000000.
        ComponentSpec tool = create(OTHER_BENEFIT, "Tool Benefit").order(3).method(FLAT_AMOUNT).value("20").build();

        PayResult r = run(daily().withComponent(tool), sample().rate("1000"),
                Map.of(tool.componentId(), new BigDecimal("-0.0000001")));

        assertThat(r.lines()).filteredOn(l -> l.componentId().equals(tool.componentId()))
                .singleElement().satisfies(l -> assertThat(l.amount()).isEqualTo(new BigDecimal("0.000000")));
        assertThat(r.eventRows()).noneMatch(e -> e.componentId().equals(tool.componentId()));
        assertThat(r.belowZero()).isTrue();
    }

    // ---- other flows' engine parts ---------------------------------------------------------------------------------

    @Test
    void flowF06_aRenamedBalanceStillTakesWhatIsLeft_andTheInsideLinesAddUpToTheRate() {
        PayStructureSpec spec = edit(hourly(), BALANCE_OF_PAY_RATE).name("Special Allowance").payslip("Special").into(hourly());

        PayResult r = run(spec, sample().rate("100").hours("1"));

        assertThat(lines(r).get(2)).isEqualTo("[breakup] Special Allowance 18.335000 | Whatever is left of the Pay Rate (always last)");
        assertThat(r.lines().stream().filter(PayResult.Line::insidePayRate).map(PayResult.Line::amount)
                .reduce(BigDecimal.ZERO, BigDecimal::add)).isEqualByComparingTo("100");
    }

    @Test
    void flowF07_allowancesAreWorkedOutInDisplayOrder() {
        PayStructureSpec spec = create(ALLOWANCE, "Food Allowance").order(3).method(PCT_OF_PAY_RATE).value("1").into(hourly());
        spec = create(ALLOWANCE, "Shift Allowance").order(4).method(PCT_OF_COMPONENTS).value("10")
                .base(id(hourly(), ALLOWANCE)).into(spec);

        PayResult r = run(spec, sample().rate("100").hours("1"));

        assertThat(r.lines()).extracting(PayResult.Line::name, l -> l.amount().toPlainString()).startsWith(
                org.assertj.core.groups.Tuple.tuple("Basic Pay", "50.000000"),
                org.assertj.core.groups.Tuple.tuple("House Rent Allowance", "25.000000"),
                org.assertj.core.groups.Tuple.tuple("Food Allowance", "1.000000"),
                org.assertj.core.groups.Tuple.tuple("Shift Allowance", "2.500000"),
                org.assertj.core.groups.Tuple.tuple("Conveyance Allowance", "14.835000"));
    }

    @Test
    void flowF09_a15PercentAllowance_leavesTheBalance3_335() {
        PayStructureSpec spec = create(ALLOWANCE, "Site Allowance").order(3).method(PCT_OF_PAY_RATE).value("15").into(hourly());

        PayResult r = run(spec, sample().rate("100").hours("1"));

        assertThat(lines(r).get(3)).isEqualTo("[breakup] Conveyance Allowance 3.335000 | Whatever is left of the Pay Rate (always last)");
    }

    // ---- inputs, precision and purity ------------------------------------------------------------------------------

    @Test
    void aDayCreditNeedsItsHours_andPieceRateNeedsItsUnits() {
        assertThatThrownBy(() -> run(daily(), sample().rate("1000").hours(null)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> run(hourly(), sample().rate("100").hours("0")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> run(piece(), sample().rate("3").units(null)))
                .isInstanceOf(IllegalArgumentException.class);
        // Salary never uses the hours.
        assertThat(run(salary(), sample().rate("20000").shifts(26).hours(null)).hasError()).isFalse();
    }

    @Test
    void theSampleRefusesValuesTheEngineCantComputeWith() {
        assertThatThrownBy(() -> sample().rate("1000").dim(0).build()).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> sample().rate("1000").shifts(-1).build()).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PaySettings(BigDecimal.ZERO, new BigDecimal("7000"), false, BenefitPayout.INTO_FUND,
                BenefitPayout.WITH_EACH_CREDIT, new BigDecimal("18"), new BigDecimal("8")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void precisionIsPolicyA_andEveryMoneyOutputHasSixDecimals() {
        assertThat(PayCalculator.MC.getPrecision()).isEqualTo(34);
        assertThat(PayCalculator.MC.getRoundingMode()).isEqualTo(RoundingMode.HALF_UP);
        assertThat(PayCalculator.EPSILON).isEqualByComparingTo("0.000000001");
        assertThat(PayCalculator.NOTE_EPSILON).isEqualByComparingTo("0.000001");
        assertThat(PayCalculator.MONEY_SCALE).isEqualTo(6);

        PayResult r = run(salary(), sample().rate("20000").dim(31).shifts(26));
        List<BigDecimal> money = new ArrayList<>(List.of(r.earning(), r.minimumWageFloor(), r.minWageTopUp(),
                r.overtimePerHour()));
        r.lines().forEach(l -> money.add(l.amount()));
        r.statutoryRows().forEach(s -> {
            money.add(s.base());
            money.add(s.amount());
        });
        r.eventRows().stream().map(PayResult.EventRow::amount).filter(java.util.Objects::nonNull).forEach(money::add);
        PayResult.Totals t = r.totals();
        money.addAll(List.of(t.total(), t.wages(), t.addBack(), t.workerStatutory(), t.companyStatutory(), t.fund(),
                t.wallet(), t.companyCost(), t.fee(), t.beforeGst(), t.gst(), t.grandTotal()));
        assertThat(money).allSatisfy(amount -> assertThat(amount.scale()).isEqualTo(6));
    }

    @Test
    void theSameInputAlwaysGivesTheSameResult() {
        PayInput input = input(salary(), sample().rate("20000").shifts(26).night(true), Map.of(), settings(), List.of());

        assertThat(PayCalculator.calculate(input)).isEqualTo(PayCalculator.calculate(input));
    }

    // ---- golden scenarios (design §7.3; how the expected values were made: see the class comment) ----------------

    @Test
    void example1_hourly100_oneHour() {
        PayResult r = run(hourly(), sample().rate("100").hours("1"));
        assertThat(summary(r)).containsExactly(
                "earning 100.000000 · floor 35.375000 · topUp 0.000000 · lowDay false",
                "total 100.000000 · wages 50.000000 · addBack 0.000000",
                "worker 6.375000 · company 10.530000 · fund 0.000000 · wallet 93.625000",
                "companyCost 110.530000 · fee 8.000000 · beforeGst 118.530000 · gst 21.335400 · grand 139.865400 · overtime 100.000000");
        assertThat(lines(r)).containsExactly(
                "[breakup] Basic Pay 50.000000 | 50% of Pay Rate, never below minimum wage",
                "[breakup] House Rent Allowance 25.000000 | 50% of Basic Pay, limited to what is left",
                "[breakup] Conveyance Allowance 18.335000 | Whatever is left of the Pay Rate (always last)",
                "[inside] Bonus 4.165000 | 8.33% of Basic Pay (inside the rate) + 8.33% of Week-off Work Pay + Festival Pay (on top, when paid)",
                "[inside] Earned Leave 2.500000 | 5% of Basic Pay");
        assertThat(statutory(r)).containsExactly(
                "EPF base 50.000000: Employee PF 6.000000, Employer EPF 1.835000, Employer EPS 4.165000, EDLI 0.250000, Admin Charges 0.250000",
                "ESIC base 50.000000: Employee ESIC 0.375000, Employer ESIC 1.625000",
                "GRATUITY base 50.000000: Gratuity 2.405000");
        assertThat(events(r)).containsExactly(
                "Overtime Pay 100.000000 [own credit] | 2 × hourly rate of Basic Pay, after 1 h",
                "Night Allowance 0.000000 [in the sample] | ₹0 per night shift",
                "Week-off Work Pay 93.335000 [own credit] | 1 × day pay (Basic Pay + House Rent Allowance + Conveyance Allowance), per week-off day",
                "Festival Pay 93.335000 [own credit] | (multiplier 2 − 1) × day pay, on top of that day’s pay",
                "Cancellation Compensation — [own credit] | from Payroll Settings → Cancellation");
        assertThat(notes(r)).isEmpty();
    }

    @Test
    void hourly100_eightHours() {
        PayResult r = run(hourly(), sample().rate("100").hours("8"));
        assertThat(summary(r)).containsExactly(
                "earning 800.000000 · floor 283.000000 · topUp 0.000000 · lowDay false",
                "total 800.000000 · wages 400.000000 · addBack 0.000000",
                "worker 51.000000 · company 84.240000 · fund 0.000000 · wallet 749.000000",
                "companyCost 884.240000 · fee 64.000000 · beforeGst 948.240000 · gst 170.683200 · grand 1118.923200 · overtime 100.000000");
        assertThat(lines(r)).containsExactly(
                "[breakup] Basic Pay 400.000000 | 50% of Pay Rate, never below minimum wage",
                "[breakup] House Rent Allowance 200.000000 | 50% of Basic Pay, limited to what is left",
                "[breakup] Conveyance Allowance 146.680000 | Whatever is left of the Pay Rate (always last)",
                "[inside] Bonus 33.320000 | 8.33% of Basic Pay (inside the rate) + 8.33% of Week-off Work Pay + Festival Pay (on top, when paid)",
                "[inside] Earned Leave 20.000000 | 5% of Basic Pay");
        assertThat(statutory(r)).containsExactly(
                "EPF base 400.000000: Employee PF 48.000000, Employer EPF 14.680000, Employer EPS 33.320000, EDLI 2.000000, Admin Charges 2.000000",
                "ESIC base 400.000000: Employee ESIC 3.000000, Employer ESIC 13.000000",
                "GRATUITY base 400.000000: Gratuity 19.240000");
        assertThat(events(r)).containsExactly(
                "Overtime Pay 100.000000 [own credit] | 2 × hourly rate of Basic Pay, after 1 h",
                "Night Allowance 0.000000 [in the sample] | ₹0 per night shift",
                "Week-off Work Pay 746.680000 [own credit] | 1 × day pay (Basic Pay + House Rent Allowance + Conveyance Allowance), per week-off day",
                "Festival Pay 746.680000 [own credit] | (multiplier 2 − 1) × day pay, on top of that day’s pay",
                "Cancellation Compensation — [own credit] | from Payroll Settings → Cancellation");
        assertThat(notes(r)).isEmpty();
    }

    @Test
    void daily1000_isExample1TimesTen() {
        PayResult r = run(daily(), sample().rate("1000"));
        assertThat(summary(r)).containsExactly(
                "earning 1000.000000 · floor 283.000000 · topUp 0.000000 · lowDay false",
                "total 1000.000000 · wages 500.000000 · addBack 0.000000",
                "worker 63.750000 · company 105.300000 · fund 0.000000 · wallet 936.250000",
                "companyCost 1105.300000 · fee 80.000000 · beforeGst 1185.300000 · gst 213.354000 · grand 1398.654000 · overtime 125.000000");
        assertThat(lines(r)).containsExactly(
                "[breakup] Basic Pay 500.000000 | 50% of Pay Rate, never below minimum wage",
                "[breakup] House Rent Allowance 250.000000 | 50% of Basic Pay, limited to what is left",
                "[breakup] Conveyance Allowance 183.350000 | Whatever is left of the Pay Rate (always last)",
                "[inside] Bonus 41.650000 | 8.33% of Basic Pay (inside the rate) + 8.33% of Week-off Work Pay + Festival Pay (on top, when paid)",
                "[inside] Earned Leave 25.000000 | 5% of Basic Pay");
        assertThat(statutory(r)).containsExactly(
                "EPF base 500.000000: Employee PF 60.000000, Employer EPF 18.350000, Employer EPS 41.650000, EDLI 2.500000, Admin Charges 2.500000",
                "ESIC base 500.000000: Employee ESIC 3.750000, Employer ESIC 16.250000",
                "GRATUITY base 500.000000: Gratuity 24.050000");
        assertThat(events(r)).containsExactly(
                "Overtime Pay 125.000000 [own credit] | 2 × hourly rate of Basic Pay, after 1 h",
                "Night Allowance 0.000000 [in the sample] | ₹0 per night shift",
                "Week-off Work Pay 933.350000 [own credit] | 1 × day pay (Basic Pay + House Rent Allowance + Conveyance Allowance), per week-off day",
                "Festival Pay 933.350000 [own credit] | (multiplier 2 − 1) × day pay, on top of that day’s pay",
                "Cancellation Compensation — [own credit] | from Payroll Settings → Cancellation");
        assertThat(notes(r)).isEmpty();
    }

    @Test
    void daily1000_hraTickedForEsicOnly_nightLimitsWidened() {
        PayStructureSpec spec = edit(daily(), NIGHT_ALLOWANCE).limits("0", "100").into(daily());
        spec = edit(spec, ALLOWANCE).ticks(ESIC).into(spec);
        PayResult r = run(spec, sample().rate("1000"));
        assertThat(summary(r)).containsExactly(
                "earning 1000.000000 · floor 283.000000 · topUp 0.000000 · lowDay false",
                "total 1000.000000 · wages 500.000000 · addBack 0.000000",
                "worker 65.625000 · company 113.425000 · fund 0.000000 · wallet 934.375000",
                "companyCost 1113.425000 · fee 80.000000 · beforeGst 1193.425000 · gst 214.816500 · grand 1408.241500 · overtime 125.000000");
        assertThat(lines(r)).containsExactly(
                "[breakup] Basic Pay 500.000000 | 50% of Pay Rate, never below minimum wage",
                "[breakup] House Rent Allowance 250.000000 | 50% of Basic Pay, limited to what is left",
                "[breakup] Conveyance Allowance 183.350000 | Whatever is left of the Pay Rate (always last)",
                "[inside] Bonus 41.650000 | 8.33% of Basic Pay (inside the rate) + 8.33% of Week-off Work Pay + Festival Pay (on top, when paid)",
                "[inside] Earned Leave 25.000000 | 5% of Basic Pay");
        assertThat(statutory(r)).containsExactly(
                "EPF base 500.000000: Employee PF 60.000000, Employer EPF 18.350000, Employer EPS 41.650000, EDLI 2.500000, Admin Charges 2.500000",
                "ESIC base 750.000000: Employee ESIC 5.625000, Employer ESIC 24.375000",
                "GRATUITY base 500.000000: Gratuity 24.050000");
        assertThat(events(r)).containsExactly(
                "Overtime Pay 125.000000 [own credit] | 2 × hourly rate of Basic Pay, after 1 h",
                "Night Allowance 0.000000 [in the sample] | ₹0 per night shift",
                "Week-off Work Pay 933.350000 [own credit] | 1 × day pay (Basic Pay + House Rent Allowance + Conveyance Allowance), per week-off day",
                "Festival Pay 933.350000 [own credit] | (multiplier 2 − 1) × day pay, on top of that day’s pay",
                "Cancellation Compensation — [own credit] | from Payroll Settings → Cancellation");
        assertThat(notes(r)).isEmpty();
    }

    @Test
    void example2_salary20000() {
        PayResult r = run(salary(), sample().rate("20000").shifts(26));
        assertThat(summary(r)).containsExactly(
                "earning 20000.000000 · floor 8490.000000 · topUp 0.000000 · lowDay false",
                "total 21666.333333 · wages 10000.000000 · addBack 833.166667",
                "worker 1381.228750 · company 2281.464900 · fund 1666.333333 · wallet 18618.771250",
                "companyCost 23947.798233 · fee 1733.306667 · beforeGst 25681.104900 · gst 4622.598882 · grand 30303.703782 · overtime 83.333333");
        assertThat(lines(r)).containsExactly(
                "[breakup] Basic Pay 10000.000000 | 50% of Pay Rate, never below minimum wage",
                "[breakup] House Rent Allowance 5000.000000 | 50% of Basic Pay, limited to what is left",
                "[breakup] Conveyance Allowance 5000.000000 | Whatever is left of the Pay Rate (always last)",
                "[on top] Bonus 833.000000 | 8.33% of Basic Pay + Week-off Work Pay + Festival Pay",
                "[on top] Earned Leave 833.333333 | 1.25 days of pay a month (pay ÷ days in month)");
        assertThat(statutory(r)).containsExactly(
                "EPF base 10833.166667: Employee PF 1299.980000, Employer EPF 397.577217, Employer EPS 902.402783, EDLI 54.165833, Admin Charges 54.165833",
                "ESIC base 10833.166667: Employee ESIC 81.248750, Employer ESIC 352.077917",
                "GRATUITY base 10833.166667: Gratuity 521.075317");
        assertThat(events(r)).containsExactly(
                "Overtime Pay 83.333333 [own credit] | 2 × hourly rate of Basic Pay, after 1 h",
                "Night Allowance 0.000000 [in the sample] | ₹0 per night shift",
                "Week-off Work Pay 666.666667 [own credit] | 1 × day pay (Basic Pay + House Rent Allowance + Conveyance Allowance), per week-off day",
                "Festival Pay 666.666667 [own credit] | (multiplier 2 − 1) × day pay, on top of that day’s pay",
                "Cancellation Compensation — [own credit] | from Payroll Settings → Cancellation");
        assertThat(notes(r)).containsExactly(
                "NOTE: 50% rule (§2.4): the non-wage part is 53.8% of ₹21,666.33, so ₹833.17 is added back to every statutory base automatically. CA to confirm.");
    }

    @Test
    void example3_piece210_lowDayWithTheSwitchOff() {
        PayResult r = run(piece(), sample().rate("3").units("70"));
        assertThat(summary(r)).containsExactly(
                "earning 210.000000 · floor 283.000000 · topUp 0.000000 · lowDay true",
                "total 210.000000 · wages 185.299568 · addBack 0.000000",
                "worker 23.625695 · company 39.024089 · fund 0.000000 · wallet 186.374305",
                "companyCost 249.024089 · fee 16.800000 · beforeGst 265.824089 · gst 47.848336 · grand 313.672425 · overtime none");
        assertThat(lines(r)).containsExactly(
                "[breakup] Basic Pay 185.299568 | 50% of Pay Rate, never below minimum wage",
                "[breakup] House Rent Allowance 0.000000 | 50% of Basic Pay, limited to what is left",
                "[breakup] Conveyance Allowance 0.000000 | Whatever is left of the Pay Rate (always last)",
                "[inside] Bonus 15.435454 | 8.33% of Basic Pay (inside the rate) + 8.33% of Week-off Work Pay + Festival Pay (on top, when paid)",
                "[inside] Earned Leave 9.264978 | 5% of Basic Pay");
        assertThat(statutory(r)).containsExactly(
                "EPF base 185.299568: Employee PF 22.235948, Employer EPF 6.800494, Employer EPS 15.435454, EDLI 0.926498, Admin Charges 0.926498",
                "ESIC base 185.299568: Employee ESIC 1.389747, Employer ESIC 6.022236",
                "GRATUITY base 185.299568: Gratuity 8.912909");
        assertThat(events(r)).containsExactly(
                "Night Allowance 0.000000 [in the sample] | ₹0 per night shift",
                "Week-off Work Pay 185.299568 [own credit] | 1 × day pay (Basic Pay + House Rent Allowance + Conveyance Allowance), per week-off day",
                "Festival Pay 185.299568 [own credit] | (multiplier 2 − 1) × day pay, on top of that day’s pay",
                "Cancellation Compensation — [own credit] | from Payroll Settings → Cancellation");
        assertThat(notes(r)).containsExactly(
                "WARN: Low-earning day (§2.2): Basic is squeezed to ₹185.30 so that Basic + inside Benefits fit inside ₹210.00, and allowances get 0. Piece Rate gets no top-up while the switch is Off (§8), so this day goes on the “below minimum wage” list for the RM.");
    }

    @Test
    void example12_includedBonusOnBasicAndHra() {
        PayStructureSpec spec = edit(hourly(), STATUTORY_BONUS)
                .base(id(hourly(), BASIC_PAY), id(hourly(), ALLOWANCE), id(hourly(), WEEK_OFF_WORK_PAY), id(hourly(), FESTIVAL_PAY))
                .into(hourly());
        PayResult r = run(spec, sample().rate("100").hours("1"));
        assertThat(summary(r)).containsExactly(
                "earning 100.000000 · floor 35.375000 · topUp 0.000000 · lowDay false",
                "total 100.000000 · wages 50.000000 · addBack 0.000000",
                "worker 6.375000 · company 10.530000 · fund 0.000000 · wallet 93.625000",
                "companyCost 110.530000 · fee 8.000000 · beforeGst 118.530000 · gst 21.335400 · grand 139.865400 · overtime 100.000000");
        assertThat(lines(r)).containsExactly(
                "[breakup] Basic Pay 50.000000 | 50% of Pay Rate, never below minimum wage",
                "[breakup] House Rent Allowance 25.000000 | 50% of Basic Pay, limited to what is left",
                "[breakup] Conveyance Allowance 16.252500 | Whatever is left of the Pay Rate (always last)",
                "[inside] Bonus 6.247500 | 8.33% of Basic Pay + House Rent Allowance (inside the rate) + 8.33% of Week-off Work Pay + Festival Pay (on top, when paid)",
                "[inside] Earned Leave 2.500000 | 5% of Basic Pay");
        assertThat(statutory(r)).containsExactly(
                "EPF base 50.000000: Employee PF 6.000000, Employer EPF 1.835000, Employer EPS 4.165000, EDLI 0.250000, Admin Charges 0.250000",
                "ESIC base 50.000000: Employee ESIC 0.375000, Employer ESIC 1.625000",
                "GRATUITY base 50.000000: Gratuity 2.405000");
        assertThat(events(r)).containsExactly(
                "Overtime Pay 100.000000 [own credit] | 2 × hourly rate of Basic Pay, after 1 h",
                "Night Allowance 0.000000 [in the sample] | ₹0 per night shift",
                "Week-off Work Pay 91.252500 [own credit] | 1 × day pay (Basic Pay + House Rent Allowance + Conveyance Allowance), per week-off day",
                "Festival Pay 91.252500 [own credit] | (multiplier 2 − 1) × day pay, on top of that day’s pay",
                "Cancellation Compensation — [own credit] | from Payroll Settings → Cancellation");
        assertThat(notes(r)).isEmpty();
    }

    @Test
    void flowF16_salaryBonusCeiling_capsTheBaseAt8490() {
        PayStructureSpec spec = edit(salary(), STATUTORY_BONUS).ceiling(true).into(salary());
        PayResult r = run(spec, sample().rate("20000").shifts(26));
        assertThat(summary(r)).containsExactly(
                "earning 20000.000000 · floor 8490.000000 · topUp 0.000000 · lowDay false",
                "total 21540.550333 · wages 10000.000000 · addBack 770.275167",
                "worker 1373.210084 · company 2268.219950 · fund 1540.550333 · wallet 18626.789916",
                "companyCost 23808.770283 · fee 1723.244027 · beforeGst 25532.014310 · gst 4595.762576 · grand 30127.776886 · overtime 83.333333");
        assertThat(lines(r)).containsExactly(
                "[breakup] Basic Pay 10000.000000 | 50% of Pay Rate, never below minimum wage",
                "[breakup] House Rent Allowance 5000.000000 | 50% of Basic Pay, limited to what is left",
                "[breakup] Conveyance Allowance 5000.000000 | Whatever is left of the Pay Rate (always last)",
                "[on top] Bonus 707.217000 | 8.33% of Basic Pay + Week-off Work Pay + Festival Pay, base capped at max(₹7,000, minimum wage × days in month)",
                "[on top] Earned Leave 833.333333 | 1.25 days of pay a month (pay ÷ days in month)");
        assertThat(statutory(r)).containsExactly(
                "EPF base 10770.275167: Employee PF 1292.433020, Employer EPF 395.269099, Employer EPS 897.163921, EDLI 53.851376, Admin Charges 53.851376",
                "ESIC base 10770.275167: Employee ESIC 80.777064, Employer ESIC 350.033943",
                "GRATUITY base 10770.275167: Gratuity 518.050236");
        assertThat(events(r)).containsExactly(
                "Overtime Pay 83.333333 [own credit] | 2 × hourly rate of Basic Pay, after 1 h",
                "Night Allowance 0.000000 [in the sample] | ₹0 per night shift",
                "Week-off Work Pay 666.666667 [own credit] | 1 × day pay (Basic Pay + House Rent Allowance + Conveyance Allowance), per week-off day",
                "Festival Pay 666.666667 [own credit] | (multiplier 2 − 1) × day pay, on top of that day’s pay",
                "Cancellation Compensation — [own credit] | from Payroll Settings → Cancellation");
        assertThat(notes(r)).containsExactly(
                "NOTE: Bonus: the government ceiling caps the base at ₹8,490.00.",
                "NOTE: 50% rule (§2.4): the non-wage part is 53.6% of ₹21,540.55, so ₹770.28 is added back to every statutory base automatically. CA to confirm.");
    }

    @Test
    void dailyBonusCeiling_capsTheDayBaseAt283() {
        PayStructureSpec spec = edit(daily(), STATUTORY_BONUS).ceiling(true).into(daily());
        PayResult r = run(spec, sample().rate("1000"));
        assertThat(summary(r)).containsExactly(
                "earning 1000.000000 · floor 283.000000 · topUp 0.000000 · lowDay false",
                "total 1000.000000 · wages 500.000000 · addBack 0.000000",
                "worker 63.750000 · company 105.300000 · fund 0.000000 · wallet 936.250000",
                "companyCost 1105.300000 · fee 80.000000 · beforeGst 1185.300000 · gst 213.354000 · grand 1398.654000 · overtime 125.000000");
        assertThat(lines(r)).containsExactly(
                "[breakup] Basic Pay 500.000000 | 50% of Pay Rate, never below minimum wage",
                "[breakup] House Rent Allowance 250.000000 | 50% of Basic Pay, limited to what is left",
                "[breakup] Conveyance Allowance 201.426100 | Whatever is left of the Pay Rate (always last)",
                "[inside] Bonus 23.573900 | 8.33% of Basic Pay (inside the rate) + 8.33% of Week-off Work Pay + Festival Pay (on top, when paid), base capped at max(₹7,000, minimum wage × days in month)",
                "[inside] Earned Leave 25.000000 | 5% of Basic Pay");
        assertThat(statutory(r)).containsExactly(
                "EPF base 500.000000: Employee PF 60.000000, Employer EPF 18.350000, Employer EPS 41.650000, EDLI 2.500000, Admin Charges 2.500000",
                "ESIC base 500.000000: Employee ESIC 3.750000, Employer ESIC 16.250000",
                "GRATUITY base 500.000000: Gratuity 24.050000");
        assertThat(events(r)).containsExactly(
                "Overtime Pay 125.000000 [own credit] | 2 × hourly rate of Basic Pay, after 1 h",
                "Night Allowance 0.000000 [in the sample] | ₹0 per night shift",
                "Week-off Work Pay 951.426100 [own credit] | 1 × day pay (Basic Pay + House Rent Allowance + Conveyance Allowance), per week-off day",
                "Festival Pay 951.426100 [own credit] | (multiplier 2 − 1) × day pay, on top of that day’s pay",
                "Cancellation Compensation — [own credit] | from Payroll Settings → Cancellation");
        assertThat(notes(r)).containsExactly(
                "NOTE: Bonus: the government ceiling caps the base at ₹283.00.");
    }

    @Test
    void daily300_getsAMinimumWageTopUp() {
        PayResult r = run(daily(), sample().rate("300"));
        assertThat(summary(r)).containsExactly(
                "earning 300.000000 · floor 283.000000 · topUp 20.723900 · lowDay false",
                "total 320.723900 · wages 283.000000 · addBack 0.000000",
                "worker 36.082500 · company 59.599800 · fund 0.000000 · wallet 284.641400",
                "companyCost 380.323700 · fee 25.657912 · beforeGst 405.981612 · gst 73.076690 · grand 479.058302 · overtime 70.750000");
        assertThat(lines(r)).containsExactly(
                "[breakup] Basic Pay 283.000000 | 50% of Pay Rate, never below minimum wage",
                "[breakup] House Rent Allowance 0.000000 | 50% of Basic Pay, limited to what is left",
                "[breakup] Conveyance Allowance 0.000000 | Whatever is left of the Pay Rate (always last)",
                "[inside] Bonus 23.573900 | 8.33% of Basic Pay (inside the rate) + 8.33% of Week-off Work Pay + Festival Pay (on top, when paid)",
                "[inside] Earned Leave 14.150000 | 5% of Basic Pay");
        assertThat(statutory(r)).containsExactly(
                "EPF base 283.000000: Employee PF 33.960000, Employer EPF 10.386100, Employer EPS 23.573900, EDLI 1.415000, Admin Charges 1.415000",
                "ESIC base 283.000000: Employee ESIC 2.122500, Employer ESIC 9.197500",
                "GRATUITY base 283.000000: Gratuity 13.612300");
        assertThat(events(r)).containsExactly(
                "Overtime Pay 70.750000 [own credit] | 2 × hourly rate of Basic Pay, after 1 h",
                "Night Allowance 0.000000 [in the sample] | ₹0 per night shift",
                "Week-off Work Pay 283.000000 [own credit] | 1 × day pay (Basic Pay + House Rent Allowance + Conveyance Allowance), per week-off day",
                "Festival Pay 283.000000 [own credit] | (multiplier 2 − 1) × day pay, on top of that day’s pay",
                "Cancellation Compensation — [own credit] | from Payroll Settings → Cancellation");
        assertThat(notes(r)).containsExactly(
                "WARN: The pay rate can’t cover minimum wage, so a Minimum-wage top-up of ₹20.72 is added and billed to the company, and the vacancy shows on the minimum-wage report (exact top-up formula: CA to confirm).");
    }

    @Test
    void piece210_withTheTopUpSwitchOn_getsATopUp() {
        PayResult r = run(piece(), sample().rate("3").units("70"), Map.of(), settings(true), List.of());
        assertThat(summary(r)).containsExactly(
                "earning 210.000000 · floor 283.000000 · topUp 110.723900 · lowDay false",
                "total 320.723900 · wages 283.000000 · addBack 0.000000",
                "worker 36.082500 · company 59.599800 · fund 0.000000 · wallet 284.641400",
                "companyCost 380.323700 · fee 25.657912 · beforeGst 405.981612 · gst 73.076690 · grand 479.058302 · overtime none");
        assertThat(lines(r)).containsExactly(
                "[breakup] Basic Pay 283.000000 | 50% of Pay Rate, never below minimum wage",
                "[breakup] House Rent Allowance 0.000000 | 50% of Basic Pay, limited to what is left",
                "[breakup] Conveyance Allowance 0.000000 | Whatever is left of the Pay Rate (always last)",
                "[inside] Bonus 23.573900 | 8.33% of Basic Pay (inside the rate) + 8.33% of Week-off Work Pay + Festival Pay (on top, when paid)",
                "[inside] Earned Leave 14.150000 | 5% of Basic Pay");
        assertThat(statutory(r)).containsExactly(
                "EPF base 283.000000: Employee PF 33.960000, Employer EPF 10.386100, Employer EPS 23.573900, EDLI 1.415000, Admin Charges 1.415000",
                "ESIC base 283.000000: Employee ESIC 2.122500, Employer ESIC 9.197500",
                "GRATUITY base 283.000000: Gratuity 13.612300");
        assertThat(events(r)).containsExactly(
                "Night Allowance 0.000000 [in the sample] | ₹0 per night shift",
                "Week-off Work Pay 283.000000 [own credit] | 1 × day pay (Basic Pay + House Rent Allowance + Conveyance Allowance), per week-off day",
                "Festival Pay 283.000000 [own credit] | (multiplier 2 − 1) × day pay, on top of that day’s pay",
                "Cancellation Compensation — [own credit] | from Payroll Settings → Cancellation");
        assertThat(notes(r)).containsExactly(
                "WARN: The pay rate can’t cover minimum wage, so a Minimum-wage top-up of ₹110.72 is added and billed to the company, and the vacancy shows on the minimum-wage report (exact top-up formula: CA to confirm).");
    }

    @Test
    void issue95_daily200FourHours_liftsBasicToTheFloor() {
        PayResult r = run(daily(), sample().rate("200").hours("4"));
        assertThat(summary(r)).containsExactly(
                "earning 200.000000 · floor 141.500000 · topUp 0.000000 · lowDay false",
                "total 200.000000 · wages 141.500000 · addBack 0.000000",
                "worker 18.041250 · company 29.799900 · fund 0.000000 · wallet 181.958750",
                "companyCost 229.799900 · fee 16.000000 · beforeGst 245.799900 · gst 44.243982 · grand 290.043882 · overtime 70.750000");
        assertThat(lines(r)).containsExactly(
                "[breakup] Basic Pay 141.500000 | 50% of Pay Rate, never below minimum wage",
                "[breakup] House Rent Allowance 39.638050 | 50% of Basic Pay, limited to what is left",
                "[breakup] Conveyance Allowance 0.000000 | Whatever is left of the Pay Rate (always last)",
                "[inside] Bonus 11.786950 | 8.33% of Basic Pay (inside the rate) + 8.33% of Week-off Work Pay + Festival Pay (on top, when paid)",
                "[inside] Earned Leave 7.075000 | 5% of Basic Pay");
        assertThat(statutory(r)).containsExactly(
                "EPF base 141.500000: Employee PF 16.980000, Employer EPF 5.193050, Employer EPS 11.786950, EDLI 0.707500, Admin Charges 0.707500",
                "ESIC base 141.500000: Employee ESIC 1.061250, Employer ESIC 4.598750",
                "GRATUITY base 141.500000: Gratuity 6.806150");
        assertThat(events(r)).containsExactly(
                "Overtime Pay 70.750000 [own credit] | 2 × hourly rate of Basic Pay, after 1 h",
                "Night Allowance 0.000000 [in the sample] | ₹0 per night shift",
                "Week-off Work Pay 181.138050 [own credit] | 1 × day pay (Basic Pay + House Rent Allowance + Conveyance Allowance), per week-off day",
                "Festival Pay 181.138050 [own credit] | (multiplier 2 − 1) × day pay, on top of that day’s pay",
                "Cancellation Compensation — [own credit] | from Payroll Settings → Cancellation");
        assertThat(notes(r)).isEmpty();
    }

    @Test
    void issue96_daily150_topUp170_7239() {
        PayResult r = run(daily(), sample().rate("150"));
        assertThat(summary(r)).containsExactly(
                "earning 150.000000 · floor 283.000000 · topUp 170.723900 · lowDay false",
                "total 320.723900 · wages 283.000000 · addBack 0.000000",
                "worker 36.082500 · company 59.599800 · fund 0.000000 · wallet 284.641400",
                "companyCost 380.323700 · fee 25.657912 · beforeGst 405.981612 · gst 73.076690 · grand 479.058302 · overtime 70.750000");
        assertThat(lines(r)).containsExactly(
                "[breakup] Basic Pay 283.000000 | 50% of Pay Rate, never below minimum wage",
                "[breakup] House Rent Allowance 0.000000 | 50% of Basic Pay, limited to what is left",
                "[breakup] Conveyance Allowance 0.000000 | Whatever is left of the Pay Rate (always last)",
                "[inside] Bonus 23.573900 | 8.33% of Basic Pay (inside the rate) + 8.33% of Week-off Work Pay + Festival Pay (on top, when paid)",
                "[inside] Earned Leave 14.150000 | 5% of Basic Pay");
        assertThat(statutory(r)).containsExactly(
                "EPF base 283.000000: Employee PF 33.960000, Employer EPF 10.386100, Employer EPS 23.573900, EDLI 1.415000, Admin Charges 1.415000",
                "ESIC base 283.000000: Employee ESIC 2.122500, Employer ESIC 9.197500",
                "GRATUITY base 283.000000: Gratuity 13.612300");
        assertThat(events(r)).containsExactly(
                "Overtime Pay 70.750000 [own credit] | 2 × hourly rate of Basic Pay, after 1 h",
                "Night Allowance 0.000000 [in the sample] | ₹0 per night shift",
                "Week-off Work Pay 283.000000 [own credit] | 1 × day pay (Basic Pay + House Rent Allowance + Conveyance Allowance), per week-off day",
                "Festival Pay 283.000000 [own credit] | (multiplier 2 − 1) × day pay, on top of that day’s pay",
                "Cancellation Compensation — [own credit] | from Payroll Settings → Cancellation");
        assertThat(notes(r)).containsExactly(
                "WARN: The pay rate can’t cover minimum wage, so a Minimum-wage top-up of ₹170.72 is added and billed to the company, and the vacancy shows on the minimum-wage report (exact top-up formula: CA to confirm).");
    }

    @Test
    void example5_pfAlready1750_capsEmployeePfAt50() {
        PayResult r = run(daily(), sample().rate("1000").pfSoFar("1750"));
        assertThat(summary(r)).containsExactly(
                "earning 1000.000000 · floor 283.000000 · topUp 0.000000 · lowDay false",
                "total 1000.000000 · wages 500.000000 · addBack 0.000000",
                "worker 53.750000 · company 105.300000 · fund 0.000000 · wallet 946.250000",
                "companyCost 1105.300000 · fee 80.000000 · beforeGst 1185.300000 · gst 213.354000 · grand 1398.654000 · overtime 125.000000");
        assertThat(lines(r)).containsExactly(
                "[breakup] Basic Pay 500.000000 | 50% of Pay Rate, never below minimum wage",
                "[breakup] House Rent Allowance 250.000000 | 50% of Basic Pay, limited to what is left",
                "[breakup] Conveyance Allowance 183.350000 | Whatever is left of the Pay Rate (always last)",
                "[inside] Bonus 41.650000 | 8.33% of Basic Pay (inside the rate) + 8.33% of Week-off Work Pay + Festival Pay (on top, when paid)",
                "[inside] Earned Leave 25.000000 | 5% of Basic Pay");
        assertThat(statutory(r)).containsExactly(
                "EPF base 500.000000: Employee PF 50.000000 (capped: ₹1,750.00 already this month (all companies), max ₹1,800.00 a month), Employer EPF 18.350000, Employer EPS 41.650000, EDLI 2.500000, Admin Charges 2.500000",
                "ESIC base 500.000000: Employee ESIC 3.750000, Employer ESIC 16.250000",
                "GRATUITY base 500.000000: Gratuity 24.050000");
        assertThat(events(r)).containsExactly(
                "Overtime Pay 125.000000 [own credit] | 2 × hourly rate of Basic Pay, after 1 h",
                "Night Allowance 0.000000 [in the sample] | ₹0 per night shift",
                "Week-off Work Pay 933.350000 [own credit] | 1 × day pay (Basic Pay + House Rent Allowance + Conveyance Allowance), per week-off day",
                "Festival Pay 933.350000 [own credit] | (multiplier 2 − 1) × day pay, on top of that day’s pay",
                "Cancellation Compensation — [own credit] | from Payroll Settings → Cancellation");
        assertThat(notes(r)).isEmpty();
    }

    @Test
    void example6_age60_movesEpsToEmployerEpf() {
        PayResult r = run(daily(), sample().rate("1000").age(60));
        assertThat(summary(r)).containsExactly(
                "earning 1000.000000 · floor 283.000000 · topUp 0.000000 · lowDay false",
                "total 1000.000000 · wages 500.000000 · addBack 0.000000",
                "worker 63.750000 · company 105.300000 · fund 0.000000 · wallet 936.250000",
                "companyCost 1105.300000 · fee 80.000000 · beforeGst 1185.300000 · gst 213.354000 · grand 1398.654000 · overtime 125.000000");
        assertThat(lines(r)).containsExactly(
                "[breakup] Basic Pay 500.000000 | 50% of Pay Rate, never below minimum wage",
                "[breakup] House Rent Allowance 250.000000 | 50% of Basic Pay, limited to what is left",
                "[breakup] Conveyance Allowance 183.350000 | Whatever is left of the Pay Rate (always last)",
                "[inside] Bonus 41.650000 | 8.33% of Basic Pay (inside the rate) + 8.33% of Week-off Work Pay + Festival Pay (on top, when paid)",
                "[inside] Earned Leave 25.000000 | 5% of Basic Pay");
        assertThat(statutory(r)).containsExactly(
                "EPF base 500.000000: Employee PF 60.000000, Employer EPF 60.000000 (includes Employer EPS (worker is 58+)), Employer EPS 0.000000 (worker is 58+: moved to Employer EPF), EDLI 2.500000, Admin Charges 2.500000",
                "ESIC base 500.000000: Employee ESIC 3.750000, Employer ESIC 16.250000",
                "GRATUITY base 500.000000: Gratuity 24.050000");
        assertThat(events(r)).containsExactly(
                "Overtime Pay 125.000000 [own credit] | 2 × hourly rate of Basic Pay, after 1 h",
                "Night Allowance 0.000000 [in the sample] | ₹0 per night shift",
                "Week-off Work Pay 933.350000 [own credit] | 1 × day pay (Basic Pay + House Rent Allowance + Conveyance Allowance), per week-off day",
                "Festival Pay 933.350000 [own credit] | (multiplier 2 − 1) × day pay, on top of that day’s pay",
                "Cancellation Compensation — [own credit] | from Payroll Settings → Cancellation");
        assertThat(notes(r)).isEmpty();
    }

    @Test
    void esicNotEligible_givesNoEsicAndTheNote() {
        PayResult r = run(daily(), sample().rate("1000").esic(false));
        assertThat(summary(r)).containsExactly(
                "earning 1000.000000 · floor 283.000000 · topUp 0.000000 · lowDay false",
                "total 1000.000000 · wages 500.000000 · addBack 0.000000",
                "worker 60.000000 · company 89.050000 · fund 0.000000 · wallet 940.000000",
                "companyCost 1089.050000 · fee 80.000000 · beforeGst 1169.050000 · gst 210.429000 · grand 1379.479000 · overtime 125.000000");
        assertThat(lines(r)).containsExactly(
                "[breakup] Basic Pay 500.000000 | 50% of Pay Rate, never below minimum wage",
                "[breakup] House Rent Allowance 250.000000 | 50% of Basic Pay, limited to what is left",
                "[breakup] Conveyance Allowance 183.350000 | Whatever is left of the Pay Rate (always last)",
                "[inside] Bonus 41.650000 | 8.33% of Basic Pay (inside the rate) + 8.33% of Week-off Work Pay + Festival Pay (on top, when paid)",
                "[inside] Earned Leave 25.000000 | 5% of Basic Pay");
        assertThat(statutory(r)).containsExactly(
                "EPF base 500.000000: Employee PF 60.000000, Employer EPF 18.350000, Employer EPS 41.650000, EDLI 2.500000, Admin Charges 2.500000",
                "GRATUITY base 500.000000: Gratuity 24.050000");
        assertThat(events(r)).containsExactly(
                "Overtime Pay 125.000000 [own credit] | 2 × hourly rate of Basic Pay, after 1 h",
                "Night Allowance 0.000000 [in the sample] | ₹0 per night shift",
                "Week-off Work Pay 933.350000 [own credit] | 1 × day pay (Basic Pay + House Rent Allowance + Conveyance Allowance), per week-off day",
                "Festival Pay 933.350000 [own credit] | (multiplier 2 − 1) × day pay, on top of that day’s pay",
                "Cancellation Compensation — [own credit] | from Payroll Settings → Cancellation");
        assertThat(notes(r)).containsExactly(
                "NOTE: ESIC: the worker is not eligible this half-year, so there is no ESIC.");
    }

    @Test
    void flowF08_siteAllowance50PerShift() {
        PayStructureSpec spec = siteAllowance(6).into(hourly());
        PayResult r = run(spec, sample().rate("100").hours("1"));
        assertThat(summary(r)).containsExactly(
                "earning 100.000000 · floor 35.375000 · topUp 0.000000 · lowDay false",
                "total 150.000000 · wages 50.000000 · addBack 25.000000",
                "worker 9.562500 · company 15.795000 · fund 0.000000 · wallet 140.437500",
                "companyCost 165.795000 · fee 12.000000 · beforeGst 177.795000 · gst 32.003100 · grand 209.798100 · overtime 100.000000");
        assertThat(lines(r)).containsExactly(
                "[breakup] Basic Pay 50.000000 | 50% of Pay Rate, never below minimum wage",
                "[breakup] House Rent Allowance 25.000000 | 50% of Basic Pay, limited to what is left",
                "[breakup] Conveyance Allowance 18.335000 | Whatever is left of the Pay Rate (always last)",
                "[inside] Bonus 4.165000 | 8.33% of Basic Pay (inside the rate) + 8.33% of Week-off Work Pay + Festival Pay (on top, when paid)",
                "[inside] Earned Leave 2.500000 | 5% of Basic Pay",
                "[extra] Site Allowance 50.000000 | ₹50 per shift");
        assertThat(statutory(r)).containsExactly(
                "EPF base 75.000000: Employee PF 9.000000, Employer EPF 2.752500, Employer EPS 6.247500, EDLI 0.375000, Admin Charges 0.375000",
                "ESIC base 75.000000: Employee ESIC 0.562500, Employer ESIC 2.437500",
                "GRATUITY base 75.000000: Gratuity 3.607500");
        assertThat(events(r)).containsExactly(
                "Overtime Pay 100.000000 [own credit] | 2 × hourly rate of Basic Pay, after 1 h",
                "Night Allowance 0.000000 [in the sample] | ₹0 per night shift",
                "Week-off Work Pay 93.335000 [own credit] | 1 × day pay (Basic Pay + House Rent Allowance + Conveyance Allowance), per week-off day",
                "Festival Pay 93.335000 [own credit] | (multiplier 2 − 1) × day pay, on top of that day’s pay",
                "Cancellation Compensation — [own credit] | from Payroll Settings → Cancellation",
                "Site Allowance 50.000000 [in the sample] | ₹50 per shift");
        assertThat(notes(r)).containsExactly(
                "NOTE: 50% rule (§2.4): the non-wage part is 66.7% of ₹150.00, so ₹25.00 is added back to every statutory base automatically. CA to confirm.");
    }

    @Test
    void flowF08_includedBonusOnNight100_paysTheExtraPayPartOnTop() {
        PayStructureSpec spec = siteAllowance(6).into(hourly());
        UUID night = id(hourly(), NIGHT_ALLOWANCE);
        spec = edit(spec, STATUTORY_BONUS)
                .base(id(hourly(), BASIC_PAY), night, id(hourly(), WEEK_OFF_WORK_PAY), id(hourly(), FESTIVAL_PAY))
                .into(spec);
        // Hourly's seeded Night limits are 0-0: the engine never checks company values (design §7.1).
        PayResult r = run(spec, sample().rate("100").hours("1").night(true), Map.of(night, new BigDecimal("100")));
        assertThat(summary(r)).containsExactly(
                "earning 100.000000 · floor 35.375000 · topUp 0.000000 · lowDay false",
                "total 258.330000 · wages 50.000000 · addBack 79.165000",
                "worker 16.468538 · company 27.202149 · fund 0.000000 · wallet 241.861463",
                "companyCost 285.532149 · fee 20.666400 · beforeGst 306.198549 · gst 55.115739 · grand 361.314288 · overtime 100.000000");
        assertThat(lines(r)).containsExactly(
                "[breakup] Basic Pay 50.000000 | 50% of Pay Rate, never below minimum wage",
                "[breakup] House Rent Allowance 25.000000 | 50% of Basic Pay, limited to what is left",
                "[breakup] Conveyance Allowance 18.335000 | Whatever is left of the Pay Rate (always last)",
                "[inside] Bonus 4.165000 | 8.33% of Basic Pay (inside the rate) + 8.33% of Night Allowance + Week-off Work Pay + Festival Pay (on top, when paid)",
                "[inside] Earned Leave 2.500000 | 5% of Basic Pay",
                "[extra] Night Allowance 100.000000 | ₹100 per night shift",
                "[extra] Site Allowance 50.000000 | ₹50 per shift",
                "[on top] Bonus 8.330000 | 8.33% of Night Allowance (the Extra Pay part, added on top: plan §18 F)");
        assertThat(statutory(r)).containsExactly(
                "EPF base 129.165000: Employee PF 15.499800, Employer EPF 4.740356, Employer EPS 10.759445, EDLI 0.645825, Admin Charges 0.645825",
                "ESIC base 129.165000: Employee ESIC 0.968738, Employer ESIC 4.197863",
                "GRATUITY base 129.165000: Gratuity 6.212837");
        assertThat(events(r)).containsExactly(
                "Overtime Pay 100.000000 [own credit] | 2 × hourly rate of Basic Pay, after 1 h",
                "Night Allowance 100.000000 [in the sample] | ₹100 per night shift",
                "Week-off Work Pay 93.335000 [own credit] | 1 × day pay (Basic Pay + House Rent Allowance + Conveyance Allowance), per week-off day",
                "Festival Pay 93.335000 [own credit] | (multiplier 2 − 1) × day pay, on top of that day’s pay",
                "Cancellation Compensation — [own credit] | from Payroll Settings → Cancellation",
                "Site Allowance 50.000000 [in the sample] | ₹50 per shift");
        assertThat(notes(r)).containsExactly(
                "NOTE: 50% rule (§2.4): the non-wage part is 80.6% of ₹258.33, so ₹79.17 is added back to every statutory base automatically. CA to confirm.");
    }

    @Test
    void salarySiteAndShiftBonusOn26NightShifts() {
        PayStructureSpec spec = siteAllowance(6).into(salary());
        spec = create(OTHER_EXTRA_PAY, "Shift Bonus").order(7).method(PCT_OF_COMPONENTS).value("10").limits("0", "20")
                .paidWhen(EVERY_SHIFT).base(id(salary(), BASIC_PAY)).into(spec);
        PayResult r = run(spec, sample().rate("20000").shifts(26).night(true));
        assertThat(summary(r)).containsExactly(
                "earning 20000.000000 · floor 8490.000000 · topUp 0.000000 · lowDay false",
                "total 23833.000000 · wages 10000.000000 · addBack 1916.500000",
                "worker 1519.353750 · company 2509.614900 · fund 1666.333333 · wallet 20647.312917",
                "companyCost 26342.614900 · fee 1906.640000 · beforeGst 28249.254900 · gst 5084.865882 · grand 33334.120782 · overtime 83.333333");
        assertThat(lines(r)).containsExactly(
                "[breakup] Basic Pay 10000.000000 | 50% of Pay Rate, never below minimum wage",
                "[breakup] House Rent Allowance 5000.000000 | 50% of Basic Pay, limited to what is left",
                "[breakup] Conveyance Allowance 5000.000000 | Whatever is left of the Pay Rate (always last)",
                "[extra] Night Allowance 0.000000 | ₹0 per night shift × 26 night shifts",
                "[extra] Site Allowance 1300.000000 | ₹50 per shift × 26 shifts",
                "[extra] Shift Bonus 866.666667 | 10% of Basic Pay, per shift × 26 shifts",
                "[on top] Bonus 833.000000 | 8.33% of Basic Pay + Week-off Work Pay + Festival Pay",
                "[on top] Earned Leave 833.333333 | 1.25 days of pay a month (pay ÷ days in month)");
        assertThat(statutory(r)).containsExactly(
                "EPF base 11916.500000: Employee PF 1429.980000, Employer EPF 437.335550, Employer EPS 992.644450, EDLI 59.582500, Admin Charges 59.582500",
                "ESIC base 11916.500000: Employee ESIC 89.373750, Employer ESIC 387.286250",
                "GRATUITY base 11916.500000: Gratuity 573.183650");
        assertThat(events(r)).containsExactly(
                "Overtime Pay 83.333333 [own credit] | 2 × hourly rate of Basic Pay, after 1 h",
                "Night Allowance 0.000000 [in the sample] | ₹0 per night shift",
                "Week-off Work Pay 666.666667 [own credit] | 1 × day pay (Basic Pay + House Rent Allowance + Conveyance Allowance), per week-off day",
                "Festival Pay 666.666667 [own credit] | (multiplier 2 − 1) × day pay, on top of that day’s pay",
                "Cancellation Compensation — [own credit] | from Payroll Settings → Cancellation",
                "Site Allowance 50.000000 [in the sample] | ₹50 per shift",
                "Shift Bonus 33.333333 [in the sample] | 10% of Basic Pay, per shift");
        assertThat(notes(r)).containsExactly(
                "NOTE: 50% rule (§2.4): the non-wage part is 58.0% of ₹23,833.00, so ₹1,916.50 is added back to every statutory base automatically. CA to confirm.");
    }

    @Test
    void flowF11_toolBenefitFlat2_isPaidPerHour() {
        PayStructureSpec spec = create(OTHER_BENEFIT, "Tool Benefit").order(3).method(FLAT_AMOUNT).value("2").into(hourly());
        PayResult r = run(spec, sample().rate("100").hours("8"));
        assertThat(summary(r)).containsExactly(
                "earning 800.000000 · floor 283.000000 · topUp 0.000000 · lowDay false",
                "total 816.000000 · wages 400.000000 · addBack 8.000000",
                "worker 52.020000 · company 85.924800 · fund 0.000000 · wallet 763.980000",
                "companyCost 901.924800 · fee 65.280000 · beforeGst 967.204800 · gst 174.096864 · grand 1141.301664 · overtime 100.000000");
        assertThat(lines(r)).containsExactly(
                "[breakup] Basic Pay 400.000000 | 50% of Pay Rate, never below minimum wage",
                "[breakup] House Rent Allowance 200.000000 | 50% of Basic Pay, limited to what is left",
                "[breakup] Conveyance Allowance 146.680000 | Whatever is left of the Pay Rate (always last)",
                "[inside] Bonus 33.320000 | 8.33% of Basic Pay (inside the rate) + 8.33% of Week-off Work Pay + Festival Pay (on top, when paid)",
                "[inside] Earned Leave 20.000000 | 5% of Basic Pay",
                "[on top] Tool Benefit 16.000000 | ₹2 per hour");
        assertThat(statutory(r)).containsExactly(
                "EPF base 408.000000: Employee PF 48.960000, Employer EPF 14.973600, Employer EPS 33.986400, EDLI 2.040000, Admin Charges 2.040000",
                "ESIC base 408.000000: Employee ESIC 3.060000, Employer ESIC 13.260000",
                "GRATUITY base 408.000000: Gratuity 19.624800");
        assertThat(events(r)).containsExactly(
                "Overtime Pay 100.000000 [own credit] | 2 × hourly rate of Basic Pay, after 1 h",
                "Night Allowance 0.000000 [in the sample] | ₹0 per night shift",
                "Week-off Work Pay 746.680000 [own credit] | 1 × day pay (Basic Pay + House Rent Allowance + Conveyance Allowance), per week-off day",
                "Festival Pay 746.680000 [own credit] | (multiplier 2 − 1) × day pay, on top of that day’s pay",
                "Cancellation Compensation — [own credit] | from Payroll Settings → Cancellation");
        assertThat(notes(r)).containsExactly(
                "NOTE: 50% rule (§2.4): the non-wage part is 51.0% of ₹816.00, so ₹8.00 is added back to every statutory base automatically. CA to confirm.");
    }

    @Test
    void dailyEarnedLeaveNotIncludedAsDaysOfPay() {
        PayStructureSpec spec = edit(daily(), EARNED_LEAVE).inside(false).method(DAYS_OF_PAY).value("1.25").limits("1.25", "3")
                .base().into(daily());
        PayResult r = run(spec, sample().rate("1000"));
        assertThat(summary(r)).containsExactly(
                "earning 1000.000000 · floor 283.000000 · topUp 0.000000 · lowDay false",
                "total 1041.666667 · wages 500.000000 · addBack 20.833333",
                "worker 66.406250 · company 109.687500 · fund 0.000000 · wallet 975.260417",
                "companyCost 1151.354167 · fee 83.333333 · beforeGst 1234.687500 · gst 222.243750 · grand 1456.931250 · overtime 125.000000");
        assertThat(lines(r)).containsExactly(
                "[breakup] Basic Pay 500.000000 | 50% of Pay Rate, never below minimum wage",
                "[breakup] House Rent Allowance 250.000000 | 50% of Basic Pay, limited to what is left",
                "[breakup] Conveyance Allowance 208.350000 | Whatever is left of the Pay Rate (always last)",
                "[inside] Bonus 41.650000 | 8.33% of Basic Pay (inside the rate) + 8.33% of Week-off Work Pay + Festival Pay (on top, when paid)",
                "[on top] Earned Leave 41.666667 | 1.25 days of pay a month (pay ÷ days in month)");
        assertThat(statutory(r)).containsExactly(
                "EPF base 520.833333: Employee PF 62.500000, Employer EPF 19.114583, Employer EPS 43.385417, EDLI 2.604167, Admin Charges 2.604167",
                "ESIC base 520.833333: Employee ESIC 3.906250, Employer ESIC 16.927083",
                "GRATUITY base 520.833333: Gratuity 25.052083");
        assertThat(events(r)).containsExactly(
                "Overtime Pay 125.000000 [own credit] | 2 × hourly rate of Basic Pay, after 1 h",
                "Night Allowance 0.000000 [in the sample] | ₹0 per night shift",
                "Week-off Work Pay 958.350000 [own credit] | 1 × day pay (Basic Pay + House Rent Allowance + Conveyance Allowance), per week-off day",
                "Festival Pay 958.350000 [own credit] | (multiplier 2 − 1) × day pay, on top of that day’s pay",
                "Cancellation Compensation — [own credit] | from Payroll Settings → Cancellation");
        assertThat(notes(r)).containsExactly(
                "NOTE: 50% rule (§2.4): the non-wage part is 52.0% of ₹1,041.67, so ₹20.83 is added back to every statutory base automatically. CA to confirm.");
    }

    @Test
    void flowF21_overtimeOnBasicAndHra_pays187_5AnHour() {
        PayStructureSpec spec = edit(daily(), OVERTIME_PAY).base(id(daily(), BASIC_PAY), id(daily(), ALLOWANCE)).into(daily());
        PayResult r = run(spec, sample().rate("1000"));
        assertThat(summary(r)).containsExactly(
                "earning 1000.000000 · floor 283.000000 · topUp 0.000000 · lowDay false",
                "total 1000.000000 · wages 500.000000 · addBack 0.000000",
                "worker 63.750000 · company 105.300000 · fund 0.000000 · wallet 936.250000",
                "companyCost 1105.300000 · fee 80.000000 · beforeGst 1185.300000 · gst 213.354000 · grand 1398.654000 · overtime 187.500000");
        assertThat(lines(r)).containsExactly(
                "[breakup] Basic Pay 500.000000 | 50% of Pay Rate, never below minimum wage",
                "[breakup] House Rent Allowance 250.000000 | 50% of Basic Pay, limited to what is left",
                "[breakup] Conveyance Allowance 183.350000 | Whatever is left of the Pay Rate (always last)",
                "[inside] Bonus 41.650000 | 8.33% of Basic Pay (inside the rate) + 8.33% of Week-off Work Pay + Festival Pay (on top, when paid)",
                "[inside] Earned Leave 25.000000 | 5% of Basic Pay");
        assertThat(statutory(r)).containsExactly(
                "EPF base 500.000000: Employee PF 60.000000, Employer EPF 18.350000, Employer EPS 41.650000, EDLI 2.500000, Admin Charges 2.500000",
                "ESIC base 500.000000: Employee ESIC 3.750000, Employer ESIC 16.250000",
                "GRATUITY base 500.000000: Gratuity 24.050000");
        assertThat(events(r)).containsExactly(
                "Overtime Pay 187.500000 [own credit] | 2 × hourly rate of Basic Pay + House Rent Allowance, after 1 h",
                "Night Allowance 0.000000 [in the sample] | ₹0 per night shift",
                "Week-off Work Pay 933.350000 [own credit] | 1 × day pay (Basic Pay + House Rent Allowance + Conveyance Allowance), per week-off day",
                "Festival Pay 933.350000 [own credit] | (multiplier 2 − 1) × day pay, on top of that day’s pay",
                "Cancellation Compensation — [own credit] | from Payroll Settings → Cancellation");
        assertThat(notes(r)).isEmpty();
    }

    @Test
    void dailyShiftAllowance5PercentOfPayRate() {
        PayStructureSpec spec = create(ALLOWANCE, "Shift Allowance").order(3).method(PCT_OF_PAY_RATE).value("5").into(daily());
        PayResult r = run(spec, sample().rate("1000"));
        assertThat(summary(r)).containsExactly(
                "earning 1000.000000 · floor 283.000000 · topUp 0.000000 · lowDay false",
                "total 1000.000000 · wages 500.000000 · addBack 0.000000",
                "worker 63.750000 · company 105.300000 · fund 0.000000 · wallet 936.250000",
                "companyCost 1105.300000 · fee 80.000000 · beforeGst 1185.300000 · gst 213.354000 · grand 1398.654000 · overtime 125.000000");
        assertThat(lines(r)).containsExactly(
                "[breakup] Basic Pay 500.000000 | 50% of Pay Rate, never below minimum wage",
                "[breakup] House Rent Allowance 250.000000 | 50% of Basic Pay, limited to what is left",
                "[breakup] Shift Allowance 50.000000 | 5% of Pay Rate, limited to what is left",
                "[breakup] Conveyance Allowance 133.350000 | Whatever is left of the Pay Rate (always last)",
                "[inside] Bonus 41.650000 | 8.33% of Basic Pay (inside the rate) + 8.33% of Week-off Work Pay + Festival Pay (on top, when paid)",
                "[inside] Earned Leave 25.000000 | 5% of Basic Pay");
        assertThat(statutory(r)).containsExactly(
                "EPF base 500.000000: Employee PF 60.000000, Employer EPF 18.350000, Employer EPS 41.650000, EDLI 2.500000, Admin Charges 2.500000",
                "ESIC base 500.000000: Employee ESIC 3.750000, Employer ESIC 16.250000",
                "GRATUITY base 500.000000: Gratuity 24.050000");
        assertThat(events(r)).containsExactly(
                "Overtime Pay 125.000000 [own credit] | 2 × hourly rate of Basic Pay, after 1 h",
                "Night Allowance 0.000000 [in the sample] | ₹0 per night shift",
                "Week-off Work Pay 883.350000 [own credit] | 1 × day pay (Basic Pay + House Rent Allowance + Conveyance Allowance), per week-off day",
                "Festival Pay 883.350000 [own credit] | (multiplier 2 − 1) × day pay, on top of that day’s pay",
                "Cancellation Compensation — [own credit] | from Payroll Settings → Cancellation");
        assertThat(notes(r)).isEmpty();
    }

    @Test
    void salaryCompanyChoices_31Days() {
        PayStructureSpec spec = salary();
        Map<UUID, BigDecimal> choices = Map.of(id(spec, STATUTORY_BONUS), new BigDecimal("12"), id(spec, EARNED_LEAVE), new BigDecimal("2"),
                id(spec, OVERTIME_PAY), new BigDecimal("3"), id(spec, FESTIVAL_PAY), new BigDecimal("3"));
        PayResult r = run(spec, sample().rate("20000").dim(31).shifts(26), choices);
        assertThat(summary(r)).containsExactly(
                "earning 20000.000000 · floor 8773.000000 · topUp 0.000000 · lowDay false",
                "total 22490.322581 · wages 10000.000000 · addBack 1245.161290",
                "worker 1433.758065 · company 2368.230968 · fund 2490.322581 · wallet 18566.241935",
                "companyCost 24858.553548 · fee 1799.225806 · beforeGst 26657.779355 · gst 4798.400284 · grand 31456.179639 · overtime 120.967742");
        assertThat(lines(r)).containsExactly(
                "[breakup] Basic Pay 10000.000000 | 50% of Pay Rate, never below minimum wage",
                "[breakup] House Rent Allowance 5000.000000 | 50% of Basic Pay, limited to what is left",
                "[breakup] Conveyance Allowance 5000.000000 | Whatever is left of the Pay Rate (always last)",
                "[on top] Bonus 1200.000000 | 12% of Basic Pay + Week-off Work Pay + Festival Pay",
                "[on top] Earned Leave 1290.322581 | 2 days of pay a month (pay ÷ days in month)");
        assertThat(statutory(r)).containsExactly(
                "EPF base 11245.161290: Employee PF 1349.419355, Employer EPF 412.697419, Employer EPS 936.721935, EDLI 56.225806, Admin Charges 56.225806",
                "ESIC base 11245.161290: Employee ESIC 84.338710, Employer ESIC 365.467742",
                "GRATUITY base 11245.161290: Gratuity 540.892258");
        assertThat(events(r)).containsExactly(
                "Overtime Pay 120.967742 [own credit] | 3 × hourly rate of Basic Pay, after 1 h",
                "Night Allowance 0.000000 [in the sample] | ₹0 per night shift",
                "Week-off Work Pay 645.161290 [own credit] | 1 × day pay (Basic Pay + House Rent Allowance + Conveyance Allowance), per week-off day",
                "Festival Pay 1290.322581 [own credit] | (multiplier 3 − 1) × day pay, on top of that day’s pay",
                "Cancellation Compensation — [own credit] | from Payroll Settings → Cancellation");
        assertThat(notes(r)).containsExactly(
                "NOTE: 50% rule (§2.4): the non-wage part is 55.5% of ₹22,490.32, so ₹1,245.16 is added back to every statutory base automatically. CA to confirm.");
    }

    @Test
    void e1_salary8000_topUp_bonusOnTheLiftedBasic_elOnTheOriginalSalary() {
        PayResult r = run(salary(), sample().rate("8000").shifts(26));
        assertThat(summary(r)).containsExactly(
                "earning 8000.000000 · floor 8490.000000 · topUp 490.000000 · lowDay false",
                "total 9530.550333 · wages 8490.000000 · addBack 0.000000",
                "worker 1082.475000 · company 1787.994000 · fund 1040.550333 · wallet 7407.525000",
                "companyCost 11318.544333 · fee 762.444027 · beforeGst 12080.988360 · gst 2174.577905 · grand 14255.566265 · overtime 70.750000");
        assertThat(lines(r)).containsExactly(
                "[breakup] Basic Pay 8490.000000 | 50% of Pay Rate, never below minimum wage",
                "[breakup] House Rent Allowance 0.000000 | 50% of Basic Pay, limited to what is left",
                "[breakup] Conveyance Allowance 0.000000 | Whatever is left of the Pay Rate (always last)",
                "[on top] Bonus 707.217000 | 8.33% of Basic Pay + Week-off Work Pay + Festival Pay",
                "[on top] Earned Leave 333.333333 | 1.25 days of pay a month (pay ÷ days in month)");
        assertThat(statutory(r)).containsExactly(
                "EPF base 8490.000000: Employee PF 1018.800000, Employer EPF 311.583000, Employer EPS 707.217000, EDLI 42.450000, Admin Charges 42.450000",
                "ESIC base 8490.000000: Employee ESIC 63.675000, Employer ESIC 275.925000",
                "GRATUITY base 8490.000000: Gratuity 408.369000");
        assertThat(events(r)).containsExactly(
                "Overtime Pay 70.750000 [own credit] | 2 × hourly rate of Basic Pay, after 1 h",
                "Night Allowance 0.000000 [in the sample] | ₹0 per night shift",
                "Week-off Work Pay 283.000000 [own credit] | 1 × day pay (Basic Pay + House Rent Allowance + Conveyance Allowance), per week-off day",
                "Festival Pay 283.000000 [own credit] | (multiplier 2 − 1) × day pay, on top of that day’s pay",
                "Cancellation Compensation — [own credit] | from Payroll Settings → Cancellation");
        assertThat(notes(r)).containsExactly(
                "WARN: The pay rate can’t cover minimum wage, so a Minimum-wage top-up of ₹490.00 is added and billed to the company, and the vacancy shows on the minimum-wage report (exact top-up formula: CA to confirm).");
    }

    @Test
    void e2_dailyBonusNotIncludedWithCeiling() {
        PayStructureSpec spec = edit(daily(), STATUTORY_BONUS).inside(false).ceiling(true).into(daily());
        PayResult r = run(spec, sample().rate("1000"));
        assertThat(summary(r)).containsExactly(
                "earning 1000.000000 · floor 283.000000 · topUp 0.000000 · lowDay false",
                "total 1023.573900 · wages 500.000000 · addBack 11.786950",
                "worker 65.252836 · company 107.782332 · fund 0.000000 · wallet 958.321064",
                "companyCost 1131.356232 · fee 81.885912 · beforeGst 1213.242144 · gst 218.383586 · grand 1431.625730 · overtime 125.000000");
        assertThat(lines(r)).containsExactly(
                "[breakup] Basic Pay 500.000000 | 50% of Pay Rate, never below minimum wage",
                "[breakup] House Rent Allowance 250.000000 | 50% of Basic Pay, limited to what is left",
                "[breakup] Conveyance Allowance 225.000000 | Whatever is left of the Pay Rate (always last)",
                "[inside] Earned Leave 25.000000 | 5% of Basic Pay",
                "[on top] Bonus 23.573900 | 8.33% of Basic Pay + Week-off Work Pay + Festival Pay, base capped at max(₹7,000, minimum wage × days in month)");
        assertThat(statutory(r)).containsExactly(
                "EPF base 511.786950: Employee PF 61.414434, Employer EPF 18.782581, Employer EPS 42.631853, EDLI 2.558935, Admin Charges 2.558935",
                "ESIC base 511.786950: Employee ESIC 3.838402, Employer ESIC 16.633076",
                "GRATUITY base 511.786950: Gratuity 24.616952");
        assertThat(events(r)).containsExactly(
                "Overtime Pay 125.000000 [own credit] | 2 × hourly rate of Basic Pay, after 1 h",
                "Night Allowance 0.000000 [in the sample] | ₹0 per night shift",
                "Week-off Work Pay 975.000000 [own credit] | 1 × day pay (Basic Pay + House Rent Allowance + Conveyance Allowance), per week-off day",
                "Festival Pay 975.000000 [own credit] | (multiplier 2 − 1) × day pay, on top of that day’s pay",
                "Cancellation Compensation — [own credit] | from Payroll Settings → Cancellation");
        assertThat(notes(r)).containsExactly(
                "NOTE: Bonus: the government ceiling caps the base at ₹283.00.",
                "NOTE: 50% rule (§2.4): the non-wage part is 51.2% of ₹1,023.57, so ₹11.79 is added back to every statutory base automatically. CA to confirm.");
    }

    @Test
    void e3_daily350WithExample12Base() {
        PayStructureSpec spec = edit(daily(), STATUTORY_BONUS)
                .base(id(daily(), BASIC_PAY), id(daily(), ALLOWANCE), id(daily(), WEEK_OFF_WORK_PAY), id(daily(), FESTIVAL_PAY))
                .into(daily());
        PayResult r = run(spec, sample().rate("350"));
        assertThat(summary(r)).containsExactly(
                "earning 350.000000 · floor 283.000000 · topUp 0.000000 · lowDay false",
                "total 350.000000 · wages 283.000000 · addBack 0.000000",
                "worker 36.082500 · company 59.599800 · fund 0.000000 · wallet 313.917500",
                "companyCost 409.599800 · fee 28.000000 · beforeGst 437.599800 · gst 78.767964 · grand 516.367764 · overtime 70.750000");
        assertThat(lines(r)).containsExactly(
                "[breakup] Basic Pay 283.000000 | 50% of Pay Rate, never below minimum wage",
                "[breakup] House Rent Allowance 27.024924 | 50% of Basic Pay, limited to what is left",
                "[breakup] Conveyance Allowance 0.000000 | Whatever is left of the Pay Rate (always last)",
                "[inside] Bonus 25.825076 | 8.33% of Basic Pay + House Rent Allowance (inside the rate) + 8.33% of Week-off Work Pay + Festival Pay (on top, when paid)",
                "[inside] Earned Leave 14.150000 | 5% of Basic Pay");
        assertThat(statutory(r)).containsExactly(
                "EPF base 283.000000: Employee PF 33.960000, Employer EPF 10.386100, Employer EPS 23.573900, EDLI 1.415000, Admin Charges 1.415000",
                "ESIC base 283.000000: Employee ESIC 2.122500, Employer ESIC 9.197500",
                "GRATUITY base 283.000000: Gratuity 13.612300");
        assertThat(events(r)).containsExactly(
                "Overtime Pay 70.750000 [own credit] | 2 × hourly rate of Basic Pay, after 1 h",
                "Night Allowance 0.000000 [in the sample] | ₹0 per night shift",
                "Week-off Work Pay 310.024924 [own credit] | 1 × day pay (Basic Pay + House Rent Allowance + Conveyance Allowance), per week-off day",
                "Festival Pay 310.024924 [own credit] | (multiplier 2 − 1) × day pay, on top of that day’s pay",
                "Cancellation Compensation — [own credit] | from Payroll Settings → Cancellation");
        assertThat(notes(r)).isEmpty();
    }

    @Test
    void e3b_pieceLowDayWithExample12Base() {
        PayStructureSpec spec = edit(piece(), STATUTORY_BONUS).base(id(piece(), BASIC_PAY), id(piece(), ALLOWANCE)).into(piece());
        PayResult r = run(spec, sample().rate("3").units("70"));
        assertThat(summary(r)).containsExactly(
                "earning 210.000000 · floor 283.000000 · topUp 0.000000 · lowDay true",
                "total 210.000000 · wages 185.299568 · addBack 0.000000",
                "worker 23.625695 · company 39.024089 · fund 0.000000 · wallet 186.374305",
                "companyCost 249.024089 · fee 16.800000 · beforeGst 265.824089 · gst 47.848336 · grand 313.672425 · overtime none");
        assertThat(lines(r)).containsExactly(
                "[breakup] Basic Pay 185.299568 | 50% of Pay Rate, never below minimum wage",
                "[breakup] House Rent Allowance 0.000000 | 50% of Basic Pay, limited to what is left",
                "[breakup] Conveyance Allowance 0.000000 | Whatever is left of the Pay Rate (always last)",
                "[inside] Bonus 15.435454 | 8.33% of Basic Pay + House Rent Allowance",
                "[inside] Earned Leave 9.264978 | 5% of Basic Pay");
        assertThat(statutory(r)).containsExactly(
                "EPF base 185.299568: Employee PF 22.235948, Employer EPF 6.800494, Employer EPS 15.435454, EDLI 0.926498, Admin Charges 0.926498",
                "ESIC base 185.299568: Employee ESIC 1.389747, Employer ESIC 6.022236",
                "GRATUITY base 185.299568: Gratuity 8.912909");
        assertThat(events(r)).containsExactly(
                "Night Allowance 0.000000 [in the sample] | ₹0 per night shift",
                "Week-off Work Pay 185.299568 [own credit] | 1 × day pay (Basic Pay + House Rent Allowance + Conveyance Allowance), per week-off day",
                "Festival Pay 185.299568 [own credit] | (multiplier 2 − 1) × day pay, on top of that day’s pay",
                "Cancellation Compensation — [own credit] | from Payroll Settings → Cancellation");
        assertThat(notes(r)).containsExactly(
                "WARN: Low-earning day (§2.2): Basic is squeezed to ₹185.30 so that Basic + inside Benefits fit inside ₹210.00, and allowances get 0. Piece Rate gets no top-up while the switch is Off (§8), so this day goes on the “below minimum wage” list for the RM.");
    }

    @Test
    void e4_salaryNightAllowanceAsMultipleOfRate_on26Nights() {
        PayStructureSpec spec = edit(salary(), NIGHT_ALLOWANCE).method(MULTIPLE_OF_RATE).value("0.1").limits("0", "1")
                .base(id(salary(), BASIC_PAY)).into(salary());
        PayResult r = run(spec, sample().rate("20000").shifts(26).night(true));
        assertThat(summary(r)).containsExactly(
                "earning 20000.000000 · floor 8490.000000 · topUp 0.000000 · lowDay false",
                "total 22533.000000 · wages 10000.000000 · addBack 1266.500000",
                "worker 1436.478750 · company 2372.724900 · fund 1666.333333 · wallet 19430.187917",
                "companyCost 24905.724900 · fee 1802.640000 · beforeGst 26708.364900 · gst 4807.505682 · grand 31515.870582 · overtime 83.333333");
        assertThat(lines(r)).containsExactly(
                "[breakup] Basic Pay 10000.000000 | 50% of Pay Rate, never below minimum wage",
                "[breakup] House Rent Allowance 5000.000000 | 50% of Basic Pay, limited to what is left",
                "[breakup] Conveyance Allowance 5000.000000 | Whatever is left of the Pay Rate (always last)",
                "[extra] Night Allowance 866.666667 | 0.1 × day pay (Basic Pay), per night shift × 26 night shifts",
                "[on top] Bonus 833.000000 | 8.33% of Basic Pay + Week-off Work Pay + Festival Pay",
                "[on top] Earned Leave 833.333333 | 1.25 days of pay a month (pay ÷ days in month)");
        assertThat(statutory(r)).containsExactly(
                "EPF base 11266.500000: Employee PF 1351.980000, Employer EPF 413.480550, Employer EPS 938.499450, EDLI 56.332500, Admin Charges 56.332500",
                "ESIC base 11266.500000: Employee ESIC 84.498750, Employer ESIC 366.161250",
                "GRATUITY base 11266.500000: Gratuity 541.918650");
        assertThat(events(r)).containsExactly(
                "Overtime Pay 83.333333 [own credit] | 2 × hourly rate of Basic Pay, after 1 h",
                "Night Allowance 33.333333 [in the sample] | 0.1 × day pay (Basic Pay), per night shift",
                "Week-off Work Pay 666.666667 [own credit] | 1 × day pay (Basic Pay + House Rent Allowance + Conveyance Allowance), per week-off day",
                "Festival Pay 666.666667 [own credit] | (multiplier 2 − 1) × day pay, on top of that day’s pay",
                "Cancellation Compensation — [own credit] | from Payroll Settings → Cancellation");
        assertThat(notes(r)).containsExactly(
                "NOTE: 50% rule (§2.4): the non-wage part is 55.6% of ₹22,533.00, so ₹1,266.50 is added back to every statutory base automatically. CA to confirm.");
    }

    @Test
    void e5_hourlyCeilingWithNightInTheBase_extraPayPartIsNotCapped() {
        UUID night = id(hourly(), NIGHT_ALLOWANCE);
        PayStructureSpec spec = edit(hourly(), STATUTORY_BONUS).ceiling(true)
                .base(id(hourly(), BASIC_PAY), night, id(hourly(), WEEK_OFF_WORK_PAY), id(hourly(), FESTIVAL_PAY))
                .into(hourly());
        spec = edit(spec, NIGHT_ALLOWANCE).limits("0", "100").into(spec);
        PayResult r = run(spec, sample().rate("100").hours("8").night(true), Map.of(night, new BigDecimal("100")));
        assertThat(summary(r)).containsExactly(
                "earning 800.000000 · floor 283.000000 · topUp 0.000000 · lowDay false",
                "total 908.330000 · wages 400.000000 · addBack 54.165000",
                "worker 57.906038 · company 95.647149 · fund 0.000000 · wallet 850.423963",
                "companyCost 1003.977149 · fee 72.666400 · beforeGst 1076.643549 · gst 193.795839 · grand 1270.439388 · overtime 100.000000");
        assertThat(lines(r)).containsExactly(
                "[breakup] Basic Pay 400.000000 | 50% of Pay Rate, never below minimum wage",
                "[breakup] House Rent Allowance 200.000000 | 50% of Basic Pay, limited to what is left",
                "[breakup] Conveyance Allowance 156.426100 | Whatever is left of the Pay Rate (always last)",
                "[inside] Bonus 23.573900 | 8.33% of Basic Pay (inside the rate) + 8.33% of Night Allowance + Week-off Work Pay + Festival Pay (on top, when paid), base capped at max(₹7,000, minimum wage × days in month)",
                "[inside] Earned Leave 20.000000 | 5% of Basic Pay",
                "[extra] Night Allowance 100.000000 | ₹100 per night shift",
                "[on top] Bonus 8.330000 | 8.33% of Night Allowance (the Extra Pay part, added on top: plan §18 F)");
        assertThat(statutory(r)).containsExactly(
                "EPF base 454.165000: Employee PF 54.499800, Employer EPF 16.667856, Employer EPS 37.831945, EDLI 2.270825, Admin Charges 2.270825",
                "ESIC base 454.165000: Employee ESIC 3.406238, Employer ESIC 14.760363",
                "GRATUITY base 454.165000: Gratuity 21.845337");
        assertThat(events(r)).containsExactly(
                "Overtime Pay 100.000000 [own credit] | 2 × hourly rate of Basic Pay, after 1 h",
                "Night Allowance 100.000000 [in the sample] | ₹100 per night shift",
                "Week-off Work Pay 756.426100 [own credit] | 1 × day pay (Basic Pay + House Rent Allowance + Conveyance Allowance), per week-off day",
                "Festival Pay 756.426100 [own credit] | (multiplier 2 − 1) × day pay, on top of that day’s pay",
                "Cancellation Compensation — [own credit] | from Payroll Settings → Cancellation");
        assertThat(notes(r)).containsExactly(
                "NOTE: Bonus: the government ceiling caps the base at ₹283.00.",
                "NOTE: 50% rule (§2.4): the non-wage part is 56.0% of ₹908.33, so ₹54.17 is added back to every statutory base automatically. CA to confirm.");
    }

    @Test
    void e6_esicSwitchedOffForTheType() {
        PayStructureSpec spec = daily().withCategorySwitches(Map.of(EPF, true, ESIC, false, GRATUITY, true));
        PayResult r = run(spec, sample().rate("1000"));
        assertThat(summary(r)).containsExactly(
                "earning 1000.000000 · floor 283.000000 · topUp 0.000000 · lowDay false",
                "total 1000.000000 · wages 500.000000 · addBack 0.000000",
                "worker 60.000000 · company 89.050000 · fund 0.000000 · wallet 940.000000",
                "companyCost 1089.050000 · fee 80.000000 · beforeGst 1169.050000 · gst 210.429000 · grand 1379.479000 · overtime 125.000000");
        assertThat(lines(r)).containsExactly(
                "[breakup] Basic Pay 500.000000 | 50% of Pay Rate, never below minimum wage",
                "[breakup] House Rent Allowance 250.000000 | 50% of Basic Pay, limited to what is left",
                "[breakup] Conveyance Allowance 183.350000 | Whatever is left of the Pay Rate (always last)",
                "[inside] Bonus 41.650000 | 8.33% of Basic Pay (inside the rate) + 8.33% of Week-off Work Pay + Festival Pay (on top, when paid)",
                "[inside] Earned Leave 25.000000 | 5% of Basic Pay");
        assertThat(statutory(r)).containsExactly(
                "EPF base 500.000000: Employee PF 60.000000, Employer EPF 18.350000, Employer EPS 41.650000, EDLI 2.500000, Admin Charges 2.500000",
                "GRATUITY base 500.000000: Gratuity 24.050000");
        assertThat(events(r)).containsExactly(
                "Overtime Pay 125.000000 [own credit] | 2 × hourly rate of Basic Pay, after 1 h",
                "Night Allowance 0.000000 [in the sample] | ₹0 per night shift",
                "Week-off Work Pay 933.350000 [own credit] | 1 × day pay (Basic Pay + House Rent Allowance + Conveyance Allowance), per week-off day",
                "Festival Pay 933.350000 [own credit] | (multiplier 2 − 1) × day pay, on top of that day’s pay",
                "Cancellation Compensation — [own credit] | from Payroll Settings → Cancellation");
        assertThat(notes(r)).containsExactly(
                "NOTE: ESIC is switched off for this vacancy type.");
    }

    @Test
    void e8_basic90Percent_squeezedWithoutTopUpOrNote() {
        PayStructureSpec spec = edit(daily(), BASIC_PAY).value("90").into(daily());
        PayResult r = run(spec, sample().rate("1000"));
        assertThat(summary(r)).containsExactly(
                "earning 1000.000000 · floor 283.000000 · topUp 0.000000 · lowDay false",
                "total 1000.000000 · wages 882.378893 · addBack 0.000000",
                "worker 112.503309 · company 185.828995 · fund 0.000000 · wallet 887.496691",
                "companyCost 1185.828995 · fee 80.000000 · beforeGst 1265.828995 · gst 227.849219 · grand 1493.678214 · overtime 220.594723");
        assertThat(lines(r)).containsExactly(
                "[breakup] Basic Pay 882.378893 | 90% of Pay Rate, never below minimum wage",
                "[breakup] House Rent Allowance 0.000000 | 50% of Basic Pay, limited to what is left",
                "[breakup] Conveyance Allowance 0.000000 | Whatever is left of the Pay Rate (always last)",
                "[inside] Bonus 73.502162 | 8.33% of Basic Pay (inside the rate) + 8.33% of Week-off Work Pay + Festival Pay (on top, when paid)",
                "[inside] Earned Leave 44.118945 | 5% of Basic Pay");
        assertThat(statutory(r)).containsExactly(
                "EPF base 882.378893: Employee PF 105.885467, Employer EPF 32.383305, Employer EPS 73.502162, EDLI 4.411894, Admin Charges 4.411894",
                "ESIC base 882.378893: Employee ESIC 6.617842, Employer ESIC 28.677314",
                "GRATUITY base 882.378893: Gratuity 42.442425");
        assertThat(events(r)).containsExactly(
                "Overtime Pay 220.594723 [own credit] | 2 × hourly rate of Basic Pay, after 1 h",
                "Night Allowance 0.000000 [in the sample] | ₹0 per night shift",
                "Week-off Work Pay 882.378893 [own credit] | 1 × day pay (Basic Pay + House Rent Allowance + Conveyance Allowance), per week-off day",
                "Festival Pay 882.378893 [own credit] | (multiplier 2 − 1) × day pay, on top of that day’s pay",
                "Cancellation Compensation — [own credit] | from Payroll Settings → Cancellation");
        assertThat(notes(r)).isEmpty();
    }

    @Test
    void e11_salary50000_capsEmployeePfAt1800() {
        PayResult r = run(salary(), sample().rate("50000").shifts(26));
        assertThat(summary(r)).containsExactly(
                "earning 50000.000000 · floor 8490.000000 · topUp 0.000000 · lowDay false",
                "total 54165.833333 · wages 25000.000000 · addBack 2082.916667",
                "worker 2003.121875 · company 5703.662250 · fund 4165.833333 · wallet 47996.878125",
                "companyCost 59869.495583 · fee 4333.266667 · beforeGst 64202.762250 · gst 11556.497205 · grand 75759.259455 · overtime 208.333333");
        assertThat(lines(r)).containsExactly(
                "[breakup] Basic Pay 25000.000000 | 50% of Pay Rate, never below minimum wage",
                "[breakup] House Rent Allowance 12500.000000 | 50% of Basic Pay, limited to what is left",
                "[breakup] Conveyance Allowance 12500.000000 | Whatever is left of the Pay Rate (always last)",
                "[on top] Bonus 2082.500000 | 8.33% of Basic Pay + Week-off Work Pay + Festival Pay",
                "[on top] Earned Leave 2083.333333 | 1.25 days of pay a month (pay ÷ days in month)");
        assertThat(statutory(r)).containsExactly(
                "EPF base 27082.916667: Employee PF 1800.000000 (capped: ₹0.00 already this month (all companies), max ₹1,800.00 a month), Employer EPF 993.943042, Employer EPS 2256.006958, EDLI 135.414583, Admin Charges 135.414583",
                "ESIC base 27082.916667: Employee ESIC 203.121875, Employer ESIC 880.194792",
                "GRATUITY base 27082.916667: Gratuity 1302.688292");
        assertThat(events(r)).containsExactly(
                "Overtime Pay 208.333333 [own credit] | 2 × hourly rate of Basic Pay, after 1 h",
                "Night Allowance 0.000000 [in the sample] | ₹0 per night shift",
                "Week-off Work Pay 1666.666667 [own credit] | 1 × day pay (Basic Pay + House Rent Allowance + Conveyance Allowance), per week-off day",
                "Festival Pay 1666.666667 [own credit] | (multiplier 2 − 1) × day pay, on top of that day’s pay",
                "Cancellation Compensation — [own credit] | from Payroll Settings → Cancellation");
        assertThat(notes(r)).containsExactly(
                "NOTE: 50% rule (§2.4): the non-wage part is 53.8% of ₹54,165.83, so ₹2,082.92 is added back to every statutory base automatically. CA to confirm.");
    }

    @Test
    void e15_notIncludedPercentOnBasicHraAndBalance() {
        PayStructureSpec spec = create(OTHER_BENEFIT, "Uniform Benefit").payslip("Uniform").order(3).method(PCT_OF_COMPONENTS)
                .value("10").base(id(hourly(), BASIC_PAY), id(hourly(), ALLOWANCE), id(hourly(), BALANCE_OF_PAY_RATE)).into(hourly());
        PayResult r = run(spec, sample().rate("100").hours("1"));
        assertThat(summary(r)).containsExactly(
                "earning 100.000000 · floor 35.375000 · topUp 0.000000 · lowDay false",
                "total 109.333500 · wages 50.000000 · addBack 4.666750",
                "worker 6.970011 · company 11.512818 · fund 0.000000 · wallet 102.363489",
                "companyCost 120.846318 · fee 8.746680 · beforeGst 129.592998 · gst 23.326740 · grand 152.919737 · overtime 100.000000");
        assertThat(lines(r)).containsExactly(
                "[breakup] Basic Pay 50.000000 | 50% of Pay Rate, never below minimum wage",
                "[breakup] House Rent Allowance 25.000000 | 50% of Basic Pay, limited to what is left",
                "[breakup] Conveyance Allowance 18.335000 | Whatever is left of the Pay Rate (always last)",
                "[inside] Bonus 4.165000 | 8.33% of Basic Pay (inside the rate) + 8.33% of Week-off Work Pay + Festival Pay (on top, when paid)",
                "[inside] Earned Leave 2.500000 | 5% of Basic Pay",
                "[on top] Uniform Benefit 9.333500 | 10% of Basic Pay + House Rent Allowance + Conveyance Allowance");
        assertThat(statutory(r)).containsExactly(
                "EPF base 54.666750: Employee PF 6.560010, Employer EPF 2.006270, Employer EPS 4.553740, EDLI 0.273334, Admin Charges 0.273334",
                "ESIC base 54.666750: Employee ESIC 0.410001, Employer ESIC 1.776669",
                "GRATUITY base 54.666750: Gratuity 2.629471");
        assertThat(events(r)).containsExactly(
                "Overtime Pay 100.000000 [own credit] | 2 × hourly rate of Basic Pay, after 1 h",
                "Night Allowance 0.000000 [in the sample] | ₹0 per night shift",
                "Week-off Work Pay 93.335000 [own credit] | 1 × day pay (Basic Pay + House Rent Allowance + Conveyance Allowance), per week-off day",
                "Festival Pay 93.335000 [own credit] | (multiplier 2 − 1) × day pay, on top of that day’s pay",
                "Cancellation Compensation — [own credit] | from Payroll Settings → Cancellation");
        assertThat(notes(r)).containsExactly(
                "NOTE: 50% rule (§2.4): the non-wage part is 54.3% of ₹109.33, so ₹4.67 is added back to every statutory base automatically. CA to confirm.");
    }

    @Test
    void e16_pieceFlat1PerPiece() {
        PayStructureSpec spec = create(OTHER_BENEFIT, "Piece Benefit").payslip("Piece benefit").order(3).method(FLAT_AMOUNT)
                .value("1").into(piece());
        PayResult r = run(spec, sample().rate("5").units("70"));
        assertThat(summary(r)).containsExactly(
                "earning 350.000000 · floor 283.000000 · topUp 0.000000 · lowDay false",
                "total 420.000000 · wages 283.000000 · addBack 0.000000",
                "worker 36.082500 · company 59.599800 · fund 0.000000 · wallet 383.917500",
                "companyCost 479.599800 · fee 33.600000 · beforeGst 513.199800 · gst 92.375964 · grand 605.575764 · overtime none");
        assertThat(lines(r)).containsExactly(
                "[breakup] Basic Pay 283.000000 | 50% of Pay Rate, never below minimum wage",
                "[breakup] House Rent Allowance 29.276100 | 50% of Basic Pay, limited to what is left",
                "[breakup] Conveyance Allowance 0.000000 | Whatever is left of the Pay Rate (always last)",
                "[inside] Bonus 23.573900 | 8.33% of Basic Pay (inside the rate) + 8.33% of Week-off Work Pay + Festival Pay (on top, when paid)",
                "[inside] Earned Leave 14.150000 | 5% of Basic Pay",
                "[on top] Piece Benefit 70.000000 | ₹1 per piece");
        assertThat(statutory(r)).containsExactly(
                "EPF base 283.000000: Employee PF 33.960000, Employer EPF 10.386100, Employer EPS 23.573900, EDLI 1.415000, Admin Charges 1.415000",
                "ESIC base 283.000000: Employee ESIC 2.122500, Employer ESIC 9.197500",
                "GRATUITY base 283.000000: Gratuity 13.612300");
        assertThat(events(r)).containsExactly(
                "Night Allowance 0.000000 [in the sample] | ₹0 per night shift",
                "Week-off Work Pay 312.276100 [own credit] | 1 × day pay (Basic Pay + House Rent Allowance + Conveyance Allowance), per week-off day",
                "Festival Pay 312.276100 [own credit] | (multiplier 2 − 1) × day pay, on top of that day’s pay",
                "Cancellation Compensation — [own credit] | from Payroll Settings → Cancellation");
        assertThat(notes(r)).isEmpty();
    }

    @Test
    void e17_salaryFlat500PerMonth_goesToTheFund() {
        PayStructureSpec spec = create(OTHER_BENEFIT, "Food Benefit").payslip("Food").order(3).method(FLAT_AMOUNT)
                .value("500").into(salary());
        PayResult r = run(spec, sample().rate("20000").shifts(26));
        assertThat(summary(r)).containsExactly(
                "earning 20000.000000 · floor 8490.000000 · topUp 0.000000 · lowDay false",
                "total 22166.333333 · wages 10000.000000 · addBack 1083.166667",
                "worker 1413.103750 · company 2334.114900 · fund 2166.333333 · wallet 18586.896250",
                "companyCost 24500.448233 · fee 1773.306667 · beforeGst 26273.754900 · gst 4729.275882 · grand 31003.030782 · overtime 83.333333");
        assertThat(lines(r)).containsExactly(
                "[breakup] Basic Pay 10000.000000 | 50% of Pay Rate, never below minimum wage",
                "[breakup] House Rent Allowance 5000.000000 | 50% of Basic Pay, limited to what is left",
                "[breakup] Conveyance Allowance 5000.000000 | Whatever is left of the Pay Rate (always last)",
                "[on top] Bonus 833.000000 | 8.33% of Basic Pay + Week-off Work Pay + Festival Pay",
                "[on top] Earned Leave 833.333333 | 1.25 days of pay a month (pay ÷ days in month)",
                "[on top] Food Benefit 500.000000 | ₹500 per month");
        assertThat(statutory(r)).containsExactly(
                "EPF base 11083.166667: Employee PF 1329.980000, Employer EPF 406.752217, Employer EPS 923.227783, EDLI 55.415833, Admin Charges 55.415833",
                "ESIC base 11083.166667: Employee ESIC 83.123750, Employer ESIC 360.202917",
                "GRATUITY base 11083.166667: Gratuity 533.100317");
        assertThat(events(r)).containsExactly(
                "Overtime Pay 83.333333 [own credit] | 2 × hourly rate of Basic Pay, after 1 h",
                "Night Allowance 0.000000 [in the sample] | ₹0 per night shift",
                "Week-off Work Pay 666.666667 [own credit] | 1 × day pay (Basic Pay + House Rent Allowance + Conveyance Allowance), per week-off day",
                "Festival Pay 666.666667 [own credit] | (multiplier 2 − 1) × day pay, on top of that day’s pay",
                "Cancellation Compensation — [own credit] | from Payroll Settings → Cancellation");
        assertThat(notes(r)).containsExactly(
                "NOTE: 50% rule (§2.4): the non-wage part is 54.9% of ₹22,166.33, so ₹1,083.17 is added back to every statutory base automatically. CA to confirm.");
    }

    @Test
    void e18_hraInactive_structureNotesComeFirst() {
        PayStructureSpec spec = edit(daily(), ALLOWANCE).active(false).into(daily());
        // The rule checker's base-problem notes, as the Try service passes them (design §7.1).
        List<String> structureNotes = List.of(
                "Week-off Work Pay uses House Rent Allowance, which is inactive, so that part counts as ₹0.",
                "Festival Pay uses House Rent Allowance, which is inactive, so that part counts as ₹0.");
        PayResult r = run(spec, sample().rate("1000"), Map.of(), settings(), structureNotes);
        assertThat(summary(r)).containsExactly(
                "earning 1000.000000 · floor 283.000000 · topUp 0.000000 · lowDay false",
                "total 1000.000000 · wages 500.000000 · addBack 0.000000",
                "worker 63.750000 · company 105.300000 · fund 0.000000 · wallet 936.250000",
                "companyCost 1105.300000 · fee 80.000000 · beforeGst 1185.300000 · gst 213.354000 · grand 1398.654000 · overtime 125.000000");
        assertThat(lines(r)).containsExactly(
                "[breakup] Basic Pay 500.000000 | 50% of Pay Rate, never below minimum wage",
                "[breakup] Conveyance Allowance 433.350000 | Whatever is left of the Pay Rate (always last)",
                "[inside] Bonus 41.650000 | 8.33% of Basic Pay (inside the rate) + 8.33% of Week-off Work Pay + Festival Pay (on top, when paid)",
                "[inside] Earned Leave 25.000000 | 5% of Basic Pay");
        assertThat(statutory(r)).containsExactly(
                "EPF base 500.000000: Employee PF 60.000000, Employer EPF 18.350000, Employer EPS 41.650000, EDLI 2.500000, Admin Charges 2.500000",
                "ESIC base 500.000000: Employee ESIC 3.750000, Employer ESIC 16.250000",
                "GRATUITY base 500.000000: Gratuity 24.050000");
        assertThat(events(r)).containsExactly(
                "Overtime Pay 125.000000 [own credit] | 2 × hourly rate of Basic Pay, after 1 h",
                "Night Allowance 0.000000 [in the sample] | ₹0 per night shift",
                "Week-off Work Pay 933.350000 [own credit] | 1 × day pay (Basic Pay + House Rent Allowance + Conveyance Allowance), per week-off day",
                "Festival Pay 933.350000 [own credit] | (multiplier 2 − 1) × day pay, on top of that day’s pay",
                "Cancellation Compensation — [own credit] | from Payroll Settings → Cancellation");
        assertThat(notes(r)).containsExactly(
                "WARN: Week-off Work Pay uses House Rent Allowance, which is inactive, so that part counts as ₹0.",
                "WARN: Festival Pay uses House Rent Allowance, which is inactive, so that part counts as ₹0.");
    }

    @Test
    void e19_includedEarnedLeaveOnDaysOfPay_countsAsZero() {
        PayStructureSpec spec = edit(daily(), EARNED_LEAVE).method(DAYS_OF_PAY).value("1.25").base().into(daily());
        PayResult r = run(spec, sample().rate("1000"));
        assertThat(summary(r)).containsExactly(
                "earning 1000.000000 · floor 283.000000 · topUp 0.000000 · lowDay false",
                "total 1000.000000 · wages 500.000000 · addBack 0.000000",
                "worker 63.750000 · company 105.300000 · fund 0.000000 · wallet 936.250000",
                "companyCost 1105.300000 · fee 80.000000 · beforeGst 1185.300000 · gst 213.354000 · grand 1398.654000 · overtime 125.000000");
        assertThat(lines(r)).containsExactly(
                "[breakup] Basic Pay 500.000000 | 50% of Pay Rate, never below minimum wage",
                "[breakup] House Rent Allowance 250.000000 | 50% of Basic Pay, limited to what is left",
                "[breakup] Conveyance Allowance 208.350000 | Whatever is left of the Pay Rate (always last)",
                "[inside] Bonus 41.650000 | 8.33% of Basic Pay (inside the rate) + 8.33% of Week-off Work Pay + Festival Pay (on top, when paid)",
                "[inside] Earned Leave 0.000000 | 1.25 days of pay a month (pay ÷ days in month)");
        assertThat(statutory(r)).containsExactly(
                "EPF base 500.000000: Employee PF 60.000000, Employer EPF 18.350000, Employer EPS 41.650000, EDLI 2.500000, Admin Charges 2.500000",
                "ESIC base 500.000000: Employee ESIC 3.750000, Employer ESIC 16.250000",
                "GRATUITY base 500.000000: Gratuity 24.050000");
        assertThat(events(r)).containsExactly(
                "Overtime Pay 125.000000 [own credit] | 2 × hourly rate of Basic Pay, after 1 h",
                "Night Allowance 0.000000 [in the sample] | ₹0 per night shift",
                "Week-off Work Pay 958.350000 [own credit] | 1 × day pay (Basic Pay + House Rent Allowance + Conveyance Allowance), per week-off day",
                "Festival Pay 958.350000 [own credit] | (multiplier 2 − 1) × day pay, on top of that day’s pay",
                "Cancellation Compensation — [own credit] | from Payroll Settings → Cancellation");
        assertThat(notes(r)).containsExactly(
                "WARN: Earned Leave is Included but uses “Days of Pay”. An Included benefit may use % only, so it counts as ₹0 here, and Activate will block it.");
    }

    @Test
    void e20_nightShiftWithoutAnActiveNightAllowance() {
        PayStructureSpec spec = edit(daily(), NIGHT_ALLOWANCE).active(false).into(daily());
        PayResult r = run(spec, sample().rate("1000").night(true));
        assertThat(summary(r)).containsExactly(
                "earning 1000.000000 · floor 283.000000 · topUp 0.000000 · lowDay false",
                "total 1000.000000 · wages 500.000000 · addBack 0.000000",
                "worker 63.750000 · company 105.300000 · fund 0.000000 · wallet 936.250000",
                "companyCost 1105.300000 · fee 80.000000 · beforeGst 1185.300000 · gst 213.354000 · grand 1398.654000 · overtime 125.000000");
        assertThat(lines(r)).containsExactly(
                "[breakup] Basic Pay 500.000000 | 50% of Pay Rate, never below minimum wage",
                "[breakup] House Rent Allowance 250.000000 | 50% of Basic Pay, limited to what is left",
                "[breakup] Conveyance Allowance 183.350000 | Whatever is left of the Pay Rate (always last)",
                "[inside] Bonus 41.650000 | 8.33% of Basic Pay (inside the rate) + 8.33% of Week-off Work Pay + Festival Pay (on top, when paid)",
                "[inside] Earned Leave 25.000000 | 5% of Basic Pay");
        assertThat(statutory(r)).containsExactly(
                "EPF base 500.000000: Employee PF 60.000000, Employer EPF 18.350000, Employer EPS 41.650000, EDLI 2.500000, Admin Charges 2.500000",
                "ESIC base 500.000000: Employee ESIC 3.750000, Employer ESIC 16.250000",
                "GRATUITY base 500.000000: Gratuity 24.050000");
        assertThat(events(r)).containsExactly(
                "Overtime Pay 125.000000 [own credit] | 2 × hourly rate of Basic Pay, after 1 h",
                "Week-off Work Pay 933.350000 [own credit] | 1 × day pay (Basic Pay + House Rent Allowance + Conveyance Allowance), per week-off day",
                "Festival Pay 933.350000 [own credit] | (multiplier 2 − 1) × day pay, on top of that day’s pay",
                "Cancellation Compensation — [own credit] | from Payroll Settings → Cancellation");
        assertThat(notes(r)).containsExactly(
                "NOTE: Night shift, but this Pay Structure has no active Night Allowance.");
    }

    @Test
    void e21_hourly100ThreeHours() {
        PayResult r = run(hourly(), sample().rate("100").hours("3"));
        assertThat(summary(r)).containsExactly(
                "earning 300.000000 · floor 106.125000 · topUp 0.000000 · lowDay false",
                "total 300.000000 · wages 150.000000 · addBack 0.000000",
                "worker 19.125000 · company 31.590000 · fund 0.000000 · wallet 280.875000",
                "companyCost 331.590000 · fee 24.000000 · beforeGst 355.590000 · gst 64.006200 · grand 419.596200 · overtime 100.000000");
        assertThat(lines(r)).containsExactly(
                "[breakup] Basic Pay 150.000000 | 50% of Pay Rate, never below minimum wage",
                "[breakup] House Rent Allowance 75.000000 | 50% of Basic Pay, limited to what is left",
                "[breakup] Conveyance Allowance 55.005000 | Whatever is left of the Pay Rate (always last)",
                "[inside] Bonus 12.495000 | 8.33% of Basic Pay (inside the rate) + 8.33% of Week-off Work Pay + Festival Pay (on top, when paid)",
                "[inside] Earned Leave 7.500000 | 5% of Basic Pay");
        assertThat(statutory(r)).containsExactly(
                "EPF base 150.000000: Employee PF 18.000000, Employer EPF 5.505000, Employer EPS 12.495000, EDLI 0.750000, Admin Charges 0.750000",
                "ESIC base 150.000000: Employee ESIC 1.125000, Employer ESIC 4.875000",
                "GRATUITY base 150.000000: Gratuity 7.215000");
        assertThat(events(r)).containsExactly(
                "Overtime Pay 100.000000 [own credit] | 2 × hourly rate of Basic Pay, after 1 h",
                "Night Allowance 0.000000 [in the sample] | ₹0 per night shift",
                "Week-off Work Pay 280.005000 [own credit] | 1 × day pay (Basic Pay + House Rent Allowance + Conveyance Allowance), per week-off day",
                "Festival Pay 280.005000 [own credit] | (multiplier 2 − 1) × day pay, on top of that day’s pay",
                "Cancellation Compensation — [own credit] | from Payroll Settings → Cancellation");
        assertThat(notes(r)).isEmpty();
    }

    @Test
    void e22_salaryZeroShifts_paysNoShiftExtraPay() {
        PayStructureSpec spec = siteAllowance(6).into(salary());
        PayResult r = run(spec, sample().rate("20000").shifts(0).night(true));
        assertThat(summary(r)).containsExactly(
                "earning 20000.000000 · floor 8490.000000 · topUp 0.000000 · lowDay false",
                "total 21666.333333 · wages 10000.000000 · addBack 833.166667",
                "worker 1381.228750 · company 2281.464900 · fund 1666.333333 · wallet 18618.771250",
                "companyCost 23947.798233 · fee 1733.306667 · beforeGst 25681.104900 · gst 4622.598882 · grand 30303.703782 · overtime 83.333333");
        assertThat(lines(r)).containsExactly(
                "[breakup] Basic Pay 10000.000000 | 50% of Pay Rate, never below minimum wage",
                "[breakup] House Rent Allowance 5000.000000 | 50% of Basic Pay, limited to what is left",
                "[breakup] Conveyance Allowance 5000.000000 | Whatever is left of the Pay Rate (always last)",
                "[on top] Bonus 833.000000 | 8.33% of Basic Pay + Week-off Work Pay + Festival Pay",
                "[on top] Earned Leave 833.333333 | 1.25 days of pay a month (pay ÷ days in month)");
        assertThat(statutory(r)).containsExactly(
                "EPF base 10833.166667: Employee PF 1299.980000, Employer EPF 397.577217, Employer EPS 902.402783, EDLI 54.165833, Admin Charges 54.165833",
                "ESIC base 10833.166667: Employee ESIC 81.248750, Employer ESIC 352.077917",
                "GRATUITY base 10833.166667: Gratuity 521.075317");
        assertThat(events(r)).containsExactly(
                "Overtime Pay 83.333333 [own credit] | 2 × hourly rate of Basic Pay, after 1 h",
                "Night Allowance 0.000000 [in the sample] | ₹0 per night shift",
                "Week-off Work Pay 666.666667 [own credit] | 1 × day pay (Basic Pay + House Rent Allowance + Conveyance Allowance), per week-off day",
                "Festival Pay 666.666667 [own credit] | (multiplier 2 − 1) × day pay, on top of that day’s pay",
                "Cancellation Compensation — [own credit] | from Payroll Settings → Cancellation",
                "Site Allowance 50.000000 [in the sample] | ₹50 per shift");
        assertThat(notes(r)).containsExactly(
                "NOTE: 50% rule (§2.4): the non-wage part is 53.8% of ₹21,666.33, so ₹833.17 is added back to every statutory base automatically. CA to confirm.");
    }

    @Test
    void e23_otherExtraPayOnWeekOffAndNightEvents() {
        PayStructureSpec spec = create(OTHER_EXTRA_PAY, "Week-off Travel").order(6).method(FLAT_AMOUNT).value("50")
                .limits("50", "50").paidWhen(WEEK_OFF_WORKED).into(daily());
        spec = create(OTHER_EXTRA_PAY, "Night Meal").order(7).method(PCT_OF_COMPONENTS).value("3").limits("3", "3")
                .paidWhen(NIGHT_SHIFT).base(id(daily(), BASIC_PAY)).into(spec);
        PayResult r = run(spec, sample().rate("1000").night(true));
        assertThat(summary(r)).containsExactly(
                "earning 1000.000000 · floor 283.000000 · topUp 0.000000 · lowDay false",
                "total 1015.000000 · wages 500.000000 · addBack 7.500000",
                "worker 64.706250 · company 106.879500 · fund 0.000000 · wallet 950.293750",
                "companyCost 1121.879500 · fee 81.200000 · beforeGst 1203.079500 · gst 216.554310 · grand 1419.633810 · overtime 125.000000");
        assertThat(lines(r)).containsExactly(
                "[breakup] Basic Pay 500.000000 | 50% of Pay Rate, never below minimum wage",
                "[breakup] House Rent Allowance 250.000000 | 50% of Basic Pay, limited to what is left",
                "[breakup] Conveyance Allowance 183.350000 | Whatever is left of the Pay Rate (always last)",
                "[inside] Bonus 41.650000 | 8.33% of Basic Pay (inside the rate) + 8.33% of Week-off Work Pay + Festival Pay (on top, when paid)",
                "[inside] Earned Leave 25.000000 | 5% of Basic Pay",
                "[extra] Night Allowance 0.000000 | ₹0 per night shift",
                "[extra] Night Meal 15.000000 | 3% of Basic Pay, per night shift");
        assertThat(statutory(r)).containsExactly(
                "EPF base 507.500000: Employee PF 60.900000, Employer EPF 18.625250, Employer EPS 42.274750, EDLI 2.537500, Admin Charges 2.537500",
                "ESIC base 507.500000: Employee ESIC 3.806250, Employer ESIC 16.493750",
                "GRATUITY base 507.500000: Gratuity 24.410750");
        assertThat(events(r)).containsExactly(
                "Overtime Pay 125.000000 [own credit] | 2 × hourly rate of Basic Pay, after 1 h",
                "Night Allowance 0.000000 [in the sample] | ₹0 per night shift",
                "Week-off Work Pay 933.350000 [own credit] | 1 × day pay (Basic Pay + House Rent Allowance + Conveyance Allowance), per week-off day",
                "Festival Pay 933.350000 [own credit] | (multiplier 2 − 1) × day pay, on top of that day’s pay",
                "Cancellation Compensation — [own credit] | from Payroll Settings → Cancellation",
                "Week-off Travel 50.000000 [own credit] | ₹50 per week-off day",
                "Night Meal 15.000000 [in the sample] | 3% of Basic Pay, per night shift");
        assertThat(notes(r)).containsExactly(
                "NOTE: 50% rule (§2.4): the non-wage part is 50.7% of ₹1,015.00, so ₹7.50 is added back to every statutory base automatically. CA to confirm.");
    }

    @Test
    void daily31Days_spreadsTheCeilingAndDaysOfPayOverThatMonth() {
        // D13: every type has a days-in-month input. Ceiling: max(₹10,000, 283 × 31) ÷ 31 = ₹322.58 a day; Earned
        // Leave on top: 1.25 × 1,000 ÷ 31.
        PaySettings ceiling10000 = new PaySettings(new BigDecimal("8"), new BigDecimal("10000"), false,
                BenefitPayout.INTO_FUND, BenefitPayout.WITH_EACH_CREDIT, new BigDecimal("18"), new BigDecimal("8"));
        PayStructureSpec spec = edit(daily(), STATUTORY_BONUS).ceiling(true).into(daily());
        spec = edit(spec, EARNED_LEAVE).inside(false).method(DAYS_OF_PAY).value("1.25").limits("1.25", "3").base().into(spec);
        PayResult r = run(spec, sample().rate("1000").dim(31), Map.of(), ceiling10000, List.of());
        assertThat(summary(r)).containsExactly(
                "earning 1000.000000 · floor 283.000000 · topUp 0.000000 · lowDay false",
                "total 1040.322581 · wages 500.000000 · addBack 20.161290",
                "worker 66.320565 · company 109.545968 · fund 0.000000 · wallet 974.002016",
                "companyCost 1149.868548 · fee 83.225806 · beforeGst 1233.094355 · gst 221.956984 · grand 1455.051339 · overtime 125.000000");
        assertThat(lines(r)).containsExactly(
                "[breakup] Basic Pay 500.000000 | 50% of Pay Rate, never below minimum wage",
                "[breakup] House Rent Allowance 250.000000 | 50% of Basic Pay, limited to what is left",
                "[breakup] Conveyance Allowance 223.129032 | Whatever is left of the Pay Rate (always last)",
                "[inside] Bonus 26.870968 | 8.33% of Basic Pay (inside the rate) + 8.33% of Week-off Work Pay + Festival Pay (on top, when paid), base capped at max(₹10,000, minimum wage × days in month)",
                "[on top] Earned Leave 40.322581 | 1.25 days of pay a month (pay ÷ days in month)");
        assertThat(statutory(r)).containsExactly(
                "EPF base 520.161290: Employee PF 62.419355, Employer EPF 19.089919, Employer EPS 43.329435, EDLI 2.600806, Admin Charges 2.600806",
                "ESIC base 520.161290: Employee ESIC 3.901210, Employer ESIC 16.905242",
                "GRATUITY base 520.161290: Gratuity 25.019758");
        assertThat(events(r)).containsExactly(
                "Overtime Pay 125.000000 [own credit] | 2 × hourly rate of Basic Pay, after 1 h",
                "Night Allowance 0.000000 [in the sample] | ₹0 per night shift",
                "Week-off Work Pay 973.129032 [own credit] | 1 × day pay (Basic Pay + House Rent Allowance + Conveyance Allowance), per week-off day",
                "Festival Pay 973.129032 [own credit] | (multiplier 2 − 1) × day pay, on top of that day’s pay",
                "Cancellation Compensation — [own credit] | from Payroll Settings → Cancellation");
        assertThat(notes(r)).containsExactly(
                "NOTE: Bonus: the government ceiling caps the base at ₹322.58.",
                "NOTE: 50% rule (§2.4): the non-wage part is 51.9% of ₹1,040.32, so ₹20.16 is added back to every statutory base automatically. CA to confirm.");
    }

    @Test
    void dailyFlatAmounts_anOnTopBenefitPerDay_andAnOtherExtraPayWithoutPaidWhenPerShift() {
        // A Daily Flat Amount benefit is paid once per day credit; an Other Extra Pay with no "Paid when" yet is paid
        // every worked shift (PayUnits.eventOf), so it is in the sample.
        PayStructureSpec spec = create(OTHER_BENEFIT, "Tool Benefit").order(3).method(FLAT_AMOUNT).value("20").into(daily());
        spec = create(OTHER_EXTRA_PAY, "New Extra").order(6).method(FLAT_AMOUNT).value("40").into(spec);
        PayResult r = run(spec, sample().rate("1000"));
        assertThat(summary(r)).containsExactly(
                "earning 1000.000000 · floor 283.000000 · topUp 0.000000 · lowDay false",
                "total 1060.000000 · wages 500.000000 · addBack 30.000000",
                "worker 67.575000 · company 111.618000 · fund 0.000000 · wallet 992.425000",
                "companyCost 1171.618000 · fee 84.800000 · beforeGst 1256.418000 · gst 226.155240 · grand 1482.573240 · overtime 125.000000");
        assertThat(lines(r)).containsExactly(
                "[breakup] Basic Pay 500.000000 | 50% of Pay Rate, never below minimum wage",
                "[breakup] House Rent Allowance 250.000000 | 50% of Basic Pay, limited to what is left",
                "[breakup] Conveyance Allowance 183.350000 | Whatever is left of the Pay Rate (always last)",
                "[inside] Bonus 41.650000 | 8.33% of Basic Pay (inside the rate) + 8.33% of Week-off Work Pay + Festival Pay (on top, when paid)",
                "[inside] Earned Leave 25.000000 | 5% of Basic Pay",
                "[extra] New Extra 40.000000 | ₹40 per shift",
                "[on top] Tool Benefit 20.000000 | ₹20 per day");
        assertThat(statutory(r)).containsExactly(
                "EPF base 530.000000: Employee PF 63.600000, Employer EPF 19.451000, Employer EPS 44.149000, EDLI 2.650000, Admin Charges 2.650000",
                "ESIC base 530.000000: Employee ESIC 3.975000, Employer ESIC 17.225000",
                "GRATUITY base 530.000000: Gratuity 25.493000");
        assertThat(events(r)).containsExactly(
                "Overtime Pay 125.000000 [own credit] | 2 × hourly rate of Basic Pay, after 1 h",
                "Night Allowance 0.000000 [in the sample] | ₹0 per night shift",
                "Week-off Work Pay 933.350000 [own credit] | 1 × day pay (Basic Pay + House Rent Allowance + Conveyance Allowance), per week-off day",
                "Festival Pay 933.350000 [own credit] | (multiplier 2 − 1) × day pay, on top of that day’s pay",
                "Cancellation Compensation — [own credit] | from Payroll Settings → Cancellation",
                "New Extra 40.000000 [in the sample] | ₹40 per shift");
        assertThat(notes(r)).containsExactly(
                "NOTE: 50% rule (§2.4): the non-wage part is 52.8% of ₹1,060.00, so ₹30.00 is added back to every statutory base automatically. CA to confirm.");
    }

    @Test
    void salaryIncludedBonusOnNightAllowance_paysTheExtraPayPartOn26NightShifts() {
        // Decision F on Salary: the Night Allowance is paid 26 times (₹100 × 26), so its Extra Pay part is 8.33% of
        // ₹2,600 on top; the Bonus part on Basic Pay stays inside the rate.
        UUID night = id(salary(), NIGHT_ALLOWANCE);
        PayStructureSpec spec = edit(salary(), STATUTORY_BONUS).inside(true).base(id(salary(), BASIC_PAY), night).into(salary());
        // Salary's seeded Night limits are 0-0: the engine never checks company values (design §7.1).
        PayResult r = run(spec, sample().rate("20000").shifts(26).night(true), Map.of(night, new BigDecimal("100")));
        assertThat(summary(r)).containsExactly(
                "earning 20000.000000 · floor 8490.000000 · topUp 0.000000 · lowDay false",
                "total 23649.913333 · wages 10000.000000 · addBack 1824.956667",
                "worker 1507.681975 · company 2490.335874 · fund 1882.913333 · wallet 20259.318025",
                "companyCost 26140.249207 · fee 1891.993067 · beforeGst 28032.242274 · gst 5045.803609 · grand 33078.045883 · overtime 83.333333");
        assertThat(lines(r)).containsExactly(
                "[breakup] Basic Pay 10000.000000 | 50% of Pay Rate, never below minimum wage",
                "[breakup] House Rent Allowance 5000.000000 | 50% of Basic Pay, limited to what is left",
                "[breakup] Conveyance Allowance 4167.000000 | Whatever is left of the Pay Rate (always last)",
                "[inside] Bonus 833.000000 | 8.33% of Basic Pay (inside the rate) + 8.33% of Night Allowance (on top, when paid)",
                "[extra] Night Allowance 2600.000000 | ₹100 per night shift × 26 night shifts",
                "[on top] Bonus 216.580000 | 8.33% of Night Allowance (the Extra Pay part, added on top: plan §18 F)",
                "[on top] Earned Leave 833.333333 | 1.25 days of pay a month (pay ÷ days in month)");
        assertThat(statutory(r)).containsExactly(
                "EPF base 11824.956667: Employee PF 1418.994800, Employer EPF 433.975910, Employer EPS 985.018890, EDLI 59.124783, Admin Charges 59.124783",
                "ESIC base 11824.956667: Employee ESIC 88.687175, Employer ESIC 384.311092",
                "GRATUITY base 11824.956667: Gratuity 568.780416");
        assertThat(events(r)).containsExactly(
                "Overtime Pay 83.333333 [own credit] | 2 × hourly rate of Basic Pay, after 1 h",
                "Night Allowance 100.000000 [in the sample] | ₹100 per night shift",
                "Week-off Work Pay 638.900000 [own credit] | 1 × day pay (Basic Pay + House Rent Allowance + Conveyance Allowance), per week-off day",
                "Festival Pay 638.900000 [own credit] | (multiplier 2 − 1) × day pay, on top of that day’s pay",
                "Cancellation Compensation — [own credit] | from Payroll Settings → Cancellation");
        assertThat(notes(r)).containsExactly(
                "NOTE: 50% rule (§2.4): the non-wage part is 57.7% of ₹23,649.91, so ₹1,824.96 is added back to every statutory base automatically. CA to confirm.");
        // Salary Benefits go into the fund (the plan's starting setting), the Extra Pay part included.
        assertThat(r.lines()).filteredOn(l -> l.section() == PaySection.BENEFITS)
                .allSatisfy(l -> assertThat(l.goesTo()).isEqualTo(PayDestination.FUND));
    }

    // ---- the engine's layering (design §3) ---------------------------------------------------------------------------

    /** The engine's package; {@code PayText} and {@code PayUnits} live here too. */
    private static final String ENGINE = PayCalculator.class.getPackageName();
    /**
     * The only types the engine may use from outside {@code java.*} and its own package: the enums and spec records of
     * {@code paystructure.domain}, step 1a's three pure statutory enums, which {@link StatutoryLaw} reuses rather
     * than copies, and step 1c's cancellation-window record (step 1d, {@link CancellationCompensation}). Never an
     * entity, a repository, a service or Spring.
     */
    private static final DescribedPredicate<JavaClass> PURE_DOMAIN_TYPE = JavaClass.Predicates.belongToAnyOf(
            ComponentSpec.class, PayStructureSpec.class, StartsAfter.class, CalculationMethod.class, ComponentKind.class,
            PayEvent.class, PaySection.class, PayStructureType.class, PaidBy.class, EligibilityRule.class,
            EligibilityPeriod.class, CancellationWindow.class);

    @Test
    void theEngineUsesOnlyJava_andThePureEnumsAndSpecRecordsOfTheDomain() {
        JavaClasses engine = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages(ENGINE);
        DescribedPredicate<JavaClass> allowed = DescribedPredicate.describe(
                "java.*, the engine itself, or a pure enum or spec record of paystructure.domain / statutory.domain",
                target -> {
                    JavaClass type = target.getBaseComponentType();
                    return type.isPrimitive() || type.getPackageName().startsWith("java.")
                            || type.getPackageName().equals(ENGINE) || PURE_DOMAIN_TYPE.test(type);
                });

        assertThat(engine.contain(PayCalculator.class)).isTrue();
        classes().that().resideInAPackage(ENGINE)
                .should().onlyDependOnClassesThat(allowed)
                .because("the engine is pure (design §3): the Try service and the activation sample copy the law and"
                        + " the settings into its own records, so it never reads entities, repositories or Spring")
                .check(engine);
    }
}
