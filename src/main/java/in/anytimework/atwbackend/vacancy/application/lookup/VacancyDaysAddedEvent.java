package in.anytimework.atwbackend.vacancy.application.lookup;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

/**
 * A published vacancy's end date moved later, so it gained the days from {@code firstAddedDay} to
 * {@code lastAddedDay} (payroll redesign step 2h, plan §18 BB-9). Published in the update's transaction; the
 * attendance module draws Earned Leave again for leave days an earlier cancel or shorten had removed and that are
 * back now, once it commits.
 */
public record VacancyDaysAddedEvent(UUID vacancyId, LocalDate firstAddedDay, LocalDate lastAddedDay, Instant at) {

    public VacancyDaysAddedEvent {
        Objects.requireNonNull(vacancyId, "vacancyId");
        Objects.requireNonNull(firstAddedDay, "firstAddedDay");
        Objects.requireNonNull(lastAddedDay, "lastAddedDay");
        Objects.requireNonNull(at, "at");
    }
}
