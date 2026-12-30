package in.anytimework.atwbackend.payroll.application.lookup;

import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

/**
 * A confirmed cancel or shorten to record (step 2h).
 *
 * @param requestId   the admin screen's key for this confirm (one record per key)
 * @param vacancyCode the vacancy's code, kept on the record
 * @param oldEndDate  the vacancy's end date before the change
 * @param lastKeptDay its last kept day after it; {@code null} for a cancel that keeps no day
 * @param requestedBy who at the company asked, when and how, as the admin typed it
 * @param adminId     the admin who confirmed
 */
public record CancellationRecordRequest(
        UUID requestId,
        CancellationQuoteRequest facts,
        String vacancyCode,
        CancellationAction action,
        LocalDate oldEndDate,
        LocalDate lastKeptDay,
        String requestedBy,
        UUID adminId
) {

    public CancellationRecordRequest {
        Objects.requireNonNull(requestId, "requestId");
        Objects.requireNonNull(facts, "facts");
        Objects.requireNonNull(vacancyCode, "vacancyCode");
        Objects.requireNonNull(action, "action");
        Objects.requireNonNull(oldEndDate, "oldEndDate");
        Objects.requireNonNull(requestedBy, "requestedBy");
    }
}
