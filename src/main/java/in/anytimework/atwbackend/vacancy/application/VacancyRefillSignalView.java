package in.anytimework.atwbackend.vacancy.application;

import in.anytimework.atwbackend.vacancy.domain.AssignmentEndedReason;
import in.anytimework.atwbackend.vacancy.domain.VacancyRefillSignalStatus;

import java.time.Instant;
import java.util.UUID;

/**
 * Read view of one {@code vacancy_refill_signal} row, with its owning vacancy's code batch-resolved
 * (never its company's NAME - that would be a cross-module read this endpoint does not need; the caller
 * already filters by {@code companyId} directly) - see {@code VacancyRefillSignalService#listOpen}.
 */
public record VacancyRefillSignalView(
        UUID id,
        UUID vacancyId,
        String vacancyCode,
        UUID companyId,
        Instant triggeredAt,
        AssignmentEndedReason triggeredReason,
        VacancyRefillSignalStatus status,
        Instant closedAt,
        Instant createdAt
) {
}
