package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.payroll.application.lookup.MonthEndAdjustmentTrigger;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Objects;
import java.util.UUID;
import in.anytimework.atwbackend.attendance.correction.application.AttendanceCorrectionService;
import in.anytimework.atwbackend.attendance.leave.application.LeaveApplicationService;

/**
 * A fact of a past day of a Salary assignment's month changed after the payroll walk may have checked the month, so
 * its Fixed-mode month-end adjustment must be checked again (payroll redesign step 2b, plan §18 AU-8, rules R7b and
 * R7c). Published inside the transaction that changed the day:
 * <ul>
 *   <li>{@code CORRECTION}: an approved correction of a credited day
 *       ({@link AttendanceCorrectionService#approveLocked}), for the corrected day's month. A settled assignment is
 *       never walked again, yet it may be corrected (AS-14), so this is the only check such a month gets;</li>
 *   <li>{@code EL_DRAW}: a leave approval that drew Earned Leave for a day before today
 *       ({@code LeaveApplicationService#applyElIfEligible}), for the leave day's month: the day turns from an unpaid
 *       absence into paid leave, possibly after the walk passed it.</li>
 * </ul>
 *
 * <p>Spring Modulith's event publication registry (the {@code event_publication} table, the transactional outbox the
 * day-final event uses too) stores it in that transaction and hands it to {@link SalaryMonthChangedListener} only after
 * the transaction commits: a change that rolls back publishes nothing. The listener trusts only the assignment and the
 * month: it reads the facts again when it checks, and payroll posts only the difference from what it already posted, so
 * an event that arrives late, twice, or after another check already caught the change posts nothing more.</p>
 *
 * <p><b>Stored contract.</b> This class's fully-qualified name is saved in {@code event_publication.event_type} and its
 * fields in {@code serialized_event}: never rename, move or reshape it without migrating the stored rows, or the
 * publications still outstanding can't be read back. That is why the month and the cause are kept as a plain date
 * and a plain name.</p>
 *
 * @param eventId              a fresh id per event, so no two serialized events are ever equal: the registry finds a
 *                             publication by its listener and its serialized event, and two changes of one month under
 *                             a fixed clock would otherwise store the same text twice
 * @param vacancyApplicationId the Salary assignment whose month changed
 * @param workMonth            the first day of the work month to check
 * @param cause                what changed it, a {@link MonthEndAdjustmentTrigger} name: {@code CORRECTION} or
 *                             {@code EL_DRAW}
 */
public record SalaryMonthChangedEvent(UUID eventId, UUID vacancyApplicationId, LocalDate workMonth, String cause) {

    public SalaryMonthChangedEvent {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(vacancyApplicationId, "vacancyApplicationId");
        Objects.requireNonNull(workMonth, "workMonth");
        Objects.requireNonNull(cause, "cause");
    }

    /**
     * The event for {@code workMonth} of the assignment, with a new {@link #eventId}: one per publish, never reused.
     *
     * @throws IllegalArgumentException for a cause other than {@code CORRECTION} or {@code EL_DRAW} (the walk and the
     *                                  day-final event check a month directly, never through this event)
     */
    public static SalaryMonthChangedEvent of(UUID vacancyApplicationId, YearMonth workMonth,
                                             MonthEndAdjustmentTrigger cause) {
        Objects.requireNonNull(workMonth, "workMonth");
        Objects.requireNonNull(cause, "cause");
        if (cause != MonthEndAdjustmentTrigger.CORRECTION && cause != MonthEndAdjustmentTrigger.EL_DRAW) {
            throw new IllegalArgumentException("A Salary month is announced changed by a correction or an Earned Leave "
                    + "draw, not " + cause);
        }
        return new SalaryMonthChangedEvent(UUID.randomUUID(), vacancyApplicationId, workMonth.atDay(1), cause.name());
    }
}
