package in.anytimework.atwbackend.attendance.domain;

/**
 * What one {@link AttendanceApproval} decides (payroll redesign step 1h-2, plan §18 AL-2). Each subject has its own
 * effect on pay, so a day can wait on several decisions at once and each is decided on its own.
 *
 * <p>The first four are about the day itself: until they are decided the day isn't final, and the trial clock doesn't
 * count it (AL-8). {@link #OVERTIME} and {@link #WEEK_OFF_WORK} gate only their own extra credit (AJ-10, AL-3;
 * {@link #extraPayOnly}). {@link #UNITS} gates a Piece Rate day's pay. {@link #CORRECTION} (payroll redesign step 2a-2)
 * gates nothing: the day it corrects is already paid, so while it waits the day pays exactly as it did (AS-57).</p>
 *
 * <p>Each rule below lists its subjects explicitly, so a subject added later holds nothing and is locked on a credited
 * day until a rule names it on purpose.</p>
 */
public enum ApprovalSubject {

    /** A day an admin entered by hand. Always manual (maker-checker). Rejected: the day becomes Absent (AN-2). */
    MANUAL_ENTRY,
    /**
     * A check-out the system or an admin pre-filled at the shift end because the worker never checked out. Decided by
     * a person, never self-approved and never rejected: the approver may move the time earlier (AJ-13). One still
     * pending on billing day is approved by the system as pre-filled (plan §18 AL-7, step 1h-4).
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
    UNITS,
    /**
     * A correction of a day already credited to payroll (payroll redesign step 2a-2, plan §18 AS-44, AS-45): new
     * check-in and check-out times, Piece Rate units, overtime minutes in Manual overtime mode, or "absent". It holds
     * nothing ({@link #holdsDay()} and {@link #extraPayOnly()} are false) and is decided on the credited day
     * ({@link #decidableOnCreditedDay()}). Always maker-checker: the maker approves it only at submit, when no other
     * admin can and the change is small enough (AS-55). Approved with the fingerprint of the preview the checker
     * reviewed, never in bulk and never by the system (AS-57, AS-17). Rejected: nothing changes, the day keeps its
     * credited facts and pay (AS-13).
     */
    CORRECTION;

    /** Whether this decision is about the day itself: the day isn't final (credited, counted by the trial) until decided. */
    public boolean holdsDay() {
        return this == MANUAL_ENTRY || this == FORGOTTEN_CHECKOUT || this == LATE_ARRIVAL || this == NORMAL_DAY;
    }

    /**
     * Whether this decision is only about its own extra pay, never the day's pay or its times: overtime and week-off
     * work (plan §18 AJ-10, AL-3). A pending one holds back only that extra credit, never the day's own credit (AJ-16,
     * AO-1; payroll redesign step 1h-3). Listed explicitly. No subject is both this and {@link #holdsDay()}; a
     * {@link #CORRECTION} is neither.
     */
    public boolean extraPayOnly() {
        return this == OVERTIME || this == WEEK_OFF_WORK;
    }

    /**
     * Whether this request can still be approved or rejected once payroll has credited its day (plan §18 AP-6, AS-57):
     * the {@link #extraPayOnly()} requests, which pay only their own extra credit, and a {@link #CORRECTION}, which
     * exists only for a credited day. Every other request is refused there with {@code DAY_CREDITED}. Listed explicitly,
     * so a subject added later is locked on a credited day unless it is added here.
     */
    public boolean decidableOnCreditedDay() {
        return extraPayOnly() || this == CORRECTION;
    }

    /**
     * Whether billing day may approve it as recorded (plan §18 AL-7): every subject but a {@link #CORRECTION}, whose
     * day is already paid, so waiting holds back no pay, and whose amounts must be reviewed by a person (AS-17).
     */
    public boolean systemApprovable() {
        return this != CORRECTION;
    }

    /** Whether an approver may reject it. A forgotten check-out is re-timed instead (AJ-14). */
    public boolean rejectable() {
        return this != FORGOTTEN_CHECKOUT;
    }
}
