package in.anytimework.atwbackend.payroll.credit.application;

import com.fasterxml.jackson.annotation.JsonInclude;
import in.anytimework.atwbackend.payroll.credit.domain.CreditType;
import org.junit.jupiter.api.Test;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link MonthEndAdjustmentSnapshot}, what a month-end adjustment credit was worked out from (payroll redesign step
 * 2b), saved as JSON in the credit's settings snapshot and read back by the credit detail and by the month's later
 * adjustments (which pin the salary of the first one). The JSON keeps every field by its name, the months and dates as
 * ISO text, and every amount exactly, scale included, so a snapshot reads back equal to what was saved, with the
 * application's mapper (which leaves out nulls, {@code spring.jackson.default-property-inclusion=non_null}) or a plain
 * one. Pure Java: no Spring context.
 */
class MonthEndAdjustmentSnapshotTest {

    /** The application's mapper as Spring Boot configures it here: every null value left out. */
    private static final JsonMapper APP_JSON = JsonMapper.builder()
            .changeDefaultPropertyInclusion(inclusion -> inclusion.withValueInclusion(JsonInclude.Include.NON_NULL)
                    .withContentInclusion(JsonInclude.Include.NON_NULL))
            .build();
    private static final JsonMapper PLAIN_JSON = new JsonMapper();
    private static final UUID LATEST_SALARY_DAY_CREDIT = UUID.fromString("7d1c2f04-5b7e-4f7a-9a51-0c9e8b3a2d11");
    private static final UUID FIRST_ADJUSTMENT_CREDIT = UUID.fromString("0b6f3e9a-2c41-4d8e-b7a5-91e2c4d6f803");

    private static LocalDate jan(int day) {
        return LocalDate.of(2027, 1, day);
    }

    /**
     * Plan Example 4's first adjustment, written by the walk: ₹20,000, Fixed 26, all of January employed, absent on 12
     * and 19 January; the 29 Salary day credits paid 18,709.677410.
     */
    private static MonthEndAdjustmentSnapshot example4() {
        return new MonthEndAdjustmentSnapshot(MonthEndAdjustmentSnapshot.KIND, YearMonth.of(2027, 1), "WALK",
                new BigDecimal("20000.000000"), MonthEndAdjustmentSnapshot.LATEST_SALARY_DAY, LATEST_SALARY_DAY_CREDIT,
                31, 26, 26, jan(1), jan(31), 31, List.of(jan(12), jan(19)), List.of(), List.of(),
                new BigDecimal("18709.677410"), new BigDecimal("-248.138958"), false, new BigDecimal("-248.138958"),
                new BigDecimal("0.000000"), new BigDecimal("-248.138958"));
    }

    /**
     * The same month after a correction, with the Month days now Calendar: no N (M is the days in the month), the
     * salary pinned from the first adjustment, one leave day paid as Earned Leave and one day still waiting. The target
     * is 0, so the difference gives back what was posted.
     */
    private static MonthEndAdjustmentSnapshot calendarReversal() {
        return new MonthEndAdjustmentSnapshot(MonthEndAdjustmentSnapshot.KIND, YearMonth.of(2027, 1), "CORRECTION",
                new BigDecimal("20000.000000"), MonthEndAdjustmentSnapshot.FIRST_ADJUSTMENT, FIRST_ADJUSTMENT_CREDIT,
                31, null, 31, jan(1), jan(31), 31, List.of(jan(12), jan(19)), List.of(jan(5)), List.of(jan(28)),
                new BigDecimal("17419.354830"), new BigDecimal("0.000000"), false, new BigDecimal("0.000000"),
                new BigDecimal("-248.138958"), new BigDecimal("248.138958"));
    }

    // ---- the round trip ---------------------------------------------------------------------------------------

    @Test
    void example4_readsBackEqual_withTheApplicationsMapper_everyAmountToItsSixDecimals() {
        MonthEndAdjustmentSnapshot snapshot = example4();

        MonthEndAdjustmentSnapshot back = MonthEndAdjustmentSnapshot.fromJson(APP_JSON, snapshot.toJson(APP_JSON));

        assertThat(back).isEqualTo(snapshot);
        assertThat(back.salary().toPlainString()).isEqualTo("20000.000000");
        assertThat(back.paidSalary().toPlainString()).isEqualTo("18709.677410");
        assertThat(back.postedBefore().toPlainString()).isEqualTo("0.000000");
        assertThat(back.difference().toPlainString()).isEqualTo("-248.138958");
    }

    /** Calendar mode has no N: the application's mapper leaves the key out, and it reads back as none. */
    @Test
    void aCalendarSnapshot_leavesOutItsFixedDays_andReadsBackEqual() {
        String json = calendarReversal().toJson(APP_JSON);

        MonthEndAdjustmentSnapshot back = MonthEndAdjustmentSnapshot.fromJson(APP_JSON, json);

        assertThat(json).doesNotContain("fixedDays");
        assertThat(back).isEqualTo(calendarReversal());
        assertThat(back.fixedDays()).isNull();
        assertThat(back.paidLeaveDates()).containsExactly(jan(5));
        assertThat(back.waitingDates()).containsExactly(jan(28));
    }

