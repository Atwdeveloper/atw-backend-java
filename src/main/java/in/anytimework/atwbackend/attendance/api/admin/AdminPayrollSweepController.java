package in.anytimework.atwbackend.attendance.api.admin;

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
@Tag(name = "Payroll - Credit sweep", description = "Walks every active assignment's settled attendance days "
        + "and computes payroll credits for them (governing spec Sec 9) - callable on demand, no scheduled "
        + "trigger exists this round.")
@RestController
@RequestMapping(ApiVersions.V1 + "/admin/payroll/credits")
public class AdminPayrollSweepController {

    private final PayrollCreditSweepService sweepService;

    public AdminPayrollSweepController(PayrollCreditSweepService sweepService) {
        this.sweepService = sweepService;
    }

    @Operation(summary = "Run the payroll-credit sweep", description = """
            **Permission:** `payroll.run_sweep`.

            For every currently-active assignment, computes a payroll credit for each settled working day \
            since the last run (stops at the first day still pending approval, not yet checked out, or not \
            yet recorded at all - safe/idempotent to call again later to pick up where it left off). \
            Returns how many working days were ingested this run.""")
    @PostMapping("/sweep")
    @PreAuthorize("@authz.has('payroll.run_sweep')")
    public ApiResponse<Integer> sweep() {
        return ApiResponse.ok(sweepService.runSweep());
    }
}
