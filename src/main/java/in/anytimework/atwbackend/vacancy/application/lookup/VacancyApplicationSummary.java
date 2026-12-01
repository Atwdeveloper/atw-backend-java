package in.anytimework.atwbackend.vacancy.application.lookup;

import in.anytimework.atwbackend.vacancy.domain.VacancyType;

import java.time.LocalTime;
import java.util.UUID;

/**
 * Minimal, cross-module-safe view of one {@code vacancy_application} row PLUS the handful of its owning
 * {@code Vacancy}'s own fields another module genuinely needs - deliberately a flattened, denormalized
 * shape (never a nested {@code VacancySummary} object) since every field here answers one specific
 * external question, not "give me the vacancy": {@code companyId} (EL balance is scoped per worker-per-
 * company - see {@code attendance.domain.WorkerElBalance}), {@code vacancyType} (only a {@code SALARY}
 * vacancy's leave can ever be EL-covered, per the governing spec), {@code shiftStartTime}/
 * {@code shiftEndTime} TOGETHER (not {@code shiftEndTime} alone - a night shift spans midnight and
 * "belongs to the date it starts" per the governing spec, so resolving the scheduled shift-end INSTANT
 * for a given {@code attendanceDate} needs the start time too, to tell whether the end time falls on that
 * same date or the next one - the "never move a forgotten check-out LATER than scheduled end" ceiling a
 * different module enforces).
 *
 * <p>{@code active} re-exposes {@code VacancyApplication}'s own "is this ACCEPTED assignment still
 * ongoing" fact ({@code status == ACCEPTED && assignmentEndedAt == null} - see that entity's class
 * Javadoc) as a plain boolean, the same "never leak the richer domain shape across the boundary"
 * reasoning every other {@code *Summary} in this codebase already follows.</p>
 */
public record VacancyApplicationSummary(
        UUID id,
        UUID vacancyId,
        UUID workerId,
        UUID companyId,
        VacancyType vacancyType,
        LocalTime shiftStartTime,
        LocalTime shiftEndTime,
        boolean active
) {
}
