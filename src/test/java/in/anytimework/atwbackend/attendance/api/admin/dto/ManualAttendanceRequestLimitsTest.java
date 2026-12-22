package in.anytimework.atwbackend.attendance.api.admin.dto;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pure Bean Validation test (no Spring context) for two manual-entry request limits of payroll redesign step 1h-2: a
 * bulk manual entry takes at most 200 assignments ({@code @Size(max = 200)}, no null id), and a piece-rate day's units
 * have at most 8 digits before the decimal point and 2 after it ({@code @Digits(integer = 8, fraction = 2)}; the
 * column is {@code NUMERIC(10,2)}). The service checks both again for callers that skip the request (plan §18 AO-20).
 * Violations are compared by property and constraint, not by their (locale-dependent) default messages.
 */
class ManualAttendanceRequestLimitsTest {

    private static ValidatorFactory factory;
    private static Validator validator;

    @BeforeAll
    static void setUp() {
        factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
    }

    @AfterAll
    static void tearDown() {
        factory.close();
    }

    private static BulkRecordManualAttendanceRequest bulk(List<UUID> vacancyApplicationIds) {
        return new BulkRecordManualAttendanceRequest(vacancyApplicationIds, LocalDate.of(2026, 12, 1),
                Instant.parse("2026-12-01T03:30:00Z"), Instant.parse("2026-12-01T12:30:00Z"));
    }

    private static List<UUID> ids(int count) {
        return Stream.generate(UUID::randomUUID).limit(count).toList();
    }

    private static RecordUnitsCompletedRequest units(String unitsCompleted) {
        return new RecordUnitsCompletedRequest(new BigDecimal(unitsCompleted));
    }

    /** Each violation as its property path and constraint, e.g. {@code vacancyApplicationIds Size}. */
    private static <T> Set<String> violations(T request) {
        return validator.validate(request).stream()
                .map(v -> v.getPropertyPath() + " "
                        + v.getConstraintDescriptor().getAnnotation().annotationType().getSimpleName())
                .collect(Collectors.toSet());
    }

    @Test
    void bulk_with200Assignments_isValid() {
        assertThat(violations(bulk(ids(200)))).isEmpty();
    }

    @Test
    void bulk_with201Assignments_isRefused_onTheIdList() {
        assertThat(violations(bulk(ids(201)))).containsExactly("vacancyApplicationIds Size");
    }

    @Test
    void bulk_withANullId_isRefused_onThatElement() {
        assertThat(violations(bulk(Arrays.asList(UUID.randomUUID(), null))))
                .singleElement().asString().startsWith("vacancyApplicationIds[1]").endsWith(" NotNull");
    }

    @Test
    void units_withAtMost8DigitsAndTwoDecimals_areValid() {
        assertThat(violations(units("12.34"))).isEmpty();
        assertThat(violations(units("0"))).isEmpty();
        assertThat(violations(units("99999999.99"))).as("the largest allowed").isEmpty();
    }

    @Test
    void units_withThreeDecimals_orNineDigitsBeforeThePoint_areRefused() {
        assertThat(violations(units("12.345"))).containsExactly("unitsCompleted Digits");
        assertThat(violations(units("123456789"))).containsExactly("unitsCompleted Digits");
        // A trailing zero counts as a decimal, as ManualAttendanceService.recordUnitsCompleted counts it too.
        assertThat(violations(units("12.340"))).containsExactly("unitsCompleted Digits");
    }
}
