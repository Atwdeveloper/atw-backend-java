package in.anytimework.atwbackend.attendance.api.admin.dto;

import jakarta.validation.constraints.NotNull;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** {@code checkOutAt} is deliberately NOT {@code @NotNull} - the shift may still be ongoing at the moment this is recorded. */
public record RecordManualAttendanceRequest(
        @NotNull UUID vacancyApplicationId,
        @NotNull LocalDate attendanceDate,
        @NotNull Instant checkInAt,
        Instant checkOutAt
) {
}
