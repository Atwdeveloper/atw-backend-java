package in.anytimework.atwbackend.attendance.api.admin.dto;

import java.time.Instant;

/** {@code editedCheckOutAt} is optional - omit to approve the row exactly as recorded. For a FORGOTTEN_CHECKOUT row specifically, it may never be edited to later than the vacancy's own scheduled shift-end (see the endpoint's own docs). */
public record ApproveAttendanceRequest(Instant editedCheckOutAt) {
}
