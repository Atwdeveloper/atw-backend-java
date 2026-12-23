package in.anytimework.atwbackend.attendance.api.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.UUID;

/** The requests one bulk approval approves as they stand (at most 200). */
public record BulkApproveAttendanceRequest(
        @Schema(description = "The decision ids (approval.id in the queue) to approve: 1 to 200 per call (an "
                + "empty list is refused with 400 VALIDATION_ERROR); a repeated id is approved once.")
        @NotEmpty @Size(max = 200) List<@NotNull UUID> approvalIds
) {
}
