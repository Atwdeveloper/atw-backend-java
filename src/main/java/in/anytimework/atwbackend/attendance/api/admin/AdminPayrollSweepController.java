package in.anytimework.atwbackend.attendance.api.admin;

import in.anytimework.atwbackend.attendance.api.admin.dto.PayrollSweepResponse;
import in.anytimework.atwbackend.attendance.application.PayrollCreditSweepService;
import in.anytimework.atwbackend.shared.api.ApiResponse;
import in.anytimework.atwbackend.shared.api.ApiVersions;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Triggers the attendance-to-payroll-credit sweep on demand. Lives in the ATTENDANCE module's admin API
 * (not {@code payroll.api.admin}), gated by the PAYROLL module's own {@code payroll.run_sweep} permission
 * code (permission codes are plain strings, independent of which module's package exposes the endpoint) -
 * this placement mirrors {@link PayrollCreditSweepService}'s own: the orchestrator it calls must live in
 * attendance to avoid a Spring Modulith module cycle (see that class's own Javadoc for the full
 * reasoning), so the one HTTP entry point for triggering it lives alongside it rather than in a separate
 * controller that would need to depend back on it from payroll.
 */
@Tag(name = "Payroll - Credit sweep", description = "Records missed attendance days, then turns every assignment's "
        + "final attendance into payroll credits up to yesterday and settles the finished assignments - callable on "
        + "demand, no scheduled trigger exists yet.")
@RestController
@RequestMapping(ApiVersions.V1 + "/admin/payroll/credits")
public class AdminPayrollSweepController {

    private final PayrollCreditSweepService sweepService;

    public AdminPayrollSweepController(PayrollCreditSweepService sweepService) {
        this.sweepService = sweepService;
    }

    @Operation(summary = "Run the payroll-credit sweep", description = """
            **Permission:** `payroll.run_sweep`.

            Runs in two steps:

            1. **Close-out first:** records an absence for every past working day nobody checked in for on the \
            active assignments (this can also end an assignment: day-1 no-show, or the auto-exit after repeated \
            absences). `absencesRecorded` counts these rows.
            2. **Credits up to yesterday:** visits every accepted assignment whose payroll isn't settled yet and \
            credits each employed day from where the last run stopped up to **yesterday** (today may still be going \
            on): worked days (approved, checked out, Piece Rate units approved), and on a Salary vacancy every \
            week-off too, so a full month pays the whole salary. Absences and leave earn no credit. Overtime is paid \
            only when the vacancy allows it, and never for more than the time from the scheduled shift end to the \
            check-out. Unpaid-trial credits stay HELD until the trial is passed (released) or the assignment \
            finishes without passing it (forfeited).

            **Settled assignments:** an assignment is finished once it has ended, or its vacancy's end date has \
            passed. When every employed day is credited and no HELD credit is left it is settled \
            (`assignmentsSettled`) and later runs skip it. Extending the vacancy's end date reopens it.

            **Waiting:** a day that isn't final yet stops that assignment's walk; the next run picks up from there. \
            Each is listed in `waiting` with the date and the reason: `ATTENDANCE_MISSING`, `APPROVAL_PENDING`, \
            `CHECKOUT_MISSING` or `UNITS_PENDING`.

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
