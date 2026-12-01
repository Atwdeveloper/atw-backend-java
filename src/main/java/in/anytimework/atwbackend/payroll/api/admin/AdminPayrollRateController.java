package in.anytimework.atwbackend.payroll.api.admin;

import in.anytimework.atwbackend.payroll.api.admin.dto.BulkUpdatePayrollRateStatusRequest;
import in.anytimework.atwbackend.payroll.api.admin.dto.CreatePayrollRateRequest;
import in.anytimework.atwbackend.payroll.api.admin.dto.PayrollRateResponse;
import in.anytimework.atwbackend.payroll.api.admin.dto.UpdateActiveStatusRequest;
import in.anytimework.atwbackend.payroll.application.CreatePayrollRateCommand;
import in.anytimework.atwbackend.payroll.application.PayrollRateSearchCriteria;
import in.anytimework.atwbackend.payroll.application.PayrollRateService;
import in.anytimework.atwbackend.payroll.application.PayrollRateView;
import in.anytimework.atwbackend.payroll.domain.PayrollRateType;
import in.anytimework.atwbackend.shared.api.ApiResponse;
import in.anytimework.atwbackend.shared.api.ApiVersions;
import in.anytimework.atwbackend.shared.api.BulkActionResult;
import in.anytimework.atwbackend.shared.api.PageResponse;
import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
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
import java.util.function.Function;

/**
 * Statutory/payroll numeric constant CRUD (see {@link PayrollRateType} for the full list). No update/edit
 * endpoint for the rate value itself - a rate change is always a new {@code create} with a new
 * {@code effectiveFrom} (see {@code PayrollRate}'s Javadoc) - and no delete/bulk-delete endpoint either,
 * for the same append-only-history reasoning. Mirrors {@code AdminMinimumWageRateController} feature-for-
 * feature. Every endpoint requires the matching {@code payroll_rate.*} permission.
 */
@RestController
@RequestMapping(ApiVersions.V1 + "/admin/payroll-rates")
@Tag(name = "Payroll - Rates", description = "Statutory/payroll numeric constants (PF/ESIC/gratuity/bonus/GST "
        + "percentages, wage ceilings, and the plain-count constants payroll/attendance formulas need), "
        + "effective from a given date. Rows are IMMUTABLE once created and this entity has NO edit and NO "
        + "delete/bulk-delete endpoint at all - a correction is always a brand-new `create` carrying its own "
        + "`effectiveFrom`, never an in-place edit; a mis-entered row is retracted via status, never removed.")
public class AdminPayrollRateController {

    private final PayrollRateService payrollRateService;

    public AdminPayrollRateController(PayrollRateService payrollRateService) {
        this.payrollRateService = payrollRateService;
    }

    @GetMapping
    @PreAuthorize("@authz.has('payroll_rate.view')")
    @Operation(summary = "List payroll rates", description = """
            Permission: `payroll_rate.view`.

            Paginated, multiselect-filterable, sortable list of rate rows (every version of every rate type, \
            not just the currently-effective one - use `GET /current` for the "one row per type" view). Default \
            sort is `effectiveFrom,desc`. Allowed `sort` values: `rateType`, `effectiveFrom`, `rateValue`, \
            `status`, `createdAt`.""")
    public ApiResponse<PageResponse<PayrollRateResponse>> list(
            @RequestParam(required = false) Set<PayrollRateType> rateTypes,
            @RequestParam(required = false) Set<ActiveStatus> statuses,
            @PageableDefault(sort = "effectiveFrom", direction = Sort.Direction.DESC) Pageable pageable) {
        PageResponse<PayrollRateView> page = payrollRateService.list(new PayrollRateSearchCriteria(rateTypes, statuses), pageable);
        return ApiResponse.ok(mapPage(page, AdminPayrollRateController::toResponse));
    }

