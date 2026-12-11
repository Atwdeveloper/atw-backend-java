package in.anytimework.atwbackend.payroll.api.admin.dto;

import in.anytimework.atwbackend.payroll.domain.PayrollSettingKey;
import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.util.UUID;

public record PayrollSettingResponse(
        @Schema(description = "Setting row id.", example = "9f8e7d6c-5b4a-4f3e-8d2c-1b0a9f8e7d6c") UUID id,
        @Schema(description = "Which payroll policy switch this row represents.", example = "GROSS_PAY_CAP_ENFORCEMENT")
        PayrollSettingKey settingKey,
        @Schema(description = "The setting's value.", example = "WARN") String settingValue,
        @Schema(description = "Date this version becomes/became effective.", example = "2026-12-01") LocalDate effectiveFrom,
        @Schema(description = "ACTIVE (currently in force) or INACTIVE (retracted).", example = "ACTIVE") ActiveStatus status
) {
}
