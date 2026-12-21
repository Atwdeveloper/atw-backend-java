package in.anytimework.atwbackend.payroll.paystructure.api.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;

/** The Activate dialog's date (#13). Read-only: no revision needed. */
public record PayStructureActivationCheckRequest(
        @Schema(description = "The effective date to check. Empty = not chosen yet: the checks are read as of today and "
                + "the date line blocks (`Effective date must be today or later`).", example = "2027-01-01",
                nullable = true)
        LocalDate effectiveFrom
) {
}
