package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.shared.kernel.ActorRef;

import java.time.Instant;
import java.util.UUID;

/** One audit row from {@link in.anytimework.atwbackend.attendance.domain.AttendanceAdjustment}, {@code changedBy} resolved for display. */
public record AttendanceAdjustmentView(
        UUID id,
        String fieldName,
        String oldValue,
        String newValue,
        ActorRef changedBy,
        String reason,
        Instant createdAt
) {
}
