package in.anytimework.atwbackend.payroll.api.admin.dto;

import in.anytimework.atwbackend.payroll.domain.StatutoryHead;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

import java.time.LocalDate;
import java.util.UUID;

/** Always creates a new, independent version - there is no request type for editing an existing mapping's {@code excluded} flag in place (see {@code PayComponentStatutoryMapping}'s Javadoc). */
public record CreatePayComponentStatutoryMappingRequest(
        @Schema(description = "The pay component this mapping applies to. Must be an existing pay component id.",
                example = "6d7e8f90-1a2b-4c3d-8e4f-5a6b7c8d9e0f")
        @NotNull UUID payComponentId,
        @Schema(description = "Which statutory test this mapping applies to.", example = "WAGE_BASE_TEST")
        @NotNull StatutoryHead statutoryHead,
        @Schema(description = "true = this component does NOT count toward the named statutory head's base.", example = "true")
        @NotNull Boolean excluded,
        @Schema(description = "Date this version becomes effective. Must not collide with another ACTIVE mapping "
                + "for the same (payComponentId, statutoryHead) pair on this exact date.", example = "2026-12-01")
        @NotNull LocalDate effectiveFrom
) {
}
