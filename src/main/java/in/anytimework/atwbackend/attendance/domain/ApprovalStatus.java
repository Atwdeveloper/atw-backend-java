package in.anytimework.atwbackend.attendance.domain;

/**
 * Where one {@link AttendanceApproval} stands (payroll redesign step 1h-2, plan §18 AL-2; the spec's state machine,
 * TRD §6.3: PENDING → APPROVED | SELF_APPROVED | REJECTED | SYSTEM_APPROVED).
 */
public enum ApprovalStatus {

    /** Waiting for an approver. */
    PENDING,
    /** Approved by an admin other than the maker. */
    APPROVED,
    /** Approved by its maker at entry, because no other admin could approve it (MS §7.4). */
    SELF_APPROVED,
    /**
     * Approved by the system on billing day: a request still pending from an earlier month, as recorded (plan §18
     * AL-7; the nightly job, step 1h-4). No admin is the decider.
     */
    SYSTEM_APPROVED,
    /** Rejected by an admin, always with a reason (plan §18 AJ-14). */
    REJECTED,
    /**
     * Retired before anyone decided it: replaced by a newer request for the same subject (a re-entry, units entered
     * again), or no longer applying (a manual entry replaced the day's forgotten check-out, late arrival or normal day;
     * a rejected manual entry retires the day's other requests).
     */
    CANCELLED;

    /** Whether the decision lets its item be paid (approved by anyone, or by the system). */
    public boolean approved() {
        return this == APPROVED || this == SELF_APPROVED || this == SYSTEM_APPROVED;
    }
}
