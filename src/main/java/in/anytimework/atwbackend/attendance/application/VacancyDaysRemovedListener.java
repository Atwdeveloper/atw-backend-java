package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentLookupService;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyDaysRemovedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;

import java.time.LocalDate;
import java.util.UUID;
import in.anytimework.atwbackend.attendance.leave.application.LeaveApplicationService;

/**
 * Gives back the Earned Leave drawn in advance for days a company removed from a vacancy (payroll redesign step 2h,
 * plan §18 BB-7): for each of the vacancy's assignments, every approved leave day from the day after the last kept day
 * (every day, when none was kept) to the old end date returns its EL ({@link LeaveApplicationService}).
 *
 * <p>Shaped like {@link ReleasePayAtExitListener}: {@code @ApplicationModuleListener} runs it asynchronously after the
 * confirm commits, tracked by the event publication registry, in no surrounding transaction (each assignment's give-back
 * is its own). A failure is logged and rethrown, so the outbox job delivers it again; the give-back is safe to repeat.
 * {@link #ID} is a stored contract in {@code event_publication.listener_id}: never rename it.</p>
 */
@Component
class VacancyDaysRemovedListener {

    /** This listener's id in {@code event_publication.listener_id}; a stored contract. */
    static final String ID = "attendance.give-back-el-for-removed-days";

    /** "No day kept": every leave day of the assignment up to the old end date is removed. */
    private static final LocalDate FIRST_POSSIBLE_DAY = LocalDate.of(2000, 1, 1);

    private static final Logger log = LoggerFactory.getLogger(VacancyDaysRemovedListener.class);

    private final VacancyAssignmentLookupService assignmentLookup;
    private final LeaveApplicationService leaveApplications;

    VacancyDaysRemovedListener(VacancyAssignmentLookupService assignmentLookup,
                               LeaveApplicationService leaveApplications) {
        this.assignmentLookup = assignmentLookup;
        this.leaveApplications = leaveApplications;
    }

    @ApplicationModuleListener(id = ID, propagation = Propagation.NOT_SUPPORTED)
    void on(VacancyDaysRemovedEvent event) {
        LocalDate from = event.lastKeptDay() != null ? event.lastKeptDay().plusDays(1) : FIRST_POSSIBLE_DAY;
        try {
            int given = 0;
            for (UUID applicationId : assignmentLookup.applicationIdsForVacancy(event.vacancyId())) {
                given += leaveApplications.giveBackEarnedLeaveForRemovedDays(applicationId, from,
                        event.oldEndDate());
            }
            if (given > 0) {
                log.info("Vacancy {} lost days {} to {}: {} Earned Leave day(s) given back", event.vacancyId(), from,
                        event.oldEndDate(), given);
            }
        } catch (RuntimeException e) {
            log.error("Could not give back the Earned Leave of vacancy {}'s removed days; the event is marked failed "
                    + "and the outbox job delivers it again", event.vacancyId(), e);
            throw e;
        }
    }
}
