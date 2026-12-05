package in.anytimework.atwbackend.payroll.api.admin;

import in.anytimework.atwbackend.payroll.api.admin.dto.CreateBulkDeductionRequest;
import in.anytimework.atwbackend.payroll.api.admin.dto.CreateDeductionRequest;
import in.anytimework.atwbackend.payroll.api.admin.dto.DecideDeductionRequest;
import in.anytimework.atwbackend.payroll.api.admin.dto.DeductionResponse;
import in.anytimework.atwbackend.payroll.api.admin.dto.DeductionTargetRequest;
import in.anytimework.atwbackend.payroll.application.CreateDeductionCommand;
import in.anytimework.atwbackend.payroll.application.DeductionSearchCriteria;
import in.anytimework.atwbackend.payroll.application.DeductionService;
import in.anytimework.atwbackend.payroll.application.DeductionView;
import in.anytimework.atwbackend.payroll.domain.DeductionApprovalStatus;
import in.anytimework.atwbackend.payroll.domain.DeductionType;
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
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Company-side worker deductions (governing spec Sec 5.6): creation (single + bulk), the CUSTOM-only
 * maker-checker decision, and the admin monthly listing. Performs no business logic beyond building/
 * unwrapping {@link DeductionService}'s own Command/View types, mirroring every other admin controller in
 * this module.
 */
@Tag(name = "Payroll - Deductions", description = "Food/accommodation/travel/custom deductions a company "
        + "applies against a worker's pay, one-time or recurring. CUSTOM deductions require a different "
        + "admin's approval (maker-checker) before DeductionLookupService will ever return them to the "
        + "payroll-credit engine.")
@RestController
@RequestMapping(ApiVersions.V1 + "/admin/deductions")
public class AdminDeductionController {

    private final DeductionService deductionService;
    private final CurrentAdmin currentAdmin;

    public AdminDeductionController(DeductionService deductionService, CurrentAdmin currentAdmin) {
        this.deductionService = deductionService;
        this.currentAdmin = currentAdmin;
    }

    @Operation(summary = "Create a deduction for one worker", description = """
            **Permission:** `deduction.create`.

            FOOD/ACCOMMODATION/TRAVEL are usable immediately (`approvalStatus: NOT_REQUIRED`). CUSTOM starts \
            `PENDING_APPROVAL` and needs a different admin's decision (`POST /{id}/decide`) before it is ever \
            applied against pay.""")
    @PostMapping
    @PreAuthorize("@authz.has('deduction.create')")
    public ApiResponse<DeductionResponse> create(@Valid @RequestBody CreateDeductionRequest request) {
        CreateDeductionCommand command = new CreateDeductionCommand(request.companyId(), request.workerId(),
                request.vacancyApplicationId(), request.deductionType(), request.amount(), request.recurring(),
                currentAdmin.id().orElse(null), request.reason());
        return ApiResponse.ok(DeductionResponse.from(deductionService.create(command)));
    }

    @Operation(summary = "Create the same deduction for several workers, or a whole vacancy, at once", description = """
            **Permission:** `deduction.create`.

            One shared `companyId`/`deductionType`/`amount`/`recurring`/`reason` applied across every worker \
            in `targets` - one deduction row per worker. For a "whole vacancy" selection, first resolve that \
            vacancy's currently-assigned workers (e.g. via the vacancy module's own applicants/assignments \
            endpoint) and stamp each one's `vacancyApplicationId` here for audit; this endpoint does not \
            resolve a vacancy id itself. Partial success is normal - check `data.failures`.""")
    @PostMapping("/bulk")
    @PreAuthorize("@authz.has('deduction.create')")
    public ApiResponse<BulkActionResult> createBulk(@Valid @RequestBody CreateBulkDeductionRequest request) {
        UUID requestedBy = currentAdmin.id().orElse(null);
        List<CreateDeductionCommand> commands = request.targets().stream()
                .map(target -> toCommand(request, target, requestedBy))
                .toList();
        return ApiResponse.ok(deductionService.createBulk(commands));
    }

    @Operation(summary = "Approve or reject a pending CUSTOM deduction", description = """
            **Permission:** `deduction.approve`.

            Rejected (422) if this deduction's type is not CUSTOM, if it is not currently \
            `PENDING_APPROVAL`, or if the deciding admin is the SAME admin who requested it - a different \
            admin must decide.""")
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

            The "monthly list for admin" screen the spec requires for CUSTOM deductions (usable for every \
            type) - paginated, filterable by company/worker/type/approvalStatus/created-date range. Default \
            sort is `createdAt,desc`. Allowed `sort` values: `deductionType`, `amount`, `recurring`, \
            `approvalStatus`, `createdAt`.""")
    @GetMapping
    @PreAuthorize("@authz.has('deduction.view')")
    public ApiResponse<PageResponse<DeductionResponse>> list(
            @RequestParam(required = false) UUID companyId,
            @RequestParam(required = false) UUID workerId,
            @RequestParam(required = false) Set<DeductionType> types,
            @RequestParam(required = false) Set<DeductionApprovalStatus> approvalStatuses,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate createdFrom,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate createdTo,
            Pageable pageable) {
        DeductionSearchCriteria criteria = new DeductionSearchCriteria(companyId, workerId, types, approvalStatuses, createdFrom, createdTo);
        PageResponse<DeductionView> page = deductionService.list(criteria, pageable);
        return ApiResponse.ok(new PageResponse<>(page.content().stream().map(DeductionResponse::from).toList(),
                page.page(), page.size(), page.totalElements(), page.totalPages(), page.first(), page.last()));
    }

    private static CreateDeductionCommand toCommand(CreateBulkDeductionRequest request, DeductionTargetRequest target, UUID requestedBy) {
        return new CreateDeductionCommand(request.companyId(), target.workerId(), target.vacancyApplicationId(),
                request.deductionType(), request.amount(), request.recurring(), requestedBy, request.reason());
    }
}
