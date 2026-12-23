package in.anytimework.atwbackend.attendance.api.admin.dto;

import in.anytimework.atwbackend.attendance.application.AttendanceView;
import in.anytimework.atwbackend.attendance.domain.AttendanceStatus;
import in.anytimework.atwbackend.attendance.domain.EntryMethod;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * One row of the daily listing or monthly register grid report - built from {@code
 * attendance.application.AttendanceView}. Named distinctly from {@code AttendanceResponse} (this same
 * package's own full-detail DTO, built for the online-punch side of this module) to avoid any ambiguity between the two.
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
        @Schema(description = "True if checkOutAt is a system-stamped stand-in (the vacancy's scheduled shift-end, or "
                + "the moment the assignment ended when that came earlier) because the worker never actually checked "
                + "out.")
        boolean checkOutPrefilled,
        @Schema(nullable = true) Integer overtimeMinutes,
        boolean bulkEntry,
        @Schema(nullable = true, description = "PIECE_RATE-only: the recorded completed-units count for this day. Null until recorded.")
        BigDecimal unitsCompleted,
        @Schema(description = "Whether this day is already credited to payroll. A credited day's attendance is locked: "
                + "it can't be entered again or have its units recorded, and only its overtime or week-off work can "
                + "still be decided; any other change needs a payroll correction (not available yet).")
        boolean credited,
        @Schema(description = "The day's current decisions, oldest request first; empty when the day needs none.")
        List<AttendanceApprovalResponse> approvals
) {
    public static AttendanceReportRowResponse from(AttendanceView view) {
        return new AttendanceReportRowResponse(view.id(), view.vacancyApplicationId(), view.workerId(), view.workerCode(),
                view.workerName(), view.attendanceDate(), view.status(), view.entryMethod(), view.checkInAt(), view.checkOutAt(),
                view.checkOutPrefilled(), view.overtimeMinutes(), view.bulkEntry(), view.unitsCompleted(),
                view.credited(), AttendanceApprovalResponse.from(view.approvals()));
    }
}
