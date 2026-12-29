package in.anytimework.atwbackend.payroll.festival.application;

import in.anytimework.atwbackend.payroll.festival.domain.FestivalScope;
import in.anytimework.atwbackend.payroll.festival.domain.FestivalStatus;
import in.anytimework.atwbackend.shared.kernel.ActorRef;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * One company festival as the screens show it (payroll redesign step 2f).
 *
 * @param companyName the company's name; {@code null} when it can't be read
 * @param siteIds     a SITE festival's addresses (sorted); empty otherwise
 * @param vacancyIds  a VACANCY festival's vacancies (sorted); empty otherwise
 * @param editable    whether it can still be changed or deleted: active, and dated tomorrow or later (India time)
 */
public record FestivalView(UUID id, UUID companyId, String companyName, LocalDate date, String name,
                           BigDecimal multiplier, FestivalScope scope, List<UUID> siteIds, List<UUID> vacancyIds,
                           FestivalStatus status, boolean editable, ActorRef createdBy, Instant createdAt,
                           ActorRef updatedBy, Instant updatedAt, ActorRef deletedBy, Instant deletedAt) {
}
