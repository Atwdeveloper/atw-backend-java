package in.anytimework.atwbackend.payroll.statutory.api.admin.dto;

import in.anytimework.atwbackend.payroll.statutory.application.DesignationSwitchRowView;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryVersionStatus;
import in.anytimework.atwbackend.shared.kernel.ActorRef;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Schema(description = "One dated switch.")
public record DesignationSwitchRowResponse(
        @Schema(description = "Use it to cancel a scheduled change.") UUID id,
        boolean enabled,
        LocalDate effectiveFrom,
        String reason,
        StatutoryVersionStatus status,
        ActorRef createdBy,
        Instant createdAt) {

    public static DesignationSwitchRowResponse from(DesignationSwitchRowView v) {
        return v == null ? null : new DesignationSwitchRowResponse(v.id(), v.enabled(), v.effectiveFrom(), v.reason(),
                v.status(), v.createdBy(), v.createdAt());
    }
}
