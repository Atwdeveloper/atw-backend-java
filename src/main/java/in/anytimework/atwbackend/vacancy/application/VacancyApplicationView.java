package in.anytimework.atwbackend.vacancy.application;

import in.anytimework.atwbackend.shared.kernel.ActorRef;
import in.anytimework.atwbackend.vacancy.domain.ApplicationSource;
import in.anytimework.atwbackend.vacancy.domain.AssignmentEndedReason;
import in.anytimework.atwbackend.vacancy.domain.VacancyApplicationStatus;
import in.anytimework.atwbackend.vacancy.domain.WorkerRemovalReason;

import java.time.Instant;
import java.util.UUID;

/**
 * Full detail for one worker's application/assignment against one vacancy - used for both
 * {@code VacancyApplicationService.listApplications} and the single-row result of
 * {@code directAssign}/{@code removeWorker}, the same shared-view convention as {@code VacancyView} (see
 * that record's own Javadoc: one shared View, not a separate Summary, whenever every field is cheap to
 * batch-resolve for a whole page). {@code workerCode}/{@code workerName} are batch-resolved via
 * {@code worker.application.lookup.WorkerLookupService} - never once per row for a page.
 * {@code assignedBy}/{@code assignmentEndedBy} are batch-resolved via
 * {@code identity.application.lookup.AdminActorLookupService}, the same pattern as
 * {@code VacancyStatusHistoryView.changedBy}.
 *
 * <p>{@code assignmentEndedBy} is {@code null} whenever {@code assignmentEndedAt} is {@code null} (the
 * assignment is still active) - unlike {@code assignedBy}, which always resolves to a real actor or
 * {@code ActorRef.SYSTEM}, there is simply no "ended by" fact at all yet for an active assignment.</p>
 */
public record VacancyApplicationView(
        UUID id,
        UUID vacancyId,
        UUID workerId,
        String workerCode,
        String workerName,
        VacancyApplicationStatus status,
        ApplicationSource source,
        ActorRef assignedBy,
        Instant respondedAt,
        Instant assignmentEndedAt,
        AssignmentEndedReason assignmentEndedReason,
        ActorRef assignmentEndedBy,
        WorkerRemovalReason removalReason,
        Integer exitRating,
        boolean companyCaused,
        Instant createdAt
) {
}
