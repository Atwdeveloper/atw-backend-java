package in.anytimework.atwbackend.payroll.paystructure.application;

import com.fasterxml.jackson.annotation.JsonInclude;
import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayValue;
import in.anytimework.atwbackend.payroll.paystructure.application.VacancyPayValueCarry.Current;
import in.anytimework.atwbackend.payroll.paystructure.application.VacancyPayValueCarry.Requested;
import in.anytimework.atwbackend.payroll.paystructure.application.VacancyPayValueCarry.Result;
import in.anytimework.atwbackend.payroll.paystructure.domain.CalculationMethod;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayEvent;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.paystructure.domain.StartsAfter;
import in.anytimework.atwbackend.shared.api.ApiError;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static in.anytimework.atwbackend.payroll.paystructure.application.PayValueChangeReason.BROKEN;
import static in.anytimework.atwbackend.payroll.paystructure.application.PayValueChangeReason.DROPPED;
import static in.anytimework.atwbackend.payroll.paystructure.application.PayValueChangeReason.FIXED_VALUE_CHANGED;
import static in.anytimework.atwbackend.payroll.paystructure.application.PayValueChangeReason.NEW_COMPONENT;
import static in.anytimework.atwbackend.payroll.paystructure.application.PayValueChangeReason.NEW_DEFAULT;
import static in.anytimework.atwbackend.payroll.paystructure.application.PayValueChangeReason.NOW_FIXED;
import static in.anytimework.atwbackend.payroll.paystructure.application.PayValueChangeReason.OUT_OF_LIMITS;
import static in.anytimework.atwbackend.payroll.paystructure.application.PayValueChangeReason.UNIT_CHANGED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.assertj.core.api.Assertions.tuple;

/**
 * The values a pay terms change leaves in force (payroll redesign step 2e): the move's "keep real choices" rule (plan
 * §18 AW-1) and the lock break's checks, on a small Daily Pay Structure built here by hand. A period's values are given
 * at the database's scale of 4 ({@code 8.3300}), so every comparison must ignore the scale. Also the shared types the
 * change saves: {@link PayValueChange#lowersPay()} and the details JSON. Pure Java: no Spring, no database.
 */
class VacancyPayValueCarryTest {

    private static final UUID BASIC = id("basic");
    private static final UUID BONUS = id("bonus");
    private static final UUID EL = id("earned-leave");
    private static final UUID OVERTIME = id("overtime");
    private static final UUID NIGHT = id("night");
    private static final UUID FESTIVAL = id("festival");
    private static final UUID SHIFT_PAY = id("shift-pay");
    private static final UUID CANCELLATION = id("cancellation");
    private static final UUID MEAL = id("meal");

    private static final String PERCENT = "(%)";
    private static final String TIMES = "(×)";
    private static final String PER_NIGHT_SHIFT = "(₹ per night shift)";

    /** The application's mapper as Spring Boot configures it here: every null value left out. */
    private static final JsonMapper APP_JSON = JsonMapper.builder()
            .changeDefaultPropertyInclusion(inclusion -> inclusion.withValueInclusion(JsonInclude.Include.NON_NULL)
                    .withContentInclusion(JsonInclude.Include.NON_NULL))
            .build();
    private static final JsonMapper PLAIN_JSON = new JsonMapper();

    // ---- fixtures -----------------------------------------------------------------------------------------------

    private static UUID id(String key) {
        return UUID.nameUUIDFromBytes(("vacancy-pay-value-carry-test:" + key).getBytes(StandardCharsets.UTF_8));
    }

    private static BigDecimal dec(String value) {
        return value == null ? null : new BigDecimal(value);
    }

    private static ComponentSpec component(UUID id, ComponentKind kind, String name, int displayOrder,
                                           CalculationMethod method, String value, String min, String max,
                                           PayEvent paidWhen, StartsAfter startsAfter) {
        return new ComponentSpec(id, kind, name, name, true, displayOrder, method, dec(value), false, dec(min),
                dec(max), false, Set.of(), Set.of(), false, paidWhen, startsAfter);
    }

