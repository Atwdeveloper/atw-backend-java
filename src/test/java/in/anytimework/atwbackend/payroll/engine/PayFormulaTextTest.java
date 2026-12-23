package in.anytimework.atwbackend.payroll.engine;

import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.StartsAfter;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

import static in.anytimework.atwbackend.payroll.engine.EngineFixtures.*;
import static in.anytimework.atwbackend.payroll.paystructure.domain.CalculationMethod.*;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.*;
import static in.anytimework.atwbackend.payroll.paystructure.domain.PayEvent.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Unit tests for {@link PayFormulaText}: every shape of the mockup's {@code formulaText} (L393-424, rules §8.2) and the
 * engine's other formula words, character for character (curly ’, −, ×, ÷, →, ₹). Pure Java: no Spring, no database.
 */
class PayFormulaTextTest {

    private static final BigDecimal CEILING = new BigDecimal("7000");
    private static final UUID NOT_IN_THE_VERSION = UUID.nameUUIDFromBytes(
            "formula-test:not-in-the-version".getBytes(StandardCharsets.UTF_8));
    private static final UUID ALSO_NOT_IN_THE_VERSION = UUID.nameUUIDFromBytes(
            "formula-test:also-not-in-the-version".getBytes(StandardCharsets.UTF_8));

    // ---- the seeded structures (the version screen's Formula column) --------------------------------------------

    @Test
    void theDailySeed_inWords() {
        assertThat(texts(daily())).containsExactly(
                "Basic Pay: 50% of Pay Rate, never below minimum wage",
                "House Rent Allowance: 50% of Basic Pay, limited to what is left",
                "Conveyance Allowance: Whatever is left of the Pay Rate (always last)",
                "Bonus: 8.33% of Basic Pay (inside the rate) + 8.33% of Week-off Work Pay + Festival Pay (on top, when paid)",
                "Earned Leave: 5% of Basic Pay",
                "Overtime Pay: 2 × hourly rate of Basic Pay, per overtime hour, starts after 1 h",
                "Night Allowance: ₹0 per night shift",
                "Week-off Work Pay: 1 × day pay (Basic Pay + House Rent Allowance + Conveyance Allowance), per week-off day",
                "Festival Pay: (multiplier − 1) × day pay (Basic Pay + House Rent Allowance + Conveyance Allowance); multiplier from the company’s festival, per festival day",
                "Cancellation Compensation: % of each booked worker’s one-day wage, by notice window (Payroll Settings → Cancellation)");
    }

    @Test
    void theHourlySeed_readsLikeDaily_andPieceRateHasNoOvertime() {
        List<String> daily = texts(daily());

        assertThat(texts(hourly())).isEqualTo(daily);
        assertThat(texts(piece())).isEqualTo(daily.stream().filter(t -> !t.startsWith("Overtime Pay:")).toList());
    }

    @Test
    void theSalarySeed_inWords() {
        assertThat(texts(salary())).containsExactly(
                "Basic Pay: 50% of Pay Rate, never below minimum wage",
                "House Rent Allowance: 50% of Basic Pay, limited to what is left",
                "Conveyance Allowance: Whatever is left of the Pay Rate (always last)",
                "Bonus: 8.33% of Basic Pay + Week-off Work Pay + Festival Pay",
                "Earned Leave: 1.25 days of pay a month (pay ÷ days in month)",
                "Overtime Pay: 2 × hourly rate of Basic Pay, per overtime hour, starts after 1 h",
                "Night Allowance: ₹0 per night shift",
                "Week-off Work Pay: 1 × day pay (Basic Pay + House Rent Allowance + Conveyance Allowance), per week-off day",
                "Festival Pay: (multiplier − 1) × day pay (Basic Pay + House Rent Allowance + Conveyance Allowance); multiplier from the company’s festival, per festival day",
                "Cancellation Compensation: % of each booked worker’s one-day wage, by notice window (Payroll Settings → Cancellation)");
    }

    // ---- values ---------------------------------------------------------------------------------------------------

