package in.anytimework.atwbackend.vacancy.application.lookup;

import in.anytimework.atwbackend.vacancy.domain.AssignmentEndedReason;

import java.time.Instant;
import java.util.UUID;

/**
 * Published every time a worker's assignment ends, whatever the reason (plan §18 AO-Q3): a company removal
 * ({@code VacancyApplicationService#removeWorker}) or an ending through
 * {@link VacancyAssignmentEndingService#endAssignment} (the day-1 no-show, the absence auto-exit, an extension clash).
 * The attendance module listens for it and flags the assignment's open day (checked in, never checked out) as a
 * forgotten check-out, so an approver settles its check-out time.
 *
 * <p>Published inside the ending's own transaction, as its last step. Spring Modulith's event publication registry
 * (the {@code event_publication} table, the same transactional outbox as {@code KycVerifiedEvent}) stores it in that
 * transaction and hands it to each {@code @ApplicationModuleListener} only after the transaction commits, in the
 * listener's own transaction: an ending that rolls back publishes nothing. A listener that fails leaves its
 * publication incomplete, and it is delivered again when the application restarts
 * ({@code spring.modulith.events.republish-outstanding-events-on-restart}), so a listener must be safe to run twice.</p>
 *
 * @param vacancyApplicationId the assignment that ended
 * @param reason               why it ended
 * @param endedAt              when it ended: the same instant the ending recorded as {@code assignment_ended_at}
 */
public record VacancyAssignmentEndedEvent(UUID vacancyApplicationId, AssignmentEndedReason reason, Instant endedAt) {
}
