package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureVersionState;
import in.anytimework.atwbackend.shared.kernel.ActorRef;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * One line of a structure's history (design §8.1 #3), newest version first. Discarded drafts are gone (design D20).
 *
 * @param inForce     this is the version in force today (the ACTIVE one with the greatest date on or before today)
 * @param upcoming    an ACTIVE version that starts after today
 * @param activatedBy who activated it ("System" for the seeds); {@code null} for the draft
 * @param createdBy   who started it ("System" for the seeds)
 */
public record PayStructureVersionSummaryView(UUID versionId, int versionNo, PayStructureVersionState state,
                                             LocalDate effectiveFrom, boolean inForce, boolean upcoming,
                                             Instant activatedAt, ActorRef activatedBy, String note,
                                             Instant createdAt, ActorRef createdBy) {
}
