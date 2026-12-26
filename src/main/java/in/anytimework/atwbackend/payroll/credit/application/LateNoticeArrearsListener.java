package in.anytimework.atwbackend.payroll.credit.application;

import in.anytimework.atwbackend.payroll.statutory.application.StatutoryLateNoticeSavedEvent;
import in.anytimework.atwbackend.shared.exception.ApplicationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;

/**
 * Posts a late government notice's arrears right after the notice is saved (payroll redesign step 2a-3, plan §18
 * AS-22, AT-5): hands each {@link StatutoryLateNoticeSavedEvent} to {@link LateNoticeArrearsServiceImpl#runPass},
 * which works the notice's days through, each in its own transaction.
 *
 * <p>Shaped like {@code attendance.application.AttendanceDayFinalizedListener}: {@code @ApplicationModuleListener} runs
 * it asynchronously after the save's transaction commits, tracked by Spring Modulith's event publication registry (the
 * {@code event_publication} table), so a notice's pass is never lost when the process stops before it runs; the
 * nightly job's last step ({@code Arrears}) runs every notice still pending anyway.</p>
 *
 * <p><b>No surrounding transaction</b> ({@link Propagation#NOT_SUPPORTED}): a pass runs many short transactions that
 * must each commit on their own (the notice's row, then one per day: plan §18 AT-15), which one surrounding
 * transaction would turn into a single long one. The registry's completion interceptor wraps the method from outside,
 * so the publication is still marked completed or failed.</p>
 *
 * <p><b>Failures are never swallowed.</b> A day that fails inside the pass is counted and leaves the notice PENDING for
 * the next night, so the pass itself completes. A failure of the pass itself (the statutory version can't be read, the
 * notice's row can't be written) is logged at WARN for a business failure, at ERROR for anything else, and rethrown:
 * the registry then marks the publication FAILED and the pass waits for a retry (the outbox job resends it, or the
 * nightly step runs the notice). Swallowing one would mark the publication completed and lose the retry. The notice is
 * saved either way.</p>
 *
 * <p><b>Stored contract.</b> {@link #ID} is saved in {@code event_publication.listener_id} and the event's class name
 * in {@code event_type}: never rename either without migrating the stored rows, or the publications still outstanding
 * are orphaned.</p>
 */
@Component
class LateNoticeArrearsListener {

    /** This listener's id in {@code event_publication.listener_id}; a stored contract (see the class Javadoc). */
    static final String ID = "payroll.late-notice-arrears";

    private static final Logger log = LoggerFactory.getLogger(LateNoticeArrearsListener.class);

    private final LateNoticeArrearsServiceImpl service;

    LateNoticeArrearsListener(LateNoticeArrearsServiceImpl service) {
        this.service = service;
    }

    @ApplicationModuleListener(id = ID, propagation = Propagation.NOT_SUPPORTED)
    void on(StatutoryLateNoticeSavedEvent event) {
        try {
            LateNoticeArrearsServiceImpl.LateNoticeRunResult result = service.runPass(
                    event.statutoryCategoryVersionId());
            log.info("Late notice {} arrears pass after its save: {} ({} day(s) posted, {} credit(s), {} line(s) not"
                            + " automatic, {} failed)", event.statutoryCategoryVersionId(), result.status(),
                    result.daysPosted(), result.creditsPosted(), result.linesNotAutomatic(), result.daysFailed());
        } catch (ApplicationException e) {
            log.warn("Couldn't run the arrears pass of late notice {}: {}", event.statutoryCategoryVersionId(),
                    e.getMessage());
            throw e;
        } catch (RuntimeException e) {
            log.error("Couldn't run the arrears pass of late notice {}; the publication stays incomplete",
                    event.statutoryCategoryVersionId(), e);
            throw e;
        }
    }
}