    @Test
    void aCompanyValueReplacesTheComponentsOwnValue() {
        PayStructureSpec salary = salary();

        assertThat(text(salary, STATUTORY_BONUS, "12")).isEqualTo("12% of Basic Pay + Week-off Work Pay + Festival Pay");
        assertThat(text(salary, EARNED_LEAVE, "2")).isEqualTo("2 days of pay a month (pay ÷ days in month)");
        assertThat(text(salary, OVERTIME_PAY, "1.5"))
                .isEqualTo("1.5 × hourly rate of Basic Pay, per overtime hour, starts after 1 h");
        assertThat(text(salary, NIGHT_ALLOWANCE, "30")).isEqualTo("₹30 per night shift");
        // The festival's multiplier is not part of the formula: it comes from the company's festival.
        assertThat(text(salary, FESTIVAL_PAY, "3")).isEqualTo(text(salary, FESTIVAL_PAY, null));
    }

    @Test
    void numbersPrintAsTyped_withoutTheStoredTrailingZeros() {
        PayStructureSpec spec = edit(daily(), ALLOWANCE).value("12.5000").into(daily());

        assertThat(text(spec, ALLOWANCE, null)).isEqualTo("12.5% of Basic Pay, limited to what is left");
        assertThat(text(daily(), STATUTORY_BONUS, "8.3333"))
                .startsWith("8.3333% of Basic Pay (inside the rate) + 8.3333% of Week-off Work Pay");
    }

    @Test
    void aMethodWithoutAValueYet_printsNoNumber() {
        ComponentSpec draft = create(ALLOWANCE, "Draft Allowance").order(3).method(PCT_OF_PAY_RATE).build();

        assertThat(textIn(daily().withComponent(draft), draft)).isEqualTo("% of Pay Rate, limited to what is left");
    }

    // ---- methods and kinds ----------------------------------------------------------------------------------------

    @Test
    void allowancesAreLimitedToWhatIsLeft() {
        ComponentSpec ofRate = create(ALLOWANCE, "Shift Allowance").order(3).method(PCT_OF_PAY_RATE).value("5").build();
        ComponentSpec ofComponents = create(ALLOWANCE, "Site Allowance").order(4).method(PCT_OF_COMPONENTS).value("10")
                .base(id(daily(), ALLOWANCE)).build();
        PayStructureSpec spec = daily().withComponent(ofRate).withComponent(ofComponents);

        assertThat(textIn(spec, ofRate)).isEqualTo("5% of Pay Rate, limited to what is left");
        assertThat(textIn(spec, ofComponents)).isEqualTo("10% of House Rent Allowance, limited to what is left");
    }

    @Test
    void aFlatOtherBenefit_isPaidPerThePayRatesOwnUnit() {
        EngineFixtures.Comp tool = create(OTHER_BENEFIT, "Tool Benefit").order(3).method(FLAT_AMOUNT).value("2");

        assertThat(textIn(tool.into(salary()), tool.build())).isEqualTo("₹2 per month");
        assertThat(textIn(tool.into(daily()), tool.build())).isEqualTo("₹2 per day");
        assertThat(textIn(tool.into(hourly()), tool.build())).isEqualTo("₹2 per hour");
        assertThat(textIn(tool.into(piece()), tool.build())).isEqualTo("₹2 per piece");
    }

    @Test
    void otherBenefits_percentAndDaysOfPay() {
        ComponentSpec included = create(OTHER_BENEFIT, "Meal Benefit").order(3).inside(true).method(PCT_OF_PAY_RATE)
                .value("5").build();
        ComponentSpec days = create(OTHER_BENEFIT, "Leave Benefit").order(4).method(DAYS_OF_PAY).value("1").build();
        PayStructureSpec spec = salary().withComponent(included).withComponent(days);

        assertThat(textIn(spec, included)).isEqualTo("5% of Pay Rate");
        // The mockup does not singularise "days".
        assertThat(textIn(spec, days)).isEqualTo("1 days of pay a month (pay ÷ days in month)");
    }

