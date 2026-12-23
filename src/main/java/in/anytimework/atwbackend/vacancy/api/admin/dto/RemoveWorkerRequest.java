package in.anytimework.atwbackend.vacancy.api.admin.dto;

import in.anytimework.atwbackend.vacancy.domain.WorkerRemovalReason;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import java.util.UUID;

/** {@code removalReason}/{@code exitRating} have no {@code @NotNull} here - whether they are required depends on {@code companyCaused}, a cross-field rule {@code VacancyApplicationService.removeWorker} validates, the same division of responsibility {@code UpdateWorkerStatusRequest.reason} already establishes for its own conditionally-required field. */
@Schema(description = "Ends one worker's currently-active assignment on this vacancy (company/admin-initiated, not "
        + "driven by attendance). A day the worker is still checked in on becomes a forgotten check-out, pre-filled at "
        + "the removal time (or at the shift end, when that came first).")
public record RemoveWorkerRequest(
        @Schema(description = "Must currently have an ACTIVE assignment on this vacancy.") @NotNull UUID workerId,
        @Schema(description = "Required unless companyCaused is true.", nullable = true) WorkerRemovalReason removalReason,
        @Schema(description = "1-5. Required unless companyCaused is true (in which case optional, with no rating impact).",
                nullable = true, example = "3")
        @Min(1) @Max(5) Integer exitRating,
        @Schema(description = "True only when this removal is due to the COMPANY itself (e.g. suspended/ended), not the "
                + "worker's fault - waives the removalReason/exitRating requirement above.")
        boolean companyCaused
) {
}
