package in.anytimework.atwbackend.attendance.api.admin.dto;

import in.anytimework.atwbackend.attendance.application.AttendanceDetailView;
import in.anytimework.atwbackend.shared.kernel.ActorRef;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/**
 * Full detail of one attendance day: the result of a manual-entry/forgotten-checkout/units action, and of
 * {@code GET /{attendanceId}/history} - richer than {@link AttendanceReportRowResponse} (see that record's own Javadoc on
 * the list-vs-detail split).
 */
@Schema(description = "Full detail of one attendance row: returned by a manual-entry/forgotten-checkout/units action "
        + "and by GET /api/v1/admin/attendance/{attendanceId}/history.")
public record ManualAttendanceResponse(
        AttendanceReportRowResponse row,
        @Schema(nullable = true, description = "The admin who entered the day by hand; null for an online punch or a "
                + "system-recorded absence.")
        ActorRef recordedBy,
        @Schema(description = "Every decision ever made on the day, replaced ones included, oldest request first. The "
                + "current ones are also in row.approvals.")
        List<AttendanceApprovalResponse> approvalHistory,
        List<AttendanceAdjustmentResponse> adjustments
) {
    public static ManualAttendanceResponse from(AttendanceDetailView view) {
        return new ManualAttendanceResponse(AttendanceReportRowResponse.from(view.row()), view.recordedBy(),
                AttendanceApprovalResponse.from(view.approvalHistory()),
                view.adjustments().stream().map(AttendanceAdjustmentResponse::from).toList());
    }
}
