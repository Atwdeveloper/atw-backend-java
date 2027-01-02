package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentLookupService;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyDaysAddedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;

import java.util.UUID;
import in.anytimework.atwbackend.attendance.leave.application.LeaveApplicationService;

/**
 * Draws Earned Leave again for leave days an extension brought back after a cancel or shorten had removed them
 * (payroll redesign step 2h, plan §18 BB-9; {@link LeaveApplicationService#redrawEarnedLeaveForRestoredDays}).
 *
 * <p>Shaped like {@link VacancyDaysRemovedListener}: asynchronous after the update commits, tracked by the event
 * publication registry, each assignment in its own transaction; a failure is logged and rethrown so the outbox job
 * delivers it again (safe to repeat). {@link #ID} is a stored contract in {@code event_publication.listener_id}: never
 * rename it.</p>
 */
@Component
class VacancyDaysAddedListener {

    /** This listener's id in {@code event_publication.listener_id}; a stored contract. */
    static final String ID = "attendance.redraw-el-for-restored-days";

    private static final Logger log = LoggerFactory.getLogger(VacancyDaysAddedListener.class);

    private final VacancyAssignmentLookupService assignmentLookup;
    private final LeaveApplicationService leaveApplications;

    VacancyDaysAddedListener(VacancyAssignmentLookupService assignmentLookup,
                             LeaveApplicationService leaveApplications) {
        this.assignmentLookup = assignmentLookup;
        this.leaveApplications = leaveApplications;
    }

    @ApplicationModuleListener(id = ID, propagation = Propagation.NOT_SUPPORTED)
    void on(VacancyDaysAddedEvent event) {
        try {
            int checked = 0;
            for (UUID applicationId : assignmentLookup.applicationIdsForVacancy(event.vacancyId())) {
                checked += leaveApplications.redrawEarnedLeaveForRestoredDays(applicationId, event.firstAddedDay(),
                        event.lastAddedDay());
            }
            if (checked > 0) {
                log.info("Vacancy {} gained days {} to {}: {} leave day(s) checked for Earned Leave again",
                        event.vacancyId(), event.firstAddedDay(), event.lastAddedDay(), checked);
            }
        } catch (RuntimeException e) {
            log.error("Could not check the Earned Leave of vacancy {}'s restored days; the event is marked failed and "
                    + "the outbox job delivers it again", event.vacancyId(), e);
            throw e;
        }
    }
}
