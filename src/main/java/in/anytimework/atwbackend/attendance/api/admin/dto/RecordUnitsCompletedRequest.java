package in.anytimework.atwbackend.attendance.api.admin.dto;

import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

import java.math.BigDecimal;

/** A PIECE_RATE day's completed units: 0 or more, at most 2 decimals (the column's scale). */
public record RecordUnitsCompletedRequest(
        @NotNull @PositiveOrZero @Digits(integer = 8, fraction = 2) BigDecimal unitsCompleted
) {
}