    /**
     * The vacancy's version before the change, a Daily one: Basic Pay 50% (Pay Rate Breakup, no company value), Bonus
     * 8.33% (the company sets 8.33 to 20), Earned Leave 5% (fixed), Overtime Pay 2× (1 to 3) starting after 1 h (0 to
     * 4 h), Night Allowance ₹30 (0 to 100), Festival Pay 2× (1 to 3), Shift Pay ₹20 a shift (0 to 50) and Cancellation
     * Compensation (no value).
     */
    private static PayStructureSpec v1() {
        return new PayStructureSpec(PayStructureType.DAILY, List.of(
                component(BASIC, ComponentKind.BASIC_PAY, "Basic Pay", 1, CalculationMethod.PCT_OF_PAY_RATE, "50",
                        null, null, null, null),
                component(BONUS, ComponentKind.STATUTORY_BONUS, "Bonus", 1, CalculationMethod.PCT_OF_COMPONENTS,
                        "8.33", "8.33", "20", null, null),
                component(EL, ComponentKind.EARNED_LEAVE, "Earned Leave", 2, CalculationMethod.PCT_OF_COMPONENTS,
                        "5", "5", "5", null, null),
                component(OVERTIME, ComponentKind.OVERTIME_PAY, "Overtime Pay", 1, CalculationMethod.MULTIPLE_OF_RATE,
                        "2", "1", "3", null, new StartsAfter(1, 0, 4)),
                component(NIGHT, ComponentKind.NIGHT_ALLOWANCE, "Night Allowance", 2, CalculationMethod.FLAT_AMOUNT,
                        "30", "0", "100", null, null),
                component(FESTIVAL, ComponentKind.FESTIVAL_PAY, "Festival Pay", 3, CalculationMethod.MULTIPLE_OF_RATE,
                        "2", "1", "3", null, null),
                component(SHIFT_PAY, ComponentKind.OTHER_EXTRA_PAY, "Shift Pay", 4, CalculationMethod.FLAT_AMOUNT,
                        "20", "0", "50", PayEvent.EVERY_SHIFT, null),
                component(CANCELLATION, ComponentKind.CANCELLATION_COMPENSATION, "Cancellation Compensation", 5,
                        null, null, null, null, null, null)),
                Map.of());
    }

    /** The version the vacancy moves to: v1 with these components in place of v1's (the same id), or added. */
    private static PayStructureSpec v2(ComponentSpec... changed) {
        PayStructureSpec spec = v1();
        for (ComponentSpec c : changed) {
            spec = spec.withComponent(c);
        }
        return spec;
    }

    private static ComponentSpec v1Component(UUID id) {
        return v1().byId(id).orElseThrow();
    }

    private static ComponentSpec copy(ComponentSpec c, CalculationMethod method, BigDecimal value, BigDecimal min,
                                      BigDecimal max, PayEvent paidWhen, StartsAfter startsAfter) {
        return new ComponentSpec(c.componentId(), c.kind(), c.name(), c.payslipName(), c.active(), c.displayOrder(),
                method, value, c.insidePayRate(), min, max, c.countsAsWages(), c.statutoryCategoryIds(),
                c.baseComponentIds(), c.applyBonusCeiling(), paidWhen, startsAfter);
    }

    /** v1's component with another value and company limits, in the same unit. */
    private static ComponentSpec valueAndLimits(UUID id, String value, String min, String max) {
        ComponentSpec c = v1Component(id);
        return copy(c, c.method(), dec(value), dec(min), dec(max), c.paidWhen(), c.startsAfter());
    }

    /** v1's component worked out by another calculation method. */
    private static ComponentSpec method(UUID id, CalculationMethod method, String value, String min, String max) {
        ComponentSpec c = v1Component(id);
        return copy(c, method, dec(value), dec(min), dec(max), c.paidWhen(), c.startsAfter());
    }

    /** v1's component paid for another event. */
    private static ComponentSpec paidWhen(UUID id, PayEvent paidWhen) {
        ComponentSpec c = v1Component(id);
        return copy(c, c.method(), c.value(), c.companyMin(), c.companyMax(), paidWhen, c.startsAfter());
    }

    /** v1's component with other "starts after" hours. */
    private static ComponentSpec startsAfter(UUID id, int defaultHours, int minHours, int maxHours) {
        ComponentSpec c = v1Component(id);
        return copy(c, c.method(), c.value(), c.companyMin(), c.companyMax(), c.paidWhen(),
                new StartsAfter(defaultHours, minHours, maxHours));
    }

    /** A period on v1 with every value at its default, at the database's scale of 4, as V73 backfilled them. */
    private static List<Current> defaults() {
        return List.of(
                row(BONUS, "8.3300"),
                row(EL, "5.0000"),
                overtimeRow("2.0000", 1),
                row(NIGHT, "30.0000"),
                row(FESTIVAL, "2.0000"),
                row(SHIFT_PAY, "20.0000"));
    }

    /** {@link #defaults()} with these rows in place of the default ones. */
    private static List<Current> current(Current... rows) {
        Map<UUID, Current> byComponent = new LinkedHashMap<>();
        defaults().forEach(r -> byComponent.put(r.componentId(), r));
        for (Current r : rows) {
            byComponent.put(r.componentId(), r);
        }
        return List.copyOf(byComponent.values());
    }

