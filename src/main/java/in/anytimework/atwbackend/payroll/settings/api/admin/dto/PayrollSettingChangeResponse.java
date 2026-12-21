package in.anytimework.atwbackend.payroll.settings.api.admin.dto;

import in.anytimework.atwbackend.payroll.settings.application.PayrollSettingChangeResult;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

@Schema(description = "The setting after a change was scheduled or cancelled.")
public record PayrollSettingChangeResponse(
        @Schema(description = "The setting as it now stands (as of today).") PayrollSettingResponse setting,
        @Schema(description = "The toast.",
                example = "Normal working-day hours changes to 9 hours from 01-Jan-2027. Until then the current value stays.")
        String message,
        @Schema(description = "Things to check; they never block.") List<String> warnings) {

    public static PayrollSettingChangeResponse from(PayrollSettingChangeResult result) {
        return new PayrollSettingChangeResponse(PayrollSettingResponse.from(result.setting()), result.message(),
                result.warnings());
    }
}
