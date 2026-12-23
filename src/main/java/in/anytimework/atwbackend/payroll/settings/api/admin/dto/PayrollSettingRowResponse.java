package in.anytimework.atwbackend.payroll.settings.api.admin.dto;

import in.anytimework.atwbackend.payroll.settings.application.PayrollSettingRowView;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingStatus;
import in.anytimework.atwbackend.shared.kernel.ActorRef;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Schema(description = "One dated value of a setting.")
public record PayrollSettingRowResponse(
        @Schema(description = "Use it to cancel a future change.") UUID id,
        PayrollSettingKey key,
        @Schema(types = {"number", "string", "object", "array"}, description = """
                The value, shaped by the setting's `type` (the shape a change request sends): NUMBER → a \
                number (`8`); CHOICE → one of the setting's `choices[].value` (`"WARN"`); MONTH_DAYS → \
                `{"mode": "CALENDAR"}` or `{"mode": "FIXED", "days": 26}`; TIME_WINDOW → \
                `{"start": "22:00", "end": "06:00"}`; CANCELLATION_WINDOWS → a list of windows such as \
                `{"withinHours": 24, "percent": 25}`, the first one without `withinHours`. Absent only when \
                the stored row doesn't fit its type (a data bug the server logs).""")
        Object value,
        @Schema(description = "How the screen prints it.", example = "8 hours") String displayValue,
        LocalDate effectiveFrom,
        String reason,
        @Schema(description = "ACTIVE, or CANCELLED for a future change that was cancelled.")
        PayrollSettingStatus status,
        @Schema(description = "Who made the change (\"System\" for starting values).") ActorRef createdBy,
        Instant createdAt) {

    public static PayrollSettingRowResponse from(PayrollSettingRowView view) {
        return view == null ? null : new PayrollSettingRowResponse(view.id(), view.key(), view.value(),
                view.displayValue(), view.effectiveFrom(), view.reason(), view.status(), view.createdBy(),
                view.createdAt());
    }
}
