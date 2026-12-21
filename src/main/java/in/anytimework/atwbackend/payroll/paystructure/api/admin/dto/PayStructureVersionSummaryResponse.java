package in.anytimework.atwbackend.payroll.paystructure.api.admin.dto;

import in.anytimework.atwbackend.payroll.paystructure.application.PayStructureVersionSummaryView;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureVersionState;
import in.anytimework.atwbackend.shared.kernel.ActorRef;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** One line of a structure's History (#3). */
public record PayStructureVersionSummaryResponse(
        UUID versionId,
        int versionNo,
        @Schema(description = "DRAFT (editable, at most one) or ACTIVE (read-only forever).")
        PayStructureVersionState state,
        @Schema(nullable = true) LocalDate effectiveFrom,
        @Schema(description = "The version in force today.") boolean inForce,
        @Schema(description = "An activated version that starts after today.") boolean upcoming,
        @Schema(nullable = true) Instant activatedAt,
        @Schema(description = "Who activated it (\"System\" for the starting data); empty for the draft.",
                nullable = true)
        ActorRef activatedBy,
        @Schema(nullable = true) String note,
        Instant createdAt,
        ActorRef createdBy
) {
    public static PayStructureVersionSummaryResponse from(PayStructureVersionSummaryView v) {
        return new PayStructureVersionSummaryResponse(v.versionId(), v.versionNo(), v.state(), v.effectiveFrom(),
                v.inForce(), v.upcoming(), v.activatedAt(), v.activatedBy(), v.note(), v.createdAt(), v.createdBy());
    }
}
