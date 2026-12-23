package in.anytimework.atwbackend.shared.exception;

import in.anytimework.atwbackend.shared.api.ApiError;
import in.anytimework.atwbackend.shared.api.ApiResponse;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The response shape of a business exception that carries several problems (added for the payroll Statutory
 * screen): 422 with one {@code fieldErrors} entry per problem. Without problems the shape is unchanged.
 */
class GlobalExceptionHandlerFieldErrorsTest {

    private final GlobalExceptionHandler handler =
            new GlobalExceptionHandler(Clock.fixed(Instant.parse("2026-12-19T10:00:00Z"), ZoneOffset.UTC));

    @Test
    void aBusinessRuleWithProblems_returns422_withOneFieldErrorPerProblem() {
        BusinessRuleException ex = new BusinessRuleException("The change has 2 problems. Fix them and try again.", List.of(
                new ApiError.FieldError("rows[2].ratePercent", "The rate must be between 0% and 100%."),
                new ApiError.FieldError(null, "A problem with the request as a whole.")));

        ResponseEntity<ApiResponse<Void>> response = handler.handleApplication(ex);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
        ApiError error = response.getBody().error();
        assertThat(error.code()).isEqualTo("BUSINESS_RULE_VIOLATION");
        assertThat(error.message()).isEqualTo("The change has 2 problems. Fix them and try again.");
        assertThat(error.fieldErrors()).containsExactly(
                new ApiError.FieldError("rows[2].ratePercent", "The rate must be between 0% and 100%."),
                new ApiError.FieldError(null, "A problem with the request as a whole."));
    }

    @Test
    void aBusinessRuleWithoutProblems_keepsTheOldShape() {
        ResponseEntity<ApiResponse<Void>> response = handler.handleApplication(new BusinessRuleException("Not allowed."));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(response.getBody().error().fieldErrors()).isNull();
    }

    @Test
    void otherApplicationExceptions_areUnchanged() {
        ResponseEntity<ApiResponse<Void>> response = handler.handleApplication(new ResourceNotFoundException("Gone"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(response.getBody().error().fieldErrors()).isNull();
    }
}
