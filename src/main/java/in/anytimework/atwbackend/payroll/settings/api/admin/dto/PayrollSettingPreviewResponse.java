package in.anytimework.atwbackend.payroll.settings.api.admin.dto;

import in.anytimework.atwbackend.payroll.changenotice.api.admin.dto.ChangeImpactResponse;
import in.anytimework.atwbackend.payroll.settings.application.PayrollSettingPreviewView;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.util.List;

@Schema(description = "The impact preview of a change. Nothing is saved.")
public record PayrollSettingPreviewResponse(
        PayrollSettingKey key,
        LocalDate effectiveFrom,
        @Schema(types = {"number", "string", "object", "array"}, description = "The value in force on that "
                + "date before the change, in the same shape as `valueAfter`; absent when none.")
        Object valueBefore,
        @Schema(example = "8 hours") String displayBefore,
        @Schema(types = {"number", "string", "object", "array"}, description = """
                The new value, shaped by the setting's `type`: NUMBER → a number (`9`); CHOICE → one of the \
                setting's `choices[].value` (`"BLOCK"`); MONTH_DAYS → `{"mode": "CALENDAR"}` or \
                `{"mode": "FIXED", "days": 26}`; TIME_WINDOW → `{"start": "22:00", "end": "06:00"}`; \
                CANCELLATION_WINDOWS → a list of windows such as `{"withinHours": 24, "percent": 25}`, the \
                first one without `withinHours`.""")
        Object valueAfter,
        @Schema(example = "9 hours") String displayAfter,
        @Schema(description = "The preview in plain words, with a worked example for Month days and Cancellation.")
        String text,
        @Schema(description = "What saving would warn about; never blocks, usually empty. Today: lowering the "
                + "forgotten check-out cut-off or raising the earliest check-in so that published vacancies' overtime "
                + "could no longer be recorded (the same text `warnings` has after saving).")
        List<String> warnings,
        @Schema(description = "Who the change touches: the running vacancies, workers and companies its setting "
                + "reaches (`scope` says which), and whether saving it emails those companies "
                + "(`companiesNotified`: false for a setting that only new Pay Structures, new vacancies or internal "
                + "checks use). No money block for a setting: `text` keeps the worked examples.")
        ChangeImpactResponse impact) {

    public static PayrollSettingPreviewResponse from(PayrollSettingPreviewView view) {
        return new PayrollSettingPreviewResponse(view.key(), view.effectiveFrom(), view.valueBefore(),
                view.displayBefore(), view.valueAfter(), view.displayAfter(), view.text(), view.warnings(),
                ChangeImpactResponse.from(view.impact()));
    }
}
