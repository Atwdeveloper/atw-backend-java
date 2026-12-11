package in.anytimework.atwbackend.attendance.api.admin.dto;

import in.anytimework.atwbackend.attendance.application.AttendanceAdjustmentView;
import in.anytimework.atwbackend.shared.kernel.ActorRef;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.util.UUID;

@Schema(description = "One logged edit (was/now/who/when/why) against an attendance row.")
public record AttendanceAdjustmentResponse(
        UUID id,
        String fieldName,
        @Schema(nullable = true) String oldValue,
        String newValue,
        ActorRef changedBy,
        @Schema(nullable = true) String reason,
        Instant createdAt
) {
    public static AttendanceAdjustmentResponse from(AttendanceAdjustmentView view) {
        return new AttendanceAdjustmentResponse(view.id(), view.fieldName(), view.oldValue(), view.newValue(),
                view.changedBy(), view.reason(), view.createdAt());
    }
}
