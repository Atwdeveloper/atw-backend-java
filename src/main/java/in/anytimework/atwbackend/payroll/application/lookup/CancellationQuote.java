package in.anytimework.atwbackend.payroll.application.lookup;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * A worked-out Cancellation Compensation (step 2h): each booked worker gets the one-day wage × the window's %.
 *
 * @param hoursBefore   the hours left before the first removed day's shift start, in whole minutes, to 2 decimals
 *                      (rounded down); {@code null} when no working day is removed
 * @param windowPercent the window's % for those hours; 0 when no working day is removed
 * @param oneDayWage    one booked worker's one-day wage (6 decimals); 0 when no working day is removed
 * @param shares        one per worker charged, each to the paisa (half-up); none when the % is 0 or nobody is booked
 * @param total         the sum of the shares
 */
public record CancellationQuote(
        BigDecimal hoursBefore,
        BigDecimal windowPercent,
        BigDecimal oneDayWage,
        List<Share> shares,
        BigDecimal total
) {

    public CancellationQuote {
        shares = List.copyOf(shares);
    }

    /** One worker's share. */
    public record Share(UUID vacancyApplicationId, UUID workerId, BigDecimal amount) {
    }
}
