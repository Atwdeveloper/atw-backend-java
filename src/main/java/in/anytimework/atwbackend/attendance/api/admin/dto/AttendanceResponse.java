package in.anytimework.atwbackend.attendance.api.admin.dto;

import in.anytimework.atwbackend.attendance.domain.ApprovalReason;
import in.anytimework.atwbackend.attendance.domain.ApprovalStatus;
import in.anytimework.atwbackend.attendance.domain.AttendanceStatus;
import in.anytimework.atwbackend.attendance.domain.EntryMethod;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Schema(description = "One calendar day's attendance fact for one worker assignment.")
public record AttendanceResponse(
        UUID id,
        UUID vacancyApplicationId,
        LocalDate attendanceDate,
        AttendanceStatus status,
        EntryMethod entryMethod,
        Instant checkInAt,
        Double checkInLatitude,
        Double checkInLongitude,
        boolean checkInMockLocation,
        String checkInDeviceId,
        Boolean checkInFaceVerified,
        Double checkInFaceScore,
        Instant checkOutAt,
        Double checkOutLatitude,
        Double checkOutLongitude,
        boolean checkOutMockLocation,
        String checkOutDeviceId,
        Boolean checkOutFaceVerified,
        Double checkOutFaceScore,
        @Schema(description = "Minutes worked past scheduled shift-end, once the vacancy's overtime threshold is actually met - null otherwise.")
        Integer overtimeMinutes,
        ApprovalStatus approvalStatus,
        ApprovalReason approvalReason,
        UUID approvedByAdminId,
        Instant approvedAt,
        UUID recordedByAdminId,
        Instant createdAt
) {
}
