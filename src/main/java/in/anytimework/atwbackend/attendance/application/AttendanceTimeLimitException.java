package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.shared.exception.ApplicationException;
import org.springframework.http.HttpStatus;

/**
 * A punch outside its shift's time limits (payroll redesign step 1h-2), HTTP 422 with its own error code so the app
 * can show a clear screen instead of a generic rule failure:
 * <ul>
 *   <li>{@code CHECK_IN_CLOSED}: a check-in outside every shift's check-in window (plan §18 AM-12, AN-1). Nothing was
 *       saved.</li>
 *   <li>{@code CHECK_OUT_CLOSED}: a check-out at or after the day's check-out closing time: the forgotten check-out
 *       cut-off, or the next date's check-in opening when that is sooner, never before the shift end (AL-10, AO-Q1);
 *       or, once the assignment has ended, any check-out of a day still open (AO-Q3). The day WAS flagged as a
 *       forgotten check-out (pre-filled at the shift end, or at the ending when that came earlier) and that flag is
 *       saved: it waits for an approver, who may move the time earlier. Also a check-out after that closing time for
 *       the assignment's latest day when it was already flagged (by the hourly job, step 1h-4, or an admin) and the
 *       flag still waits for an approver: the same answer as before the flag, nothing new is saved.</li>
 * </ul>
 */
public class AttendanceTimeLimitException extends ApplicationException {

    public static final String CHECK_IN_CLOSED = "CHECK_IN_CLOSED";
    public static final String CHECK_OUT_CLOSED = "CHECK_OUT_CLOSED";

    private AttendanceTimeLimitException(String code, String message) {
        super(HttpStatus.UNPROCESSABLE_CONTENT, code, message);
    }

    static AttendanceTimeLimitException checkInClosed(String message) {
        return new AttendanceTimeLimitException(CHECK_IN_CLOSED, message);
    }

    static AttendanceTimeLimitException checkOutClosed(String message) {
        return new AttendanceTimeLimitException(CHECK_OUT_CLOSED, message);
    }
}
