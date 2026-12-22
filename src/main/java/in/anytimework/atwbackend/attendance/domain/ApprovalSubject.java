package in.anytimework.atwbackend.attendance.domain;

/**
 * What one {@link AttendanceApproval} decides (payroll redesign step 1h-2, plan §18 AL-2). Each subject has its own
 * effect on pay, so a day can wait on several decisions at once and each is decided on its own.
 *
 * <p>The first four are about the day itself: until they are decided the day isn't final, and the trial clock doesn't
 * count it (AL-8). {@link #OVERTIME} and {@link #WEEK_OFF_WORK} gate only their own extra credit (AJ-10, AL-3).
 * {@link #UNITS} gates a Piece Rate day's pay.</p>
 */
public enum ApprovalSubject {

    /** A day an admin entered by hand. Always manual (maker-checker). Rejected: the day becomes Absent (AN-2). */
    MANUAL_ENTRY,
    /**
     * A check-out the system or an admin pre-filled at the shift end because the worker never checked out. Always
     * decided by a person, never self-approved and never rejected: the approver may move the time earlier (AJ-13).
     */
    FORGOTTEN_CHECKOUT,
    /** A check-in after the grace, when the company's late-arrival mode is Manual. Rejected: still paid, flagged (AJ-14). */
    LATE_ARRIVAL,
    /** Any punched day, when the company's normal-day mode is Manual (AJ-12). Rejected: still paid, flagged (AN-3). */
    NORMAL_DAY,
    /** Recorded overtime, when the overtime mode is Manual. The approver may cut the minutes; rejected: not paid. */
    OVERTIME,
    /** A worked week-off, when the week-off mode is Manual. Rejected: the extra week-off pay isn't paid, the hours are. */
    WEEK_OFF_WORK,
    /** Piece Rate units (always maker-checker). The approver may lower the count; rejected: 0 units are paid (AN-4). */
    UNITS;

    /** Whether this decision is about the day itself: the day isn't final (credited, counted by the trial) until decided. */
    public boolean holdsDay() {
        return this == MANUAL_ENTRY || this == FORGOTTEN_CHECKOUT || this == LATE_ARRIVAL || this == NORMAL_DAY;
    }

    /** Whether an approver may reject it. A forgotten check-out is re-timed instead (AJ-14). */
    public boolean rejectable() {
        return this != FORGOTTEN_CHECKOUT;
    }
}
