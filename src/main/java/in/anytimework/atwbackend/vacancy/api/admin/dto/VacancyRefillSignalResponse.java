package in.anytimework.atwbackend.vacancy.api.admin.dto;

import in.anytimework.atwbackend.vacancy.domain.AssignmentEndedReason;
import in.anytimework.atwbackend.vacancy.domain.VacancyRefillSignalStatus;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.util.UUID;

/**
 * One {@code vacancy_refill_signal} row - built from {@code vacancy.application.VacancyRefillSignalView}.
 * This is a data-visibility endpoint only; nothing here triggers any outreach or notification (see
 * {@code VacancyRefillSignalService}'s own class Javadoc for why that engine is out of scope this round).
 */
@Schema(description = "A vacancy currently flagged as needing a replacement worker (auto-refill signal).")
public record VacancyRefillSignalResponse(
        UUID id,
        UUID vacancyId,
        String vacancyCode,
        UUID companyId,
        Instant triggeredAt,
        @Schema(description = "Why the worker's assignment ended, triggering this signal.") AssignmentEndedReason triggeredReason,
        VacancyRefillSignalStatus status,
        @Schema(nullable = true, description = "Null while still OPEN.") Instant closedAt,
        Instant createdAt
) {
}
