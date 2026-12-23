package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.shared.kernel.ActorRef;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * One row of the Pay Structures list (design §8.1 #1), also what Discard returns (#15).
 *
 * @param revision      the structure's draft lock token (design D16): send it back as {@code expectedRevision}
 * @param lastChangedAt when a draft write last bumped the revision (design §5)
 * @param lastChangedBy who did it ("System" for the seeds)
 * @param inForce       the ACTIVE version in force today, or {@code null} before the first one starts
 * @param upcoming      ACTIVE versions that start after today, earliest first
 * @param draft         the draft, or {@code null}
 * @param message       the toast text of the action that returned this row ({@code Draft discarded.}); {@code null}
 *                      in the list
 */
public record PayStructureSummaryView(UUID id, PayStructureType vacancyType, String label, String name,
                                      String rateUnit, long revision, Instant lastChangedAt, ActorRef lastChangedBy,
                                      VersionRef inForce, List<VersionRef> upcoming, DraftRef draft, String message) {

    public PayStructureSummaryView {
        upcoming = upcoming == null ? List.of() : List.copyOf(upcoming);
    }

    /** The same row with the toast text of the action that returned it. */
    public PayStructureSummaryView withMessage(String newMessage) {
        return new PayStructureSummaryView(id, vacancyType, label, name, rateUnit, revision, lastChangedAt,
                lastChangedBy, inForce, upcoming, draft, newMessage);
    }

    /** An ACTIVE version: in force or scheduled. */
    public record VersionRef(UUID versionId, int versionNo, LocalDate effectiveFrom) {
    }

    /** The draft: who started it and when. */
    public record DraftRef(UUID versionId, int versionNo, Instant createdAt, ActorRef createdBy) {
    }
}
