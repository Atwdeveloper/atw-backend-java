package in.anytimework.atwbackend.attendance.api.admin.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

import java.math.BigDecimal;

public record RecordUnitsCompletedRequest(
        @NotNull @PositiveOrZero BigDecimal unitsCompleted
) {
}
