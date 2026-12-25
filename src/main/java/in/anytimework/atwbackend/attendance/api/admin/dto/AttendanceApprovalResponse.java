package in.anytimework.atwbackend.attendance.api.admin.dto;

import in.anytimework.atwbackend.attendance.application.AttendanceApprovalView;
import in.anytimework.atwbackend.attendance.domain.ApprovalStatus;
import in.anytimework.atwbackend.attendance.domain.ApprovalSubject;
import in.anytimework.atwbackend.shared.kernel.ActorRef;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Schema(description = "One decision about an attendance day: what was asked, by whom, and how it was decided.")
public record AttendanceApprovalResponse(
        @Schema(description = "The decision's id - the {approvalId} of the approve/reject endpoints.") UUID id,
        UUID attendanceId,
        @Schema(description = "What is being decided: MANUAL_ENTRY, FORGOTTEN_CHECKOUT, LATE_ARRIVAL, NORMAL_DAY, "
                + "OVERTIME, WEEK_OFF_WORK, UNITS or CORRECTION (a correction of a day already credited to payroll).")
        ApprovalSubject subject,
        @Schema(description = "PENDING, APPROVED, SELF_APPROVED (the maker approved it because no other admin could), "
                + "SYSTEM_APPROVED, REJECTED, or CANCELLED (retired before anyone decided it: replaced by a newer request, "
                + "or no longer applying after a manual entry or a rejected one).")
        ApprovalStatus status,
        @Schema(description = "The admin who asked (entered the day or units, or flagged the forgotten "
                + "check-out); null when the worker's own punch or the system asked.")
        ActorRef requestedBy,
        Instant requestedAt,
        @Schema(nullable = true, description = "OVERTIME only: the overtime minutes recorded.") Integer requestedMinutes,
        @Schema(nullable = true, description = "OVERTIME only, once approved: the minutes allowed (may be fewer).")
        Integer approvedMinutes,
        @Schema(nullable = true, description = "UNITS only: the units recorded.") BigDecimal requestedUnits,
        @Schema(nullable = true, description = "UNITS only, once approved: the units allowed (may be fewer).")
        BigDecimal approvedUnits,
        @Schema(nullable = true, description = "MANUAL_ENTRY only: the check-in the entry gave the day.")
        Instant enteredCheckInAt,
        @Schema(nullable = true, description = "MANUAL_ENTRY only: the check-out the entry gave the day, if any.")
        Instant enteredCheckOutAt,
        @Schema(description = "Who decided; \"System\" for a system decision; null while pending or "
                + "once cancelled.")
        ActorRef decidedBy,
        @Schema(nullable = true) Instant decidedAt,
        @Schema(nullable = true, description = "REJECTED only: why.") String rejectReason,
        @Schema(nullable = true, description = "When this request was retired: replaced by a newer request of the same "
                + "subject, or no longer applying (a pending one is then CANCELLED; a decided one keeps its decision). "
                + "Null for a current request.")
        Instant supersededAt,
        @Schema(description = "Pending for 24 hours or more.") boolean overdue
) {
    public static AttendanceApprovalResponse from(AttendanceApprovalView v) {
        return new AttendanceApprovalResponse(v.id(), v.attendanceId(), v.subject(), v.status(), v.requestedBy(),
                v.requestedAt(), v.requestedMinutes(), v.approvedMinutes(), v.requestedUnits(), v.approvedUnits(),
                v.enteredCheckInAt(), v.enteredCheckOutAt(), v.decidedBy(), v.decidedAt(), v.rejectReason(),
                v.supersededAt(), v.overdue());
    }

    public static List<AttendanceApprovalResponse> from(List<AttendanceApprovalView> views) {
        return views.stream().map(AttendanceApprovalResponse::from).toList();
    }
}
