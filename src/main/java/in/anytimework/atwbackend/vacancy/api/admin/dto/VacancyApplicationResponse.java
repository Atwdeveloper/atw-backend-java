package in.anytimework.atwbackend.vacancy.api.admin.dto;

import in.anytimework.atwbackend.shared.kernel.ActorRef;
import in.anytimework.atwbackend.vacancy.domain.ApplicationSource;
import in.anytimework.atwbackend.vacancy.domain.AssignmentEndedReason;
import in.anytimework.atwbackend.vacancy.domain.VacancyApplicationStatus;
import in.anytimework.atwbackend.vacancy.domain.WorkerRemovalReason;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.util.UUID;

/**
 * One worker's application/assignment against one vacancy - built from
 * {@code vacancy.application.VacancyApplicationView}, mirroring {@code VacancyStatusHistoryResponse}'s
 * shape conventions (an {@link ActorRef} for "who did this", never a raw admin id).
 */
@Schema(description = "One worker's application/assignment against one vacancy.")
public record VacancyApplicationResponse(
        UUID id,
        UUID vacancyId,
        WorkerRef worker,
        VacancyApplicationStatus status,
        ApplicationSource source,
        ActorRef assignedBy,
        @Schema(nullable = true) Instant respondedAt,
        @Schema(nullable = true, description = "Null while this assignment is still active.") Instant assignmentEndedAt,
        @Schema(nullable = true) AssignmentEndedReason assignmentEndedReason,
        @Schema(nullable = true, description = "Null while this assignment is still active.") ActorRef assignmentEndedBy,
        @Schema(nullable = true) WorkerRemovalReason removalReason,
        @Schema(nullable = true, description = "1-5. Null when not required - see the remove-worker endpoint's own docs.") Integer exitRating,
        @Schema(description = "True only when the removal was due to the company itself (e.g. suspension), not the worker's fault.") boolean companyCaused,
        Instant createdAt
) {
}
