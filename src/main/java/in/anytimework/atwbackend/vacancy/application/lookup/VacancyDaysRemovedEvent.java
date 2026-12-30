package in.anytimework.atwbackend.vacancy.application.lookup;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

/**
 * A published vacancy lost days: an admin cancelled or shortened it for the company (payroll redesign step 2h, plan §18
 * BB). Published in the confirm's transaction; the attendance module gives back the Earned Leave drawn in advance for
 * the removed days once it commits (BB-7).
 *
 * @param lastKeptDay the vacancy's last kept day; {@code null} when no day was kept (a cancel before its first day)
 * @param oldEndDate  its end date before the change: the removed days run from the day after {@code lastKeptDay} (its
 *                    first day when none was kept) to this date
 */
public record VacancyDaysRemovedEvent(UUID vacancyId, LocalDate lastKeptDay, LocalDate oldEndDate, Instant at) {

    public VacancyDaysRemovedEvent {
        Objects.requireNonNull(vacancyId, "vacancyId");
        Objects.requireNonNull(oldEndDate, "oldEndDate");
        Objects.requireNonNull(at, "at");
    }
}
