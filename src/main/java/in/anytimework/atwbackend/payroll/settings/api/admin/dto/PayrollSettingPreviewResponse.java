package in.anytimework.atwbackend.payroll.settings.api.admin.dto;

import in.anytimework.atwbackend.payroll.settings.application.PayrollSettingPreviewView;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;

@Schema(description = "The impact preview of a change. Nothing is saved.")
public record PayrollSettingPreviewResponse(
        PayrollSettingKey key,
        LocalDate effectiveFrom,
        @Schema(description = "The value in force on that date before the change; absent when none.", nullable = true)
        Object valueBefore,
        @Schema(example = "8 hours") String displayBefore,
        Object valueAfter,
        @Schema(example = "9 hours") String displayAfter,
        @Schema(description = "The preview in plain words, with a worked example for Month days and Cancellation.")
        String text) {

    public static PayrollSettingPreviewResponse from(PayrollSettingPreviewView view) {
        return new PayrollSettingPreviewResponse(view.key(), view.effectiveFrom(), view.valueBefore(),
                view.displayBefore(), view.valueAfter(), view.displayAfter(), view.text());
    }
}
