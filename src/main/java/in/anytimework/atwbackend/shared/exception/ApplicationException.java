package in.anytimework.atwbackend.shared.exception;

import in.anytimework.atwbackend.shared.api.ApiError;
import org.springframework.http.HttpStatus;

import java.util.List;

/**
 * Base type for all expected, business-level failures.
 *
 * <p>Carries the HTTP status and a stable error code so {@link GlobalExceptionHandler}
 * can translate any subclass into a consistent {@code ApiResponse} without special-casing each one.</p>
 *
 * <p>Optionally carries a list of field-level problems, returned as the response's {@code fieldErrors} - for a
 * rule checker that must report every problem at once (e.g. the payroll Statutory and Pay Structure screens),
 * not just the first one. {@code null} (the default) keeps the response exactly as before.</p>
 */
public abstract class ApplicationException extends RuntimeException {

    private final transient HttpStatus status;
    private final String code;
    private final transient List<ApiError.FieldError> fieldErrors;

    protected ApplicationException(HttpStatus status, String code, String message) {
        this(status, code, message, null);
    }

    protected ApplicationException(HttpStatus status, String code, String message, List<ApiError.FieldError> fieldErrors) {
        super(message);
        this.status = status;
        this.code = code;
        this.fieldErrors = fieldErrors == null ? null : List.copyOf(fieldErrors);
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getCode() {
        return code;
    }

    /** The field-level problems, or {@code null} when this failure has none. */
    public List<ApiError.FieldError> getFieldErrors() {
        return fieldErrors;
    }
}
