package in.anytimework.atwbackend.payroll.festival.application;

import in.anytimework.atwbackend.payroll.festival.domain.FestivalStatus;

import java.time.LocalDate;
import java.util.UUID;

/**
 * The festival list's filters (payroll redesign step 2f); each is optional.
 *
 * @param from   festivals dated on or after this date
 * @param to     festivals dated on or before this date
 * @param status only this status; {@code null} for both
 */
public record FestivalSearchCriteria(UUID companyId, LocalDate from, LocalDate to, FestivalStatus status) {
}
