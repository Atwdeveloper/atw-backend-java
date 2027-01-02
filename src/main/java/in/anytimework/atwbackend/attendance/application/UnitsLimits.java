package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.shared.exception.ValidationException;

import java.math.BigDecimal;

/**
 * The limits of a units figure (a PIECE_RATE day's completed units, and the units an approver allows): their columns are
 * {@code NUMERIC(10, 2)}, so at most 8 digits before the decimal point and 2 after it. Counted the way the requests'
 * {@code @Digits(integer = 8, fraction = 2)} counts them - a trailing zero is a decimal too, so {@code 12.340} is
 * refused - so the service refuses exactly what the API refuses, also for callers that don't come through HTTP (plan
 * §18 AO-20). Without this check the database would round a third decimal away.
 */
public final class UnitsLimits {

    private UnitsLimits() {
    }

    /** Throws a {@link ValidationException} naming {@code field} when {@code units} doesn't fit its column. */
    public static void require(BigDecimal units, String field) {
        if (units.scale() > 2 || units.precision() - units.scale() > 8) {
            throw new ValidationException(field + " can have at most 8 digits before the decimal point and 2 after it.");
        }
    }
}
