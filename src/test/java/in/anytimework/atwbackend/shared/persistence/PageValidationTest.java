package in.anytimework.atwbackend.shared.persistence;

import in.anytimework.atwbackend.shared.exception.ValidationException;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A page may start at most {@link Integer#MAX_VALUE} rows in ({@link PageValidation}): one more row is a 400, and an
 * unpaged request always passes.
 */
class PageValidationTest {

    @Test
    void aPageThatStartsAtMostIntegerMaxValueRowsIn_passes() {
        assertThatCode(() -> PageValidation.assertOffsetFits(PageRequest.of(0, 100))).doesNotThrowAnyException();
        assertThatCode(() -> PageValidation.assertOffsetFits(PageRequest.of(21_474_836, 100)))
                .as("2,147,483,600 rows in").doesNotThrowAnyException();
        assertThatCode(() -> PageValidation.assertOffsetFits(PageRequest.of(Integer.MAX_VALUE, 1)))
                .as("exactly 2,147,483,647 rows in").doesNotThrowAnyException();
        assertThatCode(() -> PageValidation.assertOffsetFits(Pageable.unpaged())).doesNotThrowAnyException();
    }

    @Test
    void aPageThatStartsFurtherIn_isA400() {
        for (Pageable tooFar : new Pageable[]{PageRequest.of(21_474_837, 100), PageRequest.of(30_000_000, 100),
                PageRequest.of(Integer.MAX_VALUE, 2)}) {
            assertThatThrownBy(() -> PageValidation.assertOffsetFits(tooFar)).as("%s", tooFar)
                    .isInstanceOfSatisfying(ValidationException.class, e -> {
                        assertThat(e.getStatus().value()).isEqualTo(400);
                        assertThat(e.getCode()).isEqualTo("VALIDATION_ERROR");
                    })
                    .hasMessage("The page number is too large for this page size.");
        }
    }
}
