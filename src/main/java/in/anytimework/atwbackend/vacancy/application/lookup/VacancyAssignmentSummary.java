package in.anytimework.atwbackend.vacancy.application.lookup;

import in.anytimework.atwbackend.vacancy.domain.AssignmentEndedReason;
import in.anytimework.atwbackend.vacancy.domain.PayoutFrequency;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Set;
import java.util.UUID;

/**
 * The single, cross-module-safe view of one {@code vacancy_application} row plus every field of its
 * owning {@code Vacancy} that another module has needed so far - attendance's online check-in/check-out/
 * absence-derivation/trial-tracking engine, its manual-entry/leave/report side, and now the payroll
 * engine's per-credit wage computation. Consolidates what were, until this phase, two independently-grown
 * near-duplicate records ({@code VacancyScheduleSummary}, {@code VacancyApplicationSummary}) - both
 * originally built by separate concurrently-running agents against one shared schema contract with no way
 * to coordinate mid-task (see the former {@code Attendance}/{@code AttendanceFact} entity duplication for
 * the identical situation, resolved the same way). A third near-duplicate for payroll's own needs would
 * have repeated the same mistake, so this consolidation folds all three call sites onto one record instead.
 *
 * <p>Deliberately a flattened, denormalized shape (never a nested "give me the Vacancy" object) - every
 * field here answers one specific external question a consuming module has needed answered; a field this
 * record doesn't carry is one no consumer has needed yet, not an oversight.</p>
 *
 * <p>{@code designationId}/{@code companyAddressId} were ADDED this phase, appended last to minimize the
 * diff against every existing positional-constructor call site: the payroll-credit engine must resolve
 * minimum wage and the pf/esic/gratuity-enabled toggles the SAME way {@code VacancyService.publish} does
 * (designation's {@code skillCategoryId} + the posting address's {@code stateId}), and neither id was
 * previously exposed here. Both are plain UUIDs into other modules, same convention as every other id
 * field on this record.</p>
 *
 * <p>Payroll redesign step 1e removed the old per-vacancy bonus %, EL and overtime multiplier/minimum hours/base:
 * they are the vacancy's locked pay terms in payroll now (overtime's "starts after" hours through
 * {@code VacancyPayTermsService.overtimeStartsAfterHours}).</p>
 *
 * <p>Payroll redesign step 1f APPENDED {@code vacancyStartDate}, {@code assignmentEndedAt},
 * {@code assignmentEndedReason}, {@code lunchDurationMinutes} and {@code lunchPaid} (last, in that order, so existing
 * positional constructor calls only grow at the end). The payroll credit sweep needs them to work out the employed
 * window (from day 1, {@link #firstEmployedDay}, to the leaving day, which depends on how the assignment ended) and the
 * shift's paid hours (the shift minus an unpaid lunch).</p>
 *
 * <p>Day 1 (plan §18 AO-Q4) is the first shift whose check-in window was still open when the worker was accepted, never
 * dated before the acceptance date: {@link #firstEmployedDay} and {@link #firstWorkingDay} give it, through the shared
 * {@link ShiftCalendar}, to the check-in, the close-out, manual entry, the payroll sweep and the vacancy's extension
 * check alike.</p>
 *
 * <p>Payroll redesign step 1h-3 APPENDED {@code payrollSettledAt} (last, so existing positional constructor calls only
 * grow at the end): attendance refuses manual entries and units on an assignment whose pay is settled (plan §18 AP-1),
 * reading it through this lookup. The vacancy module still never depends on attendance.</p>
 */
public record VacancyAssignmentSummary(
        UUID vacancyApplicationId,
        UUID vacancyId,
        UUID workerId,
        UUID companyId,
        /** {@code status == ACCEPTED && assignmentEndedAt == null} - see {@code VacancyApplication}'s own class Javadoc. */
        boolean active,
        /**
         * When the worker was accepted (the application's {@code respondedAt}, falling back to {@code createdAt}). Day 1
         * comes from it: {@link #firstEmployedDay}.
         */
        Instant assignmentStartedAt,
        VacancyType vacancyType,
        LocalTime shiftStartTime,
        LocalTime shiftEndTime,
        Set<DayOfWeek> weekOffDays,
        BigDecimal payRate,
        boolean overtimeAllowed,
        PayoutFrequency payoutFrequency,
        Integer trialPeriodDays,
        Integer trialPeriodHours,
        boolean trialPeriodPaid,
        boolean autoRefillEnabled,
        LocalDate vacancyEndDate,
        UUID designationId,
        UUID companyAddressId,
        /**
         * The vacancy's first shift date. A worker can be accepted before the vacancy starts; their day 1 is then this
         * date ({@link #firstEmployedDay}).
         */
        LocalDate vacancyStartDate,
        /** When this assignment ended; null while it is still active (then {@code active} is true for an ACCEPTED row). */
        Instant assignmentEndedAt,
        /**
         * Why this assignment ended; null while it is still active. Payroll reads it to find the worker's leaving day
         * (for example a day-1 no-show earns nothing, an auto-exit ends on the absence that triggered it).
         */
        AssignmentEndedReason assignmentEndedReason,
        /** Length of the shift's lunch break, in minutes. */
        int lunchDurationMinutes,
        /**
         * Whether that lunch break is paid. With {@code lunchDurationMinutes} it gives the shift's paid hours: the
         * scheduled shift minus the lunch when the lunch is unpaid.
         */
        boolean lunchPaid,
        /**
         * When payroll settled this assignment (the application's {@code payroll_settled_at}, V75: every employed day
         * credited, no held unpaid-trial credit left); null while it isn't settled. Attendance refuses manual entries and
         * units for any day of a settled assignment (plan §18 AP-1); a day already credited is changed only by a
         * correction request, which a settled assignment still allows (payroll redesign step 2a-2, AS-14). Extending
         * the vacancy's end date clears it again for an assignment that hasn't ended, and the refusal lifts with it.
         */
        Instant payrollSettledAt
) {

    /**
     * Day 1 of this assignment (plan §18 AO-Q4): the first shift whose check-in window was still open when the worker was
     * accepted - the acceptance date, or the vacancy's start date when that is later, or the next date when that shift
     * had already ended. Never dated before the acceptance date ({@link ShiftCalendar#firstEmployedDay}). It may be
     * after {@link #vacancyEndDate()}: the assignment then has no employed day at all.
     *
     * @param zone the application clock's zone, in which shift dates are read
     */
    public LocalDate firstEmployedDay(ZoneId zone) {
        return ShiftCalendar.firstEmployedDay(assignmentStartedAt, vacancyStartDate, shiftStartTime, shiftEndTime, zone);
    }

    /**
     * The first employed day that is not a week-off day: the shift a worker who never comes is a day-1 no-show on.
     * {@code null} when there is none - every day of the week is a week-off, or it falls after
     * {@link #vacancyEndDate()}.
     *
     * @param zone the application clock's zone, in which shift dates are read
     */
    public LocalDate firstWorkingDay(ZoneId zone) {
        LocalDate first = ShiftCalendar.firstWorkingDayOnOrAfter(firstEmployedDay(zone), weekOffDays);
        return first == null || (vacancyEndDate != null && first.isAfter(vacancyEndDate)) ? null : first;
    }
}
