package in.anytimework.atwbackend.payroll.application;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * One vacancy in the minimum-wage report (payroll redesign step 2g, plan §18 BA): how far its pay fell below the
 * minimum wage in one payroll month. See {@link MinWageReportService}.
 *
 * @param vacancyId        the vacancy; {@code null} when its assignments can't be found any more
 * @param vacancyCode      its code; "Unknown vacancy" when it can't be found
 * @param vacancyType      {@code DAILY}, {@code HOURLY}, {@code SALARY} or {@code PIECE_RATE}
 * @param workers          how many workers had a top-up or a day below the minimum wage
 * @param toppedUpDays     worker-days the engine topped up to the minimum wage
 * @param topUpTotal       the top-up money paid in the month, corrections included, to the paisa (half-up)
 * @param belowMinimumDays Piece Rate worker-days that stayed below the minimum wage (the top-up switch is Off)
 */
public record MinWageReportRowView(
        UUID companyId,
        String companyName,
        UUID vacancyId,
        String vacancyCode,
        String vacancyType,
        int workers,
        long toppedUpDays,
        BigDecimal topUpTotal,
        long belowMinimumDays
) {
}
