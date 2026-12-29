package in.anytimework.atwbackend.payroll.domain;

/**
 * Where a deduction stands today, worked out for display (never stored; plan §18 AX). It reads the approval, the stop,
 * the dates, whether a one-time deduction is fully recovered and whether its vacancy assignment is still active.
 */
public enum DeductionStatus {
    /** Waiting for a different admin's approval: nothing is taken yet. */
    PENDING_APPROVAL,
    /** Rejected: never taken. */
    REJECTED,
    /** Stopped by an admin (or by the V96 upgrade): never taken again; what it took stays. */
    STOPPED,
    /** Its start date is still ahead. */
    SCHEDULED,
    /** Being taken: from each worked day (recurring), or until it is fully recovered (one-time). */
    ACTIVE,
    /** One-time: everything is recovered. */
    RECOVERED,
    /** Recurring: its end date has passed, or the worker left the vacancy. */
    ENDED,
    /** One-time: the worker left the vacancy before all of it was recovered ({@code amountRemaining} says how much). */
    NOT_RECOVERED
}
