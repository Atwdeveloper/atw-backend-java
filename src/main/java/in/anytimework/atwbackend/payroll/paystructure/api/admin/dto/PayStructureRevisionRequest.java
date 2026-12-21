package in.anytimework.atwbackend.payroll.paystructure.api.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

/**
 * The body of a draft write that needs nothing but the lock token: Start a draft (#5) and Copy (#6). Every draft
 * write sends the {@code revision} its page was built from (design D16).
 */
public record PayStructureRevisionRequest(
        @Schema(description = "The `revision` from the Pay Structures list, the form rules or the last draft response. "
                + "A stale value gives 409 `Someone else changed this draft just now. Reload it and try again.`",
                example = "0")
        @NotNull Long expectedRevision
) {
}
