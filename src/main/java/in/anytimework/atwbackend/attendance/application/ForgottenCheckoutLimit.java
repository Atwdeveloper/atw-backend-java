package in.anytimework.atwbackend.attendance.application;

import java.time.Instant;

/**
 * The latest check-out a forgotten check-out may have (plan §18 AJ-13, AO-Q3): the shift end, or the moment the
 * assignment ended when it ended before the shift end (an extension clash excepted: that worker finishes the shift). The
 * one limit behind the flag's pre-fill ({@link AttendanceService#flagForgottenCheckout}), the approver's "only earlier"
 * bound ({@code AttendanceApprovalService}) and a manual entry over a flagged day ({@code ManualAttendanceService}).
 * Worked out only by {@link AttendanceService#forgottenCheckoutLimit}.
 *
 * @param at              the limit
 * @param assignmentEnded {@code true} when the limit is the moment the assignment ended, {@code false} when it is the
 *                        shift end
 */
record ForgottenCheckoutLimit(Instant at, boolean assignmentEnded) {

    /** The limit's name in messages: "the moment the assignment ended" or "the shift end". */
    String label() {
        return assignmentEnded ? "the moment the assignment ended" : "the shift end";
    }
}
