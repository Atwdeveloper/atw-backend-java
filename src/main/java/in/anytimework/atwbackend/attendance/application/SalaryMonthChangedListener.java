package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.attendance.application.AttendanceDayCreditor.AssignmentPayContext;
import in.anytimework.atwbackend.payroll.application.lookup.MonthEndAdjustmentTrigger;
import in.anytimework.atwbackend.shared.exception.ApplicationException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentLookupService;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentSummary;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;

import java.time.YearMonth;
import java.util.UUID;

/**
 * Checks a Salary month's month-end adjustment again after a past day of it changed (payroll redesign step 2b, plan
 * §18 AU-8, rules R7b and R7c): hands each {@link SalaryMonthChangedEvent} - an approved correction, or an Earned Leave
 * draw for a past day - to {@link #postForAssignment}, which checks the month through {@link SalaryMonthPoster}.
 * Payroll posts only the difference from what it already posted for the month, into the first month that isn't
 * released.
 *
 * <p>Shaped like {@link AttendanceDayFinalizedListener}: {@code @ApplicationModuleListener} runs it asynchronously
 * after the publishing transaction commits, tracked by Spring Modulith's event publication registry (the
 * {@code event_publication} table), so a check is never lost when the process stops before it runs. Attendance owns it
 * because payroll may not depend on attendance (that would be a module cycle).</p>
 *
 * <p><b>No surrounding transaction</b> ({@link Propagation#NOT_SUPPORTED}): the routine runs several transactions that
 * must each commit on their own - the assignment lookup, the trial clock's REPEATABLE READ snapshot (which a joined
 * transaction would silently ignore), the release of a passed trial's held credits, and the month check's own READ
 * COMMITTED transaction. The registry's completion interceptor wraps the method from outside, so the publication is
 * still marked completed or failed.</p>
 *
 * <p><b>Failures are never swallowed.</b> A business failure (payroll's safety check refusing to post, R12: a date
 * counted as an unpaid absence still has a paying Salary day) is logged at WARN, anything else at ERROR, and both are
 * rethrown: the registry then marks the publication FAILED and the outbox job resends it (15 to 30 minutes later, then
 * less and less often, about 8 tries), after which it is dead-lettered. Swallowing one would mark the publication
 * completed and lose the retry. A settled assignment is never walked again, so for it this event is the only check;
 * an assignment still walked is also checked by the walk at the month's last employed day. Safe to run more than once,
 * also at the same time as the walk: payroll checks each assignment-month under the assignment's payroll lock.</p>
 *
 * <p><b>Stored contract.</b> {@link #ID} is saved in {@code event_publication.listener_id} and the event's class name
 * in {@code event_type}: never rename either without migrating the stored rows, or the publications still outstanding
 * are orphaned.</p>
 */
@Component
class SalaryMonthChangedListener {

    /** This listener's id in {@code event_publication.listener_id}; a stored contract (see the class Javadoc). */
    static final String ID = "attendance.salary-month-changed";

    private static final Logger log = LoggerFactory.getLogger(SalaryMonthChangedListener.class);

    private final AttendanceDayCreditor creditor;
    private final SalaryMonthPoster poster;
    private final VacancyAssignmentLookupService assignmentLookup;

    SalaryMonthChangedListener(AttendanceDayCreditor creditor, SalaryMonthPoster poster,
                               VacancyAssignmentLookupService assignmentLookup) {
        this.creditor = creditor;
        this.poster = poster;
        this.assignmentLookup = assignmentLookup;
    }

    @ApplicationModuleListener(id = ID, propagation = Propagation.NOT_SUPPORTED)
    void on(SalaryMonthChangedEvent event) {
        try {
            postForAssignment(event.vacancyApplicationId(), YearMonth.from(event.workMonth()),
                    MonthEndAdjustmentTrigger.valueOf(event.cause()));
        } catch (ApplicationException e) {
            log.warn("Couldn't check the month-end adjustment of assignment {} for {} ({}): {}",
                    event.vacancyApplicationId(), YearMonth.from(event.workMonth()), event.cause(), e.getMessage());
            throw e;
        } catch (RuntimeException e) {
            log.error("Couldn't check the month-end adjustment of assignment {} for {} ({}); the publication stays "
                    + "incomplete", event.vacancyApplicationId(), YearMonth.from(event.workMonth()), event.cause(), e);
            throw e;
        }
    }

    /**
     * Checks one Salary assignment-month, the way the day-final event's routine checks a day: reads the assignment,
     * works out its context OUTSIDE any transaction ({@link AttendanceDayCreditor#contextFor} reads the trial clock),
     * releases a passed unpaid trial's held credits first (so the month's Salary days aren't HELD when the adjustment
     * follows their state), checks the month ({@link SalaryMonthPoster#post}), then releases the held credits if the
     * trial is passed now ({@link AttendanceDayCreditor#releaseHeldCreditsIfTrialPassed}). An assignment that no longer
     * exists, was never accepted, or isn't paid by Salary has no month to check: nothing happens. Run outside any
     * transaction (the listener has none).
     *
     * @throws RuntimeException whatever the check threw (nothing was saved for the month); the listener rethrows it
     */
    void postForAssignment(UUID vacancyApplicationId, YearMonth month, MonthEndAdjustmentTrigger trigger) {
        VacancyAssignmentSummary assignment;
        try {
            assignment = assignmentLookup.get(vacancyApplicationId);
        } catch (ResourceNotFoundException e) {
            log.debug("Assignment {} no longer exists: no month-end adjustment to check for {}", vacancyApplicationId,
                    month);
            return;
        }
        if (!assignment.active() && assignment.assignmentEndedAt() == null) {
            return; // never accepted: it has no employed day
        }
        if (assignment.vacancyType() != VacancyType.SALARY) {
            return; // only a Salary month has an adjustment (R2)
        }
        AssignmentPayContext ctx = creditor.contextFor(assignment);
        creditor.releaseHeldCreditsOfPassedTrial(ctx);
        poster.post(ctx, month, trigger);
        creditor.releaseHeldCreditsIfTrialPassed(ctx);
    }
}
