package in.anytimework.atwbackend.payroll.settings.application;

import in.anytimework.atwbackend.payroll.application.lookup.NightShiftWindow;
import in.anytimework.atwbackend.payroll.settings.domain.CancellationWindow;
import in.anytimework.atwbackend.payroll.settings.domain.MonthDays;
import in.anytimework.atwbackend.payroll.settings.domain.MonthDaysMode;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSetting;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
import in.anytimework.atwbackend.payroll.settings.domain.SettingValue;
import in.anytimework.atwbackend.payroll.settings.domain.SettingValue.CancellationWindowsValue;
import in.anytimework.atwbackend.payroll.settings.domain.SettingValue.ChoiceValue;
import in.anytimework.atwbackend.payroll.settings.domain.SettingValue.MonthDaysValue;
import in.anytimework.atwbackend.payroll.settings.domain.SettingValue.NumberValue;
import in.anytimework.atwbackend.payroll.settings.domain.SettingValue.TimeWindowValue;
import in.anytimework.atwbackend.shared.api.ApiError;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * The value codec on its own: every type's checks with the mockup's texts and field paths, the table columns both
 * ways, the API shape, the screen text and value equality. No Spring, no database.
 */
class PayrollSettingValuesTest {

    private final JsonMapper json = new JsonMapper();
    private final PayrollSettingValues values = new PayrollSettingValues(json);

    private PayrollSettingValues.Parsed parse(PayrollSettingKey key, String body) {
        return values.parse(key, body == null ? null : json.readTree(body));
    }

    private static List<String> messages(PayrollSettingValues.Parsed parsed) {
        return parsed.problems().stream().map(ApiError.FieldError::message).toList();
    }

    private static List<CancellationWindow> windows(String... pairs) {
        return java.util.Arrays.stream(pairs).map(p -> {
            String[] parts = p.split(":");
            return new CancellationWindow(parts[0].equals("-") ? null : new BigDecimal(parts[0]), new BigDecimal(parts[1]));
        }).toList();
    }

    // ============================================================================================== numbers

    @Test
    void aNumber_withinItsLimits_isAccepted_andKeptWithoutTrailingZeros() {
        PayrollSettingValues.Parsed parsed = parse(PayrollSettingKey.NORMAL_WORKING_DAY_HOURS, "9.50");

        assertThat(parsed.ok()).isTrue();
        assertThat(((NumberValue) parsed.value()).number()).isEqualTo(new BigDecimal("9.5"));
    }

    @Test
    void aNumber_outsideItsLimits_namesTheLimitsWithTheUnit() {
        assertThat(messages(parse(PayrollSettingKey.NORMAL_WORKING_DAY_HOURS, "25")))
                .containsExactly("Normal working-day hours must be between 1 and 24 hours.");
        assertThat(messages(parse(PayrollSettingKey.GST_PERCENT, "100.01")))
                .containsExactly("GST must be between 0% and 100%.");
        assertThat(messages(parse(PayrollSettingKey.BONUS_BASE_CEILING, "0")))
                .containsExactly("Bonus base ceiling must be above ₹0.");
        assertThat(messages(parse(PayrollSettingKey.CANCELLATION_PIECE_RATE_DAY_WAGE, "-1")))
                .containsExactly("Piece Rate one-day wage (for cancellation) can't be below ₹0.");
    }

    /**
     * Owner, 24 Dec 2026 (step 1i): Billing day ends the Salary release window, so it is limited to the 2nd..7th
     * (the Code on Wages wants monthly wages paid by the 7th) until the lawyer answers; the seeded 5 stays valid.
     */
    @Test
    void theBillingDay_isAWholeDayFromTheSecondToTheSeventh_andSaysWhatItDrives() {
        for (String day : new String[]{"2", "5", "7"}) {
            assertThat(parse(PayrollSettingKey.BILLING_DAY, day).ok()).as(day).isTrue();
        }
        for (String day : new String[]{"1", "8", "28"}) {
            assertThat(messages(parse(PayrollSettingKey.BILLING_DAY, day))).as(day)
                    .containsExactly("Billing day must be between 2 and 7 of the month.");
        }
        assertThat(messages(parse(PayrollSettingKey.BILLING_DAY, "5.5")))
                .containsExactly("Billing day must be a whole number.");
        assertThat(PayrollSettingKey.BILLING_DAY.usedFor()).isEqualTo("On this day of each month (at 01:00) the "
                + "system approves the attendance requests still pending from earlier months and releases last "
                + "month's Salary pay if nobody did. A month can be fully closed from its billing day.");
    }

