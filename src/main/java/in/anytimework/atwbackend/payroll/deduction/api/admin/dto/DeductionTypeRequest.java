package in.anytimework.atwbackend.payroll.deduction.api.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;

/**
 * Add or edit a deduction type. A missing name or approval choice comes back as 422 with the screen's text
 * ({@code Name is required.}), not as a 400, so the form can show it next to the field.
 */
@Schema(description = "A deduction type to add, or the new values of one being edited.")
public record DeductionTypeRequest(
        @Schema(description = "Unique, ignoring capital letters and spaces.", example = "Uniform wash")
        @Size(max = 100) String name,
        @Schema(description = "What the worker sees on the payslip. Blank = the name.", example = "Uniform wash")
        @Size(max = 100) String payslipName,
        @Schema(description = "Yes = a different admin must approve each deduction of this type before it is "
                + "applied. `false` on a new type, or switching an existing type from `true` to `false`, needs a "
                + "Super Admin (403 otherwise).", example = "true")
        Boolean needsApproval) {
}
