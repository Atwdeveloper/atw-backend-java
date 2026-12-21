package in.anytimework.atwbackend.payroll.engine;

import in.anytimework.atwbackend.payroll.engine.PayUnits.Unit;
import in.anytimework.atwbackend.payroll.paystructure.domain.CalculationMethod;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayEvent;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import java.math.BigDecimal;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Unit tests (no Spring, no database) for {@link PayUnits}: the mockup's {@code unitOf}, {@code unitWords},
 * {@code fmtu}, {@code eventOf}, {@code perText} (L205, L381-392) and the dialog's unit label (L1184), including the two
 * unit-label self-tests (Other Benefit Flat on Hourly, mockup L2352; new extra on Night shift, L2380).
 */
class PayUnitsTest {

    @ParameterizedTest(name = "{0} → unit {1}, words \"{2}\"")
    @CsvSource(delimiter = '|', value = {
            "PCT_OF_PAY_RATE   | PERCENT | %",
            "PCT_OF_COMPONENTS | PERCENT | %",
            "FLAT_AMOUNT       | RUPEES  | ₹",
            "DAYS_OF_PAY       | DAYS    | days a month",
            "MULTIPLE_OF_RATE  | TIMES   | ×",
    })
    void unitOfAndUnitWords_followTheMockup(CalculationMethod method, Unit unit, String words) {
        assertThat(PayUnits.unitOf(method)).isEqualTo(unit);
        assertThat(PayUnits.unitWords(method)).isEqualTo(words);
    }

    @Test
    void noMethod_hasNoUnit_andNoWords() {
        assertThat(PayUnits.unitOf(null)).isEqualTo(Unit.NONE);
        assertThat(PayUnits.unitWords(null)).isEmpty();
    }

    @Test
    void unitSymbols_areTheMockupsTexts() {
        assertThat(Unit.PERCENT.symbol()).isEqualTo("%");
        assertThat(Unit.RUPEES.symbol()).isEqualTo("₹");
        assertThat(Unit.DAYS.symbol()).isEqualTo("days");
        assertThat(Unit.TIMES.symbol()).isEqualTo("×");
        assertThat(Unit.NONE.symbol()).isEmpty();
    }

    @ParameterizedTest(name = "fmtu({0}, {1}) = {2}")
    @CsvSource(delimiter = '|', value = {
            "30      | RUPEES  | ₹30",
            // fmtv, not inr: no digit grouping and no forced decimals.
            "7000    | RUPEES  | ₹7000",
            "933.35  | RUPEES  | ₹933.35",
            "8.3300  | PERCENT | 8.33%",
            "20      | PERCENT | 20%",
            "2.0000  | TIMES   | 2×",
            "0.5     | TIMES   | 0.5×",
            "1.2500  | DAYS    | 1.25 days",
            "3       | DAYS    | 3 days",
            "16.2525 | NONE    | 16.2525",
            // At most 4 decimals, HALF_UP (PayText.fmtv).
            "16.25255| PERCENT | 16.2526%",
    })
    void fmtu_writesTheValueWithItsUnit(String value, Unit unit, String expected) {
        assertThat(PayUnits.fmtu(new BigDecimal(value), unit)).isEqualTo(expected);
    }

    @ParameterizedTest(name = "fmtu(null, {0}) = —")
    @EnumSource(Unit.class)
    void fmtu_nullValue_isAnEmDash_whateverTheUnit(Unit unit) {
        assertThat(PayUnits.fmtu(null, unit)).isEqualTo("—");
    }

    @Test
    void fmtu_nullUnit_countsAsNoUnit() {
        assertThat(PayUnits.fmtu(new BigDecimal("5"), null)).isEqualTo("5");
    }

    @Test
    void eventOf_otherExtraPay_isItsPaidWhen_orEveryShiftWhenNoneChosen() {
        assertThat(PayUnits.eventOf(ComponentKind.OTHER_EXTRA_PAY, PayEvent.NIGHT_SHIFT)).isEqualTo(PayEvent.NIGHT_SHIFT);
        assertThat(PayUnits.eventOf(ComponentKind.OTHER_EXTRA_PAY, null)).isEqualTo(PayEvent.EVERY_SHIFT);
    }

