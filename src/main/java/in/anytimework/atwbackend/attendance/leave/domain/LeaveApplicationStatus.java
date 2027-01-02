package in.anytimework.atwbackend.attendance.leave.domain;

/**
 * Decision state of one {@link LeaveApplication}. {@code PENDING} is the DB default (just applied, no
 * response yet). {@code APPROVED}/{@code REJECTED} are an explicit company decision, recorded via
 * {@code LeaveApplicationService#decide}. {@code SILENTLY_APPROVED} is the governing spec's own
 * "no response within the window is treated as approved" rule, applied by {@code
 * LeaveApplicationService}'s on-demand resolver once the leave date itself arrives with no explicit
 * decision recorded - deliberately a DISTINCT value from {@code APPROVED}, never collapsed into it: both
 * are "leave, not absence" for every downstream purpose (auto-exit counting, attendance-status derivation),
 * but the ledger must still be able to tell an explicit company approval apart from one nobody ever
 * actually looked at, per the spec's own wording.
 */
public enum LeaveApplicationStatus {
    PENDING,
    APPROVED,
    REJECTED,
    SILENTLY_APPROVED
}
