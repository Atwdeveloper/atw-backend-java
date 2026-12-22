package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.payroll.paystructure.application.PayStructureTexts.StatCategory;
import in.anytimework.atwbackend.payroll.paystructure.application.PayStructureTexts.StatRow;
import in.anytimework.atwbackend.payroll.paystructure.application.PayStructureTexts.StatWords;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static in.anytimework.atwbackend.payroll.paystructure.PayStructureSeedSpecs.EPF;
import static in.anytimework.atwbackend.payroll.paystructure.PayStructureSeedSpecs.ESIC;
import static in.anytimework.atwbackend.payroll.paystructure.PayStructureSeedSpecs.GRATUITY;
import static in.anytimework.atwbackend.payroll.paystructure.PayStructureSeedSpecs.daily;
import static in.anytimework.atwbackend.payroll.paystructure.PayStructureSeedSpecs.hourly;
import static in.anytimework.atwbackend.payroll.paystructure.PayStructureSeedSpecs.id;
import static in.anytimework.atwbackend.payroll.paystructure.PayStructureSeedSpecs.newId;
import static in.anytimework.atwbackend.payroll.paystructure.PayStructureSeedSpecs.pieceRate;
import static in.anytimework.atwbackend.payroll.paystructure.PayStructureSeedSpecs.salary;
import static in.anytimework.atwbackend.payroll.paystructure.application.RulesTestData.dec;
import static in.anytimework.atwbackend.payroll.paystructure.domain.CalculationMethod.FLAT_AMOUNT;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.*;
import static in.anytimework.atwbackend.payroll.paystructure.domain.PayEvent.*;
import static in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * Unit tests (no Spring, no database) for {@link PayStructureTexts}: every text of design §6.3, verbatim from the
 * approved mockup (rules §1.7-1.8, §3.4, §3.6, §4.2-4.4, §7.7, §8.3-8.4, §10), with the exact characters (curly
 * quotes, ’, −, ·, ×, ₹, ≤, –, —, ⚠️, ⛔).
 */
class PayStructureTextsTest {

    // ---- rules §1.7, §1.8, §4.2, §7.7

    @Test
    void rule_isTheMockupsLongRule_forEveryKind() {
        assertThat(PayStructureTexts.rule(BASIC_PAY, null)).isEqualTo("Never below the minimum-wage floor. On a "
                + "low-earning day it shrinks so that Basic + the Included benefits on it fit (§2.2). % of Pay Rate "
                + "only. It is always needed, so it can’t be made inactive.");
        assertThat(PayStructureTexts.rule(BALANCE_OF_PAY_RATE, null)).isEqualTo("Takes whatever is left of the pay "
                + "rate after Basic, the allowances and the Included benefits, so the parts always add up to the rate. "
                + "It has no method and no value. It is always last and always active. You can rename it (it starts "
                + "as “Conveyance Allowance”).");
        assertThat(PayStructureTexts.rule(ALLOWANCE, null)).isEqualTo("A plain allowance, % only. It is limited to "
                + "what is left, in display order (use ↑ ↓ to reorder).");
        assertThat(PayStructureTexts.rule(STATUTORY_BONUS, dec("7000"))).isEqualTo("The company value can never go "
                + "below the legal minimum (a dated setting). Tick “Apply the government ceiling” to cap the base at "
                + "max(₹7,000, minimum wage × days in month) (§3.6; the ₹ amount is in Payroll Settings → Legal "
                + "limits). It is always paid, so it can’t be made inactive.");
        assertThat(PayStructureTexts.rule(EARNED_LEAVE, null)).isEqualTo("Can’t go below the EL floor (a dated "
                + "setting). A salary EL leave day is paid from the EL fund. It is always paid, so it can’t be made "
                + "inactive.");
        assertThat(PayStructureTexts.rule(OTHER_BENEFIT, null)).isEqualTo("A plain benefit. Included: % only. Not "
                + "included: %, Days of Pay, or a Flat Amount in the pay rate’s own unit (Salary per month, Daily per "
                + "day, Hourly per hour, Piece Rate per piece).");
        assertThat(PayStructureTexts.rule(OVERTIME_PAY, null)).isEqualTo("Paid per approved overtime hour (approval: "
                + "Auto by default, the company may switch to Manual). The admin sets the base (tick boxes); the "
                + "company picks the multiplier and the “starts after” hours; below the legal minimum multiplier it "
                + "sees a warning (§2.5).");
        assertThat(PayStructureTexts.rule(NIGHT_ALLOWANCE, null))
                .isEqualTo("Paid per night shift: a shift that touches the night window (a setting).");
        assertThat(PayStructureTexts.rule(WEEK_OFF_WORK_PAY, null)).isEqualTo("Paid per week-off day worked, on top "
                + "of that day’s pay. Only when the vacancy has week-off days (Salary: always; Daily, Hourly, Piece "
                + "Rate: only if the vacancy sets them, §6.4).");
        assertThat(PayStructureTexts.rule(FESTIVAL_PAY, null)).isEqualTo("Paid per festival day worked. The "
                + "multiplier comes from the company’s festival, inside your limits. Salary: 2 days in total, never 3 "
                + "(§7.7).");
        assertThat(PayStructureTexts.rule(CANCELLATION_COMPENSATION, null)).isEqualTo("Not wages: no deductions, no "
                + "statutory, never in a base. Its notice windows and the Piece Rate one-day wage live in Payroll "
                + "Settings → Cancellation and follow the date. It reaches workers only after the company pays "
                + "(§6.6).");
        assertThat(PayStructureTexts.rule(OTHER_EXTRA_PAY, null)).isEqualTo("A plain extra pay, always on top. Pick "
                + "the event under “Paid when”: the unit comes with the event.");
    }

