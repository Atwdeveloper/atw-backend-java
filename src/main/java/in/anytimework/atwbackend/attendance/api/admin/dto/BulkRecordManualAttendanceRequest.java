package in.anytimework.atwbackend.attendance.api.admin.dto;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** The shared date/check-in/check-out one bulk action applies across several workers' assignments at once (at most 200). */
public record BulkRecordManualAttendanceRequest(
        @NotEmpty @Size(max = 200) List<@NotNull UUID> vacancyApplicationIds,
        @NotNull LocalDate attendanceDate,
        @NotNull Instant checkInAt,
        Instant checkOutAt
) {
}
