package in.anytimework.atwbackend.vacancy.api.admin.dto;

import in.anytimework.atwbackend.payroll.application.lookup.CancellationAction;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

import java.time.LocalDate;

/** A cancel or shorten to preview (step 2h). */
public record VacancyCancellationPreviewRequest(
        @Schema(description = "CANCEL (end the vacancy now, keeping the days already started) or SHORTEN (move its "
                + "end date earlier).", example = "SHORTEN")
        @NotNull CancellationAction action,
        @Schema(description = "SHORTEN only: the new end date (the last day kept). Leave it out for CANCEL.",
                example = "2027-01-18", nullable = true)
        LocalDate newEndDate
) {
}
