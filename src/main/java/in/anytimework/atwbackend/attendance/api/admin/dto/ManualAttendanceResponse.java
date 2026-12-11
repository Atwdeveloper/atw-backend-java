package in.anytimework.atwbackend.attendance.api.admin.dto;

import in.anytimework.atwbackend.attendance.application.AttendanceDetailView;
import in.anytimework.atwbackend.shared.kernel.ActorRef;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/** Full result of a manual-entry/bulk-entry/forgotten-checkout/approve action - richer than {@link AttendanceReportRowResponse} (see that record's own Javadoc on the list-vs-detail split). */
@Schema(description = "Full detail of one attendance row after a manual-entry/forgotten-checkout/approve action.")
public record ManualAttendanceResponse(
        AttendanceReportRowResponse row,
        @Schema(nullable = true) ActorRef recordedBy,
        @Schema(nullable = true, description = "Null until this row is approved.") ActorRef approvedBy,
        List<AttendanceAdjustmentResponse> adjustments
) {
    public static ManualAttendanceResponse from(AttendanceDetailView view) {
        return new ManualAttendanceResponse(AttendanceReportRowResponse.from(view.row()), view.recordedBy(), view.approvedBy(),
                view.adjustments().stream().map(AttendanceAdjustmentResponse::from).toList());
    }
}
