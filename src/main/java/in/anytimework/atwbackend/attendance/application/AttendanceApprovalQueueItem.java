package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.attendance.domain.AttendanceStatus;
import in.anytimework.atwbackend.attendance.domain.EntryMethod;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * One request in the attendance approvals queue (payroll redesign step 1h-2): the decision and the day it is about,
 * with the worker resolved for display - what an approver needs to decide without opening the day.
 *
 * @param attendanceStatus the day's status now (a rejected manual entry is an absence)
 */
public record AttendanceApprovalQueueItem(
        AttendanceApprovalView approval,
        UUID vacancyApplicationId,
        UUID vacancyId,
        UUID companyId,
        UUID workerId,
        String workerCode,
        String workerName,
        LocalDate attendanceDate,
        AttendanceStatus attendanceStatus,
        EntryMethod entryMethod,
        Instant checkInAt,
        Instant checkOutAt,
        boolean checkOutPrefilled,
        Integer overtimeMinutes,
        BigDecimal unitsCompleted
) {
}
