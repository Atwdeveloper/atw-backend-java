package in.anytimework.atwbackend.payroll.api.admin.dto;

import in.anytimework.atwbackend.payroll.domain.PayrollRateType;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Always creates a new, independent version - there is no request type for editing an existing rate's
 * value (see {@code PayrollRate}'s Javadoc).
 *
 * <p>{@code rateValue} requires strictly {@code > 0}: the {@code payroll_rate} table's own
 * {@code chk_payroll_rate_value_positive} CHECK constraint already rejects {@code 0} at the database, and a
 * value that passes Bean Validation here only to be rejected there would surface as a confusing generic
 * 409 instead of a clean {@code VALIDATION_ERROR} - mirrors {@code CreateMinimumWageRateRequest}'s identical
 * {@code ratePercent} validation for the same reason.</p>
 */
public record CreatePayrollRateRequest(
        @Schema(description = "Which statutory/payroll constant this row represents.", example = "GST_PERCENT")
        @NotNull PayrollRateType rateType,
        @Schema(description = "The numeric value - a percentage, a rupee amount, or a plain count depending "
                + "on rateType. Up to 10 integer and 4 fraction digits.", example = "18.0000")
        @NotNull @DecimalMin(value = "0.0001") @Digits(integer = 10, fraction = 4) BigDecimal rateValue,
        @Schema(description = "Date this version becomes effective. Must not collide with another ACTIVE rate "
                + "for the same rate type on this exact date.", example = "2026-12-01")
        @NotNull LocalDate effectiveFrom
) {
}
