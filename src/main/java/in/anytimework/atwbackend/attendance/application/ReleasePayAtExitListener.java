package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.payroll.application.lookup.PayrollCreditIngestionService;
import in.anytimework.atwbackend.shared.exception.ApplicationException;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentEndedEvent;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentLookupService;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentSummary;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;

/**
 * Releases a Salary worker's Pending pay when their assignment ends (payroll redesign step 1i, plan §18 AJ-21; spec
 * §9.3 "pending money released immediately"): hands each {@link VacancyAssignmentEndedEvent} of a Salary assignment to
 * {@link PayrollCreditIngestionService#releaseAtExit} with no end date, so everything the assignment has earned becomes
 * Released at once, and a day credited later (a forgotten check-out approved after the exit, say) starts Released too.
 * Every ending counts the same: removed by the company, auto-exited, a day-one no-show, an extension clash. Daily,
 * Hourly and Piece Rate pay is already Released when it is credited, so their endings change nothing here.
 *
 * <p>Shaped like {@link AttendanceDayFinalizedListener}: {@code @ApplicationModuleListener} runs it asynchronously after
 * the ending's transaction commits, tracked by Spring Modulith's event publication registry (the
 * {@code event_publication} table), so a release is never lost when the process stops before it runs. Attendance owns
 * it because payroll may not depend on vacancy (payroll is told the assignment's id, and attendance reads its type).
 * It runs beside {@link VacancyAssignmentEndedListener}, which flags the assignment's open day: the two don't depend on
 * each other.</p>
 *
 * <p><b>No surrounding transaction</b> ({@link Propagation#NOT_SUPPORTED}): the assignment lookup and the release each
 * run their own transaction, and the release must be a READ COMMITTED one of its own. The registry's completion
 * interceptor wraps the method from outside, so the publication is still marked completed or failed.</p>
 *
 * <p><b>Failures are never swallowed.</b> A business failure is logged at WARN, anything else at ERROR, and both are
 * rethrown: the registry then marks the publication FAILED and the outbox job resends it (15 to 30 minutes later, then
 * less and less often). The nightly payroll walk also releases an ended Salary assignment's pay before it settles it,
 * so a release is never missed for good. Safe to run more than once, also at the same time as the walk: payroll
 * releases each assignment under its own lock and records the exit once.</p>
 *
 * <p><b>Stored contract.</b> {@link #ID} is saved in {@code event_publication.listener_id} and the event's class name
 * in {@code event_type}: never rename either without migrating the stored rows, or the publications still outstanding
 * are orphaned.</p>
 */
@Component
class ReleasePayAtExitListener {

    /** This listener's id in {@code event_publication.listener_id}; a stored contract (see the class Javadoc). */
    static final String ID = "attendance.release-pay-at-exit";

    private static final Logger log = LoggerFactory.getLogger(ReleasePayAtExitListener.class);

    private final VacancyAssignmentLookupService assignmentLookup;
    private final PayrollCreditIngestionService payroll;

    ReleasePayAtExitListener(VacancyAssignmentLookupService assignmentLookup, PayrollCreditIngestionService payroll) {
        this.assignmentLookup = assignmentLookup;
        this.payroll = payroll;
    }

    @ApplicationModuleListener(id = ID, propagation = Propagation.NOT_SUPPORTED)
    void on(VacancyAssignmentEndedEvent event) {
        try {
            VacancyAssignmentSummary assignment = assignmentLookup.get(event.vacancyApplicationId());
            if (assignment.vacancyType() != VacancyType.SALARY) {
                return;
            }
            payroll.releaseAtExit(event.vacancyApplicationId(), null);
        } catch (ApplicationException e) {
            log.warn("Couldn't release the pay of assignment {} at its exit: {}", event.vacancyApplicationId(),
                    e.getMessage());
            throw e;
        } catch (RuntimeException e) {
            log.error("Couldn't release the pay of assignment {} at its exit; the publication stays incomplete",
                    event.vacancyApplicationId(), e);
            throw e;
        }
    }
}
