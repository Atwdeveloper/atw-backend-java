package in.anytimework.atwbackend.payroll.api.admin.dto;

import in.anytimework.atwbackend.payroll.domain.PayrollRateType;
import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

public record PayrollRateResponse(
        @Schema(description = "Rate row id.", example = "9f8e7d6c-5b4a-4f3e-8d2c-1b0a9f8e7d6c") UUID id,
        @Schema(description = "Which statutory/payroll constant this row represents.", example = "GST_PERCENT")
        PayrollRateType rateType,
        @Schema(description = "The numeric value.", example = "18.0000") BigDecimal rateValue,
        @Schema(description = "Date this version becomes/became effective. Rows are immutable - a correction is "
                + "always a new row with its own effectiveFrom, never an edit of this field.", example = "2026-12-01")
        LocalDate effectiveFrom,
        @Schema(description = "ACTIVE (currently in force) or INACTIVE (retracted, e.g. entered in error).", example = "ACTIVE")
        ActiveStatus status
) {
}
