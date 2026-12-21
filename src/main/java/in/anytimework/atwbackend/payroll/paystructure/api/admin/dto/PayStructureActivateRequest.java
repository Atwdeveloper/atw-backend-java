package in.anytimework.atwbackend.payroll.paystructure.api.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

/** Activate the draft (#14). The date rules are business rules (422), not Bean Validation. */
public record PayStructureActivateRequest(
        @Schema(description = "The date the version starts: today (IST) or later, and after every activated "
                + "version's date.", example = "2027-01-01")
        @NotNull LocalDate effectiveFrom,
        @Schema(description = "Shown in History. Empty = keep the draft's note.", example = "Night Allowance ₹30",
                nullable = true)
        @Size(max = 500) String note,
        @Schema(description = "The lock token (design D16).", example = "1")
        @NotNull Long expectedRevision
) {
}