    @Test
    void aWholeNumberSetting_refusesDecimals() {
        assertThat(messages(parse(PayrollSettingKey.AUTO_EXIT_ABSENCE_DAYS, "2.5")))
                .containsExactly("Auto-exit absence days must be a whole number.");
        assertThat(parse(PayrollSettingKey.AUTO_EXIT_ABSENCE_DAYS, "3.000").ok()).isTrue();
    }

    @Test
    void notANumber_orTooManyDigits_isEnterAValidNumber() {
        for (String body : new String[]{"\"8\"", "null", "true", "{}", "12345678901", "1.23456", "1E+1000"}) {
            assertThat(messages(parse(PayrollSettingKey.NORMAL_WORKING_DAY_HOURS, body))).as(body)
                    .containsExactly(PayrollSettingValues.ENTER_A_VALID_NUMBER);
        }
        assertThat(messages(parse(PayrollSettingKey.NORMAL_WORKING_DAY_HOURS, null)))
                .containsExactly(PayrollSettingValues.ENTER_A_VALID_NUMBER);
    }

    // ============================================================================================== choices

    @Test
    void aChoice_mustBeOneOfItsTokens() {
        assertThat(parse(PayrollSettingKey.GROSS_PAY_CAP_ENFORCEMENT, "\"BLOCK\"").value())
                .isEqualTo(new ChoiceValue("BLOCK"));
        assertThat(messages(parse(PayrollSettingKey.GROSS_PAY_CAP_ENFORCEMENT, "\"block\"")))
                .containsExactly("Pick one of: Warn (WARN), Block (BLOCK).");
        assertThat(messages(parse(PayrollSettingKey.MIN_WAGE_WALL, "1")))
                .containsExactly("Pick one of: On (ON), Off (OFF).");
    }

    // ============================================================================================== month days

    @Test
    void monthDays_isCalendar_orFixedTwentyToThirtyOne() {
        assertThat(parse(PayrollSettingKey.MONTH_DAYS, "{\"mode\":\"CALENDAR\"}").value())
                .isEqualTo(new MonthDaysValue(MonthDays.CALENDAR));
        assertThat(parse(PayrollSettingKey.MONTH_DAYS, "{\"mode\":\"FIXED\",\"days\":26}").value())
                .isEqualTo(new MonthDaysValue(new MonthDays(MonthDaysMode.FIXED, 26)));

        assertThat(parse(PayrollSettingKey.MONTH_DAYS, "{\"mode\":\"FIXED\",\"days\":19}").problems())
                .extracting(ApiError.FieldError::field, ApiError.FieldError::message)
                .containsExactly(tuple("value.days", PayrollSettingValues.N_BETWEEN));
        assertThat(messages(parse(PayrollSettingKey.MONTH_DAYS, "{\"mode\":\"FIXED\",\"days\":26.5}")))
                .containsExactly(PayrollSettingValues.N_BETWEEN);
        assertThat(messages(parse(PayrollSettingKey.MONTH_DAYS, "{\"mode\":\"FIXED\"}")))
                .containsExactly(PayrollSettingValues.N_BETWEEN);
        assertThat(parse(PayrollSettingKey.MONTH_DAYS, "\"CALENDAR\"").problems())
                .extracting(ApiError.FieldError::field, ApiError.FieldError::message)
                .containsExactly(tuple("value.mode", "Pick Calendar (CALENDAR) or Fixed (FIXED)."));
    }

    // ============================================================================================== time window

    @Test
    void theNightWindow_needsTwoDifferentHhMmTimes() {
        assertThat(parse(PayrollSettingKey.NIGHT_SHIFT_WINDOW, "{\"start\":\"21:30\",\"end\":\"05:00\"}").value())
                .isEqualTo(new TimeWindowValue(new NightShiftWindow(LocalTime.of(21, 30), LocalTime.of(5, 0))));

        assertThat(parse(PayrollSettingKey.NIGHT_SHIFT_WINDOW, "{\"start\":\"9:00\",\"end\":\"24:00\"}").problems())
                .extracting(ApiError.FieldError::field).containsExactly("value.start", "value.end");
        assertThat(messages(parse(PayrollSettingKey.NIGHT_SHIFT_WINDOW, "{\"start\":\"22:00\",\"end\":\"22:00\"}")))
                .containsExactly("The start and end can't be the same time.");
    }

    // ============================================================================================== windows

