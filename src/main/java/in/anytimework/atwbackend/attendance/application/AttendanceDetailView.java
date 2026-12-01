package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.shared.kernel.ActorRef;

import java.util.List;

/**
 * Full, SINGLE-RECORD view - the result of {@code ManualAttendanceService.recordManualAttendance}/
 * {@code markForgottenCheckout}/{@code approveAttendance}. Per this codebase's locked list-vs-view DTO
 * standard, this is the richer counterpart to {@link AttendanceView} (used for the two paginated
 * reports): resolving {@code recordedBy}/{@code approvedBy} to display names and the full edit-audit trail
 * is one extra lookup each, acceptable for a single mutated row but not for a whole report page.
 *
 * <p>{@code row}'s type ({@code AttendanceView}) is a SHARED name with the concurrently-built online-punch
 * half of this module - see that record's own Javadoc for the naming collision this had, and its
 * resolution (restored to this shape; their own full-GPS/face-detail equivalent is {@code AttendanceFactView}).</p>
 */
public record AttendanceDetailView(
        AttendanceView row,
        ActorRef recordedBy,
        ActorRef approvedBy,
        List<AttendanceAdjustmentView> adjustments
) {
}
