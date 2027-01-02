package in.anytimework.atwbackend.attendance.jobs.api.admin.dto;

import in.anytimework.atwbackend.attendance.jobs.application.PayrollSweepResult;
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
        @Schema(description = "Employed days the walk handed to the crediting routine, from the day after each "
                + "assignment's settled mark: worked days, and Salary week-offs paid as days off. A day its event "
                + "credited already counts too and adds no credit.")
        int daysProcessed,
        @Schema(description = "Payroll credits saved (one day can have several: the day itself, week-off work, "
                + "overtime).")
        int creditsCreated,
        @Schema(description = "Assignments settled in this run: finished (ended, or the vacancy's end date has "
                + "passed), every employed day credited and no HELD trial credit left. Later runs skip them.")
        int assignmentsSettled,
        @Schema(description = "How many assignments failed in this run (all of them, even past the first 100).")
        int problemCount,
        @Schema(description = "The first 100 failures. The days credited before a failure are kept and the settled "
                + "mark is moved over the settled ones, so the next run retries from the first day that isn't settled "
                + "(the failing day at the latest).")
        List<Problem> problems,
        @Schema(description = "How many assignments have a day that isn't final yet (all of them). Their walks "
                + "carried on past it.")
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

    @Schema(name = "PayrollSweepWaiting", description = "An assignment with a day that isn't final yet: the first one "
            + "its walk met. The walk carries on past it; the settled mark stops before it.")
    public record Waiting(
            UUID vacancyApplicationId,
            @Schema(description = "The first day that isn't final, or whose overtime or week-off work still waits "
                    + "for a decision. The final days after it are still credited; the next run walks it again.")
            LocalDate date,
            @Schema(description = "ATTENDANCE_MISSING (no attendance row for a working day), APPROVAL_PENDING (the "
                    + "day awaits an admin's approval, or a day already paid has overtime or week-off work still "
                    + "waiting for its decision), CHECKOUT_MISSING (checked in, no check-out yet), "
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
