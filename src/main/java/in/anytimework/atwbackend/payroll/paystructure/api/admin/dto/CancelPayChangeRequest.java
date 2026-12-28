package in.anytimework.atwbackend.payroll.paystructure.api.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;

/**
 * Cancelling a saved pay terms change before its date (payroll redesign step 2e). A missing reason comes back as 422 on
 * {@code reason}, so the dialog can show it next to the field.
 */
@Schema(description = "Cancel a saved pay terms change before its date.")
public record CancelPayChangeRequest(
        @Schema(description = "Why (required). Kept on the change for the audit trail; not sent to companies.",
                example = "Saved with the wrong date")
        @Size(max = 500) String reason) {
}
