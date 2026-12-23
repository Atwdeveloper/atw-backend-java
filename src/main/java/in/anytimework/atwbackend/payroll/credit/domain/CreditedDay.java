package in.anytimework.atwbackend.payroll.credit.domain;

import java.time.LocalDate;
import java.util.UUID;

/**
 * One day of one assignment that has at least one credit (any type, any status): the JPQL constructor projection of
 * {@link PayrollCreditRepository#findCreditedDays}. It never leaves the payroll module; attendance gets the dates
 * through {@code PayrollCreditIngestionService.creditedDates} (the credited-day lock, plan §18 AJ-16).
 */
public record CreditedDay(UUID vacancyApplicationId, LocalDate creditDate) {
}