    private static Current row(UUID componentId, String value) {
        return new Current(componentId, dec(value), null);
    }

    private static Current overtimeRow(String value, int startsAfterHours) {
        return new Current(OVERTIME, dec(value), startsAfterHours);
    }

    private static PayValueChange change(UUID componentId, String name, String unitLabel, String before, String after,
                                         PayValueChangeReason reason) {
        return new PayValueChange(componentId, name, unitLabel, dec(before), dec(after), null, null, reason);
    }

    /** A {@link PayValueChangeReason#UNIT_CHANGED} change, {@code before} in {@code unitBefore}. */
    private static PayValueChange unitChange(UUID componentId, String name, String unitBefore, String unit,
                                             String before, String after) {
        return new PayValueChange(componentId, name, unit, unitBefore, dec(before), dec(after), null, null,
                UNIT_CHANGED);
    }

    private static PayValueChange nightChange(String before, String after, PayValueChangeReason reason) {
        return change(NIGHT, "Night Allowance", PER_NIGHT_SHIFT, before, after, reason);
    }

    private static PayValueChange overtimeChange(String before, String after, Integer startsAfterBefore,
                                                 Integer startsAfterAfter, PayValueChangeReason reason) {
        return new PayValueChange(OVERTIME, "Overtime Pay", TIMES, dec(before), dec(after), startsAfterBefore,
                startsAfterAfter, reason);
    }

    private static BusinessRuleException refused(ThrowingCallable call) {
        BusinessRuleException e = catchThrowableOfType(BusinessRuleException.class, call);
        assertThat(e).as("a 422 refusal").isNotNull();
        return e;
    }

    // ---- move: the values (AW-1) --------------------------------------------------------------------------------

    @Test
    @DisplayName("AW-1: a real choice the new version still allows, in the same unit and limits, is kept with no row")
    void move_keepsARealChoiceThatStillFits_andListsNoChangeForIt() {
        PayStructureSpec v2 = v2(valueAndLimits(BONUS, "8.33", "8.33", "15"), valueAndLimits(NIGHT, "40", "0", "100"));

        Result result = VacancyPayValueCarry.move(v1(), v2, current(row(BONUS, "12.5000")));

        assertThat(result.picks()).containsExactly(new VacancyPayValue(BONUS, dec("12.5000"), null));
        assertThat(result.changes()).containsExactly(nightChange("30.0000", "40", NEW_DEFAULT));
    }

    @Test
    void move_aValueAtTheOldDefault_isNoRealChoice_andTakesTheNewDefault() {
        Result result = VacancyPayValueCarry.move(v1(), v2(valueAndLimits(BONUS, "10", "8.33", "20")), defaults());

        assertThat(result.picks()).isEmpty();
        assertThat(result.changes()).containsExactly(change(BONUS, "Bonus", PERCENT, "8.3300", "10", NEW_DEFAULT));
    }

    @Test
    void move_aRealChoiceOutsideTheNewLimits_takesTheNewDefault() {
        Result result = VacancyPayValueCarry.move(v1(), v2(valueAndLimits(BONUS, "8.33", "8.33", "15")),
                current(row(BONUS, "18.0000")));

        assertThat(result.picks()).isEmpty();
        assertThat(result.changes()).containsExactly(change(BONUS, "Bonus", PERCENT, "18.0000", "8.33", OUT_OF_LIMITS));
        assertThat(result.changes().get(0).lowersPay()).isTrue();
    }

    @Test
    @DisplayName("AW-1: a value is never carried across a method change, even when the number fits the new limits")
    void move_neverCarriesAValueAcrossAMethodChange() {
        PayStructureSpec v2 = v2(method(NIGHT, CalculationMethod.PCT_OF_COMPONENTS, "10", "0", "20"));

        Result result = VacancyPayValueCarry.move(v1(), v2, current(row(NIGHT, "15.0000")));

        assertThat(result.picks()).isEmpty();
        assertThat(result.changes()).containsExactly(
                unitChange(NIGHT, "Night Allowance", PER_NIGHT_SHIFT, PERCENT, "15.0000", "10"));
    }

