package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.shared.exception.ApplicationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;

/**
 * Credits a day that became final (payroll redesign step 1h-3, plan §18 AP-4, AJ-10): hands each
 * {@link AttendanceDayFinalizedEvent} to {@link AttendanceDayCreditor#creditFromEvent}, which credits the day in its
 * own transaction, then releases the unpaid trial's held credits when the trial has just been passed, and last, on a
 * Salary assignment, checks the month-end adjustment of the day's month once that month's employed days have ended
 * (payroll redesign step 2b, R7d: a day of an ended month credited late changes what the month paid).
 *
 * <p>Shaped like {@link VacancyAssignmentEndedListener}: {@code @ApplicationModuleListener} runs it asynchronously after
 * the publishing transaction commits, tracked by Spring Modulith's event publication registry (the
 * {@code event_publication} table), so a credit is never lost when the process stops before it runs. Attendance owns
 * it because payroll may not depend on attendance (that would be a module cycle).</p>
 *
 * <p><b>No surrounding transaction</b> ({@link Propagation#NOT_SUPPORTED}): the routine runs several transactions that
 * must each commit on their own - the assignment lookup, the trial clock's REPEATABLE READ snapshot (which a joined
 * transaction would silently ignore), the day's own READ COMMITTED transaction, the release, which must read the
 * credit just committed, and the month check's own READ COMMITTED transaction, which must read them both. The
 * registry's completion interceptor wraps the method from outside, so the publication is still marked completed or
 * failed.</p>
 *
 * <p><b>Failures are never swallowed.</b> A business failure (for example a Payroll Setting that isn't set for the
 * day, or payroll refusing the month's month-end adjustment) is logged at WARN, anything else at ERROR, and both are
 * rethrown: the registry then marks the publication FAILED and the day waits for a retry (the outbox job resends it 15
 * to 30 minutes later, then less and less often; the nightly walk; or "retry now"; payroll redesign step 1h-4). A
 * resend of a day already credited only checks its month again. Swallowing one would mark the publication completed
 * and lose the retry. The day's write has already committed and answered the user either way.</p>
 *
 * <p><b>Stored contract.</b> {@link #ID} is saved in {@code event_publication.listener_id} and the event's class name
 * in {@code event_type}: never rename either without migrating the stored rows, or the publications still outstanding
 * are orphaned.</p>
 */
@Component
class AttendanceDayFinalizedListener {

    /** This listener's id in {@code event_publication.listener_id}; a stored contract (see the class Javadoc). */
    static final String ID = "attendance.credit-final-day";

    private static final Logger log = LoggerFactory.getLogger(AttendanceDayFinalizedListener.class);

    private final AttendanceDayCreditor creditor;

    AttendanceDayFinalizedListener(AttendanceDayCreditor creditor) {
        this.creditor = creditor;
    }

    @ApplicationModuleListener(id = ID, propagation = Propagation.NOT_SUPPORTED)
    void on(AttendanceDayFinalizedEvent event) {
        try {
            creditor.creditFromEvent(event);
        } catch (ApplicationException e) {
            log.warn("Couldn't credit attendance {} on {} for assignment {}, or check its month: {}",
                    event.attendanceId(), event.attendanceDate(), event.vacancyApplicationId(), e.getMessage());
            throw e;
        } catch (RuntimeException e) {
            log.error("Couldn't credit attendance {} on {} for assignment {}, or check its month; the publication "
                            + "stays incomplete", event.attendanceId(), event.attendanceDate(),
                    event.vacancyApplicationId(), e);
            throw e;
        }
    }
}
