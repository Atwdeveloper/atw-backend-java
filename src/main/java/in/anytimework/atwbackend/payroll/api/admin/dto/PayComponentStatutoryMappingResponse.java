package in.anytimework.atwbackend.payroll.api.admin.dto;

import in.anytimework.atwbackend.payroll.domain.StatutoryHead;
import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.util.UUID;

public record PayComponentStatutoryMappingResponse(
        @Schema(description = "Mapping row id.", example = "9f8e7d6c-5b4a-4f3e-8d2c-1b0a9f8e7d6c") UUID id,
        @Schema(description = "The pay component this mapping applies to.", example = "6d7e8f90-1a2b-4c3d-8e4f-5a6b7c8d9e0f") UUID payComponentId,
        @Schema(description = "Which statutory test this mapping applies to.", example = "WAGE_BASE_TEST") StatutoryHead statutoryHead,
        @Schema(description = "true = this component does NOT count toward the named statutory head's base.", example = "true") boolean excluded,
        @Schema(description = "Date this version becomes/became effective.", example = "2026-12-01") LocalDate effectiveFrom,
        @Schema(description = "ACTIVE (currently in force) or INACTIVE (retracted).", example = "ACTIVE") ActiveStatus status
) {
}
