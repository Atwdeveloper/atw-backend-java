package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.shared.kernel.ActorRef;

import java.util.List;

/**
 * Full, SINGLE-RECORD view - the result of {@code ManualAttendanceService.recordManualAttendance}/
 * {@code markForgottenCheckout}/{@code recordUnitsCompleted}. Per this codebase's locked list-vs-view DTO standard,
 * this is the richer counterpart to {@link AttendanceView} (used for the two paginated reports): the recorder's name,
 * every decision ever made on the day and the full edit-audit trail are a few extra lookups, acceptable for a single
 * row but not for a whole report page.
 *
 * @param recordedBy      the admin who entered the day by hand; null for an online punch or a close-out row
 * @param approvalHistory every decision on the day, superseded ones included, oldest request first (step 1h-2); the
 *                        current ones are also on {@code row.approvals()}
 */
public record AttendanceDetailView(
        AttendanceView row,
        ActorRef recordedBy,
        List<AttendanceApprovalView> approvalHistory,
        List<AttendanceAdjustmentView> adjustments
) {
}
