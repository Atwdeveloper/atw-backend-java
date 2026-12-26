package in.anytimework.atwbackend.payroll.settings.api.admin.dto;

import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import tools.jackson.databind.JsonNode;

import java.time.LocalDate;

/**
 * "Schedule a change" and its impact preview. A missing date, reason or value comes back as 422 with the screen's
 * texts (e.g. {@code Pick a future date.}), not as a 400, so the dialog can show it next to the field.
 */
@Schema(description = "A change to one Payroll Setting from a future date.")
public record ScheduleSettingChangeRequest(
        @Schema(description = "The setting.", example = "NORMAL_WORKING_DAY_HOURS")
        @NotNull PayrollSettingKey key,
        @Schema(implementation = Object.class, types = {"number", "string", "object", "array"}, description = """
                The new value, shaped by the setting's `type`: NUMBER → a number (`9`); CHOICE → one of the \
                setting's `choices[].value` (`"BLOCK"`); MONTH_DAYS → `{"mode": "CALENDAR"}` or \
                `{"mode": "FIXED", "days": 26}`; TIME_WINDOW → `{"start": "22:00", "end": "06:00"}`; \
                CANCELLATION_WINDOWS → `[{"withinHours": null, "percent": 0}, {"withinHours": 24, "percent": 25}, \
                ...]` (the first window has no hours).""", example = "9")
        JsonNode value,
        @Schema(description = "From this date (a future date; Month days only from the 1st of a month).",
                example = "2027-01-01")
        LocalDate effectiveFrom,
        @Schema(description = "Why (required to save; the preview doesn't need it). Kept for the audit trail; not sent "
                + "to companies.",
                example = "Factories moved to 9-hour shifts")
        @Size(max = 500) String reason) {
}