    @Test
    void otherExtraPay_saysPerWhichEvent() {
        ComponentSpec site = siteAllowance(6).build();
        ComponentSpec shiftBonus = create(OTHER_EXTRA_PAY, "Shift Bonus").order(7).method(PCT_OF_COMPONENTS)
                .value("10").paidWhen(EVERY_SHIFT).base(id(daily(), BASIC_PAY)).build();
        ComponentSpec nightMeal = create(OTHER_EXTRA_PAY, "Night Meal").order(8).method(PCT_OF_COMPONENTS)
                .value("3").paidWhen(NIGHT_SHIFT).base(id(daily(), BASIC_PAY)).build();
        ComponentSpec travel = create(OTHER_EXTRA_PAY, "Week-off Travel").order(9).method(FLAT_AMOUNT)
                .value("50").paidWhen(WEEK_OFF_WORKED).build();
        ComponentSpec sweets = create(OTHER_EXTRA_PAY, "Festival Sweets").order(10).method(FLAT_AMOUNT)
                .value("20").paidWhen(FESTIVAL_WORKED).build();
        ComponentSpec nightTimes = create(OTHER_EXTRA_PAY, "Night Premium").order(11).method(MULTIPLE_OF_RATE)
                .value("0.5").paidWhen(NIGHT_SHIFT).base(id(daily(), BASIC_PAY)).build();
        // No "Paid when" picked yet: the dialog starts on "Every worked shift", and so do the words.
        ComponentSpec unpicked = create(OTHER_EXTRA_PAY, "New Extra").order(12).method(FLAT_AMOUNT).value("40").build();
        PayStructureSpec spec = daily().withComponent(site).withComponent(shiftBonus).withComponent(nightMeal)
                .withComponent(travel).withComponent(sweets).withComponent(nightTimes).withComponent(unpicked);

        assertThat(textIn(spec, site)).isEqualTo("₹50 per shift");
        assertThat(textIn(spec, shiftBonus)).isEqualTo("10% of Basic Pay, per shift");
        assertThat(textIn(spec, nightMeal)).isEqualTo("3% of Basic Pay, per night shift");
        assertThat(textIn(spec, travel)).isEqualTo("₹50 per week-off day");
        assertThat(textIn(spec, sweets)).isEqualTo("₹20 per festival day");
        assertThat(textIn(spec, nightTimes)).isEqualTo("0.5 × day pay (Basic Pay), per night shift");
        assertThat(textIn(spec, unpicked)).isEqualTo("₹40 per shift");
    }

    @Test
    void builtInExtraPay_withAnotherMethod() {
        PayStructureSpec multiple = edit(salary(), NIGHT_ALLOWANCE).method(MULTIPLE_OF_RATE).value("0.1")
                .base(id(salary(), BASIC_PAY)).into(salary());
        PayStructureSpec percent = edit(daily(), NIGHT_ALLOWANCE).method(PCT_OF_COMPONENTS).value("10")
                .base(id(daily(), BASIC_PAY)).into(daily());

        assertThat(text(multiple, NIGHT_ALLOWANCE, null)).isEqualTo("0.1 × day pay (Basic Pay), per night shift");
        assertThat(text(percent, NIGHT_ALLOWANCE, null)).isEqualTo("10% of Basic Pay, per night shift");
    }

    @Test
    void overtimeStartsAfter_comesFromItsDefaultHours_orOne() {
        PayStructureSpec two = edit(daily(), OVERTIME_PAY).startsAfter(new StartsAfter(2, 0, 4)).into(daily());
        PayStructureSpec none = edit(daily(), OVERTIME_PAY).startsAfter(null).into(daily());

        assertThat(text(two, OVERTIME_PAY, null)).isEqualTo("2 × hourly rate of Basic Pay, per overtime hour, starts after 2 h");
        assertThat(text(none, OVERTIME_PAY, null)).isEqualTo("2 × hourly rate of Basic Pay, per overtime hour, starts after 1 h");
    }

    @Test
    void theBalanceAndCancellation_haveFixedWords_whateverTheirValue() {
        assertThat(text(daily(), BALANCE_OF_PAY_RATE, "10")).isEqualTo(PayFormulaText.BALANCE_TEXT);
        assertThat(text(daily(), CANCELLATION_COMPENSATION, "10")).isEqualTo(PayFormulaText.CANCELLATION_TEXT);
        assertThat(PayFormulaText.BALANCE_TEXT).isEqualTo("Whatever is left of the Pay Rate (always last)");
        assertThat(PayFormulaText.CANCELLATION_TEXT).isEqualTo(
                "% of each booked worker’s one-day wage, by notice window (Payroll Settings → Cancellation)");
    }