    @Test
    void rule_ofTheBonus_readsTheCeilingSetting_orSaysItIsNotSet() {
        assertThat(PayStructureTexts.rule(STATUTORY_BONUS, dec("7500.00")))
                .contains("to cap the base at max(₹7,500, minimum wage × days in month)");
        assertThat(PayStructureTexts.rule(STATUTORY_BONUS, null))
                .contains("to cap the base at max((not set), minimum wage × days in month)");
    }

    @Test
    void ruleShort_isTheOneLineNote_ofEveryBuiltIn_andNothingForPlainKinds() {
        assertThat(Arrays.stream(ComponentKind.values()).filter(ComponentKind::builtIn)
                .map(PayStructureTexts::ruleShort).toList()).containsExactly(
                "Never below minimum wage; shrinks on a low-earning day; always active.",
                "Takes whatever is left; always last and active; no method.",
                "Company value never below the legal minimum; optional government ceiling.",
                "Never below the EL floor; salary EL days are paid from the EL fund.",
                "Per approved overtime hour; below the legal minimum multiplier the company sees a warning.",
                "Per night shift (touches the night window).",
                "Per week-off day worked, on top of the day’s pay.",
                "Per festival day worked; salary gets 2 days in total, never 3.",
                "Not wages; its numbers come from Payroll Settings → Cancellation.");
        assertThat(PayStructureTexts.ruleShort(ALLOWANCE)).isNull();
        assertThat(PayStructureTexts.ruleShort(OTHER_BENEFIT)).isNull();
        assertThat(PayStructureTexts.ruleShort(OTHER_EXTRA_PAY)).isNull();
    }

    @Test
    void ceilingLabel_readsTheBonusBaseCeilingSetting() {
        assertThat(PayStructureTexts.ceilingLabel(dec("7000"))).isEqualTo("Apply the government ceiling to the base "
                + "(the base is capped at max(₹7,000, minimum wage × days in month), §3.6. The ₹ amount is in Payroll "
                + "Settings → Legal limits.)");
        assertThat(PayStructureTexts.ceilingLabel(null)).isEqualTo("Apply the government ceiling to the base (the "
                + "base is capped at max((not set), minimum wage × days in month), §3.6. The ₹ amount is in Payroll "
                + "Settings → Legal limits.)");
    }

    @Test
    void statusTexts_ofBasicAndTheBalance() {
        assertThat(PayStructureTexts.cannotBeInactiveTitle(BASIC_PAY)).isEqualTo("Basic Pay is always needed");
        assertThat(PayStructureTexts.cannotBeInactiveTitle(STATUTORY_BONUS)).isEqualTo("Bonus is always paid");
        assertThat(PayStructureTexts.cannotBeInactiveTitle(EARNED_LEAVE)).isEqualTo("Earned Leave is always paid");
        assertThat(PayStructureTexts.alwaysPaid("Earned Leave"))
                .isEqualTo("Earned Leave is always paid, so it can’t be made inactive.");
        assertThat(PayStructureTexts.cannotBeInactiveTitle(BALANCE_OF_PAY_RATE))
                .isEqualTo("The balance is always needed, so the parts add up to the rate");
        assertThat(PayStructureTexts.cannotBeInactiveTitle(ALLOWANCE)).isNull();
        assertThat(PayStructureTexts.basicAlwaysNeeded())
                .isEqualTo("Basic Pay is always needed, so it can’t be made inactive.");
        assertThat(PayStructureTexts.balanceAlwaysNeeded("Conveyance Allowance")).isEqualTo("Conveyance Allowance is "
                + "the Balance of Pay Rate. It is always needed, so the parts add up to the rate.");
        assertThat(PayStructureTexts.switchingBackOnOver100("Site Allowance", dec("111.6650"))).isEqualTo("Switching "
                + "Site Allowance back on would make the inside of the pay rate 111.665%. Lower a % first: it must be "
                + "100% or less.");
    }

