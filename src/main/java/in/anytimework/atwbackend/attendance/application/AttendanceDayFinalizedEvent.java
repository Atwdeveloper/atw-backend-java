package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.attendance.domain.Attendance;

import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

/**
 * A day just became final, or got a decision that pays it more (payroll redesign step 1h-3, plan §18 AP-4, AJ-10, AL-3,
 * AO-1): it has a credit to make now. Published by {@link AttendanceService#publishIfFinal} inside the transaction that
 * wrote the day (a check-out, an approval or a rejection, a manual entry, units), after the write and with the day's row
 * still locked, and only for a worked day with a credit to make ({@link DayPayStatus#creditable()}). An unworked
 * week-off is never announced: a Salary one is paid by the payroll walk, like a week-off with no row (plan §18 AP-3).
 *
 * <p>Spring Modulith's event publication registry (the {@code event_publication} table, the same transactional outbox
 * as the email and KYC events) stores it in that transaction and hands it to {@link AttendanceDayFinalizedListener}
 * only after the transaction commits: a write that rolls back publishes nothing. The listener's routine
 * ({@link AttendanceDayCreditor#creditFromEvent}) trusts only the two ids and reads the day again under its lock, so an
 * event that arrives late, twice, or after the day changed again is harmless: payroll makes only the credits the day
 * doesn't have yet.</p>
 *
 * <p><b>Stored contract.</b> This class's fully-qualified name is saved in {@code event_publication.event_type} and its
 * fields in {@code serialized_event}: never rename, move or reshape it without migrating the stored rows, or the
 * publications still outstanding can't be read back.</p>
 *
 * @param eventId              a fresh id per event, so no two serialized events are ever equal: the registry finds a
 *                             publication by its listener and its serialized event, and two writes of one day under a
 *                             fixed clock would otherwise store the same text twice
 * @param attendanceId         the day's attendance row (the only fact the routine trusts, with the assignment)
 * @param vacancyApplicationId the assignment the day belongs to
 * @param attendanceDate       the day's date: for logs, for reading the outbox, and to pick the month whose Fixed
 *                             month-end adjustment a late credit re-checks (step 2b); never for crediting
 */
public record AttendanceDayFinalizedEvent(UUID eventId, UUID attendanceId, UUID vacancyApplicationId,
                                          LocalDate attendanceDate) {

    public AttendanceDayFinalizedEvent {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(attendanceId, "attendanceId");
        Objects.requireNonNull(vacancyApplicationId, "vacancyApplicationId");
        Objects.requireNonNull(attendanceDate, "attendanceDate");
    }

    /** The event for {@code day}, with a new {@link #eventId}: one per publish, never reused. */
    static AttendanceDayFinalizedEvent of(Attendance day) {
        return new AttendanceDayFinalizedEvent(UUID.randomUUID(), day.getId(), day.getVacancyApplicationId(),
                day.getAttendanceDate());
    }
}