    @Test
    @DisplayName("R1-2: a unit change is listed even when the number stays the same, with both units")
    void move_aUnitChangeWithTheSameNumber_isStillListed() {
        PayStructureSpec v2 = v2(method(NIGHT, CalculationMethod.PCT_OF_COMPONENTS, "30", "0", "100"));

        Result result = VacancyPayValueCarry.move(v1(), v2, defaults());

        assertThat(result.picks()).isEmpty();
        assertThat(result.changes()).containsExactly(
                unitChange(NIGHT, "Night Allowance", PER_NIGHT_SHIFT, PERCENT, "30.0000", "30"));
        assertThat(result.changes().get(0).lowersPay()).as("numbers in two units can't be compared").isTrue();
    }

    @Test
    @DisplayName("R1-2: a fixed value whose method changes is a unit change; two \"%\" methods name themselves")
    void move_aFixedValueWhoseMethodChanges_isUnitChanged_andNamesBothMethods() {
        PayStructureSpec v2 = v2(method(EL, CalculationMethod.PCT_OF_PAY_RATE, "5", "5", "5"));

        Result result = VacancyPayValueCarry.move(v1(), v2, defaults());

        assertThat(result.picks()).isEmpty();
        assertThat(result.changes()).containsExactly(unitChange(EL, "Earned Leave", "(% of Other Components)",
                "(% of Pay Rate)", "5.0000", "5"));
    }

    @Test
    void move_neverCarriesAValueAcrossAPaidWhenChange_andShowsTheNewUnit() {
        Result result = VacancyPayValueCarry.move(v1(), v2(paidWhen(SHIFT_PAY, PayEvent.NIGHT_SHIFT)),
                current(row(SHIFT_PAY, "35.0000")));

        assertThat(result.picks()).isEmpty();
        assertThat(result.changes()).containsExactly(
                unitChange(SHIFT_PAY, "Shift Pay", "(₹ per shift)", PER_NIGHT_SHIFT, "35.0000", "20"));
    }

    @Test
    void move_aChoiceTheNewVersionFixes_takesTheFixedValue() {
        Result result = VacancyPayValueCarry.move(v1(), v2(valueAndLimits(BONUS, "10", "10", "10")),
                current(row(BONUS, "12.5000")));

        assertThat(result.picks()).isEmpty();
        assertThat(result.changes()).containsExactly(change(BONUS, "Bonus", PERCENT, "12.5000", "10", NOW_FIXED));
    }

    @Test
    void move_overtimeWhoseValueIsNowFixed_stillKeepsItsRealStartsAfterHours() {
        Result result = VacancyPayValueCarry.move(v1(), v2(valueAndLimits(OVERTIME, "2", "2", "2")),
                current(overtimeRow("2.5000", 3)));

        assertThat(result.picks()).containsExactly(new VacancyPayValue(OVERTIME, dec("2"), 3));
        assertThat(result.changes()).containsExactly(overtimeChange("2.5000", "2", 3, 3, NOW_FIXED));
    }

    @Test
    void move_aFixedValueThatChanges_isFixedValueChanged() {
        Result result = VacancyPayValueCarry.move(v1(), v2(valueAndLimits(EL, "6", "6", "6")), defaults());

        assertThat(result.picks()).isEmpty();
        assertThat(result.changes()).containsExactly(
                change(EL, "Earned Leave", PERCENT, "5.0000", "6", FIXED_VALUE_CHANGED));
    }

    @Test
    void move_aComponentNewInTheVersion_takesItsDefault_withoutAPick() {
        PayStructureSpec from = v1().withComponent(v1Component(OVERTIME).withActive(false));
        ComponentSpec meal = component(MEAL, ComponentKind.OTHER_BENEFIT, "Meal Benefit", 3,
                CalculationMethod.FLAT_AMOUNT, "15", "0", "30", null, null);
        List<Current> withoutOvertime = defaults().stream().filter(r -> !r.componentId().equals(OVERTIME)).toList();

        Result result = VacancyPayValueCarry.move(from, v2(meal), withoutOvertime);

        assertThat(result.picks()).isEmpty();
        assertThat(result.changes()).containsExactly(
                new PayValueChange(MEAL, "Meal Benefit", "(₹ per day)", null, dec("15"), null, null, NEW_COMPONENT),
                new PayValueChange(OVERTIME, "Overtime Pay", TIMES, null, dec("2"), null, 1, NEW_COMPONENT));
    }

    @Test
    void move_aComponentTheVersionDrops_isListedAsDropped_withTheOldVersionsNameAndUnit() {
        PayStructureSpec v2 = v1().without(NIGHT).withComponent(v1Component(FESTIVAL).withActive(false));

        Result result = VacancyPayValueCarry.move(v1(), v2, current(row(NIGHT, "50.0000")));

        assertThat(result.picks()).isEmpty();
        assertThat(result.changes()).containsExactly(
                nightChange("50.0000", null, DROPPED),
                new PayValueChange(FESTIVAL, "Festival Pay", TIMES, dec("2.0000"), null, null, null, DROPPED));
        assertThat(result.changes()).allMatch(PayValueChange::lowersPay);
    }