    @Test
    void noMethodYet_printsADash_andExtraPayStillSaysPerWhat() {
        ComponentSpec allowance = create(ALLOWANCE, "New Allowance").order(3).build();
        ComponentSpec benefit = create(OTHER_BENEFIT, "New Benefit").order(3).build();
        ComponentSpec extra = create(OTHER_EXTRA_PAY, "New Extra").order(6).build();
        PayStructureSpec spec = daily().withComponent(allowance).withComponent(benefit).withComponent(extra);

        assertThat(textIn(spec, allowance)).isEqualTo("—");
        assertThat(textIn(spec, benefit)).isEqualTo("—");
        assertThat(textIn(spec, extra)).isEqualTo("—, per shift");
    }

    // ---- the government ceiling (D22: the amount comes from Payroll Settings) -----------------------------------

    @Test
    void theCeilingText_namesTheSettingOnTheDate() {
        PayStructureSpec spec = edit(salary(), STATUTORY_BONUS).ceiling(true).into(salary());
        ComponentSpec bonus = spec.byId(id(spec, STATUTORY_BONUS)).orElseThrow();

        assertThat(PayFormulaText.formulaText(bonus, null, spec, CEILING)).isEqualTo(
                "8.33% of Basic Pay + Week-off Work Pay + Festival Pay, base capped at max(₹7,000, minimum wage × days in month)");
        assertThat(PayFormulaText.formulaText(bonus, null, spec, new BigDecimal("150000")))
                .endsWith(", base capped at max(₹1,50,000, minimum wage × days in month)");
        // D3: a setting with no value on the date prints "(not set)".
        assertThat(PayFormulaText.formulaText(bonus, null, spec, null))
                .endsWith(", base capped at max((not set), minimum wage × days in month)");
        assertThat(PayFormulaText.NOT_SET).isEqualTo("(not set)");
    }

    @Test
    void theCeilingText_followsTheSplitText_andOnlyPercentOfComponentsHasIt() {
        UUID night = id(daily(), NIGHT_ALLOWANCE);
        PayStructureSpec split = edit(daily(), STATUTORY_BONUS).ceiling(true)
                .base(id(daily(), BASIC_PAY), night).into(daily());
        PayStructureSpec days = edit(salary(), STATUTORY_BONUS).ceiling(true).method(DAYS_OF_PAY).value("1").base()
                .into(salary());

        assertThat(text(split, STATUTORY_BONUS, null)).isEqualTo("8.33% of Basic Pay (inside the rate) + 8.33% of"
                + " Night Allowance (on top, when paid), base capped at max(₹7,000, minimum wage × days in month)");
        assertThat(text(days, STATUTORY_BONUS, null)).isEqualTo("1 days of pay a month (pay ÷ days in month)");
    }

    // ---- an Included benefit with Extra Pay in its base (decision F) --------------------------------------------

    @Test
    void anIncludedBenefit_withExtraPayInItsBase_namesBothParts() {
        UUID night = id(daily(), NIGHT_ALLOWANCE);
        PayStructureSpec both = edit(daily(), STATUTORY_BONUS)
                .base(id(daily(), BASIC_PAY), night, id(daily(), WEEK_OFF_WORK_PAY), id(daily(), FESTIVAL_PAY))
                .into(daily());
        PayStructureSpec onlyExtra = edit(daily(), STATUTORY_BONUS).base(night).into(daily());
        PayStructureSpec notIncluded = edit(daily(), STATUTORY_BONUS).inside(false).into(daily());

        assertThat(text(both, STATUTORY_BONUS, null)).isEqualTo("8.33% of Basic Pay (inside the rate) + 8.33% of"
                + " Night Allowance + Week-off Work Pay + Festival Pay (on top, when paid)");
        assertThat(text(onlyExtra, STATUTORY_BONUS, null))
                .isEqualTo("8.33% of — (inside the rate) + 8.33% of Night Allowance (on top, when paid)");
        // Not included: the whole benefit is on top already, so there is nothing to split.
        assertThat(text(notIncluded, STATUTORY_BONUS, null)).isEqualTo("8.33% of Basic Pay + Week-off Work Pay + Festival Pay");
    }

