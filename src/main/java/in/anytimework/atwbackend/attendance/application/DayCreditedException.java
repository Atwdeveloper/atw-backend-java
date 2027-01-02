package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.shared.exception.ApplicationException;
import org.springframework.http.HttpStatus;
import in.anytimework.atwbackend.attendance.correction.application.AttendanceCorrectionService;

/**
 * An attendance change refused because payroll has already credited the day (payroll redesign step 1h-3, plan §18
 * AJ-16, AP-6): HTTP 422 with its own error code {@value #DAY_CREDITED}, so the app can explain that the day is locked instead
 * of showing a generic rule failure. Nothing was saved. Thrown only by {@link CreditedDayLock#requireNotCredited}, with
 * one of its {@link CreditedDayLock.LockedEdit} messages. Since payroll redesign step 2a-2 a credited day is changed
 * only by a correction request ({@code AttendanceCorrectionService}, plan §18 AS-44); the refusal itself stays.
 */
public class DayCreditedException extends ApplicationException {

    public static final String DAY_CREDITED = "DAY_CREDITED";

    DayCreditedException(String message) {
        super(HttpStatus.UNPROCESSABLE_CONTENT, DAY_CREDITED, message);
    }
}
