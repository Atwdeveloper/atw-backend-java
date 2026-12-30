package in.anytimework.atwbackend.vacancy.api.admin.dto;

import in.anytimework.atwbackend.vacancy.application.VacancyCancellationQuoteView;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** What a cancel or shorten would do and charge now (step 2h). Nothing is saved. */
public record VacancyCancellationQuoteResponse(
        UUID vacancyId,
        String vacancyCode,
        UUID companyId,
        @Schema(description = "DAILY, HOURLY, SALARY or PIECE_RATE.") String vacancyType,
        @Schema(description = "CANCEL or SHORTEN.") String action,
        LocalDate currentEndDate,
        @Schema(description = "The vacancy's last day after the change; null for a cancel that keeps no day (every "
                + "booking ends now).", nullable = true) LocalDate lastKeptDay,
        @Schema(description = "The vacancy's status after it: CANCELLED for a cancel, PUBLISHED for a shorten.")
        String newStatus,
        @Schema(description = "The day charged: the first removed working day (week-offs skipped). Null when only "
                + "week-offs are removed.", nullable = true) LocalDate firstRemovedDay,
        @Schema(nullable = true) Instant shiftStartsAt,
        @Schema(description = "Hours left before that shift start, in whole minutes.", nullable = true)
        BigDecimal hoursBefore,
        @Schema(description = "The window's % for those hours.", example = "25.00") BigDecimal windowPercent,
        BigDecimal payRate,
        @Schema(description = "One booked worker's one-day wage.") BigDecimal oneDayWage,
        @Schema(description = "Workers booked that day (approved leave not counted).") int workersBooked,
        @Schema(description = "Booked workers on approved leave that day: not charged for.") int workersOnLeave,
        @Schema(description = "One per worker charged, by name; empty when there is no charge.") List<Share> shares,
        @Schema(description = "What the company will owe: the sum of the shares.", example = "1250.00")
        BigDecimal total,
        @Schema(description = "Send it back with the confirm.") String fingerprint,
        @Schema(description = "Plain lines that explain the figures, to show as they are.") List<String> notes
) {

    public static VacancyCancellationQuoteResponse from(VacancyCancellationQuoteView v) {
        return new VacancyCancellationQuoteResponse(v.vacancyId(), v.vacancyCode(), v.companyId(), v.vacancyType(),
                v.action(), v.currentEndDate(), v.lastKeptDay(), v.newStatus(), v.firstRemovedDay(),
                v.shiftStartsAt(), v.hoursBefore(), v.windowPercent(), v.payRate(), v.oneDayWage(),
                v.workersBooked(), v.workersOnLeave(),
                v.shares().stream().map(s -> new Share(s.vacancyApplicationId(), s.workerId(), s.workerCode(),
                        s.workerName(), s.amount())).toList(),
                v.total(), v.fingerprint(), v.notes());
    }

    /** One booked worker's share. */
    public record Share(UUID vacancyApplicationId, UUID workerId, String workerCode, String workerName,
                        BigDecimal amount) {
    }
}
