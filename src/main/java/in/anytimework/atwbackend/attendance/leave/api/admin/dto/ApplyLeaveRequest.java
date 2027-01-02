package in.anytimework.atwbackend.attendance.leave.api.admin.dto;

import jakarta.validation.constraints.NotNull;

import java.time.LocalDate;
import java.util.UUID;

/**
 * Deliberately NOT {@code @Future} - Bean Validation's {@code @Future} checks against the JVM default
 * clock/zone, not this application's IST-zoned {@code Clock} bean (see {@code shared.config.ClockConfig}),
 * which could disagree with it near midnight IST. {@code LeaveApplicationService.apply} validates
 * "strictly after today" itself, against the correct injected {@code Clock} - the one correct place for
 * this check, not a Bean Validation annotation.
 */
public record ApplyLeaveRequest(
        @NotNull UUID vacancyApplicationId,
        @NotNull LocalDate leaveDate
) {
}
