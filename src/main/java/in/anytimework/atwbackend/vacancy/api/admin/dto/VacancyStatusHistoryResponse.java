package in.anytimework.atwbackend.vacancy.api.admin.dto;

import in.anytimework.atwbackend.shared.kernel.ActorRef;
import in.anytimework.atwbackend.vacancy.domain.VacancyStatus;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.util.UUID;

/**
 * One row of a vacancy's immutable status-transition audit trail - mirrors
 * {@code company.api.admin.dto.CompanyStatusHistoryResponse}'s shape field-for-field, built from
 * {@code vacancy.application.VacancyStatusHistoryView}.
 */
@Schema(description = "One status transition a vacancy has gone through.")
public record VacancyStatusHistoryResponse(
        UUID id,
        @Schema(nullable = true, description = "Null only for the very first row (creation itself has no 'from').") VacancyStatus fromStatus,
        VacancyStatus toStatus,
        @Schema(nullable = true) String reason,
        ActorRef changedBy,
        Instant changedAt
) {
}
