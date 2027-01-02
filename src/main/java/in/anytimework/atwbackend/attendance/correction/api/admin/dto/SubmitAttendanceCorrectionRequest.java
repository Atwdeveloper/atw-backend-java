package in.anytimework.atwbackend.attendance.correction.api.admin.dto;

import in.anytimework.atwbackend.attendance.correction.application.CorrectionCommand;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * A correction request to submit (payroll redesign step 2a-2, plan §18 AS-44, AS-56): the same facts as the preview,
 * plus the {@code fingerprint} of the preview the maker reviewed. The submit works the preview out again and refuses
 * with 409 when the amounts changed since.
 */
public record SubmitAttendanceCorrectionRequest(
        @Schema(nullable = true, description = "As in the preview: the corrected check-in (required for a worked day).",
                example = "2026-12-01T03:30:00Z")
        Instant checkInAt,
        @Schema(nullable = true, description = "As in the preview: the corrected check-out (required for a worked "
                + "day).", example = "2026-12-01T12:30:00Z")
        Instant checkOutAt,
        @Schema(nullable = true, description = "As in the preview: PIECE_RATE only, the corrected units (left out: the "
                + "day's approved units are kept).", example = "44")
        @PositiveOrZero @Digits(integer = 8, fraction = 2) BigDecimal unitsCompleted,
        @Schema(nullable = true, description = "As in the preview: Manual overtime mode only, the approved overtime "
                + "minutes (left out means 0); leave it out in Auto mode.", example = "60")
        @PositiveOrZero Integer overtimeMinutes,
        @Schema(nullable = true, description = "As in the preview: true when the day was not worked. Default false.")
        Boolean absent,
        @Schema(description = "Why the day is corrected: 1 to 500 characters.",
                example = "The worker stayed until 18:00 to finish the order.")
        @NotBlank @Size(max = 500) String reason,
        @Schema(pattern = "^[0-9a-f]{64}$", description = "The fingerprint of the preview you reviewed (the preview's "
                + "`fingerprint`). When the amounts changed since, the submit is refused with 409: preview again.")
        @NotNull @Pattern(regexp = "^[0-9a-f]{64}$") String fingerprint
) {

    /** The command the service takes ({@code absent} left out means false); the fingerprint is passed apart. */
    public CorrectionCommand toCommand() {
        return new CorrectionCommand(checkInAt, checkOutAt, unitsCompleted, overtimeMinutes, Boolean.TRUE.equals(absent),
                reason);
    }
}
