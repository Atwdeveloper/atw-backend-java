package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.attendance.domain.ApprovalStatus;
import in.anytimework.atwbackend.attendance.domain.ApprovalSubject;

import java.time.LocalDate;
import java.util.UUID;

/**
 * Filters for the attendance approvals queue (payroll redesign step 1h-2). All optional.
 *
 * @param status  the decisions' status; PENDING when left out (the queue's normal use)
 * @param from    the earliest attendance date (inclusive)
 * @param to      the latest attendance date (inclusive)
 * @param overdue true: only pending requests waiting 24 hours or more (plan §18 AJ-15)
 */
public record AttendanceApprovalSearchCriteria(
        ApprovalStatus status,
        ApprovalSubject subject,
        UUID companyId,
        UUID vacancyId,
        UUID vacancyApplicationId,
        LocalDate from,
        LocalDate to,
        Boolean overdue
) {
}