    // ---- rules §8.3, §10: "Company can choose", the fixed-values note, the Try-it labels

    @Test
    void limitsText_ofTheSeeds_isTheMockupsColumn() {
        PayStructureSpec daily = daily();
        assertThat(limits(daily, DAILY, OVERTIME_PAY))
                .isEqualTo("1× – 3× · default 2× · starts after 0–4 h (default 1)");
        assertThat(limits(daily, DAILY, NIGHT_ALLOWANCE)).isEqualTo("₹0 · fixed · hidden · per night shift");
        assertThat(limits(daily, DAILY, WEEK_OFF_WORK_PAY)).isEqualTo("1× · fixed · hidden");
        assertThat(limits(daily, DAILY, FESTIVAL_PAY)).isEqualTo("1× – 3× · set per festival by the company");
        assertThat(limits(daily, DAILY, STATUTORY_BONUS)).isEqualTo("8.33% · fixed · hidden");
        assertThat(limits(daily, DAILY, EARNED_LEAVE)).isEqualTo("5% · fixed · hidden");
        assertThat(limits(daily, DAILY, CANCELLATION_COMPENSATION)).isEqualTo("From Payroll Settings → Cancellation");
        assertThat(limits(daily, DAILY, ALLOWANCE)).isEqualTo("—");

        PayStructureSpec salary = salary();
        assertThat(limits(salary, SALARY, STATUTORY_BONUS)).isEqualTo("8.33% – 20% · default 8.33%");
        assertThat(limits(salary, SALARY, EARNED_LEAVE)).isEqualTo("1.25 days – 3 days · default 1.25 days");
    }

    @Test
    void limitsText_andCompanyChoiceLabel_ofARupeeRange_sayWhatItIsPaidPer() {
        ComponentSpec site = new ComponentSpec(newId("Site Allowance"), OTHER_EXTRA_PAY, "Site Allowance", "Site",
                true, 6, FLAT_AMOUNT, dec("50"), false, dec("0"), dec("100"), false, Set.of(), Set.of(), false,
                EVERY_SHIFT, null);

        assertThat(PayStructureTexts.limitsText(site, HOURLY)).isEqualTo("₹0 – ₹100 · default ₹50 · per shift");
        assertThat(PayStructureTexts.companyChoiceLabel(site, HOURLY))
                .isEqualTo("Site Allowance (₹0 – ₹100 per shift)");
        PayStructureSpec daily = daily();
        assertThat(PayStructureTexts.companyChoiceLabel(daily.byId(id(DAILY, OVERTIME_PAY)).orElseThrow(), DAILY))
                .isEqualTo("Overtime Pay (1× – 3×)");
        assertThat(PayStructureTexts.companyChoiceLabel(salary().byId(id(SALARY, EARNED_LEAVE)).orElseThrow(), SALARY))
                .isEqualTo("Earned Leave (1.25 days – 3 days)");
    }

    @Test
    void fixedValuesNote_listsTheActiveBenefitsAndExtraPayWithLowerEqualToUpper() {
        String dailyHourlyPiece = "Fixed values (lower = upper), so hidden from companies and used silently: Bonus "
                + "8.33% · Earned Leave 5% · Night Allowance ₹0 · Week-off Work Pay 1×";
        assertThat(PayStructureTexts.fixedValuesNote(daily())).isEqualTo(dailyHourlyPiece);
        assertThat(PayStructureTexts.fixedValuesNote(hourly())).isEqualTo(dailyHourlyPiece);
        assertThat(PayStructureTexts.fixedValuesNote(pieceRate())).isEqualTo(dailyHourlyPiece);
        assertThat(PayStructureTexts.fixedValuesNote(salary())).isEqualTo("Fixed values (lower = upper), so hidden "
                + "from companies and used silently: Night Allowance ₹0 · Week-off Work Pay 1×");

        PayStructureSpec salary = salary();
        PayStructureSpec none = salary
                .withComponent(salary.byId(id(SALARY, NIGHT_ALLOWANCE)).orElseThrow().withActive(false))
                .withComponent(salary.byId(id(SALARY, WEEK_OFF_WORK_PAY)).orElseThrow().withActive(false));
        assertThat(PayStructureTexts.fixedValuesNote(none)).isNull();
    }

