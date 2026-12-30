package in.anytimework.atwbackend.vacancy.api.admin.dto;

import in.anytimework.atwbackend.payroll.application.lookup.CancellationAction;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;
import java.util.UUID;

/** A previewed cancel or shorten to confirm (step 2h). */
public record VacancyCancellationConfirmRequest(
        @Schema(description = "The same action as the preview.", example = "SHORTEN")
        @NotNull CancellationAction action,
        @Schema(description = "SHORTEN only: the same new end date as the preview.", example = "2027-01-18",
                nullable = true)
        LocalDate newEndDate,
        @Schema(description = "The preview's `fingerprint`. The confirm is refused (409) when the charge worked out "
                + "now differs from that preview.", example = "3f9c2a7e1b4d8c60a1b2c3d4e5f60718")
        @NotBlank @Size(max = 64) String fingerprint,
        @Schema(description = "Who at the company asked, when and how. Required: the company has no portal, so this "
                + "is the proof the admin acted at its request.", example = "Ravi Kumar, HR, phoned at 20:30")
        @NotBlank @Size(max = 500) String requestedBy,
        @Schema(description = "A new UUID made by the screen for this confirm. Sending the same one again (a double "
                + "click, a retry) answers the first confirm and changes nothing.",
                example = "6f1d2c3b-4a59-4e8f-9c0d-1e2f3a4b5c6d")
        @NotNull UUID requestId
) {
}
