package in.anytimework.atwbackend.vacancy.application.lookup;

import in.anytimework.atwbackend.vacancy.domain.VacancyType;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Set;
import java.util.UUID;

/**
 * Minimal, cross-module-safe view of one {@code vacancy_application} row PLUS the scheduling-relevant
 * fields of its owning {@link in.anytimework.atwbackend.vacancy.domain.Vacancy} the attendance module's
 * online check-in/check-out/absence-derivation/trial-tracking engine needs - every field here answers one
 * specific computation that engine performs (grace-window late-arrival, overtime threshold, week-off-work
 * detection, trial-period pass/fail, day-1/missed-day expected-working-day derivation).
 *
 * <p><strong>Deliberately a SEPARATE record from {@link VacancyApplicationSummary}</strong>, not an
 * extension of it, even though both describe "one vacancy_application plus some Vacancy fields" and
 * several fields below are genuinely duplicated (e.g. {@code vacancyId}/{@code active}/
 * {@code shiftEndTime}) - a real-world artifact of this module being built by two separate, concurrently-
 * running agents against one shared schema contract with no way to coordinate mid-task (see this package's
 * {@code package-info.java} and {@link in.anytimework.atwbackend.attendance.domain.Attendance}'s own
 * Javadoc, in the OTHER agent's module, for the identical situation with the {@code attendance} table
 * itself). Flagged for the developer to consolidate the two lookups into one during the same later
 * integration pass.</p>
 */
public record VacancyScheduleSummary(
        UUID vacancyApplicationId,
        UUID vacancyId,
        UUID workerId,
        UUID companyId,
        boolean active,
        /** When this ACCEPTED assignment began (the application's {@code respondedAt}, falling back to
         * {@code createdAt} on the should-never-happen chance the former is null) - the attendance module's
         * own {@link java.time.Clock} converts this to a calendar date for day-1/missed-day purposes. */
        Instant assignmentStartedAt,
        VacancyType vacancyType,
        LocalTime shiftStartTime,
        LocalTime shiftEndTime,
        Set<DayOfWeek> weekOffDays,
        boolean overtimeAllowed,
        Integer overtimeMinimumHours,
        Integer trialPeriodDays,
        Integer trialPeriodHours,
        LocalDate vacancyEndDate
) {
}
