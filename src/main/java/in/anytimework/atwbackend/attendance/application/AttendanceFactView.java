package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.attendance.domain.ApprovalReason;
import in.anytimework.atwbackend.attendance.domain.ApprovalStatus;
import in.anytimework.atwbackend.attendance.domain.AttendanceStatus;
import in.anytimework.atwbackend.attendance.domain.EntryMethod;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Full detail for one {@code attendance} row, as written/computed by this module's online check-in/
 * check-out engine ({@link AttendanceService}). Named {@code AttendanceFactView} (not the shorter
 * {@code AttendanceView}) because that simpler name was already claimed, in this same package, by a
 * differently-shaped record the concurrently-built manual-entry/report half of this module owns - see
 * that file's own class Javadoc for the full story of the two agents' naming collision.
 */
public record AttendanceFactView(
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
        Integer overtimeMinutes,
        ApprovalStatus approvalStatus,
        ApprovalReason approvalReason,
        UUID approvedByAdminId,
        Instant approvedAt,
        UUID recordedByAdminId,
        Instant createdAt
) {
}
