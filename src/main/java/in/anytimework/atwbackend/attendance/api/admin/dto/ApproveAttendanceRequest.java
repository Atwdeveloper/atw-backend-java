package in.anytimework.atwbackend.attendance.api.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Optional changes made while approving a request; send an empty body (or none) to approve it as it stands. Each field
 * belongs to one subject, and a field sent for another subject is refused (400). A correction request (payroll redesign
 * step 2a-2) is always approved as it stands, and only with {@code fingerprint}, the fingerprint of the preview the
 * approver reviewed (plan §18 AS-56, AS-57).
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
        Instant checkOutAt,
        @Schema(nullable = true, pattern = "^[0-9a-f]{64}$", description = "CORRECTION only, required: the fingerprint "
                + "of the preview you reviewed (GET /api/v1/admin/attendance/approvals/{approvalId}/correction-preview). "
                + "When the amounts changed since that preview, the approval is refused with 409 and nothing is "
                + "written: review the correction again.")
        @Pattern(regexp = "^[0-9a-f]{64}$") String fingerprint
) {

    /** No fingerprint: the body of every request but a correction request. */
    public ApproveAttendanceRequest(Integer approvedMinutes, BigDecimal approvedUnits, Instant checkOutAt) {
        this(approvedMinutes, approvedUnits, checkOutAt, null);
    }
}
