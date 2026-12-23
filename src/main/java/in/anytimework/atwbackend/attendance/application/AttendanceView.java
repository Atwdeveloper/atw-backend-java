package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.attendance.domain.AttendanceStatus;
import in.anytimework.atwbackend.attendance.domain.EntryMethod;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * One row of a daily/monthly attendance report or an admin manual-entry detail view - worker and entry context
 * flattened onto the raw {@code attendance} row for display, batch-resolved per page/range (never once per row) by
 * its callers ({@code AttendanceReportService#toView}, {@code ManualAttendanceService#toDetailView}).
 *
 * @param checkOutPrefilled the check-out was pre-filled at the shift end for a forgotten check-out (a permanent fact)
 * @param unitsCompleted    PIECE_RATE only: null until recorded - see {@code Attendance#recordUnitsCompleted}
 * @param credited          the day is already credited to payroll, so its attendance is locked: no new entry, no new
 *                          units, and only its overtime or week-off work can still be decided (plan §18 AP-6)
 * @param approvals         the day's current decisions (payroll redesign step 1h-2), oldest request first; empty when
 *                          the day needs none
 */
public record AttendanceView(
        UUID id,
        UUID vacancyApplicationId,
        UUID workerId,
        String workerCode,
        String workerName,
        LocalDate attendanceDate,
        AttendanceStatus status,
        EntryMethod entryMethod,
        Instant checkInAt,
        Instant checkOutAt,
        boolean checkOutPrefilled,
        Integer overtimeMinutes,
        boolean bulkEntry,
        BigDecimal unitsCompleted,
        boolean credited,
        List<AttendanceApprovalView> approvals
) {
}
