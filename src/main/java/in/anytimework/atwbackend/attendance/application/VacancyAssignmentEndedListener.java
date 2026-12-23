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
 * (the {@code event_publication} table). A failure is logged and rethrown, so the publication stays incomplete and is
 * delivered again on the next restart; the flagging is safe to repeat. A day opened after this ran (a check-in or manual
 * entry racing the ending) is left to step 1h-4's hourly job.</p>
 */
@Component
class VacancyAssignmentEndedListener {

    private static final Logger log = LoggerFactory.getLogger(VacancyAssignmentEndedListener.class);

    private final AttendanceService attendanceService;

    VacancyAssignmentEndedListener(AttendanceService attendanceService) {
        this.attendanceService = attendanceService;
    }

    @ApplicationModuleListener
    void on(VacancyAssignmentEndedEvent event) {
        try {
            int flagged = attendanceService.flagForgottenCheckouts(event.vacancyApplicationId());
            if (flagged > 0) {
                log.info("Assignment {} ended ({} at {}): flagged {} open day(s) as forgotten check-outs",
                        event.vacancyApplicationId(), event.reason(), event.endedAt(), flagged);
            }
        } catch (RuntimeException e) {
            log.error("Could not flag the open days of ended assignment {} ({}); the event stays incomplete and is "
                    + "delivered again on the next restart", event.vacancyApplicationId(), event.reason(), e);
            throw e;
        }
    }
}
