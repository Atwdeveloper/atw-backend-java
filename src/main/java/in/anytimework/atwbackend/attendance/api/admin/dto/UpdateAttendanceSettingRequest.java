package in.anytimework.atwbackend.attendance.api.admin.dto;

import in.anytimework.atwbackend.attendance.domain.ApprovalMode;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * A full replacement of a company's attendance setting - always takes effect from the next day only (see
 * {@code AttendanceSettingService.update}'s own Javadoc), never a field here. {@code graceMinutes} must
 * additionally fall within the platform-configured allowed range - checked by the service (that range is
 * itself effective-dated admin data, not a fixed constant Bean Validation could express here).
 */
public record UpdateAttendanceSettingRequest(
        @Schema(description = "Minutes of grace after scheduled shift start/end. Must fall within the "
                + "platform-configured allowed range.", example = "30")
        @Min(0) int graceMinutes,
        @Schema(description = "Whether a late check-in auto-resolves or requires admin approval.")
        @NotNull ApprovalMode lateArrivalApprovalMode,
        @Schema(description = "Whether overtime auto-resolves or requires admin approval.")
        @NotNull ApprovalMode overtimeApprovalMode,
        @Schema(description = "Whether working on a configured week-off day auto-resolves or requires admin approval.")
        @NotNull ApprovalMode weekOffWorkApprovalMode
) {
}
