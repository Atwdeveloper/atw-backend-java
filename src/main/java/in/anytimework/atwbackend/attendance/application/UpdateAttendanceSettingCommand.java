package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.attendance.domain.ApprovalMode;

/**
 * A full replacement of a company's attendance setting - always takes effect from the NEXT day only (see
 * {@link AttendanceSettingService#update}'s own Javadoc for why {@code effectiveFrom} is never a field
 * here at all: the caller never chooses it). {@code normalDayApprovalMode} may be null: the mode in force is kept.
 */
public record UpdateAttendanceSettingCommand(
        int graceMinutes,
        ApprovalMode lateArrivalApprovalMode,
        ApprovalMode overtimeApprovalMode,
        ApprovalMode weekOffWorkApprovalMode,
        ApprovalMode normalDayApprovalMode
) {
}
