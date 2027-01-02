package in.anytimework.atwbackend.attendance.leave.application;

import java.time.LocalDate;
import java.util.UUID;
import in.anytimework.atwbackend.attendance.application.AttendanceService;

/**
 * Narrow port {@code AttendanceService.closeOutMissedDays} depends on to decide whether a missed working
 * day is {@code ABSENT_EXCUSED} (an applied, non-rejected leave covers it - never counts toward the
 * 3-consecutive-absence auto-exit, regardless of whether it ends up paid or unpaid) or
 * {@code ABSENT_UNEXCUSED} (truly unannounced - the only thing that DOES count toward auto-exit).
 *
 * <p><strong>Why a port</strong> (not a direct dependency on {@code LeaveApplicationService}): {@code
 * AttendanceService} and {@code LeaveApplicationService} were originally built by two separate, concurrent
 * agents against this shared interface contract with no way to coordinate mid-task; keeping the dependency
 * narrow and interface-shaped meant each side's own internal shape could keep changing independently until
 * both landed. {@link LeaveApplicationService} is now this interface's one real implementation bean - see
 * that class's own Javadoc.</p>
 */
public interface LeaveLookup {

    /**
     * True if a leave application exists for this exact (assignment, date) pair that is NOT rejected -
     * i.e. still pending a decision, explicitly approved, or silently approved (no response within the
     * window, treated as approved per the governing spec). A REJECTED application does NOT excuse the
     * absence (the worker was still expected to show up); neither does no application at all.
     */
    boolean hasApprovedOrPendingLeave(UUID vacancyApplicationId, LocalDate date);
}
