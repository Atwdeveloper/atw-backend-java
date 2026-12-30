package in.anytimework.atwbackend.payroll.application.lookup;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * A saved Cancellation Compensation (step 2h), as the vacancy module's confirm answers it.
 *
 * @param status AWAITING_PAYMENT, NO_CHARGE or VOIDED
 */
public record CancellationRecord(
        UUID id,
        UUID requestId,
        UUID vacancyId,
        CancellationAction action,
        LocalDate oldEndDate,
        LocalDate lastKeptDay,
        LocalDate firstRemovedDay,
        BigDecimal windowPercent,
        int workersCharged,
        BigDecimal total,
        String status,
        Instant confirmedAt
) {
}
