package in.anytimework.atwbackend.attendance.leave.api.admin;

import in.anytimework.atwbackend.attendance.leave.api.admin.dto.AdjustElBalanceRequest;
import in.anytimework.atwbackend.attendance.leave.api.admin.dto.ApplyLeaveRequest;
import in.anytimework.atwbackend.attendance.leave.api.admin.dto.DecideLeaveRequest;
import in.anytimework.atwbackend.attendance.leave.api.admin.dto.LeaveApplicationResponse;
import in.anytimework.atwbackend.attendance.leave.api.admin.dto.WorkerElBalanceResponse;
import in.anytimework.atwbackend.attendance.leave.application.LeaveApplicationService;
import in.anytimework.atwbackend.attendance.leave.application.WorkerElBalanceService;
import in.anytimework.atwbackend.shared.api.ApiResponse;
import in.anytimework.atwbackend.shared.api.ApiVersions;
import in.anytimework.atwbackend.shared.api.PageResponse;
import in.anytimework.atwbackend.shared.security.jwt.CurrentAdmin;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;
import java.util.function.Function;

/**
 * Leave applications (apply/decide/list) and the interim EL-balance view/adjust admin tool - this
 * module's own controller, built from {@code LeaveApplicationService}/{@code WorkerElBalanceService}'s own
 * types. This class performs no business logic beyond that.
 */
@Tag(name = "Admin - Leave Applications", description = "Apply for and decide worker leave applications, "
        + "and view/adjust a worker's EL day balance at a company (interim stand-in for the real accrual "
        + "engine). Every endpoint requires the matching leave_application.* permission.")
@RestController
@RequestMapping(ApiVersions.V1 + "/admin/leave-applications")
public class AdminLeaveApplicationController {

    private final LeaveApplicationService leaveApplicationService;
    private final WorkerElBalanceService elBalanceService;
    private final CurrentAdmin currentAdmin;

    public AdminLeaveApplicationController(LeaveApplicationService leaveApplicationService, WorkerElBalanceService elBalanceService,
                                           CurrentAdmin currentAdmin) {
        this.leaveApplicationService = leaveApplicationService;
        this.elBalanceService = elBalanceService;
        this.currentAdmin = currentAdmin;
    }

    @Operation(summary = "Apply for leave on a worker's behalf", description = """
            **Permission:** `leave_application.apply`.

            Recorded by an admin (no worker/company-portal self-apply flow exists yet). `leaveDate` must be \
            strictly in the future relative to today (rejected 400 otherwise). Rejected (422) if an \
            application already exists for this exact assignment/date, regardless of that one's own status \
            (even a rejected one permanently occupies that date - see this module's own migration comment). \
            No cap on how many leave applications a worker may submit.""")
    @PostMapping
    @PreAuthorize("@authz.has('leave_application.apply')")
    public ApiResponse<LeaveApplicationResponse> apply(@Valid @RequestBody ApplyLeaveRequest request) {
        var view = leaveApplicationService.apply(request.vacancyApplicationId(), request.leaveDate());
        return ApiResponse.ok(LeaveApplicationResponse.from(view));
    }

    @Operation(summary = "Approve or reject a pending leave application", description = """
            **Permission:** `leave_application.approve`.

            Rejected (422) if the application is not currently `PENDING` (already decided, or already \
            silently-approved). Approving (not rejecting) also draws 1 EL day (`elApplied` true) on a SALARY \
            vacancy, only when the leave date is one of the assignment's working days (employed, not a week-off), \
            the worker didn't work that day, and at least one whole EL day is left; otherwise the leave is still \
            approved, unpaid. Always send `approved` (true or false): leaving it out gives 400 \
            `MALFORMED_REQUEST`.""")
    @Parameter(name = "leaveApplicationId", description = "Leave application id.")
    @PostMapping("/{leaveApplicationId}/decide")
    @PreAuthorize("@authz.has('leave_application.approve')")
    public ApiResponse<LeaveApplicationResponse> decide(@PathVariable UUID leaveApplicationId, @RequestBody DecideLeaveRequest request) {
        var view = leaveApplicationService.decide(leaveApplicationId, request.approved(), currentAdmin.id().orElse(null));
        return ApiResponse.ok(LeaveApplicationResponse.from(view));
    }

    @Operation(summary = "List one assignment's leave applications", description = "**Permission:** `leave_application.view`. Every leave application ever recorded against this assignment, paginated.")
    @Parameter(name = "vacancyApplicationId", description = "Assignment to list leave applications for.")
    @GetMapping
    @PreAuthorize("@authz.has('leave_application.view')")
    public ApiResponse<PageResponse<LeaveApplicationResponse>> list(@RequestParam UUID vacancyApplicationId, Pageable pageable) {
        return ApiResponse.ok(mapPage(leaveApplicationService.list(vacancyApplicationId, pageable), LeaveApplicationResponse::from));
    }

    @Operation(summary = "View a worker's EL balance at a company", description = "**Permission:** "
            + "`leave_application.el_balance_manage`. Zero/zero if no balance has ever been set for this pair.")
    @Parameter(name = "workerId", description = "Worker id.")
    @Parameter(name = "companyId", description = "Company id - EL days are scoped per worker PER COMPANY.")
    @GetMapping("/el-balance")
    @PreAuthorize("@authz.has('leave_application.el_balance_manage')")
    public ApiResponse<WorkerElBalanceResponse> getElBalance(@RequestParam UUID workerId, @RequestParam UUID companyId) {
        return ApiResponse.ok(WorkerElBalanceResponse.from(elBalanceService.get(workerId, companyId)));
    }

    @Operation(summary = "Set a worker's accrued EL balance at a company", description = """
            **Permission:** `leave_application.el_balance_manage`.

            Sets `elDaysAccrued` DIRECTLY - an interim stand-in for the real accrual engine (not yet built). \
            Rejected (400) if negative, or if it would fall below days already used.""")
    @PutMapping("/el-balance")
    @PreAuthorize("@authz.has('leave_application.el_balance_manage')")
    public ApiResponse<WorkerElBalanceResponse> adjustElBalance(@Valid @RequestBody AdjustElBalanceRequest request) {
        var view = elBalanceService.setAccruedDays(request.workerId(), request.companyId(), request.elDaysAccrued());
        return ApiResponse.ok(WorkerElBalanceResponse.from(view));
    }

    /** No {@code PageResponse.map(...)} exists on purpose (it is a plain transport record, not a functor) - mirrors {@code AdminVacancyApplicationController}'s identical helper. */
    private static <T, R> PageResponse<R> mapPage(PageResponse<T> page, Function<T, R> mapper) {
        return new PageResponse<>(page.content().stream().map(mapper).toList(), page.page(), page.size(),
                page.totalElements(), page.totalPages(), page.first(), page.last());
    }
}
