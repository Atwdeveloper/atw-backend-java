package in.anytimework.atwbackend.attendance.api.admin.dto;

import in.anytimework.atwbackend.attendance.domain.ApprovalMode;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.util.UUID;

@Schema(description = "The grace-window/approval-mode setting in force for a company as of today (or the "
        + "platform default, if this company has never customized it).")
public record AttendanceSettingResponse(
        UUID companyId,
        int graceMinutes,
        ApprovalMode lateArrivalApprovalMode,
        ApprovalMode overtimeApprovalMode,
        ApprovalMode weekOffWorkApprovalMode,
        @Schema(description = "Normal days: AUTO credits a punched day at check-out, MANUAL makes each day wait for approval.")
        ApprovalMode normalDayApprovalMode,
        @Schema(description = "Null when companyOverride is false (no company-specific row exists).", nullable = true)
        LocalDate effectiveFrom,
        @Schema(description = "False when every field above is the platform-wide default, not a company customization.")
        boolean companyOverride
) {
}
