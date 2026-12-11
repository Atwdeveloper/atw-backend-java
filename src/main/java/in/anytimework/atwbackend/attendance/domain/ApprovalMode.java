package in.anytimework.atwbackend.attendance.domain;

/**
 * Whether a company has one of its per-day approval-routing switches ({@code lateArrivalApprovalMode}/
 * {@code overtimeApprovalMode}/{@code weekOffWorkApprovalMode} on {@link AttendanceSetting}) set to resolve
 * automatically or require a human admin's sign-off - the governing spec's own "auto by default, may switch
 * to manual" wording for all three. One shared enum for all three columns (not three separate ones) since
 * every one of them is the exact same closed, two-value domain.
 */
public enum ApprovalMode {
    AUTO,
    MANUAL
}