    @Test
    void theSplit_countsInactiveExtraPay_andKeepsAMissingIdInsideTheRate() {
        UUID night = id(daily(), NIGHT_ALLOWANCE);
        PayStructureSpec inactiveNight = edit(daily(), NIGHT_ALLOWANCE).active(false).into(daily());
        inactiveNight = edit(inactiveNight, STATUTORY_BONUS).base(id(daily(), BASIC_PAY), night).into(inactiveNight);
        PayStructureSpec missing = edit(daily(), STATUTORY_BONUS)
                .base(id(daily(), BASIC_PAY), NOT_IN_THE_VERSION, id(daily(), WEEK_OFF_WORK_PAY)).into(daily());

        assertThat(text(inactiveNight, STATUTORY_BONUS, null))
                .isEqualTo("8.33% of Basic Pay (inside the rate) + 8.33% of Night Allowance (on top, when paid)");
        assertThat(text(missing, STATUTORY_BONUS, null)).isEqualTo(
                "8.33% of Basic Pay + (missing component) (inside the rate) + 8.33% of Week-off Work Pay (on top, when paid)");
    }

    // ---- base names -----------------------------------------------------------------------------------------------

    @Test
    void baseNamesAreListedInCalculationOrder_notInTheOrderTheyWereTicked() {
        PayStructureSpec bonus = edit(daily(), STATUTORY_BONUS).base(id(daily(), FESTIVAL_PAY),
                id(daily(), WEEK_OFF_WORK_PAY), id(daily(), ALLOWANCE), id(daily(), BASIC_PAY)).into(daily());
        ComponentSpec food = create(ALLOWANCE, "Food Allowance").order(3).method(PCT_OF_PAY_RATE).value("1").build();
        ComponentSpec shift = create(ALLOWANCE, "Shift Allowance").order(4).method(PCT_OF_COMPONENTS).value("10")
                .base(food.componentId(), id(daily(), ALLOWANCE)).build();
        ComponentSpec uniform = create(OTHER_BENEFIT, "Uniform Benefit").order(3).method(PCT_OF_COMPONENTS).value("10")
                .base(id(hourly(), BALANCE_OF_PAY_RATE), id(hourly(), ALLOWANCE), id(hourly(), BASIC_PAY)).build();
        PayStructureSpec allowances = daily().withComponent(food).withComponent(shift);

        assertThat(text(bonus, STATUTORY_BONUS, null)).isEqualTo("8.33% of Basic Pay + House Rent Allowance (inside the"
                + " rate) + 8.33% of Week-off Work Pay + Festival Pay (on top, when paid)");
        assertThat(textIn(allowances, shift)).isEqualTo("10% of House Rent Allowance + Food Allowance, limited to what is left");
        assertThat(textIn(hourly().withComponent(uniform), uniform))
                .isEqualTo("10% of Basic Pay + House Rent Allowance + Conveyance Allowance");
    }

    @Test
    void aBaseIdNotInTheVersion_printsMissingComponent_afterTheKnownNames() {
        ComponentSpec allowance = create(ALLOWANCE, "Odd Allowance").order(3).method(PCT_OF_COMPONENTS).value("10")
                .base(NOT_IN_THE_VERSION, id(daily(), BASIC_PAY), ALSO_NOT_IN_THE_VERSION).build();

        assertThat(textIn(daily().withComponent(allowance), allowance))
                .isEqualTo("10% of Basic Pay + (missing component) + (missing component), limited to what is left");
        assertThat(PayFormulaText.MISSING_COMPONENT).isEqualTo("(missing component)");
    }

    @Test
    void inactiveComponentsAreStillNamed() {
        PayStructureSpec spec = edit(daily(), ALLOWANCE).active(false).into(daily());

        assertThat(text(spec, WEEK_OFF_WORK_PAY, null))
                .isEqualTo("1 × day pay (Basic Pay + House Rent Allowance + Conveyance Allowance), per week-off day");
    }

    @Test
    void anEmptyBase_printsADash() {
        ComponentSpec allowance = create(ALLOWANCE, "Empty Allowance").order(3).method(PCT_OF_COMPONENTS).value("10")
                .build();
        PayStructureSpec overtime = edit(daily(), OVERTIME_PAY).base().into(daily());
        PayStructureSpec weekOff = edit(daily(), WEEK_OFF_WORK_PAY).base().into(daily());

        assertThat(textIn(daily().withComponent(allowance), allowance)).isEqualTo("10% of —, limited to what is left");
        assertThat(text(overtime, OVERTIME_PAY, null)).isEqualTo("2 × hourly rate of —, per overtime hour, starts after 1 h");
        assertThat(text(weekOff, WEEK_OFF_WORK_PAY, null)).isEqualTo("1 × day pay (—), per week-off day");
    }

