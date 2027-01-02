package in.anytimework.atwbackend.attendance.api.admin.dto;

import in.anytimework.atwbackend.attendance.application.AttendanceApprovalQueueItem;
import in.anytimework.atwbackend.attendance.domain.AttendanceStatus;
import in.anytimework.atwbackend.attendance.domain.EntryMethod;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import in.anytimework.atwbackend.attendance.correction.api.admin.dto.CorrectionRequestResponse;

@Schema(description = "One request in the attendance approvals queue: the decision and the day it is about.")
public record AttendanceApprovalQueueItemResponse(
        AttendanceApprovalResponse approval,
        UUID vacancyApplicationId,
        UUID vacancyId,
        UUID companyId,
        UUID workerId,
        String workerCode,
        String workerName,
        LocalDate attendanceDate,
        @Schema(description = "The day's status now (a rejected manual entry makes the day an absence, or WEEK_OFF "
                + "on one of the assignment's week-off days).")
        AttendanceStatus attendanceStatus,
        EntryMethod entryMethod,
        @Schema(nullable = true) Instant checkInAt,
        @Schema(nullable = true) Instant checkOutAt,
        @Schema(description = "True if checkOutAt was stamped for a forgotten check-out: the shift end, or the moment "
                + "the assignment ended when that came earlier.")
        boolean checkOutPrefilled,
        @Schema(nullable = true, description = "The overtime minutes recorded for the day.") Integer overtimeMinutes,
        @Schema(nullable = true, description = "PIECE_RATE only: the units recorded for the day.") BigDecimal unitsCompleted,
        @Schema(nullable = true, description = "CORRECTION only (left out for every other subject): the correction's "
                + "reason, its corrected and prior facts, the amounts of the preview its maker reviewed, how old the "
                + "day is, and once approved what payroll posted. The day's fields above show the day as it stands "
                + "now.")
        CorrectionRequestResponse correction
) {
    public static AttendanceApprovalQueueItemResponse from(AttendanceApprovalQueueItem i) {
        return new AttendanceApprovalQueueItemResponse(AttendanceApprovalResponse.from(i.approval()),
                i.vacancyApplicationId(), i.vacancyId(), i.companyId(), i.workerId(), i.workerCode(), i.workerName(),
                i.attendanceDate(), i.attendanceStatus(), i.entryMethod(), i.checkInAt(), i.checkOutAt(),
                i.checkOutPrefilled(), i.overtimeMinutes(), i.unitsCompleted(),
                CorrectionRequestResponse.from(i.correction()));
    }
}
