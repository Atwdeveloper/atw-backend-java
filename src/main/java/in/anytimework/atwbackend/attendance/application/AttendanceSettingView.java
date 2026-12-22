package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.attendance.domain.ApprovalMode;

import java.time.LocalDate;
import java.util.UUID;

/**
 * The attendance setting actually in force for one company as of some date - either a real company
 * override row, or the synthesized platform default (see {@link AttendanceSettingService#getEffective}).
 * {@code companyOverride=false} means every field is the platform-wide default (no company customization
 * exists yet, or none is effective as of the requested date) - {@code effectiveFrom} is {@code null} in
 * that case (there is no row to carry a date).
 */
public record AttendanceSettingView(
        UUID companyId,
        int graceMinutes,
        ApprovalMode lateArrivalApprovalMode,
        ApprovalMode overtimeApprovalMode,
        ApprovalMode weekOffWorkApprovalMode,
        ApprovalMode normalDayApprovalMode,
        LocalDate effectiveFrom,
        boolean companyOverride
) {
}