    @GetMapping("/current")
    @PreAuthorize("@authz.has('payroll_rate.view')")
    @Operation(summary = "List the current rate for every rate type", description = """
            Permission: `payroll_rate.view`.

            Exactly ONE row per `rateType` - whichever version is currently in force as of `asOf` (defaults to \
            today). A type with no `ACTIVE` row in force as of `asOf` simply does not appear - never reported \
            as an error. Allowed `sort` values: `rateType`, `effectiveFrom`, `rateValue`, `createdAt`.""")
    public ApiResponse<PageResponse<PayrollRateResponse>> listCurrent(
            @RequestParam(required = false) Set<PayrollRateType> rateTypes,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf,
            @PageableDefault(sort = "effectiveFrom", direction = Sort.Direction.DESC) Pageable pageable) {
        PageResponse<PayrollRateView> page = payrollRateService.listCurrent(new PayrollRateSearchCriteria(rateTypes, null), asOf, pageable);
        return ApiResponse.ok(mapPage(page, AdminPayrollRateController::toResponse));
    }

    @GetMapping("/{id}")
    @PreAuthorize("@authz.has('payroll_rate.view')")
    @Operation(summary = "Get a payroll rate by id", description = "Permission: `payroll_rate.view`.")
    public ApiResponse<PayrollRateResponse> get(@PathVariable UUID id) {
        return ApiResponse.ok(toResponse(payrollRateService.get(id)));
    }

    @PostMapping
    @PreAuthorize("@authz.has('payroll_rate.create')")
    @Operation(summary = "Create a new payroll rate version", description = """
            Permission: `payroll_rate.create`.

            Always creates a new, independent, immutable version. Validation: `rateType` required; `rateValue` \
            required, > 0, up to 10 integer and 4 fraction digits; `effectiveFrom` required.

            Business rule: an `ACTIVE` rate for this exact (`rateType`, `effectiveFrom`) combination must not \
            already exist.""")
    public ApiResponse<PayrollRateResponse> create(@Valid @RequestBody CreatePayrollRateRequest request) {
        return ApiResponse.ok(toResponse(payrollRateService.create(toCommand(request))));
    }

    @PostMapping("/{id}/status")
    @PreAuthorize("@authz.has('payroll_rate.toggle_status')")
    @Operation(summary = "Set a rate's status", description = "Permission: `payroll_rate.toggle_status`. Explicit "
            + "target status, not a blind toggle - the only way to retract a wrongly-entered rate.")
    public ApiResponse<PayrollRateResponse> updateStatus(@PathVariable UUID id, @Valid @RequestBody UpdateActiveStatusRequest request) {
        return ApiResponse.ok(toResponse(payrollRateService.updateStatus(id, request.status())));
    }

    @PostMapping("/bulk-status")
    @PreAuthorize("@authz.has('payroll_rate.toggle_status')")
    @Operation(summary = "Set status for several rates at once", description = "Permission: "
            + "`payroll_rate.toggle_status`. Partial success is normal; check `data.failures` for any id that "
            + "was skipped and why.")
    public ApiResponse<BulkActionResult> bulkUpdateStatus(@Valid @RequestBody BulkUpdatePayrollRateStatusRequest request) {
        return ApiResponse.ok(payrollRateService.bulkUpdateStatus(request.ids(), request.status()));
    }

    private static CreatePayrollRateCommand toCommand(CreatePayrollRateRequest request) {
        return new CreatePayrollRateCommand(request.rateType(), request.rateValue(), request.effectiveFrom());
    }

    private static PayrollRateResponse toResponse(PayrollRateView view) {
        return new PayrollRateResponse(view.id(), view.rateType(), view.rateValue(), view.effectiveFrom(), view.status());
    }

    /** No {@code PageResponse.map(...)} exists on purpose (it is a plain transport record, not a functor) - mirrors {@code AdminMinimumWageRateController}'s identical helper. */
    private static <T, R> PageResponse<R> mapPage(PageResponse<T> page, Function<T, R> mapper) {
        return new PageResponse<>(page.content().stream().map(mapper).toList(), page.page(), page.size(),
                page.totalElements(), page.totalPages(), page.first(), page.last());
    }
}
