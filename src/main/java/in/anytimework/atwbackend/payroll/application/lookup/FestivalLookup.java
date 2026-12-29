package in.anytimework.atwbackend.payroll.application.lookup;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * The company festival calendar, read by attendance (payroll redesign step 2f, plan §18 AY): which dates are festivals
 * for one vacancy, so a festival is a day off like a week-off (no absence, no auto-exit count, a Salary worker paid the
 * day) and a worked festival is sent to payroll with its festival.
 *
 * <p>Payroll owns the festivals; attendance depends on payroll, never the reverse. Only active festivals are returned.
 * A vacancy is covered by at most one active festival a date: the festival screens refuse a second.</p>
 */
public interface FestivalLookup {

    /**
     * The active festivals covering one vacancy from {@code from} to {@code to} (both included), by date.
     *
     * @param companyAddressId the vacancy's work site (a SITE festival covers the vacancies at its addresses)
     * @return an unmodifiable map; empty when none, or when {@code from} is after {@code to}
     */
    Map<LocalDate, FestivalDay> festivals(UUID companyId, UUID vacancyId, UUID companyAddressId, LocalDate from,
                                          LocalDate to);

    /** One active festival by id; empty when it doesn't exist or is deleted. */
    Optional<FestivalDay> festival(UUID festivalId);

    /**
     * One festival as crediting uses it.
     *
     * @param multiplier the Festival Pay multiplier, at least 1
     */
    record FestivalDay(UUID festivalId, UUID companyId, LocalDate date, String name, BigDecimal multiplier) {

        public FestivalDay {
            Objects.requireNonNull(festivalId, "festivalId");
            Objects.requireNonNull(companyId, "companyId");
            Objects.requireNonNull(date, "date");
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(multiplier, "multiplier");
        }
    }
}
