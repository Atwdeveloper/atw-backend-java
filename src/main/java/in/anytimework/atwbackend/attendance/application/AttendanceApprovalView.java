package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.attendance.domain.ApprovalStatus;
import in.anytimework.atwbackend.attendance.domain.ApprovalSubject;
import in.anytimework.atwbackend.shared.kernel.ActorRef;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * One attendance decision (payroll redesign step 1h-2), actors resolved for display.
 *
 * @param requestedBy  the maker (the admin who entered the day or units, or flagged the forgotten check-out); null when
 *                     the worker's own punch or the system asked for it
 * @param decidedBy    who decided; {@link ActorRef#SYSTEM} for a system decision; null while pending or once cancelled
 * @param supersededAt when it was retired - replaced by a newer request for the same subject, or no longer applying;
 *                     null for a current decision
 * @param overdue      pending for 24 hours or more (plan §18 AJ-15, AL-6)
 */
public record AttendanceApprovalView(
        UUID id,
        UUID attendanceId,
        ApprovalSubject subject,
        ApprovalStatus status,
        ActorRef requestedBy,
        Instant requestedAt,
        Integer requestedMinutes,
        Integer approvedMinutes,
        BigDecimal requestedUnits,
        BigDecimal approvedUnits,
        Instant enteredCheckInAt,
        Instant enteredCheckOutAt,
        ActorRef decidedBy,
        Instant decidedAt,
        String rejectReason,
        Instant supersededAt,
        boolean overdue
) {
}
