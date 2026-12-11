package in.anytimework.atwbackend.payroll.api.admin.dto;

import in.anytimework.atwbackend.payroll.domain.PayrollSettingKey;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

/**
 * Always creates a new, independent version - there is no request type for editing an existing setting's
 * value (see {@code PayrollSetting}'s Javadoc).
 *
 * <p>{@code settingValue} is deliberately only {@code @NotBlank}/{@code @Size} here, NOT validated against
 * a fixed set of tokens (e.g. "WARN or BLOCK") - the database's {@code chk_payroll_setting_value} CHECK
 * constraint is the single source of truth for which values are allowed per {@code settingKey}, so a
 * future key's own allowed values never require a Java change here. An invalid value surfaces as a 409
 * (this codebase's standard {@code DataIntegrityViolationException} -> CONFLICT mapping), not 400 - see
 * {@code PayrollSettingService}'s own Javadoc.</p>
 */
public record CreatePayrollSettingRequest(
        @Schema(description = "Which payroll policy switch this row represents.", example = "GROSS_PAY_CAP_ENFORCEMENT")
        @NotNull PayrollSettingKey settingKey,
        @Schema(description = "The setting's value - a short token whose allowed set depends on settingKey "
                + "(e.g. WARN/BLOCK for GROSS_PAY_CAP_ENFORCEMENT). An unrecognized value for this key is "
                + "rejected with 409 CONFLICT.", example = "WARN")
        @NotBlank @Size(max = 20) String settingValue,
        @Schema(description = "Date this version becomes effective. Must not collide with another ACTIVE "
                + "setting for the same key on this exact date.", example = "2026-12-01")
        @NotNull LocalDate effectiveFrom
) {
}