    @Test
    void eventOf_builtInExtraPay_isItsFixedEvent_andIgnoresAnyPaidWhen() {
        assertThat(PayUnits.eventOf(ComponentKind.OVERTIME_PAY, PayEvent.NIGHT_SHIFT)).isEqualTo(PayEvent.OVERTIME_HOURS);
        assertThat(PayUnits.eventOf(ComponentKind.NIGHT_ALLOWANCE, null)).isEqualTo(PayEvent.NIGHT_SHIFT);
        assertThat(PayUnits.eventOf(ComponentKind.WEEK_OFF_WORK_PAY, null)).isEqualTo(PayEvent.WEEK_OFF_WORKED);
        assertThat(PayUnits.eventOf(ComponentKind.FESTIVAL_PAY, null)).isEqualTo(PayEvent.FESTIVAL_WORKED);
        assertThat(PayUnits.eventOf(ComponentKind.CANCELLATION_COMPENSATION, null)).isEqualTo(PayEvent.LATE_CANCELLATION);
    }

    @ParameterizedTest(name = "eventOf({0}) = null")
    @EnumSource(value = ComponentKind.class, names = {"BASIC_PAY", "BALANCE_OF_PAY_RATE", "ALLOWANCE",
            "STATUTORY_BONUS", "EARNED_LEAVE", "OTHER_BENEFIT"})
    void eventOf_nonExtraPayKinds_isNull_evenWithAPaidWhen(ComponentKind kind) {
        assertThat(PayUnits.eventOf(kind, PayEvent.EVERY_SHIFT)).isNull();
    }

    @Test
    void eventOf_nullKind_isAProgrammingError() {
        assertThatThrownBy(() -> PayUnits.eventOf(null, PayEvent.EVERY_SHIFT)).isInstanceOf(NullPointerException.class);
    }

    @ParameterizedTest(name = "perText({0}, {1}, SALARY) = {2}")
    @CsvSource(delimiter = '|', value = {
            "OVERTIME_PAY              |                 | overtime hour",
            "NIGHT_ALLOWANCE           |                 | night shift",
            "WEEK_OFF_WORK_PAY         |                 | week-off day",
            "FESTIVAL_PAY              |                 | festival day",
            "CANCELLATION_COMPENSATION |                 | cancelled worker-day",
            "OTHER_EXTRA_PAY           |                 | shift",
            "OTHER_EXTRA_PAY           | EVERY_SHIFT     | shift",
            "OTHER_EXTRA_PAY           | NIGHT_SHIFT     | night shift",
            "OTHER_EXTRA_PAY           | WEEK_OFF_WORKED | week-off day",
            "OTHER_EXTRA_PAY           | FESTIVAL_WORKED | festival day",
            // Neither Extra Pay nor an Other Benefit: the mockup's last fallback.
            "BASIC_PAY                 |                 | day",
            "ALLOWANCE                 |                 | day",
            "STATUTORY_BONUS           |                 | day",
            "EARNED_LEAVE              |                 | day",
    })
    void perText_extraPayIsPerItsEvent_otherKindsPerDay(ComponentKind kind, PayEvent paidWhen, String expected) {
        assertThat(PayUnits.perText(kind, paidWhen, PayStructureType.SALARY)).isEqualTo(expected);
    }

    @ParameterizedTest(name = "Other Benefit on {0} is per {1}")
    @CsvSource(delimiter = '|', value = {
            "SALARY     | month",
            "DAILY      | day",
            "HOURLY     | hour",
            "PIECE_RATE | piece",
    })
    void perText_otherBenefit_isPerThePayRatesUnit(PayStructureType type, String expected) {
        assertThat(PayUnits.perText(ComponentKind.OTHER_BENEFIT, null, type)).isEqualTo(expected);
    }

    @Test
    void perText_otherBenefitWithoutAType_fallsBackToDay() {
        assertThat(PayUnits.perText(ComponentKind.OTHER_BENEFIT, null, null)).isEqualTo("day");
    }

