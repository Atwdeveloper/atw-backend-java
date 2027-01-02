package in.anytimework.atwbackend.attendance.correction.api.admin.dto;

import in.anytimework.atwbackend.attendance.correction.application.CorrectionCommand;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * A correction of a day already credited to payroll, to preview (payroll redesign step 2a-2, plan §18 AS-44, AS-45): a
 * worked day's times, a Piece Rate day's units and, in Manual overtime mode, its overtime minutes; or {@code absent}.
 * The service checks the facts against the day.
 */
public record PreviewAttendanceCorrectionRequest(
        @Schema(nullable = true, description = "The corrected check-in. Required for a worked day; leave it out when "
                + "absent. A face-verified check-in can't change: send it as the app shows it (to the minute) to keep "
                + "it.", example = "2026-12-01T03:30:00Z")
        Instant checkInAt,
        @Schema(nullable = true, description = "The corrected check-out, after the check-in. Required for a worked day; "
                + "leave it out when absent. A face-verified check-out can't change: send it as the app shows it (to "
                + "the minute) to keep it.", example = "2026-12-01T12:30:00Z")
        Instant checkOutAt,
        @Schema(nullable = true, description = "PIECE_RATE only: the corrected units, at most 2 decimals (send 38.5, not "
                + "38.500). Leave it out to keep the day's approved units.", example = "44")
        @PositiveOrZero @Digits(integer = 8, fraction = 2) BigDecimal unitsCompleted,
        @Schema(nullable = true, description = "Manual overtime mode only: the approved overtime minutes of the "
                + "corrected day (left out means 0) - at most the time from the shift end to the check-out, and at "
                + "least the vacancy's \"starts after\" minimum when above 0. In Auto mode leave it out: the times "
                + "decide the overtime.", example = "60")
        @PositiveOrZero Integer overtimeMinutes,
        @Schema(nullable = true, description = "true: the day was not worked. It becomes an absence (excused when leave "
                + "covers it), or an unworked week-off on a week-off date. Send no times, units or minutes with it. "
                + "Default false.")
        Boolean absent,
        @Schema(description = "Why the day is corrected: 1 to 500 characters. The request, the day's history and the "
                + "pay slip keep it.", example = "The worker stayed until 18:00 to finish the order.")
        @NotBlank @Size(max = 500) String reason
) {

    /** The command the service takes ({@code absent} left out means false). */
    public CorrectionCommand toCommand() {
        return new CorrectionCommand(checkInAt, checkOutAt, unitsCompleted, overtimeMinutes, Boolean.TRUE.equals(absent),
                reason);
    }
}