    @Test
    @DisplayName("A backfilled period holds every default: nothing is a real choice, so nothing is picked")
    void move_aBackfilledPeriod_picksNothing_andAMissingRowCountsAsTheOldDefault() {
        PayStructureSpec v2 = v2(valueAndLimits(BONUS, "10", "8.33", "20"), startsAfter(OVERTIME, 2, 0, 4),
                valueAndLimits(NIGHT, "25", "0", "50"));

        Result backfilled = VacancyPayValueCarry.move(v1(), v2, defaults());
        Result noRows = VacancyPayValueCarry.move(v1(), v2, List.of());

        assertThat(backfilled.picks()).isEmpty();
        assertThat(backfilled.changes()).containsExactly(
                change(BONUS, "Bonus", PERCENT, "8.3300", "10", NEW_DEFAULT),
                overtimeChange("2.0000", "2", 1, 2, NEW_DEFAULT),
                nightChange("30.0000", "25", NEW_DEFAULT));
        assertThat(noRows.picks()).isEmpty();
        assertThat(noRows.changes()).extracting(PayValueChange::componentId, PayValueChange::reason)
                .containsExactly(tuple(BONUS, NEW_DEFAULT), tuple(OVERTIME, NEW_DEFAULT), tuple(NIGHT, NEW_DEFAULT));
    }

    @Test
    void move_picksOnlyTheKeptValues_inCalculationOrder() {
        Result result = VacancyPayValueCarry.move(v1(), v2(valueAndLimits(NIGHT, "30", "0", "40")),
                current(row(BONUS, "12.0000"), overtimeRow("2.5000", 1), row(NIGHT, "45.0000")));

        assertThat(result.picks()).containsExactly(
                new VacancyPayValue(BONUS, dec("12.0000"), null),
                new VacancyPayValue(OVERTIME, dec("2.5000"), null));
        assertThat(result.changes()).containsExactly(nightChange("45.0000", "30", OUT_OF_LIMITS));
    }

