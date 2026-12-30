package in.anytimework.atwbackend.payroll.api.admin.dto;

import in.anytimework.atwbackend.payroll.application.MinWageReportRowView;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.util.UUID;

/** One vacancy in the minimum-wage report (step 2g): how far its pay fell below the minimum wage in the month. */
public record MinWageReportRowResponse(
        UUID companyId,
        @Schema(description = "\"Unknown company\" when the company can't be found.")
        String companyName,
        @Schema(description = "Null when the vacancy can't be found any more.")
        UUID vacancyId,
        @Schema(description = "\"Unknown vacancy\" when the vacancy can't be found any more.", example = "VAC-000101")
        String vacancyCode,
        @Schema(description = "DAILY, HOURLY, SALARY or PIECE_RATE.", example = "DAILY")
        String vacancyType,
        @Schema(description = "Workers with a topped-up day or a day below the minimum wage.", example = "10")
        int workers,
        @Schema(description = "Worker-days the engine topped up to the minimum wage (every type but Piece Rate). A "
                + "day counts from its own credit paid this month, with its corrections paid this month.",
                example = "200")
        long toppedUpDays,
        @Schema(description = "The top-up money paid this month, corrections included, to the paisa. Already inside "
                + "the workers' pay.", example = "6000.00")
        BigDecimal topUpTotal,
        @Schema(description = "Piece Rate worker-days that stayed below the minimum wage (the Piece Rate top-up "
                + "switch is Off, so nothing was added).", example = "15")
        long belowMinimumDays
) {

    public static MinWageReportRowResponse from(MinWageReportRowView v) {
        return new MinWageReportRowResponse(v.companyId(), v.companyName(), v.vacancyId(), v.vacancyCode(),
                v.vacancyType(), v.workers(), v.toppedUpDays(), v.topUpTotal(), v.belowMinimumDays());
    }
}
