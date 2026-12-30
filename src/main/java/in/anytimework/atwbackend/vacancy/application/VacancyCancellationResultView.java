package in.anytimework.atwbackend.vacancy.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * A confirmed cancel or shorten (step 2h).
 *
 * @param compensationId   the Cancellation Compensation record (see the payroll endpoints)
 * @param status           AWAITING_PAYMENT, NO_CHARGE or VOIDED
 * @param alreadyConfirmed {@code true} when this request id had already confirmed: nothing changed this time
 */
public record VacancyCancellationResultView(
        UUID compensationId,
        String status,
        BigDecimal total,
        int workersCharged,
        String action,
        LocalDate lastKeptDay,
        String vacancyStatus,
        LocalDate vacancyEndDate,
        Instant confirmedAt,
        boolean alreadyConfirmed
) {
}
