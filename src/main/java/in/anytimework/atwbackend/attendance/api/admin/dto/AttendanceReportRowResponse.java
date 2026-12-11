package in.anytimework.atwbackend.attendance.api.admin.dto;

import in.anytimework.atwbackend.attendance.application.AttendanceView;
import in.anytimework.atwbackend.attendance.domain.ApprovalReason;
import in.anytimework.atwbackend.attendance.domain.ApprovalStatus;
import in.anytimework.atwbackend.attendance.domain.AttendanceStatus;
import in.anytimework.atwbackend.attendance.domain.EntryMethod;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * One row of the daily listing or monthly register grid report - built from {@code
 * attendance.application.AttendanceView}. Named distinctly from {@code AttendanceResponse} (this same
 * package's own full-detail DTO, built for the online-punch/daily-fact side of this module) to avoid any
 * ambiguity between the two - see {@code AttendanceView}'s own Javadoc for the naming history behind this.
 */
@Schema(description = "One row of an attendance report (daily listing or monthly register grid).")
public record AttendanceReportRowResponse(
        UUID id,
        UUID vacancyApplicationId,
        UUID workerId,
        String workerCode,
        String workerName,
        LocalDate attendanceDate,
        AttendanceStatus status,
        EntryMethod entryMethod,
        @Schema(nullable = true) Instant checkInAt,
        @Schema(nullable = true) Instant checkOutAt,
        @Schema(description = "True if checkOutAt is a system-stamped stand-in (the vacancy's scheduled shift-end) because the worker never actually checked out.")
        boolean checkOutPrefilled,
        @Schema(nullable = true) Integer overtimeMinutes,
        ApprovalStatus approvalStatus,
        @Schema(nullable = true) ApprovalReason approvalReason,
        boolean bulkEntry,
        @Schema(nullable = true, description = "PIECE_RATE-only: the recorded completed-units count for this day. Null until recorded.")
        BigDecimal unitsCompleted,
        @Schema(nullable = true, description = "unitsCompleted's own separate approval track. Null until a units figure is first recorded.")
        ApprovalStatus unitsApprovalStatus
) {
    public static AttendanceReportRowResponse from(AttendanceView view) {
        return new AttendanceReportRowResponse(view.id(), view.vacancyApplicationId(), view.workerId(), view.workerCode(),
                view.workerName(), view.attendanceDate(), view.status(), view.entryMethod(), view.checkInAt(), view.checkOutAt(),
                view.checkOutPrefilled(), view.overtimeMinutes(), view.approvalStatus(), view.approvalReason(), view.bulkEntry(),
                view.unitsCompleted(), view.unitsApprovalStatus());
    }
}
