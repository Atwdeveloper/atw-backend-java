package in.anytimework.atwbackend.vacancy.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * What a cancel or shorten would do and charge now (step 2h); nothing is saved.
 *
 * @param lastKeptDay   the vacancy's last day after the change; {@code null} for a cancel that keeps no day
 * @param newStatus     the vacancy's status after it: CANCELLED for a cancel, PUBLISHED for a shorten
 * @param fingerprint   send it back with the confirm
 * @param notes         plain lines that explain the figures
 */
public record VacancyCancellationQuoteView(
        UUID vacancyId,
        String vacancyCode,
        UUID companyId,
        String vacancyType,
        String action,
        LocalDate currentEndDate,
        LocalDate lastKeptDay,
        String newStatus,
        LocalDate firstRemovedDay,
        Instant shiftStartsAt,
        BigDecimal hoursBefore,
        BigDecimal windowPercent,
        BigDecimal payRate,
        BigDecimal oneDayWage,
        int workersBooked,
        int workersOnLeave,
        List<Share> shares,
        BigDecimal total,
        String fingerprint,
        List<String> notes
) {

    /** One booked worker's share. */
    public record Share(UUID vacancyApplicationId, UUID workerId, String workerCode, String workerName,
                        BigDecimal amount) {
    }
}
