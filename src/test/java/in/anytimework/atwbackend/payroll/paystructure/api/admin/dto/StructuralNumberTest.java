package in.anytimework.atwbackend.payroll.paystructure.api.admin.dto;

import in.anytimework.atwbackend.payroll.paystructure.domain.CalculationMethod;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/**
 * Pure Bean Validation test (no Spring context) for {@link StructuralNumber} (step 1b review A1, A3): a number no
 * screen can send ({@code 1E+10000000}, {@code 1E-10000000}) is refused cheaply, before the engine or the rule
 * checker spends seconds rounding it. Business limits are NOT checked here: 5 decimals or 1.5 hours still reach the
 * service and get their own 422 message (design D11).
 */
class StructuralNumberTest {

    private static final BigDecimal HUGE = new BigDecimal("1E+10000000");
    private static final BigDecimal TINY = new BigDecimal("1E-10000000");
    private static final String MESSAGE = "Must have at most 15 digits before the decimal point and 20 after it.";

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

    private static TryPayStructureRequest tryIt(BigDecimal payRate, BigDecimal hours, BigDecimal pf,
                                                Map<UUID, BigDecimal> companyValues) {
        return new TryPayStructureRequest(payRate, null, new BigDecimal("283"), hours, 30, null, 30, true, false, pf,
                companyValues, new BigDecimal("8"), null);
    }

    private static ValidatePayComponentRequest validate(BigDecimal value, BigDecimal companyMin,
                                                        PayComponentRequest.StartsAfterHours startsAfter) {
        return new ValidatePayComponentRequest(null, null, null, "Shift Allowance", null,
                CalculationMethod.PCT_OF_PAY_RATE, value, null, companyMin, null, null, null, null, null, null,
                startsAfter);
    }

    private static <T> Set<String> badPaths(T request) {
        Set<ConstraintViolation<T>> violations = assertTimeoutPreemptively(Duration.ofSeconds(5),
                () -> validator.validate(request), "the guard itself must be cheap");
        violations.forEach(v -> assertThat(v.getMessage()).isEqualTo(MESSAGE));
        return violations.stream().map(v -> v.getPropertyPath().toString())
                .collect(java.util.stream.Collectors.toSet());
    }

    @Test
    void tryIt_realisticNumbers_andBusinessRangeMistakes_pass_toTheService() {
        assertThat(badPaths(tryIt(new BigDecimal("1000"), new BigDecimal("8"), BigDecimal.ZERO, null))).isEmpty();
        // 5 decimals, a negative rate, 25 hours: the service's own 422s, not this guard.
        assertThat(badPaths(tryIt(new BigDecimal("-1000.12345"), new BigDecimal("25"), new BigDecimal("0.00001"),
                Map.of(UUID.randomUUID(), new BigDecimal("12.34567"))))).isEmpty();
        assertThat(badPaths(tryIt(new BigDecimal("999999999999999.99999999999999999999"), new BigDecimal("8"),
                null, null))).as("the largest allowed").isEmpty();
    }

    @Test
    void tryIt_aHugeOrTinyNumber_isRefused_onItsField() {
        UUID allowance = UUID.randomUUID();
        Set<String> paths = badPaths(tryIt(HUGE, TINY, HUGE, Map.of(allowance, HUGE)));

        assertThat(paths).contains("payRate", "hours", "employeePfAlreadyThisMonth")
                .anyMatch(p -> p.startsWith("companyValues[")).hasSize(4);
        assertThat(badPaths(tryIt(new BigDecimal("1000000000000000"), new BigDecimal("8"), null, null)))
                .as("16 digits before the point").containsExactly("payRate");
        assertThat(badPaths(tryIt(new BigDecimal("1000"), new BigDecimal("0.000000000000000000001"), null, null)))
                .as("21 decimals").containsExactly("hours");
    }

    @Test
    void componentForm_aHugeValueLimitOrStartsAfterHour_isRefused_onItsField() {
        assertThat(badPaths(validate(HUGE, TINY, new PayComponentRequest.StartsAfterHours(HUGE, BigDecimal.ZERO,
                new BigDecimal("4"))))).containsExactlyInAnyOrder("value", "companyMin",
                "startsAfterHours.defaultHours");
    }

    @Test
    void componentForm_businessMistakes_pass_toTheRuleChecker() {
        // 5 decimals, 101%, 1.5 hours: the rule checker's 422 messages (design D11), not this guard.
        assertThat(badPaths(validate(new BigDecimal("101.12345"), new BigDecimal("-1"),
                new PayComponentRequest.StartsAfterHours(new BigDecimal("1.5"), BigDecimal.ZERO,
                        new BigDecimal("4"))))).isEmpty();
        assertThat(badPaths(validate(null, null, null))).isEmpty();
    }
}
