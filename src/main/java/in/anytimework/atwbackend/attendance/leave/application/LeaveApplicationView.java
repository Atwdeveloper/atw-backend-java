package in.anytimework.atwbackend.attendance.leave.application;

import in.anytimework.atwbackend.attendance.leave.domain.LeaveApplicationStatus;
import in.anytimework.atwbackend.shared.kernel.ActorRef;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * One leave application, worker identity flattened on for display - ONE shared view for both the list
 * endpoint and a single apply/decide result (this codebase's locked list-vs-view DTO standard: a single
 * shared DTO whenever every field is cheap to batch-resolve for a whole page, exactly {@code
 * vacancy.application.VacancyApplicationView}'s own precedent - resolving the owning worker costs one
 * lookup per page, not per row; see {@code LeaveApplicationService}'s batch-resolving {@code toView}
 * overload).
 */
public record LeaveApplicationView(
        UUID id,
        UUID vacancyApplicationId,
        UUID workerId,
        String workerCode,
        String workerName,
        LocalDate leaveDate,
        Instant appliedAt,
        LeaveApplicationStatus status,
        ActorRef decidedBy,
        Instant decidedAt,
        boolean elApplied
) {
}
