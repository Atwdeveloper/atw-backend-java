package in.anytimework.atwbackend.payroll.paystructure.api.admin.dto;

import in.anytimework.atwbackend.payroll.paystructure.application.PayStructureSummaryView;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.shared.kernel.ActorRef;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** One Pay Structure in the list (#1); also what Discard returns (#15), with its toast in {@code message}. */
public record PayStructureSummaryResponse(
        UUID id,
        PayStructureType vacancyType,
        @Schema(example = "Daily") String label,
        String name,
        @Schema(description = "What the pay rate is per: month, day, hour or piece.", example = "day") String rateUnit,
        @Schema(description = "The draft lock token (design D16). Send it as `expectedRevision` with every draft "
                + "write; every draft write moves it.", example = "0")
        long revision,
        @Schema(description = "When a draft write last changed this structure.") Instant lastChangedAt,
        @Schema(description = "Who did it (\"System\" for the starting data).") ActorRef lastChangedBy,
        @Schema(description = "The version in force today.", nullable = true) VersionRef inForce,
        @Schema(description = "Activated versions that start after today, earliest first.") List<VersionRef> upcoming,
        @Schema(description = "The draft, if one exists.", nullable = true) DraftRef draft,
        @Schema(description = "The toast text of the action that returned this row (Discard: `Draft discarded.`).",
                nullable = true)
        String message
) {
    public record VersionRef(UUID versionId, int versionNo, LocalDate effectiveFrom) {
    }

    public record DraftRef(UUID versionId, int versionNo, Instant createdAt, ActorRef createdBy) {
    }

    public static PayStructureSummaryResponse from(PayStructureSummaryView v) {
        return new PayStructureSummaryResponse(v.id(), v.vacancyType(), v.label(), v.name(), v.rateUnit(), v.revision(),
                v.lastChangedAt(), v.lastChangedBy(), ref(v.inForce()),
                v.upcoming().stream().map(PayStructureSummaryResponse::ref).toList(),
                v.draft() == null ? null : new DraftRef(v.draft().versionId(), v.draft().versionNo(),
                        v.draft().createdAt(), v.draft().createdBy()),
                v.message());
    }

    private static VersionRef ref(PayStructureSummaryView.VersionRef r) {
        return r == null ? null : new VersionRef(r.versionId(), r.versionNo(), r.effectiveFrom());
    }
}
