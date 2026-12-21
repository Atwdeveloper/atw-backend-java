package in.anytimework.atwbackend.attendance.api.admin.dto;

import in.anytimework.atwbackend.attendance.application.PayrollSweepResult;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** What one run of the payroll sweep did - built from {@code attendance.application.PayrollSweepResult}. */
@Schema(description = "What one run of the payroll sweep did. `problems` and `waiting` list the first 100 entries; "
        + "`problemCount` / `waitingCount` give the full counts.")
public record PayrollSweepResponse(
        @Schema(description = "Absence rows the attendance close-out recorded first (past working days nobody "
                + "checked in for).")
        int absencesRecorded,
        @Schema(description = "Assignments visited: every accepted assignment whose payroll isn't settled yet.")
        int assignmentsVisited,
        @Schema(description = "Employed days handed to payroll: worked days, and Salary week-offs paid as days off.")
        int daysProcessed,
        @Schema(description = "Payroll credits saved (one day can have several: the day itself, week-off work, "
                + "overtime).")
        int creditsCreated,
        @Schema(description = "Assignments settled in this run: finished (ended, or the vacancy's end date has "
                + "passed), every employed day credited and no HELD trial credit left. Later runs skip them.")
        int assignmentsSettled,
        @Schema(description = "How many assignments failed in this run (all of them, even past the first 100).")
        int problemCount,
        @Schema(description = "The first 100 failures. The days credited before a failure are kept; the next run "
                + "retries from the failing day.")
        List<Problem> problems,
        @Schema(description = "How many assignments stopped at a day that isn't final yet (all of them).")
        int waitingCount,
        @Schema(description = "The first 100 of those, with the first day that isn't final and what it waits for.")
        List<Waiting> waiting
) {

    @Schema(name = "PayrollSweepProblem", description = "An assignment the sweep couldn't finish in this run.")
    public record Problem(
            UUID vacancyApplicationId,
            @Schema(description = "What went wrong, e.g. a missing Payroll Setting or minimum wage. An unexpected "
                    + "failure reads \"Unexpected error; see the server logs.\".")
            String message) {
    }

    @Schema(name = "PayrollSweepWaiting", description = "An assignment whose walk stopped at a day that isn't final "
            + "yet.")
    public record Waiting(
            UUID vacancyApplicationId,
            @Schema(description = "The first day that isn't final; nothing after it is credited until it is sorted "
                    + "out.")
            LocalDate date,
            @Schema(description = "ATTENDANCE_MISSING (no attendance row for a working day), APPROVAL_PENDING (the "
                    + "day awaits an admin's approval), CHECKOUT_MISSING (checked in, no check-out yet), "
                    + "UNITS_PENDING (Piece Rate units not recorded and approved yet), FIRST_DAY_PENDING (a Salary "
                    + "week-off before the worker's first attendance; paid once the worker has attended).")
            PayrollSweepResult.WaitingReason reason) {
    }

    public static PayrollSweepResponse from(PayrollSweepResult result) {
        return new PayrollSweepResponse(result.absencesRecorded(), result.assignmentsVisited(),
                result.daysProcessed(), result.creditsCreated(), result.assignmentsSettled(), result.problemCount(),
                result.problems().stream().map(p -> new Problem(p.vacancyApplicationId(), p.message())).toList(),
                result.waitingCount(),
                result.waiting().stream().map(w -> new Waiting(w.vacancyApplicationId(), w.date(), w.reason()))
                        .toList());
    }
}