    @Test
    void perText_andEventOf_forASpec_matchTheKindForm() {
        ComponentSpec benefit = spec(ComponentKind.OTHER_BENEFIT, null);
        ComponentSpec extraWithoutEvent = spec(ComponentKind.OTHER_EXTRA_PAY, null);
        ComponentSpec nightExtra = spec(ComponentKind.OTHER_EXTRA_PAY, PayEvent.NIGHT_SHIFT);

        assertThat(PayUnits.perText(benefit, PayStructureType.HOURLY)).isEqualTo("hour");
        assertThat(PayUnits.perText(extraWithoutEvent, PayStructureType.HOURLY)).isEqualTo("shift");
        assertThat(PayUnits.perText(nightExtra, PayStructureType.HOURLY)).isEqualTo("night shift");
        assertThat(PayUnits.eventOf(extraWithoutEvent)).isEqualTo(PayEvent.EVERY_SHIFT);
        // The rule checker's view stays null, so it can report the missing "Paid when".
        assertThat(extraWithoutEvent.event()).isNull();
    }

    @Test
    void unitLabel_flatAmount_isRupeesPerTheRightUnit() {
        // Mockup self-test L2352: an Other Benefit on Flat Amount in an Hourly structure.
        assertThat(PayUnits.unitLabel(ComponentKind.OTHER_BENEFIT, null, CalculationMethod.FLAT_AMOUNT,
                PayStructureType.HOURLY)).isEqualTo("(₹ per hour)");
        // Mockup self-test L2380: a new Other Extra Pay on Night shift + Flat Amount.
        assertThat(PayUnits.unitLabel(ComponentKind.OTHER_EXTRA_PAY, PayEvent.NIGHT_SHIFT,
                CalculationMethod.FLAT_AMOUNT, PayStructureType.DAILY)).isEqualTo("(₹ per night shift)");
        // A new Other Extra Pay starts on Every worked shift + Flat Amount (rules §4.3).
        assertThat(PayUnits.unitLabel(ComponentKind.OTHER_EXTRA_PAY, null, CalculationMethod.FLAT_AMOUNT,
                PayStructureType.SALARY)).isEqualTo("(₹ per shift)");
        assertThat(PayUnits.unitLabel(ComponentKind.NIGHT_ALLOWANCE, null, CalculationMethod.FLAT_AMOUNT,
                PayStructureType.SALARY)).isEqualTo("(₹ per night shift)");
    }

    @Test
    void unitLabel_otherMethods_useTheUnitWords_andNoMethodIsEmpty() {
        assertThat(PayUnits.unitLabel(ComponentKind.ALLOWANCE, null, CalculationMethod.PCT_OF_PAY_RATE,
                PayStructureType.SALARY)).isEqualTo("(%)");
        assertThat(PayUnits.unitLabel(ComponentKind.STATUTORY_BONUS, null, CalculationMethod.PCT_OF_COMPONENTS,
                PayStructureType.SALARY)).isEqualTo("(%)");
        assertThat(PayUnits.unitLabel(ComponentKind.EARNED_LEAVE, null, CalculationMethod.DAYS_OF_PAY,
                PayStructureType.SALARY)).isEqualTo("(days a month)");
        assertThat(PayUnits.unitLabel(ComponentKind.OVERTIME_PAY, null, CalculationMethod.MULTIPLE_OF_RATE,
                PayStructureType.DAILY)).isEqualTo("(×)");
        assertThat(PayUnits.unitLabel(ComponentKind.BALANCE_OF_PAY_RATE, null, null, PayStructureType.SALARY))
                .isEmpty();
    }

    private static ComponentSpec spec(ComponentKind kind, PayEvent paidWhen) {
        return new ComponentSpec(UUID.randomUUID(), kind, kind.label(), kind.label(), true, 1,
                CalculationMethod.FLAT_AMOUNT, new BigDecimal("30"), false, new BigDecimal("0"),
                new BigDecimal("100"), false, Set.of(), Set.of(), false, paidWhen, null);
    }
}