    @Test
    void theSeedWindows_areAccepted_andTheFirstHasNoHours() {
        PayrollSettingValues.Parsed parsed = parse(PayrollSettingKey.CANCELLATION_WINDOWS, """
                [{"withinHours": null, "percent": 0}, {"withinHours": 24, "percent": 25},
                 {"withinHours": 12, "percent": 50}, {"withinHours": 3, "percent": 100}]""");

        assertThat(parsed.ok()).isTrue();
        assertThat(((CancellationWindowsValue) parsed.value()).windows())
                .isEqualTo(windows("-:0", "24:25", "12:50", "3:100"));
        assertThat(parse(PayrollSettingKey.CANCELLATION_WINDOWS, "[{\"percent\":0},{\"withinHours\":5,\"percent\":10}]")
                .ok()).as("withinHours may also be left out on the first").isTrue();
    }

    @Test
    void theWindows_rules_eachWithItsOwnFieldPath() {
        PayrollSettingValues.Parsed parsed = parse(PayrollSettingKey.CANCELLATION_WINDOWS, """
                [{"withinHours": 48, "percent": 10}, {"withinHours": 12, "percent": 50},
                 {"withinHours": 24, "percent": 25}, {"withinHours": 0, "percent": 101}]""");

        assertThat(parsed.problems()).extracting(ApiError.FieldError::field, ApiError.FieldError::message)
                .containsExactly(
                        tuple("value[0].withinHours", "The first window has no hours: it covers no applicant and "
                                + "everything longer than the next window."),
                        tuple("value[3].percent", PayrollSettingValues.EACH_PERCENT),
                        tuple("value[3].withinHours", PayrollSettingValues.EVERY_WINDOW_HOURS),
                        tuple("value[2].withinHours", PayrollSettingValues.HOURS_GO_DOWN),
                        tuple("value[2].percent", PayrollSettingValues.PERCENT_NEVER_DOWN));
    }

    @Test
    void theWindows_needAListOfTwoToTen() {
        assertThat(messages(parse(PayrollSettingKey.CANCELLATION_WINDOWS, "{\"percent\":0}")))
                .containsExactly("Send the windows as a list, the first one without hours.");
        assertThat(messages(parse(PayrollSettingKey.CANCELLATION_WINDOWS, "[{\"percent\":0}]")))
                .containsExactly("Add at least one window after the first.");
        StringBuilder eleven = new StringBuilder("[{\"percent\":0}");
        for (int h = 10; h >= 1; h--) {
            eleven.append(",{\"withinHours\":").append(h).append(",\"percent\":").append(100 - h).append('}');
        }
        assertThat(messages(parse(PayrollSettingKey.CANCELLATION_WINDOWS, eleven.append(']').toString())))
                .containsExactly("Use at most 10 windows.");
    }

    // ============================================================================================== columns

    @Test
    void everyType_roundTripsThroughTheTableColumns() {
        List<SettingValue> samples = List.of(new NumberValue(new BigDecimal("8.33")), new ChoiceValue("INTO_FUND"),
                new MonthDaysValue(MonthDays.CALENDAR), new MonthDaysValue(new MonthDays(MonthDaysMode.FIXED, 26)),
                new TimeWindowValue(new NightShiftWindow(LocalTime.of(22, 0), LocalTime.of(6, 0))),
                new CancellationWindowsValue(windows("-:0", "24:25", "3:100")));
        List<PayrollSettingKey> keys = List.of(PayrollSettingKey.STATUTORY_MIN_BONUS_PERCENT,
                PayrollSettingKey.BONUS_EL_PAYOUT_SALARY, PayrollSettingKey.MONTH_DAYS, PayrollSettingKey.MONTH_DAYS,
                PayrollSettingKey.NIGHT_SHIFT_WINDOW, PayrollSettingKey.CANCELLATION_WINDOWS);

        for (int i = 0; i < samples.size(); i++) {
            SettingValue sample = samples.get(i);
            PayrollSettingValues.Columns columns = values.encode(sample);
            PayrollSetting row = new PayrollSetting(keys.get(i), columns.number(), columns.text(), columns.json(),
                    LocalDate.of(2027, 1, 1), "Round trip");
            assertThat(values.decode(row)).as(keys.get(i).name()).hasValueSatisfying(
                    decoded -> assertThat(PayrollSettingValues.same(decoded, sample)).isTrue());
        }
        assertThat(values.encode(new MonthDaysValue(new MonthDays(MonthDaysMode.FIXED, 26))))
                .isEqualTo(new PayrollSettingValues.Columns(new BigDecimal("26"), "FIXED", null));
    }

