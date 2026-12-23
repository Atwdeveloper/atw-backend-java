package in.anytimework.atwbackend.attendance.api.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Optional changes made while approving a request; send an empty body (or none) to approve it as it stands. Each field
 * belongs to one subject, and a field sent for another subject is refused (400).
 */
public record ApproveAttendanceRequest(
        @Schema(nullable = true, description = "OVERTIME only: the minutes allowed, from 1 to the minutes recorded "
                + "(default: all of them). Reject the overtime to pay none.")
        @Positive Integer approvedMinutes,
        @Schema(nullable = true, description = "UNITS only: the units allowed, from 0 to the units recorded (default: all "
                + "of them); at most 2 decimals, a trailing zero counting as one (send 38.5, not 38.500).")
        @PositiveOrZero @Digits(integer = 8, fraction = 2) BigDecimal approvedUnits,
        @Schema(nullable = true, description = "FORGOTTEN_CHECKOUT only: the real check-out time when known - between the "
                + "check-in and the time filled in when the day was flagged (default: that time). That time is the "
                + "shift end, or the moment the assignment ended when that came earlier (an extension clash keeps the "
                + "shift end). The change is logged.")
        Instant checkOutAt
) {
}
