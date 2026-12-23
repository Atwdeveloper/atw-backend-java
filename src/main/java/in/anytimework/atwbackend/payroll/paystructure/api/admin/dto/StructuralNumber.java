package in.anytimework.atwbackend.payroll.paystructure.api.admin.dto;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import jakarta.validation.ReportAsSingleViolation;
import jakarta.validation.constraints.Digits;

import java.lang.annotation.Documented;
import java.lang.annotation.Retention;
import java.lang.annotation.Target;

import static java.lang.annotation.ElementType.ANNOTATION_TYPE;
import static java.lang.annotation.ElementType.FIELD;
import static java.lang.annotation.ElementType.METHOD;
import static java.lang.annotation.ElementType.PARAMETER;
import static java.lang.annotation.ElementType.TYPE_USE;
import static java.lang.annotation.RetentionPolicy.RUNTIME;

/**
 * A structural size guard for a number in a Pay Structure request: at most 15 digits before the decimal point and
 * 20 after it, else 400 {@code VALIDATION_ERROR} before the service runs.
 *
 * <p><b>Why:</b> JSON allows {@code 1E+10000000} in 11 characters. Rounding such a value to 6 decimals, or writing
 * it out as plain digits, takes seconds and megabytes, so one request could tie up the server (step 1b review A1,
 * A3). The cost is in the size of the number, not in the business rule.</p>
 *
 * <p><b>Not a business limit</b> (design D11): the real limits (at most 4 decimals, 0-100 for "% of Pay Rate",
 * whole "starts after" hours, ...) stay in the rule checker or the Try it service, so they keep their own 422
 * messages. This guard sits far beyond all of them and only refuses numbers no screen can send.</p>
 */
@Documented
@Digits(integer = 15, fraction = 20)
@Constraint(validatedBy = {})
@ReportAsSingleViolation
@Target({METHOD, FIELD, ANNOTATION_TYPE, PARAMETER, TYPE_USE})
@Retention(RUNTIME)
public @interface StructuralNumber {

    String message() default "Must have at most 15 digits before the decimal point and 20 after it.";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}
