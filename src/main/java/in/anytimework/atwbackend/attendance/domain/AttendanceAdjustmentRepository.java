package in.anytimework.atwbackend.attendance.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

/** Write-only from {@code ManualAttendanceService} (append rows, never update/delete); read here only for audit display (see {@code AttendanceDetailView}). */
public interface AttendanceAdjustmentRepository extends JpaRepository<AttendanceAdjustment, UUID> {

    List<AttendanceAdjustment> findByAttendanceIdOrderByCreatedAtAsc(UUID attendanceId);
}
