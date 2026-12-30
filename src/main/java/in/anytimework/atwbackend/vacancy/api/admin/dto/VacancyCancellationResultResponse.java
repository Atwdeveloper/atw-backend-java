package in.anytimework.atwbackend.vacancy.api.admin.dto;

import in.anytimework.atwbackend.vacancy.application.VacancyCancellationResultView;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** A confirmed cancel or shorten (step 2h). */
public record VacancyCancellationResultResponse(
        @Schema(description = "The Cancellation Compensation record: GET /api/v1/admin/payroll/"
                + "cancellation-compensations/{id}.") UUID compensationId,
        @Schema(description = "AWAITING_PAYMENT, NO_CHARGE or VOIDED.") String status,
        BigDecimal total,
        int workersCharged,
        @Schema(description = "CANCEL or SHORTEN.") String action,
        @Schema(nullable = true) LocalDate lastKeptDay,
        String vacancyStatus,
        LocalDate vacancyEndDate,
        Instant confirmedAt,
        @Schema(description = "True when this requestId had already confirmed: nothing changed this time.")
        boolean alreadyConfirmed
) {

    public static VacancyCancellationResultResponse from(VacancyCancellationResultView v) {
        return new VacancyCancellationResultResponse(v.compensationId(), v.status(), v.total(), v.workersCharged(),
                v.action(), v.lastKeptDay(), v.vacancyStatus(), v.vacancyEndDate(), v.confirmedAt(),
                v.alreadyConfirmed());
    }
}
