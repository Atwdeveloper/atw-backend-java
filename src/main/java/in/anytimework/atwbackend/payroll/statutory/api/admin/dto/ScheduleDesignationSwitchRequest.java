package in.anytimework.atwbackend.payroll.statutory.api.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * "Change from a date" for a designation's statutory switches. Missing values come back as 422 with the screen's text
 * ({@code Reason is required.}), not as a 400, so the form can show them next to the fields.
 */
@Schema(description = "Switch one or more statutory categories On or Off for this designation from a future date.")
public record ScheduleDesignationSwitchRequest(
        @Schema(description = "A future date (tomorrow or later).", example = "2027-01-01") LocalDate effectiveFrom,
        @Schema(description = "Why (kept on the row).", example = "Apprentices are exempt from PF") @Size(max = 500) String reason,
        @Schema(description = "The categories to switch; each at most once.") @Valid List<Switch> switches) {

    @Schema(description = "One category and its new state.")
    public record Switch(
            @Schema(description = "A statutory category id (`GET /api/v1/admin/payroll/statutory-categories`).")
            UUID statutoryCategoryId,
            @Schema(description = "true = On (the category applies), false = Off.", example = "false") Boolean enabled) {
    }
}