    /** A plain mapper writes the null N as null; either mapper reads what the other wrote. */
    @Test
    void aPlainMapper_andTheApplicationsMapper_readWhatEachOtherWrote() {
        for (MonthEndAdjustmentSnapshot snapshot : List.of(example4(), calendarReversal())) {
            assertThat(MonthEndAdjustmentSnapshot.fromJson(PLAIN_JSON, snapshot.toJson(PLAIN_JSON)))
                    .isEqualTo(snapshot);
            assertThat(MonthEndAdjustmentSnapshot.fromJson(PLAIN_JSON, snapshot.toJson(APP_JSON))).isEqualTo(snapshot);
            assertThat(MonthEndAdjustmentSnapshot.fromJson(APP_JSON, snapshot.toJson(PLAIN_JSON))).isEqualTo(snapshot);
        }
        assertThat(calendarReversal().toJson(PLAIN_JSON)).contains("\"fixedDays\":null");
    }

    // ---- the JSON ---------------------------------------------------------------------------------------------

    @Test
    void theJson_keepsEveryFieldByItsName_theDatesAsIsoText_andTheAmountsAsWritten() {
        String json = example4().toJson(APP_JSON);
        @SuppressWarnings("unchecked")
        Map<String, Object> fields = APP_JSON.readValue(json, Map.class);

        assertThat(fields).containsOnlyKeys("kind", "workMonth", "trigger", "salary", "salarySource",
                "salaryCreditId", "daysInMonth", "fixedDays", "absenceDivisor", "firstDay", "lastDay", "employedDays",
                "unpaidAbsenceDates", "paidLeaveDates", "waitingDates", "paidSalary", "formulaAdjustment",
                "floorApplied", "target", "postedBefore", "difference");
        assertThat(fields.get("kind")).isEqualTo("MONTH_END_ADJUSTMENT");
        assertThat(fields.get("workMonth")).isEqualTo("2027-01");
        assertThat(fields.get("trigger")).isEqualTo("WALK");
        assertThat(fields.get("salarySource")).isEqualTo("LATEST_SALARY_DAY");
        assertThat(fields.get("salaryCreditId")).isEqualTo(LATEST_SALARY_DAY_CREDIT.toString());
        assertThat(fields.get("daysInMonth")).isEqualTo(31);
        assertThat(fields.get("fixedDays")).isEqualTo(26);
        assertThat(fields.get("absenceDivisor")).isEqualTo(26);
        assertThat(fields.get("firstDay")).isEqualTo("2027-01-01");
        assertThat(fields.get("lastDay")).isEqualTo("2027-01-31");
        assertThat(fields.get("employedDays")).isEqualTo(31);
        assertThat(fields.get("unpaidAbsenceDates")).isEqualTo(List.of("2027-01-12", "2027-01-19"));
        assertThat(fields.get("paidLeaveDates")).isEqualTo(List.of());
        assertThat(fields.get("waitingDates")).isEqualTo(List.of());
        assertThat(fields.get("floorApplied")).isEqualTo(false);
        assertThat(json).contains("\"salary\":20000.000000", "\"paidSalary\":18709.677410",
                "\"formulaAdjustment\":-248.138958", "\"target\":-248.138958", "\"postedBefore\":0.000000",
                "\"difference\":-248.138958");
    }

    @Test
    void theKindAndTheSalarySources_areTheirOwnNames() {
        assertThat(MonthEndAdjustmentSnapshot.KIND).isEqualTo("MONTH_END_ADJUSTMENT")
                .isEqualTo(CreditType.MONTH_END_ADJUSTMENT.name());
        assertThat(MonthEndAdjustmentSnapshot.LATEST_SALARY_DAY).isEqualTo("LATEST_SALARY_DAY");
        assertThat(MonthEndAdjustmentSnapshot.FIRST_ADJUSTMENT).isEqualTo("FIRST_ADJUSTMENT");
    }

    // ---- the record -------------------------------------------------------------------------------------------

    @Test
    void theDateLists_areCopied_cantBeChanged_andAMissingOneIsEmpty() {
        List<LocalDate> unpaid = new ArrayList<>(List.of(jan(12)));
        MonthEndAdjustmentSnapshot snapshot = new MonthEndAdjustmentSnapshot(MonthEndAdjustmentSnapshot.KIND,
                YearMonth.of(2027, 1), "CHECK", new BigDecimal("20000.000000"),
                MonthEndAdjustmentSnapshot.LATEST_SALARY_DAY, LATEST_SALARY_DAY_CREDIT, 31, 26, 26, jan(1), jan(31),
                31, unpaid, null, null, new BigDecimal("19354.838700"), new BigDecimal("-124.069479"), false,
                new BigDecimal("-124.069479"), new BigDecimal("0.000000"), new BigDecimal("-124.069479"));

        unpaid.add(jan(19));

        assertThat(snapshot.unpaidAbsenceDates()).containsExactly(jan(12));
        assertThat(snapshot.paidLeaveDates()).isEmpty();
        assertThat(snapshot.waitingDates()).isEmpty();
        assertThatThrownBy(() -> snapshot.unpaidAbsenceDates().add(jan(19)))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void aSnapshotThatIsNotOne_isRefused_asAJacksonException() {
        assertThatThrownBy(() -> MonthEndAdjustmentSnapshot.fromJson(APP_JSON, "{\"kind\":"))
                .isInstanceOf(JacksonException.class);
        assertThatThrownBy(() -> MonthEndAdjustmentSnapshot.fromJson(APP_JSON, ""))
                .isInstanceOf(JacksonException.class);
    }
}
