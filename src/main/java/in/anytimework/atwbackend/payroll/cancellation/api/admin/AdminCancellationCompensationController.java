package in.anytimework.atwbackend.payroll.cancellation.api.admin;

import in.anytimework.atwbackend.payroll.cancellation.api.admin.dto.CancellationChargeResponse;
import in.anytimework.atwbackend.payroll.cancellation.api.admin.dto.CompanyAwaitingResponse;
import in.anytimework.atwbackend.payroll.cancellation.api.admin.dto.VoidCancellationChargeRequest;
import in.anytimework.atwbackend.payroll.cancellation.application.CancellationChargeQueryService;
import in.anytimework.atwbackend.payroll.cancellation.application.CancellationChargeView;
import in.anytimework.atwbackend.payroll.cancellation.domain.CancellationChargeStatus;
import in.anytimework.atwbackend.shared.api.ApiResponse;
import in.anytimework.atwbackend.shared.api.ApiVersions;
import in.anytimework.atwbackend.shared.api.PageResponse;
import in.anytimework.atwbackend.shared.security.jwt.CurrentAdmin;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.SortDefault;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * Cancellation Compensation records (payroll redesign step 2h, plan §4.7, §18 BB): read them, see what each company
 * owes, and void a mistaken one. A charge is made when an admin confirms a cancel or shorten on the vacancy
 * ({@code POST /api/v1/admin/vacancies/{id}/cancellation}).
 */
@Tag(name = "Payroll - Cancellation Compensation", description = "What companies owe their booked workers for late "
        + "cancels and shortens (step 2h). Compensation, not wages: no statutory, no deductions, never on a pay slip. "
        + "Billed on its own invoice line; workers are paid only after the company pays (billing and the wallet "
        + "come later).")
@RestController
@RequestMapping(ApiVersions.V1 + "/admin/payroll/cancellation-compensations")
public class AdminCancellationCompensationController {

    private final CancellationChargeQueryService service;
    private final CurrentAdmin currentAdmin;

    public AdminCancellationCompensationController(CancellationChargeQueryService service,
                                                   CurrentAdmin currentAdmin) {
        this.service = service;
        this.currentAdmin = currentAdmin;
    }

    @Operation(summary = "List Cancellation Compensations", description = """
            **Permission:** `payroll.view_reports`.

            Every confirmed cancel and shorten, newest first by default (`sort=confirmedAt,desc`). Filter by \\
            `companyId`, `vacancyId` and `status`: `AWAITING_PAYMENT` (the pending list: billed to the company, \\
            workers paid once it pays), `NO_CHARGE` (nothing to pay, kept as the record of who asked) or `VOIDED`. \\
            Each row leaves `shares` empty and `workersCharged` out: open one for them.""")
    @Parameter(name = "status", description = "AWAITING_PAYMENT, NO_CHARGE or VOIDED.")
    @GetMapping
    @PreAuthorize("@authz.has('payroll.view_reports')")
    public ApiResponse<PageResponse<CancellationChargeResponse>> list(
            @RequestParam(required = false) UUID companyId,
            @RequestParam(required = false) UUID vacancyId,
            @RequestParam(required = false) CancellationChargeStatus status,
            @SortDefault(sort = "confirmedAt", direction = Sort.Direction.DESC) Pageable pageable) {
        PageResponse<CancellationChargeView> page = service.list(companyId, vacancyId, status, pageable);
        return ApiResponse.ok(new PageResponse<>(page.content().stream().map(CancellationChargeResponse::from).toList(),
                page.page(), page.size(), page.totalElements(), page.totalPages(), page.first(), page.last()));
    }

    @Operation(summary = "What each company owes", description = """
            **Permission:** `payroll.view_reports`.

            Per company, the charges still `AWAITING_PAYMENT` and their total, by company name. A company with \\
            nothing awaiting payment has no row.""")
    @GetMapping("/awaiting-payment-by-company")
    @PreAuthorize("@authz.has('payroll.view_reports')")
    public ApiResponse<List<CompanyAwaitingResponse>> awaitingByCompany() {
        return ApiResponse.ok(service.awaitingByCompany().stream().map(CompanyAwaitingResponse::from).toList());
    }

    @Operation(summary = "Get a Cancellation Compensation", description = """
            **Permission:** `payroll.view_reports`.

            One charge with its `shares` (one per worker charged, by worker name) and `workersCharged`. \\
            **404** when it doesn't exist.""")
    @GetMapping("/{id}")
    @PreAuthorize("@authz.has('payroll.view_reports')")
    public ApiResponse<CancellationChargeResponse> get(@PathVariable UUID id) {
        return ApiResponse.ok(CancellationChargeResponse.from(service.get(id)));
    }

    @Operation(summary = "Void a Cancellation Compensation", description = """
            **Super Admin only.**

            Cancels a charge still `AWAITING_PAYMENT` because ATW made a mistake, with a `reason`: it becomes \\
            `VOIDED` and is never billed or paid. The vacancy change itself is not undone. **422** when the charge \\
            isn't awaiting payment; **404** when it doesn't exist.""")
    @PostMapping("/{id}/void")
    @PreAuthorize("@authz.isSuperAdmin()")
    public ApiResponse<CancellationChargeResponse> voidCharge(@PathVariable UUID id,
            @Valid @RequestBody VoidCancellationChargeRequest request) {
        return ApiResponse.ok(CancellationChargeResponse.from(service.voidCharge(id, request.reason(),
                currentAdmin.id().orElse(null))));
    }
}
