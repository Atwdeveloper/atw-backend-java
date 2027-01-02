package in.anytimework.atwbackend.attendance.jobs.api.admin;

import in.anytimework.atwbackend.attendance.jobs.api.admin.dto.PayrollSweepResponse;
import in.anytimework.atwbackend.attendance.jobs.application.PayrollCreditSweepService;
import in.anytimework.atwbackend.shared.api.ApiResponse;
import in.anytimework.atwbackend.shared.api.ApiVersions;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Triggers the attendance-to-payroll-credit sweep on demand: since payroll redesign step 1h-3 the "retry now" behind
 * the days credited in the background when they become final (plan §18 AP-8). Since step 1h-4 the nightly job runs the
 * same sweep every night ({@code AttendanceJobs#runNightly}); this stays as the admin's way to run it sooner (plan §18
 * AJ-18). Lives in the ATTENDANCE module's admin API
 * (not {@code payroll.api.admin}), gated by the PAYROLL module's own {@code payroll.run_sweep} permission
 * code (permission codes are plain strings, independent of which module's package exposes the endpoint) -
 * this placement mirrors {@link PayrollCreditSweepService}'s own: the orchestrator it calls must live in
 * attendance to avoid a Spring Modulith module cycle (see that class's own Javadoc for the full
 * reasoning), so the one HTTP entry point for triggering it lives alongside it rather than in a separate
 * controller that would need to depend back on it from payroll.
 */
@Tag(name = "Payroll - Credit sweep", description = "Retry now: records missed attendance days, then credits up to "
        + "yesterday any final attendance not credited yet (days are normally credited in the background as soon as "
        + "they become final), reports the days still waiting and settles the finished assignments. The nightly job "
        + "runs the same sweep every night at 01:00 India time; call this only to run it sooner.")
@RestController
@RequestMapping(ApiVersions.V1 + "/admin/payroll/credits")
public class AdminPayrollSweepController {

    private final PayrollCreditSweepService sweepService;

    public AdminPayrollSweepController(PayrollCreditSweepService sweepService) {
        this.sweepService = sweepService;
    }

    @Operation(summary = "Run the payroll-credit sweep (retry now)", description = """
            **Permission:** `payroll.run_sweep`.

            Attendance days are credited **in the background as soon as they become final** (a check-out, an \
            approval or rejection, a self-approved manual entry, recorded units), and **the nightly job runs this \
            same sweep every night at 01:00 India time** (since step 1h-4). This endpoint is the **retry now**: \
            press it only to run the sweep sooner, for example right after fixing a missing setting. It runs in two \
            steps:

            1. **Close-out first:** records an absence for every past working day nobody checked in for on the \
            active assignments (this can also end an assignment: day-1 no-show, or the auto-exit after repeated \
            absences). `absencesRecorded` counts these rows.
            2. **Retry the credits up to yesterday:** visits every accepted assignment whose payroll isn't settled \
            yet and walks its employed days from the day after its **settled mark** (every day up to the mark is \
            credited, or pays nothing) up to **yesterday** (today may still be going on), or up to the day before \
            while yesterday's shift crossing midnight is still running, crediting what isn't \
            credited yet: worked days (approved, checked out, Piece Rate units approved), and on a Salary vacancy \
            every week-off too, so a full month pays the whole salary. Absences and leave earn no credit. Overtime \
            is paid only when the vacancy allows it, and never for more than the time from the scheduled shift end \
            to the check-out. Unpaid-trial credits stay HELD until the trial is passed (released) or the assignment \
            finishes without passing it (forfeited). `daysProcessed` counts the days handed over again (a day \
            credited already adds no credit); `creditsCreated` counts the new credits.

            **Settled assignments:** an assignment is finished once it has ended, or its vacancy's end date has \
            passed. Before it is settled, its whole employed window is checked again from day 1. When every employed \
            day is credited (or pays nothing) and no HELD credit is left it is settled (`assignmentsSettled`) and \
            later runs skip it; it is never reopened (a vacancy whose end date has passed can't be extended). The \
            nightly Expire step then ends the booking (`VACANCY_ENDED`).

            **Waiting:** a day that isn't final yet doesn't stop the walk: the final days after it are still \
            credited, and the assignment is listed in `waiting` with its **first** waiting day and the reason: \
            `ATTENDANCE_MISSING`, `APPROVAL_PENDING` (also a day already paid whose overtime or week-off work still \
            waits for its decision), `CHECKOUT_MISSING`, `UNITS_PENDING` or `FIRST_DAY_PENDING` (a Salary week-off \
            before the worker's first attendance). The settled mark stops before that day, so the next run walks it \
            again.

            **Problems:** an assignment that fails (for example no locked pay terms, a missing Payroll Setting or \
            minimum wage) is listed in `problems` with the reason; the days credited before it are kept and the \
            other assignments still run. An unexpected failure reads "Unexpected error; see the server logs.".

            `problems` and `waiting` each list the **first 100** entries; `problemCount` and `waitingCount` give \
            the full counts.

            Safe to run again at any time: a day is never credited twice.""")
    @PostMapping("/sweep")
    @PreAuthorize("@authz.has('payroll.run_sweep')")
    public ApiResponse<PayrollSweepResponse> sweep() {
        return ApiResponse.ok(PayrollSweepResponse.from(sweepService.runSweep()));
    }
}
