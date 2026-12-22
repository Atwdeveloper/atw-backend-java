package in.anytimework.atwbackend.attendance.api.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;

/**
 * Why a request is rejected - always required (plan §18 AJ-14); the worker and company see it. Its length (at most 500
 * characters) is checked by the service after trimming, so spaces at either end don't count.
 */
public record RejectAttendanceRequest(
        @Schema(description = "Why the request is rejected: 1 to 500 characters once spaces at either end are removed.",
                example = "The worker was on leave that day.")
        @NotBlank String reason
) {
}