    @Test
    void baseTextAndNames_helpers() {
        PayStructureSpec spec = daily();
        List<UUID> reversed = List.of(id(spec, BALANCE_OF_PAY_RATE), NOT_IN_THE_VERSION, id(spec, BASIC_PAY));

        assertThat(PayFormulaText.baseText(reversed, spec)).isEqualTo("Basic Pay + Conveyance Allowance + (missing component)");
        assertThat(PayFormulaText.names(reversed, spec))
                .containsExactly("Basic Pay", "Conveyance Allowance", "(missing component)");
        assertThat(PayFormulaText.baseText(List.of(), spec)).isEqualTo("—");
        assertThat(PayFormulaText.baseText(null, spec)).isEqualTo("—");
        assertThat(PayFormulaText.NONE).isEqualTo("—");
    }

    // ---- the engine's other words -----------------------------------------------------------------------------------

    @Test
    void theExtraPayPart_namesTheExtraPayInCalculationOrder() {
        PayStructureSpec spec = siteAllowance(6).into(hourly());
        UUID night = id(hourly(), NIGHT_ALLOWANCE);
        UUID site = siteAllowance(6).build().componentId();

        assertThat(PayFormulaText.extraPayPartText(new BigDecimal("8.3300"), List.of(night), spec))
                .isEqualTo("8.33% of Night Allowance (the Extra Pay part, added on top: plan §18 F)");
        assertThat(PayFormulaText.extraPayPartText(new BigDecimal("8.33"), List.of(site, night), spec))
                .isEqualTo("8.33% of Night Allowance + Site Allowance (the Extra Pay part, added on top: plan §18 F)");
    }

    @Test
    void theEventCount_usesTheEventsUnitInThePlural() {
        assertThat(PayFormulaText.withEventCount("₹50 per shift", 26, EVERY_SHIFT)).isEqualTo("₹50 per shift × 26 shifts");
        assertThat(PayFormulaText.withEventCount("₹0 per night shift", 26, NIGHT_SHIFT))
                .isEqualTo("₹0 per night shift × 26 night shifts");
        assertThatThrownBy(() -> PayFormulaText.withEventCount("x", 2, null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void theOvertimeAndFestivalHow_ofThePaidPerEventTable() {
        assertThat(PayFormulaText.overtimeHow(new BigDecimal("2.0000"), "Basic Pay", 1))
                .isEqualTo("2 × hourly rate of Basic Pay, after 1 h");
        assertThat(PayFormulaText.overtimeHow(new BigDecimal("1.5"), "Basic Pay + House Rent Allowance", 2))
                .isEqualTo("1.5 × hourly rate of Basic Pay + House Rent Allowance, after 2 h");
        assertThat(PayFormulaText.festivalHow(new BigDecimal("2.0000")))
                .isEqualTo("(multiplier 2 − 1) × day pay, on top of that day’s pay");
        assertThat(PayFormulaText.festivalHow(new BigDecimal("3"))).isEqualTo("(multiplier 3 − 1) × day pay, on top of that day’s pay");
        assertThat(PayFormulaText.CANCELLATION_HOW).isEqualTo("from Payroll Settings → Cancellation");
    }

    @Test
    void aComponentAndAVersionAreRequired() {
        assertThatThrownBy(() -> PayFormulaText.formulaText(null, null, daily(), CEILING))
                .isInstanceOf(NullPointerException.class);
        ComponentSpec basic = daily().byId(id(daily(), BASIC_PAY)).orElseThrow();
        assertThatThrownBy(() -> PayFormulaText.formulaText(basic, null, null, CEILING))
                .isInstanceOf(NullPointerException.class);
    }

    // ---- helpers ----------------------------------------------------------------------------------------------------

    /** Every component of the version in calculation order, as {@code name: formula}. */
    private static List<String> texts(PayStructureSpec spec) {
        return spec.calculationOrder().stream().map(c -> c.name() + ": " + textIn(spec, c)).toList();
    }

    /** The seeded component of this kind in {@code spec}, with this company value ({@code null} = its own). */
    private static String text(PayStructureSpec spec, ComponentKind kind, String value) {
        ComponentSpec c = spec.byId(id(spec, kind)).orElseThrow();
        return PayFormulaText.formulaText(c, value == null ? null : new BigDecimal(value), spec, CEILING);
    }

    private static String textIn(PayStructureSpec spec, ComponentSpec c) {
        return PayFormulaText.formulaText(c, null, spec, CEILING);
    }
}