    @Test
    void move_betweenTwoTypes_isAProgrammingError() {
        PayStructureSpec salary = new PayStructureSpec(PayStructureType.SALARY, v1().components(), Map.of());

        assertThatThrownBy(() -> VacancyPayValueCarry.move(v1(), salary, defaults()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // ---- move: Overtime Pay's "starts after" hours --------------------------------------------------------------

    @Test
    @DisplayName("AW-1: real “starts after” hours are kept on their own, while the value takes the new default")
    void move_realStartsAfterHours_areKeptOnTheirOwn() {
        Result result = VacancyPayValueCarry.move(v1(), v2(valueAndLimits(OVERTIME, "2.5", "1", "3")),
                current(overtimeRow("2.0000", 3)));

        assertThat(result.picks()).containsExactly(new VacancyPayValue(OVERTIME, dec("2.5"), 3));
        assertThat(result.changes()).containsExactly(overtimeChange("2.0000", "2.5", 3, 3, NEW_DEFAULT));
    }

    @Test
    void move_realStartsAfterHoursOutsideTheNewRange_takeTheNewDefault() {
        Result result = VacancyPayValueCarry.move(v1(), v2(startsAfter(OVERTIME, 1, 0, 2)),
                current(overtimeRow("2.0000", 3)));

        assertThat(result.picks()).isEmpty();
        assertThat(result.changes()).containsExactly(overtimeChange("2.0000", "2", 3, 1, OUT_OF_LIMITS));
        assertThat(result.changes().get(0).lowersPay()).as("overtime starts earlier").isFalse();
    }

    @Test
    void move_startsAfterHoursTheNewVersionFixes_takeTheFixedHours() {
        Result result = VacancyPayValueCarry.move(v1(), v2(startsAfter(OVERTIME, 2, 2, 2)),
                current(overtimeRow("2.0000", 3)));

        assertThat(result.picks()).isEmpty();
        assertThat(result.changes()).containsExactly(overtimeChange("2.0000", "2", 3, 2, NOW_FIXED));
    }

    @Test
    void move_startsAfterHoursAtTheOldDefault_takeTheNewDefault() {
        Result result = VacancyPayValueCarry.move(v1(), v2(startsAfter(OVERTIME, 2, 0, 4)), defaults());

        assertThat(result.picks()).isEmpty();
        assertThat(result.changes()).containsExactly(overtimeChange("2.0000", "2", 1, 2, NEW_DEFAULT));
        assertThat(result.changes().get(0).lowersPay()).as("overtime starts later").isTrue();
    }

    // ---- lock break ---------------------------------------------------------------------------------------------

    @Test
    @DisplayName("Lock break: the requested value applies, and the vacancy's earlier real choices stay picks")
    void breakLock_setsTheRequestedValue_andKeepsTheOtherRealChoices() {
        List<Current> current = current(row(BONUS, "12.0000"), overtimeRow("2.0000", 3), row(FESTIVAL, "2.5000"));

        Result result = VacancyPayValueCarry.breakLock(v1(), current, List.of(new Requested(NIGHT, dec("45"), null)));

        assertThat(result.picks()).containsExactly(
                new VacancyPayValue(BONUS, dec("12.0000"), null),
                new VacancyPayValue(OVERTIME, dec("2.0000"), 3),
                new VacancyPayValue(NIGHT, dec("45"), null),
                new VacancyPayValue(FESTIVAL, dec("2.5000"), null));
        assertThat(result.changes()).containsExactly(nightChange("30.0000", "45", BROKEN));
    }

    @Test
    void breakLock_canSetOvertimeStartsAfterHoursAlone() {
        Result result = VacancyPayValueCarry.breakLock(v1(), defaults(), List.of(new Requested(OVERTIME, dec("2"), 3)));

        assertThat(result.picks()).containsExactly(new VacancyPayValue(OVERTIME, dec("2"), 3));
        assertThat(result.changes()).containsExactly(overtimeChange("2.0000", "2", 1, 3, BROKEN));
        assertThat(result.changes().get(0).lowersPay()).as("overtime starts later").isTrue();
    }

    @Test
    void breakLock_aValueWithoutHours_keepsTheCurrentHours() {
        Result result = VacancyPayValueCarry.breakLock(v1(), current(overtimeRow("2.0000", 3)),
                List.of(new Requested(OVERTIME, dec("2.5"), null)));

        assertThat(result.picks()).containsExactly(new VacancyPayValue(OVERTIME, dec("2.5"), 3));
        assertThat(result.changes()).containsExactly(overtimeChange("2.0000", "2.5", 3, 3, BROKEN));
    }

    @Test
    void breakLock_reportsEveryProblemAtOnce_onItsOwnField() {
        UUID unknown = id("unknown");
        List<Requested> request = Arrays.asList(
                null,                                           // 0: an empty row
                new Requested(unknown, dec("1"), null),         // 1: not on the version
                new Requested(FESTIVAL, dec("2.5"), null),      // 2: Festival Pay
                new Requested(EL, dec("6"), null),              // 3: fixed by the Pay Structure
                new Requested(BONUS, dec("12.12345"), null),    // 4: 5 decimals
                new Requested(BONUS, dec("12"), null),          // 5: sent twice
                new Requested(NIGHT, dec("150"), null),         // 6: above the company limit
                new Requested(SHIFT_PAY, dec("25"), 2),         // 7: hours on a component other than Overtime Pay
                new Requested(OVERTIME, dec("2.5"), 5));        // 8: hours outside 0 to 4

        BusinessRuleException e = refused(() -> VacancyPayValueCarry.breakLock(v1(), defaults(), request));

        assertThat(e).hasMessage("The lock break has 9 problems. Fix them and try again.");
        assertThat(e.getFieldErrors()).extracting(ApiError.FieldError::field, ApiError.FieldError::message)
                .containsExactly(
                        tuple("values[0].componentId", "Choose a component."),
                        tuple("values[1].componentId", unknown + " is not on this vacancy's Pay Structure."),
                        tuple("values[2].componentId",
                                "Festival Pay isn't set per vacancy yet: it comes with the festival calendar."),
                        tuple("values[3].componentId",
                                "Earned Leave is fixed by the Pay Structure, so it can't be changed for one vacancy."),
                        tuple("values[4].value", "Bonus can have at most 4 decimals."),
                        tuple("values[5].componentId", "Bonus is sent twice."),
                        tuple("values[6].value", "Night Allowance must be between ₹0 and ₹100. To go outside them,"
                                + " activate a new Pay Structure version and move the vacancy."),
                        tuple("values[7].startsAfterHours", "Only Overtime Pay has “starts after” hours."),
                        tuple("values[8].startsAfterHours", "Overtime must start after 0 to 4 hours."));
    }

    @Test
    void breakLock_aComponentWithNoVacancyValue_isNamed_withWhyItCantBeSet() {
        PayStructureSpec nightOff = v1().withComponent(v1Component(NIGHT).withActive(false));
        List<Requested> request = List.of(
                new Requested(BASIC, dec("40"), null),          // 0: in the Pay Rate Breakup
                new Requested(CANCELLATION, dec("1"), null),    // 1: no value
                new Requested(NIGHT, dec("40"), null));         // 2: switched off in this version

        BusinessRuleException e = refused(() -> VacancyPayValueCarry.breakLock(nightOff, defaults(), request));

        String onlyChoices = " can't be set for one vacancy: only company choices outside the Pay Rate Breakup can"
                + " (see \"breakable\" in the vacancy's pay terms).";
        assertThat(e.getFieldErrors()).extracting(ApiError.FieldError::field, ApiError.FieldError::message)
                .containsExactly(
                        tuple("values[0].componentId", "Basic Pay" + onlyChoices),
                        tuple("values[1].componentId", "Cancellation Compensation" + onlyChoices),
                        tuple("values[2].componentId", "Night Allowance is switched off in this vacancy's Pay"
                                + " Structure version, so it can't be set."));
    }

    @Test
    void breakLock_oneProblem_isTheMessage() {
        BusinessRuleException e = refused(() -> VacancyPayValueCarry.breakLock(v1(), defaults(),
                List.of(new Requested(FESTIVAL, dec("2.5"), null))));

        assertThat(e).hasMessage("Festival Pay isn't set per vacancy yet: it comes with the festival calendar.");
        assertThat(e.getFieldErrors()).containsExactly(new ApiError.FieldError("values[0].componentId",
                "Festival Pay isn't set per vacancy yet: it comes with the festival calendar."));
    }

    @Test
    @DisplayName("A lock break must change something: the current value, with no or the current hours, is refused")
    void breakLock_theCurrentValue_isRefused() {
        for (Requested same : List.of(new Requested(NIGHT, dec("30.0"), null), new Requested(OVERTIME, dec("2"), 1),
                new Requested(OVERTIME, dec("2"), null))) {
            BusinessRuleException e = refused(() -> VacancyPayValueCarry.breakLock(v1(), defaults(), List.of(same)));

            assertThat(e.getFieldErrors()).as("%s", same)
                    .containsExactly(new ApiError.FieldError("values[0].value", "That is the current value."));
        }
    }

    @Test
    void breakLock_aMissingValue_isRefused() {
        BusinessRuleException e = refused(() -> VacancyPayValueCarry.breakLock(v1(), defaults(),
                List.of(new Requested(NIGHT, null, null))));

        assertThat(e.getFieldErrors()).containsExactly(
                new ApiError.FieldError("values[0].value", "Enter a value for Night Allowance."));
    }

    @Test
    void breakLock_overtimeWithAFixedValue_takesOnlyNewHours() {
        PayStructureSpec fixedValue = v2(valueAndLimits(OVERTIME, "2", "2", "2"));

        BusinessRuleException e = refused(() -> VacancyPayValueCarry.breakLock(fixedValue, defaults(),
                List.of(new Requested(OVERTIME, dec("2.5"), 3))));
        Result result = VacancyPayValueCarry.breakLock(fixedValue, defaults(),
                List.of(new Requested(OVERTIME, dec("2"), 3)));

        assertThat(e.getFieldErrors()).containsExactly(
                new ApiError.FieldError("values[0].value", "Overtime Pay is fixed at 2×."));
        assertThat(result.changes()).containsExactly(overtimeChange("2.0000", "2", 1, 3, BROKEN));
    }

    @Test
    void breakLock_fixedStartsAfterHours_areRefused() {
        BusinessRuleException e = refused(() -> VacancyPayValueCarry.breakLock(v2(startsAfter(OVERTIME, 1, 1, 1)),
                defaults(), List.of(new Requested(OVERTIME, dec("2.5"), 2))));

        assertThat(e.getFieldErrors()).containsExactly(new ApiError.FieldError("values[0].startsAfterHours",
                "Overtime starts after 1 h, fixed by the Pay Structure."));
    }

    @Test
    void breakLock_nothingRequested_isRefused() {
        BusinessRuleException e = refused(() -> VacancyPayValueCarry.breakLock(v1(), defaults(), List.of()));

        assertThat(e).hasMessage("Choose at least one value to change.");
        assertThat(e.getFieldErrors()).extracting(ApiError.FieldError::field).containsExactly("values");
    }

    // ---- the shared types ---------------------------------------------------------------------------------------

    @Test
    void lowersPay_aValueDown_aComponentDropped_orOvertimeStartingLater() {
        assertThat(nightChange("30", "25", NEW_DEFAULT).lowersPay()).isTrue();
        assertThat(nightChange("30", "35", NEW_DEFAULT).lowersPay()).isFalse();
        assertThat(nightChange("30.0000", "30", NEW_DEFAULT).lowersPay()).as("the same number").isFalse();
        assertThat(nightChange("30", null, DROPPED).lowersPay()).isTrue();
        assertThat(nightChange("0.0000", null, DROPPED).lowersPay()).as("a dropped 0 lowers nothing").isFalse();
        assertThat(nightChange(null, "30", NEW_COMPONENT).lowersPay()).isFalse();
        assertThat(unitChange(NIGHT, "Night Allowance", PER_NIGHT_SHIFT, PERCENT, "30", "40").lowersPay())
                .as("a unit change, even to a bigger number").isTrue();
        assertThat(overtimeChange("2", "2", 1, 2, BROKEN).lowersPay()).isTrue();
        assertThat(overtimeChange("2", "2", 3, 1, BROKEN).lowersPay()).isFalse();
    }

    @Test
    void lowersPayWarning_namesTheValue_saysADropMayLowerPay_andShowsBothUnitsOfAUnitChange() {
        assertThat(VacancyPayChangePlanner.lowersPayWarning(nightChange("30", "25", NEW_DEFAULT))).isEqualTo(
                "This lowers Night Allowance for the vacancy's current workers: 30 → 25 (₹ per night shift).");
        assertThat(VacancyPayChangePlanner.lowersPayWarning(nightChange("30", null, DROPPED))).isEqualTo(
                "This may lower pay for the vacancy's current workers: Night Allowance is dropped.");
        assertThat(VacancyPayChangePlanner.lowersPayWarning(
                unitChange(NIGHT, "Night Allowance", PER_NIGHT_SHIFT, PERCENT, "30.0000", "30"))).isEqualTo(
                "This may change Night Allowance for the vacancy's current workers: its unit changes, 30 (₹ per night"
                        + " shift) → 30 (%).");
        assertThat(VacancyPayChangePlanner.lowersPayWarning(overtimeChange("2", "2", 1, 2, BROKEN))).isEqualTo(
                "This lowers pay for the vacancy's current workers: Overtime Pay starts after 2 h instead of 1 h.");
    }

    @Test
    void details_missingLists_readAsEmpty_andEveryListIsACopy() {
        List<String> warnings = new ArrayList<>(List.of("Night Allowance starts lower."));
        VacancyPayChangeDetails.Changed changed = new VacancyPayChangeDetails.Changed(id("vacancy"), "VAC-0001",
                id("company"), id("v1"), 1, id("v2"), 2, 3, null, warnings);
        warnings.add("added afterwards");

        assertThat(new VacancyPayChangeDetails(null, null).changed()).isEmpty();
        assertThat(new VacancyPayChangeDetails(null, null).skipped()).isEmpty();
        assertThat(changed.valueChanges()).isEmpty();
        assertThat(changed.warnings()).containsExactly("Night Allowance starts lower.");
    }

    @Test
    @DisplayName("The details JSON reads back equal, scale included, whichever mapper wrote it, without lowersPay")
    void details_readBackEqual_withTheApplicationsMapper_andAPlainOne() {
        VacancyPayChangeDetails details = new VacancyPayChangeDetails(
                List.of(new VacancyPayChangeDetails.Changed(id("vacancy"), "VAC-0001", id("company"), id("v1"), 1,
                        id("v2"), 2, 3, List.of(
                                change(BONUS, "Bonus", PERCENT, "8.3300", "10", NEW_DEFAULT),
                                new PayValueChange(MEAL, "Meal Benefit", "(₹ per day)", null, dec("15"), null, null,
                                        NEW_COMPONENT),
                                unitChange(NIGHT, "Night Allowance", PER_NIGHT_SHIFT, PERCENT, "30.0000", "30"),
                                overtimeChange("2.0000", "2", 1, 2, NEW_DEFAULT)),
                        List.of("Overtime Pay starts after 2 h instead of 1 h."))),
                List.of(new VacancyPayChangeDetails.Skipped(id("other vacancy"), "VAC-0002", id("company"),
                        PayChangeSkipReason.ALREADY_ON_VERSION, "Already on Daily version 2.")));

        for (JsonMapper writer : List.of(APP_JSON, PLAIN_JSON)) {
            String json = writer.writeValueAsString(details);

            assertThat(json).doesNotContain("lowersPay");
            assertThat(APP_JSON.readValue(json, VacancyPayChangeDetails.class)).isEqualTo(details);
            assertThat(PLAIN_JSON.readValue(json, VacancyPayChangeDetails.class)).isEqualTo(details);
        }
    }
}
