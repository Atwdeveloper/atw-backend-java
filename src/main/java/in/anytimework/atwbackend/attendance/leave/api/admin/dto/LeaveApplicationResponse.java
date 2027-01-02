package in.anytimework.atwbackend.attendance.leave.api.admin.dto;

import in.anytimework.atwbackend.attendance.leave.application.LeaveApplicationView;
import in.anytimework.atwbackend.attendance.leave.domain.LeaveApplicationStatus;
import in.anytimework.atwbackend.shared.kernel.ActorRef;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Schema(description = "One worker leave application.")
public record LeaveApplicationResponse(
        UUID id,
        UUID vacancyApplicationId,
        UUID workerId,
        String workerCode,
        String workerName,
        LocalDate leaveDate,
        Instant appliedAt,
        LeaveApplicationStatus status,
        @Schema(description = "Null for PENDING or SILENTLY_APPROVED - nobody ever explicitly decided it.")
        ActorRef decidedBy,
        @Schema(nullable = true) Instant decidedAt,
        @Schema(description = "True if this leave day drew down the worker's EL balance at this company (SALARY vacancy only) and is therefore paid.")
        boolean elApplied
) {
    public static LeaveApplicationResponse from(LeaveApplicationView view) {
        return new LeaveApplicationResponse(view.id(), view.vacancyApplicationId(), view.workerId(), view.workerCode(),
                view.workerName(), view.leaveDate(), view.appliedAt(), view.status(), view.decidedBy(), view.decidedAt(),
                view.elApplied());
    }
}
