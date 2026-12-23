package in.anytimework.atwbackend.shared.exception;

import in.anytimework.atwbackend.shared.api.ApiError;
import org.springframework.http.HttpStatus;

import java.util.List;

/** Thrown when input is syntactically valid but violates a business rule. Maps to HTTP 422. */
public class BusinessRuleException extends ApplicationException {

    public BusinessRuleException(String message) {
        super(HttpStatus.UNPROCESSABLE_CONTENT, "BUSINESS_RULE_VIOLATION", message);
    }

    /**
     * Several rule problems at once, each returned in the response's {@code fieldErrors} as
     * ({@code field}, {@code message}) - {@code field} is a request path such as {@code rows[2].ratePercent},
     * or {@code null} when a problem belongs to the request as a whole.
     */
    public BusinessRuleException(String message, List<ApiError.FieldError> problems) {
        super(HttpStatus.UNPROCESSABLE_CONTENT, "BUSINESS_RULE_VIOLATION", message, problems);
    }
}