    // ---- rules §3.4: the 100% bar

    @Test
    void barText_turnsRedOnlyOver100_andNeverShowsANegativeBalance() {
        assertThat(PayStructureTexts.barText(dec("100"), dec("0"), "Conveyance Allowance"))
                .isEqualTo("Used 100% · balance gets 0% (Conveyance Allowance)");
        assertThat(PayStructureTexts.barText(dec("100.0001"), dec("-0.0001"), "Special Allowance"))
                .isEqualTo("⛔ Used 100.0001% · balance gets 0% (Special Allowance) · over 100%: Save and Activate "
                        + "are blocked");
    }

    @Test
    void rowsText_addsTheIncludedBenefitsShare_onlyWhereThereIsOne() {
        List<PctUse.Row> rows = List.of(
                new PctUse.Row(newId("a"), "Basic Pay", dec("50.0000"), dec("0.13330000"), dec("6.6650000000")),
                new PctUse.Row(newId("b"), "House Rent Allowance", dec("25.0000"), dec("0"), dec("0")));
        assertThat(PayStructureTexts.rowsText(rows)).isEqualTo("Basic Pay 50% + 6.665% for the Included benefits on "
                + "it · House Rent Allowance 25%. Included benefits count at their upper limit.");
    }

    // ---- rules §3.6, §4.3, §4.4: twin hint, gap texts, toasts, notices

    @Test
    void twinHint_namesTheBuiltInAndTheEventsExample() {
        assertThat(PayStructureTexts.twinHint("Night Allowance", NIGHT_SHIFT)).isEqualTo("Night Allowance already "
                + "pays on “night shift”. Use this item only for a second, separate amount, for example a night meal "
                + "of ₹30.");
        assertThat(PayStructureTexts.twinHint("Week-off Work Pay", WEEK_OFF_WORKED)).isEqualTo("Week-off Work Pay "
                + "already pays on “week-off worked”. Use this item only for a second, separate amount, for example a "
                + "₹50 travel amount for coming in on a week-off.");
        assertThat(PayStructureTexts.twinHint("Festival Pay", FESTIVAL_WORKED)).isEqualTo("Festival Pay already pays "
                + "on “festival worked”. Use this item only for a second, separate amount, for example a ₹100 festival "
                + "sweets amount.");
        assertThat(PayStructureTexts.twinExample(EVERY_SHIFT)).isEqualTo("a meal amount");
        assertThat(PayStructureTexts.twinExample(null)).isEqualTo("a meal amount");
    }

    @Test
    void gapTexts_toastAndNotOfferedNotice() {
        List<String> miss = List.of("Week-off Work Pay", "Festival Pay");

        assertThat(PayStructureTexts.gapWarning("Shift Allowance", miss, "Conveyance Allowance")).isEqualTo("Shift "
                + "Allowance is not in the base of Week-off Work Pay, Festival Pay, but Conveyance Allowance is. Shift "
                + "Allowance takes its share from Conveyance Allowance, so that pay goes down. Tick Shift Allowance "
                + "there if it should count.");
        assertThat(PayStructureTexts.gapRowNote(miss)).isEqualTo("⚠️ Not in the base of Week-off Work Pay, "
                + "Festival Pay, so that pay goes down. Tick it there if it should count.");
        assertThat(PayStructureTexts.gapToastSuffix(miss)).isEqualTo(" ⚠️ It is not in the base of Week-off "
                + "Work Pay, Festival Pay, so that pay goes down (it takes its share from the balance). Tick it there "
                + "if it should count.");
        assertThat(PayStructureTexts.saveMessage(true, "Shift Allowance", miss)).isEqualTo("Added Shift Allowance in "
                + "the draft. ⚠️ It is not in the base of Week-off Work Pay, Festival Pay, so that pay goes "
                + "down (it takes its share from the balance). Tick it there if it should count.");
        assertThat(PayStructureTexts.saveMessage(true, "Tool Benefit", null))
                .isEqualTo("Added Tool Benefit in the draft.");
        assertThat(PayStructureTexts.saveMessage(false, "Basic Salary", List.of()))
                .isEqualTo("Saved changes to Basic Salary in the draft.");
        assertThat(PayStructureTexts.notOfferedWarning(List.of("House Rent Allowance", "(missing component)")))
                .isEqualTo("Not offered here (not allowed, or inactive), so saving removes them: House Rent Allowance, "
                        + "(missing component).");
    }

