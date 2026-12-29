package in.anytimework.atwbackend.payroll.festival.application;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * One running vacancy a festival covers on its date, with what its pay terms on that date say about Festival Pay
 * (payroll redesign step 2f, plan §18 AY-3).
 *
 * @param festivalPayActive whether its version pays Festival Pay at all; when not, a worked festival pays no extra (a
 *                          Salary worker is still paid the day)
 * @param lowerLimit        the lowest multiplier its terms allow; {@code null} when Festival Pay is off
 * @param upperLimit        the highest multiplier its terms allow; {@code null} when Festival Pay is off
 * @param activeWorkers     the workers assigned to it today
 */
public record CoveredVacancy(UUID vacancyId, String vacancyCode, LocalDate startDate, LocalDate endDate,
                             boolean festivalPayActive, BigDecimal lowerLimit, BigDecimal upperLimit,
                             int activeWorkers) {
}
