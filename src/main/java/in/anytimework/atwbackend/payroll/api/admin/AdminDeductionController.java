package in.anytimework.atwbackend.payroll.api.admin;

import in.anytimework.atwbackend.payroll.api.admin.dto.CreateBulkDeductionRequest;
import in.anytimework.atwbackend.payroll.api.admin.dto.CreateDeductionRequest;
import in.anytimework.atwbackend.payroll.api.admin.dto.DecideDeductionRequest;
import in.anytimework.atwbackend.payroll.api.admin.dto.DeductionPreviewResponse;
import in.anytimework.atwbackend.payroll.api.admin.dto.DeductionResponse;
import in.anytimework.atwbackend.payroll.api.admin.dto.StopDeductionRequest;
import in.anytimework.atwbackend.payroll.application.DeductionSearchCriteria;
import in.anytimework.atwbackend.payroll.application.DeductionService;
import in.anytimework.atwbackend.payroll.application.DeductionView;
import in.anytimework.atwbackend.payroll.domain.DeductionApprovalStatus;
import in.anytimework.atwbackend.shared.api.ApiResponse;
import in.anytimework.atwbackend.shared.api.ApiVersions;
import in.anytimework.atwbackend.shared.api.BulkActionResult;
import in.anytimework.atwbackend.shared.api.PageResponse;
import in.anytimework.atwbackend.shared.security.jwt.CurrentAdmin;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.SortDefault;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;

/**
 * Company-side worker deductions (governing spec Sec 5.6; the deduction fix, plan §18 AX): creation (one assignment or
 * several), the preview the dialog shows before saving, stopping, the maker-checker decision for deductions whose type
 * needs approval, and the admin list. Performs no business logic beyond building/unwrapping {@link DeductionService}'s
 * own Command/View types, mirroring every other admin controller in this module.
 */
@Tag(name = "Payroll - Deductions", description = "Deductions a company applies against a worker's pay on one "
        + "vacancy assignment, one-time or recurring, each of one deduction type (`GET /api/v1/admin/payroll/"
        + "deduction-types`). A deduction comes out of pay when that pay is credited (at check-out or approval), never "
        + "out of pay already credited. A deduction whose type needs approval (seeded: Custom) needs a different "
        + "admin's approval (maker-checker) before anything is taken.")
@RestController
@RequestMapping(ApiVersions.V1 + "/admin/deductions")
public class AdminDeductionController {

    private static final String DATE_RULES = """
            Dates are India dates. `deductFrom` (left out: today, or the vacancy's first day when it starts later) \
            must be today or later and inside the vacancy's dates: pay already credited can't be charged. \
            `deductUntil` is for a recurring deduction only, on or after `deductFrom` and on or before the vacancy's \
            last day (left out: until the worker leaves). A one-time deduction comes out of the first worked days on or \
            after `deductFrom`; when the deduction limits (Payroll Settings) let only part of it through, the rest \
            comes out of the next worked days until it is fully recovered. A recurring one is taken on each worked day \
            in its dates; a day not worked isn't charged, and a day the limits cut short isn't made up.""";

    private final DeductionService deductionService;
    private final CurrentAdmin currentAdmin;

    public AdminDeductionController(DeductionService deductionService, CurrentAdmin currentAdmin) {
        this.deductionService = deductionService;
        this.currentAdmin = currentAdmin;
    }

    @Operation(summary = "Create a deduction for one vacancy assignment", description = """
            **Permission:** `deduction.create`.

            The worker and the company come from `vacancyApplicationId` (404 unknown, 422 when the assignment has \
            ended). `deductionTypeId` must be an Active deduction type (404 unknown, 422 Inactive). A type with \
            `needsApproval: false` (seeded: Food, Accommodation, Travel) is usable immediately (`approvalStatus: \
            NOT_REQUIRED`); a type that needs approval (seeded: Custom) starts `PENDING_APPROVAL` and needs a \
            different admin's decision (`POST /{id}/decide`) before anything is taken. The approval need is fixed \
            when the deduction is made.

            """ + DATE_RULES + """

            A date that doesn't fit is a 422 with one `fieldErrors` entry per problem (`deductFrom`, `deductUntil`). \
            Call `POST /preview` first to show the dialog's notes.""")
    @PostMapping
    @PreAuthorize("@authz.has('deduction.create')")
    public ApiResponse<DeductionResponse> create(@Valid @RequestBody CreateDeductionRequest request) {
        DeductionView view = deductionService.create(request.toCommand(currentAdmin.id().orElse(null)));
        return ApiResponse.ok(DeductionResponse.from(view));
    }

    @Operation(summary = "Preview a deduction before creating it", description = """
            **Permission:** `deduction.create`.

            Takes the same body as `POST /api/v1/admin/deductions` and runs the same checks (the same 400/404/422 \
            errors), but saves nothing. Answers the dates the deduction would get (`deductFrom` filled in when left \
            out), `needsApproval`, `fromDayAlreadyCredited` (the pay for `deductFrom` is already credited, so that day \
            can't be charged) and `notes`: plain sentences to show in the dialog as sent, for example "Pay for \
            29-Dec-2026 is already credited, so this comes out of the next worked day's pay.\"""")
    @PostMapping("/preview")
    @PreAuthorize("@authz.has('deduction.create')")
    public ApiResponse<DeductionPreviewResponse> preview(@Valid @RequestBody CreateDeductionRequest request) {
        return ApiResponse.ok(DeductionPreviewResponse.from(
                deductionService.preview(request.toCommand(currentAdmin.id().orElse(null)))));
    }

