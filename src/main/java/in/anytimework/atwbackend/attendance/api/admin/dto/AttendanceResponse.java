package in.anytimework.atwbackend.attendance.api.admin.dto;

import in.anytimework.atwbackend.attendance.domain.AttendanceStatus;
import in.anytimework.atwbackend.attendance.domain.EntryMethod;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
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
        @Schema(description = "True if checkOutAt was stamped for a forgotten check-out (the worker never checked "
                + "out): the shift end, or the moment the assignment ended when that came earlier.")
        boolean checkOutPrefilled,
        @Schema(description = "Minutes worked past scheduled shift-end, once the vacancy's overtime threshold is actually met - null otherwise.")
        Integer overtimeMinutes,
        UUID recordedByAdminId,
        @Schema(description = "The day's current decisions (late arrival, normal day, week-off work, overtime, forgotten "
                + "check-out, manual entry, units), oldest request first; empty when the day needs none.")
        List<AttendanceApprovalResponse> approvals,
        Instant createdAt
) {
}
