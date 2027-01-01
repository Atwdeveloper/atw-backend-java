package in.anytimework.atwbackend.vacancy.api.admin.dto;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The vacancy save's {@link VacancyPayValueRequest} and the cost preview's
 * {@link in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.VacancyPayValueRequest} take the same values
 * (plan §18 BC-9): the preview follows the save, so more than 4 decimals (or more than 10 digits before the point) is
 * 400 in both, and the preview never quotes a value the save would then refuse. Pure Bean Validation, no Spring.
 */
class VacancyPayValueRequestRulesTest {

    private static final UUID COMPONENT = UUID.randomUUID();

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

    @ParameterizedTest
    @ValueSource(strings = {"2", "1.5", "0.0001", "12.3400", "9999999999.9999", "0"})
    void aValueTheSaveTakes_thePreviewTakesToo(String value) {
        assertThat(savePaths(value)).isEmpty();
        assertThat(previewPaths(value)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"1.12345", "0.00001", "10000000000", "1E+10000000", "1E-10000000"})
    void aValueTheSaveRefuses_thePreviewRefusesOnTheSameField(String value) {
        assertThat(savePaths(value)).containsExactly("value");
        assertThat(previewPaths(value)).containsExactly("value");
    }

    private static Set<String> savePaths(String value) {
        return paths(validator.validate(new VacancyPayValueRequest(COMPONENT, new BigDecimal(value), null)));
    }

    private static Set<String> previewPaths(String value) {
        return paths(validator.validate(
                new in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.VacancyPayValueRequest(COMPONENT,
                        new BigDecimal(value), null)));
    }

    private static <T> Set<String> paths(Set<ConstraintViolation<T>> violations) {
        return violations.stream().map(v -> v.getPropertyPath().toString()).collect(Collectors.toSet());
    }
}
