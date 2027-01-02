package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentEndedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/**
 * Flags the open day of an assignment that has just ended (plan §18 AO-Q3): a worker removed by the company,
 * auto-exited, or ended by an extension clash while checked in can't check out any more, so the day becomes a forgotten
 * check-out, pre-filled at its limit, for an approver to settle - see {@link AttendanceService#flagForgottenCheckouts}.
 *
 * <p>Shaped like {@code WorkerKycEventListener}: {@code @ApplicationModuleListener} runs it after the ending's
 * transaction commits, asynchronously, in its own transaction, tracked by Spring Modulith's event publication registry
 * (the {@code event_publication} table). A failure is logged and rethrown, so the publication is marked failed and the
 * outbox job delivers it again (step 1h-4); the flagging is safe to repeat. A day opened after this ran (a check-in or
 * manual entry racing the ending) is flagged by the hourly job.</p>
 *
 * <p><b>Its id is a stored contract.</b> Until 2 Jan 2027 it had no {@code id}, so Spring Modulith derived one from the
 * class and method names and stored it in {@code event_publication.listener_id}. {@link #ID} freezes that derived
 * value (plan §18 BC-10), so a publication still waiting under it is delivered even after this class moves or is
 * renamed. Never change it.</p>
 */
@Component
class VacancyAssignmentEndedListener {

    /**
     * This listener's id in {@code event_publication.listener_id}: the name Spring Modulith derived before the id was
     * fixed, kept as it was so the stored publications still match.
     */
    static final String ID = "in.anytimework.atwbackend.attendance.application.VacancyAssignmentEndedListener.on("
            + "in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentEndedEvent)";

    private static final Logger log = LoggerFactory.getLogger(VacancyAssignmentEndedListener.class);

    private final AttendanceService attendanceService;

    VacancyAssignmentEndedListener(AttendanceService attendanceService) {
        this.attendanceService = attendanceService;
    }

    @ApplicationModuleListener(id = ID)
    void on(VacancyAssignmentEndedEvent event) {
        try {
            int flagged = attendanceService.flagForgottenCheckouts(event.vacancyApplicationId());
            if (flagged > 0) {
                log.info("Assignment {} ended ({} at {}): flagged {} open day(s) as forgotten check-outs",
                        event.vacancyApplicationId(), event.reason(), event.endedAt(), flagged);
            }
        } catch (RuntimeException e) {
            log.error("Could not flag the open days of ended assignment {} ({}); the event is marked failed and the "
                    + "outbox job delivers it again", event.vacancyApplicationId(), event.reason(), e);
            throw e;
        }
    }
}
