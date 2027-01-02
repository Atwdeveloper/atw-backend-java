package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.payroll.application.lookup.FestivalCalendarChangedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import in.anytimework.atwbackend.attendance.leave.application.LeaveApplicationService;

/**
 * A company festival was added, changed or deleted (payroll redesign step 2f, plan §18 AY-6, AY-27): the leave on its
 * dates is checked again ({@link LeaveApplicationService#recheckEarnedLeaveOnFestivalDates}), so Earned Leave drawn for a
 * day that became a festival goes back, and a day that stopped being one draws it again; and an early check-in for one
 * of its dates gets its Week-off Work decision opened when it now needs one
 * ({@link AttendanceService#recheckWeekOffWorkOnFestivalDates}).
 *
 * <p>Shaped like {@link SalaryMonthChangedListener}: {@code @ApplicationModuleListener} runs it asynchronously after the
 * festival's transaction commits, in its own transaction, tracked by Spring Modulith's event publication registry, so
 * the check is never lost and a failure is retried. Failures are logged and rethrown, never swallowed. Attendance owns
 * it because payroll may not depend on attendance.</p>
 *
 * <p><b>Stored contract.</b> {@link #ID} is saved in {@code event_publication.listener_id} and the event's class name in
 * {@code event_type}: never rename either without migrating the stored rows.</p>
 */
@Component
class FestivalCalendarChangedListener {

    /** This listener's id in {@code event_publication.listener_id}; a stored contract (see the class Javadoc). */
    static final String ID = "attendance.festival-calendar-changed";

    private static final Logger log = LoggerFactory.getLogger(FestivalCalendarChangedListener.class);

    private final LeaveApplicationService leaveApplications;
    private final AttendanceService attendanceService;

    FestivalCalendarChangedListener(LeaveApplicationService leaveApplications, AttendanceService attendanceService) {
        this.leaveApplications = leaveApplications;
        this.attendanceService = attendanceService;
    }

    @ApplicationModuleListener(id = ID)
    void on(FestivalCalendarChangedEvent event) {
        try {
            int changed = leaveApplications.recheckEarnedLeaveOnFestivalDates(event.companyId(), event.dates());
            if (changed > 0) {
                log.info("Festival change {} of company {}: Earned Leave checked again on {}, {} leave day(s) changed",
                        event.festivalChangeId(), event.companyId(), event.dates(), changed);
            }
            int opened = attendanceService.recheckWeekOffWorkOnFestivalDates(event.companyId(), event.dates());
            if (opened > 0) {
                log.info("Festival change {} of company {}: {} Week-off Work decision(s) opened on {}",
                        event.festivalChangeId(), event.companyId(), opened, event.dates());
            }
        } catch (RuntimeException e) {
            log.error("Couldn't check the Earned Leave and Week-off Work on {} after festival change {} of company {};"
                    + " the publication stays incomplete", event.dates(), event.festivalChangeId(), event.companyId(),
                    e);
            throw e;
        }
    }
}