    @Operation(summary = "Create the same deduction for several vacancy assignments at once", description = """
            **Permission:** `deduction.create`.

            One shared `deductionTypeId`/`amount`/`recurring`/`deductFrom`/`deductUntil`/`reason` for every \
            assignment in `targets` - one deduction row each. For a whole vacancy, list its active assignments (the \
            vacancy's assignments endpoint). Partial success is normal: each failed target is in `data.failures` with \
            its `vacancyApplicationId` as `id` and the reason (an ended assignment, dates outside the vacancy...). An \
            unknown (404) or Inactive (422) type fails the whole request.""")
    @PostMapping("/bulk")
    @PreAuthorize("@authz.has('deduction.create')")
    public ApiResponse<BulkActionResult> createBulk(@Valid @RequestBody CreateBulkDeductionRequest request) {
        return ApiResponse.ok(deductionService.createBulk(request.toCommands(currentAdmin.id().orElse(null))));
    }

    @Operation(summary = "Stop a deduction", description = """
            **Permission:** `deduction.create`.

            From now on no credit takes it; what it already took stays (a one-time deduction's rest is not \
            collected: `amountRemaining` shows it). Allowed while it is pending approval (this withdraws the \
            request), scheduled or active. 422 when it is already stopped, rejected, fully recovered, or a recurring \
            one past its end date. `reason` is required and kept with the deduction.""")
    @Parameter(name = "id", description = "Deduction id.")
    @PostMapping("/{id}/stop")
    @PreAuthorize("@authz.has('deduction.create')")
    public ApiResponse<DeductionResponse> stop(@PathVariable UUID id, @Valid @RequestBody StopDeductionRequest request) {
        DeductionView view = deductionService.stop(id, currentAdmin.id().orElse(null), request.reason());
        return ApiResponse.ok(DeductionResponse.from(view));
    }

    @Operation(summary = "Approve or reject a pending deduction", description = """
            **Permission:** `deduction.approve`.

            Rejected (422) if it was stopped, is not currently `PENDING_APPROVAL` (a deduction made while its type \
            needed no approval never is), or if the deciding admin is the SAME admin who requested it - a different \
            admin must decide. Once approved, it is taken from pay credited after the approval.""")
    @Parameter(name = "id", description = "Deduction id.")
    @PostMapping("/{id}/decide")
    @PreAuthorize("@authz.has('deduction.approve')")
    public ApiResponse<DeductionResponse> decide(@PathVariable UUID id, @Valid @RequestBody DecideDeductionRequest request) {
        DeductionView view = deductionService.decide(id, request.approved(), currentAdmin.id().orElse(null));
        return ApiResponse.ok(DeductionResponse.from(view));
    }

    @Operation(summary = "Get a deduction by id", description = "**Permission:** `deduction.view`.")
    @Parameter(name = "id", description = "Deduction id.")
    @GetMapping("/{id}")
    @PreAuthorize("@authz.has('deduction.view')")
    public ApiResponse<DeductionResponse> get(@PathVariable UUID id) {
        return ApiResponse.ok(DeductionResponse.from(deductionService.get(id)));
    }

    @Operation(summary = "List deductions", description = """
            **Permission:** `deduction.view`.

            Paginated, newest first by default; filterable by company, worker, one assignment \
            (`vacancyApplicationId`), one vacancy (`vacancyId`: all its assignments), deduction type ids, \
            approvalStatus and a created-date range. Each row has its `status`, `totalDeducted` and (one-time) \
            `amountRemaining`. Allowed `sort` values: `amount`, `recurring`, `approvalStatus`, `deductFrom`, \
            `createdAt`.""")
    @GetMapping
    @PreAuthorize("@authz.has('deduction.view')")
    public ApiResponse<PageResponse<DeductionResponse>> list(
            @RequestParam(required = false) UUID companyId,
            @RequestParam(required = false) UUID workerId,
            @Parameter(description = "Only this assignment's deductions.") @RequestParam(required = false) UUID vacancyApplicationId,
            @Parameter(description = "Only the deductions of this vacancy's assignments.") @RequestParam(required = false) UUID vacancyId,
            @Parameter(description = "Only these deduction types (ids).") @RequestParam(required = false) Set<UUID> deductionTypeIds,
            @RequestParam(required = false) Set<DeductionApprovalStatus> approvalStatuses,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate createdFrom,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate createdTo,
            @SortDefault(sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable) {
        DeductionSearchCriteria criteria = new DeductionSearchCriteria(companyId, workerId, vacancyApplicationId,
                vacancyId, deductionTypeIds, approvalStatuses, createdFrom, createdTo);
        PageResponse<DeductionView> page = deductionService.list(criteria, pageable);
        return ApiResponse.ok(new PageResponse<>(page.content().stream().map(DeductionResponse::from).toList(),
                page.page(), page.size(), page.totalElements(), page.totalPages(), page.first(), page.last()));
    }
}