    @Test
    void aRowThatDoesNotFitItsType_decodesToEmpty_neverThrows() {
        assertThat(values.decode(new PayrollSetting(PayrollSettingKey.MIN_WAGE_WALL, null, "MAYBE", null,
                LocalDate.of(2027, 1, 1), "Bad"))).isEmpty();
        assertThat(values.decode(new PayrollSetting(PayrollSettingKey.NIGHT_SHIFT_WINDOW, null, null, "{\"start\":1}",
                LocalDate.of(2027, 1, 1), "Bad"))).isEmpty();
        assertThat(values.decode(new PayrollSetting(PayrollSettingKey.NORMAL_WORKING_DAY_HOURS, null, "8", null,
                LocalDate.of(2027, 1, 1), "Bad"))).isEmpty();
    }

    // ============================================================================================== screen and API

    @Test
    void display_printsLikeTheMockup() {
        assertThat(PayrollSettingValues.display(PayrollSettingKey.BONUS_BASE_CEILING, new NumberValue(new BigDecimal("7000"))))
                .isEqualTo("₹7,000");
        assertThat(PayrollSettingValues.display(PayrollSettingKey.NORMAL_WORKING_DAY_HOURS, new NumberValue(new BigDecimal("8"))))
                .isEqualTo("8 hours");
        assertThat(PayrollSettingValues.display(PayrollSettingKey.STATUTORY_MIN_OVERTIME_MULTIPLIER,
                new NumberValue(new BigDecimal("2")))).isEqualTo("2×");
        assertThat(PayrollSettingValues.display(PayrollSettingKey.GROSS_PAY_CAP_ENFORCEMENT, new ChoiceValue("WARN")))
                .isEqualTo("Warn");
        assertThat(PayrollSettingValues.display(PayrollSettingKey.MONTH_DAYS, new MonthDaysValue(MonthDays.CALENDAR)))
                .isEqualTo("Calendar (28–31)");
        assertThat(PayrollSettingValues.display(PayrollSettingKey.MONTH_DAYS,
                new MonthDaysValue(new MonthDays(MonthDaysMode.FIXED, 26)))).isEqualTo("Fixed: 26 days");
        assertThat(PayrollSettingValues.display(PayrollSettingKey.NIGHT_SHIFT_WINDOW,
                new TimeWindowValue(new NightShiftWindow(LocalTime.of(22, 0), LocalTime.of(6, 0))))).isEqualTo("22:00–06:00");
        assertThat(PayrollSettingValues.display(PayrollSettingKey.CANCELLATION_WINDOWS,
                new CancellationWindowsValue(windows("-:0", "24:25", "12:50", "3:100"))))
                .isEqualTo("No applicant or more than 24 h: 0% · within 24 h: 25% · within 12 h: 50% · within 3 h: 100%");
        assertThat(PayrollSettingValues.display(PayrollSettingKey.GST_PERCENT, null)).isEqualTo("—");
    }

    @Test
    void apiValue_hasTheRequestsShape() {
        assertThat(values.apiValue(new NumberValue(new BigDecimal("8.0000")))).isEqualTo(new BigDecimal("8"));
        assertThat(values.apiValue(new MonthDaysValue(MonthDays.CALENDAR)))
                .isEqualTo(new PayrollSettingValues.MonthDaysJson("CALENDAR", null));
        assertThat(values.apiValue(new CancellationWindowsValue(windows("-:0", "24:25.5"))))
                .isEqualTo(List.of(new PayrollSettingValues.CancellationWindowJson(null, BigDecimal.ZERO),
                        new PayrollSettingValues.CancellationWindowJson(new BigDecimal("24"), new BigDecimal("25.5"))));
    }

    @Test
    void same_comparesNumbersByValue() {
        assertThat(PayrollSettingValues.same(new NumberValue(new BigDecimal("8")), new NumberValue(new BigDecimal("8.0000"))))
                .isTrue();
        assertThat(PayrollSettingValues.same(new CancellationWindowsValue(windows("-:0", "24:25")),
                new CancellationWindowsValue(windows("-:0.00", "24.0:25")))).isTrue();
        assertThat(PayrollSettingValues.same(new CancellationWindowsValue(windows("-:0", "24:25")),
                new CancellationWindowsValue(windows("-:0", "24:26")))).isFalse();
        assertThat(PayrollSettingValues.same(null, new ChoiceValue("ON"))).isFalse();
        assertThat(PayrollSettingValues.same(null, null)).isTrue();
    }
}