    // ---- rules §8.4: statutory in words

    @Test
    void statWords_describeEachCategory_inTheMockupsWords() {
        StatCategory epf = new StatCategory(EPF, "EPF", true, true, List.of(
                new StatRow("Employee PF", dec("12.0000"), "Worker", dec("15000.00"), null, null, true),
                new StatRow("Employer EPF", dec("3.67"), "Company", null, null, null, true),
                new StatRow("Employer EPS", dec("8.33"), "Company", null, 58, "Employer EPF", true),
                new StatRow("EDLI", dec("0.5"), "Company", dec("0"), 0, null, true),
                new StatRow("Admin Charges", dec("0.5"), "Company", null, null, null, true),
                new StatRow("Retired row", dec("1"), "Company", null, null, null, false)));
        StatCategory esic = new StatCategory(ESIC, "ESIC", true, false, List.of(
                new StatRow("Employee ESIC", dec("0.75"), "Worker", null, null, null, true)));
        StatCategory gratuity = new StatCategory(GRATUITY, "Gratuity", false, false, List.of());

        List<StatWords> words = PayStructureTexts.statWords(daily(), List.of(epf, esic, gratuity));

        assertThat(words).extracting(StatWords::categoryId, StatWords::text, StatWords::allOn).containsExactly(
                tuple(EPF, "EPF: Employee PF 12% (Worker, ceiling ₹15,000) · Employer EPF 3.67% (Company) · Employer "
                                + "EPS 8.33% (Company, from age 58 → Employer EPF) · EDLI 0.5% (Company) · Admin "
                                + "Charges 0.5% (Company)",
                        "all on: Basic Pay + Week-off Work Pay + Festival Pay (+ 50% add-back)"),
                tuple(ESIC, "ESIC: Employee ESIC 0.75% (Worker)",
                        "all on: Basic Pay + Week-off Work Pay + Festival Pay"),
                tuple(GRATUITY, "Gratuity: inactive in the law", null));
        assertThat(PayStructureTexts.statWordsHeading(DAILY)).isEqualTo("Statutory in words, for Daily");
    }

    @Test
    void statWords_ofASwitchedOffOrUntickedCategory() {
        UUID professionalTax = newId("professional tax");
        StatCategory epf = new StatCategory(EPF, "EPF", true, false, List.of());
        StatCategory pt = new StatCategory(professionalTax, "Professional Tax", true, false, List.of(
                new StatRow("Professional Tax", dec("1"), "Worker", null, null, null, true)));
        PayStructureSpec spec = daily().withCategorySwitches(Map.of(EPF, false, professionalTax, true));

        assertThat(PayStructureTexts.statWords(spec, List.of(epf, pt)))
                .extracting(StatWords::text, StatWords::allOn).containsExactly(
                        tuple("EPF: switched off for Daily", null),
                        tuple("Professional Tax: Professional Tax 1% (Worker)", "all on: nothing ticked"));
    }

    @Test
    void settingLabels_areTheDatedSettingsNames() {
        assertThat(PayStructureTexts.BONUS_LEGAL_MINIMUM).isEqualTo("Bonus legal minimum");
        assertThat(PayStructureTexts.BONUS_BASE_CEILING).isEqualTo("Bonus base ceiling");
        assertThat(PayStructureTexts.OVERTIME_LEGAL_MINIMUM_MULTIPLIER).isEqualTo("Overtime legal minimum multiplier");
        assertThat(PayStructureTexts.EL_FLOOR_SALARY).isEqualTo("EL floor (Salary)");
        assertThat(PayStructureTexts.NORMAL_WORKING_DAY_HOURS).isEqualTo("Normal working-day hours");
        assertThat(PayStructureTexts.GST).isEqualTo("GST");
        assertThat(PayStructureTexts.NOT_SET).isEqualTo("(not set)");
        assertThat(PayStructureTexts.MISSING_COMPONENT).isEqualTo("(missing component)");
    }

    private static String limits(PayStructureSpec spec, PayStructureType type, ComponentKind kind) {
        return PayStructureTexts.limitsText(spec.byId(id(type, kind)).orElseThrow(), type);
    }
}
