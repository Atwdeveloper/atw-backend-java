package in.anytimework.atwbackend.vacancy.application;

import in.anytimework.atwbackend.shared.kernel.ActorRef;
import in.anytimework.atwbackend.vacancy.domain.VacancyStatus;

import java.time.Instant;
import java.util.UUID;

/**
 * One row of a vacancy's immutable status-transition audit trail - mirrors
 * {@code company.application.CompanyStatusHistoryView}'s shape field-for-field, returned by
 * {@code VacancyService.listStatusHistory}. {@code changedBy} is resolved from
 * {@code VacancyStatusHistory.changedByAdminId} (null means SYSTEM - no transition this phase is
 * actually SYSTEM-triggered, but the id can still be null if the acting admin's identity was never
 * captured) via {@code identity.application.lookup.AdminActorLookupService}, batched once per page,
 * never once per row.
 */
public record VacancyStatusHistoryView(
        UUID id,
        VacancyStatus fromStatus,
        VacancyStatus toStatus,
        String reason,
        ActorRef changedBy,
        Instant changedAt
) {
}
