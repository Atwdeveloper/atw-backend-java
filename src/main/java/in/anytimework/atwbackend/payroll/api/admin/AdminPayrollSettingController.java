package in.anytimework.atwbackend.payroll.api.admin;

import in.anytimework.atwbackend.payroll.api.admin.dto.BulkUpdatePayrollSettingStatusRequest;
import in.anytimework.atwbackend.payroll.api.admin.dto.CreatePayrollSettingRequest;
import in.anytimework.atwbackend.payroll.api.admin.dto.PayrollSettingResponse;
import in.anytimework.atwbackend.payroll.api.admin.dto.UpdateActiveStatusRequest;
import in.anytimework.atwbackend.payroll.application.CreatePayrollSettingCommand;
import in.anytimework.atwbackend.payroll.application.PayrollSettingSearchCriteria;
import in.anytimework.atwbackend.payroll.application.PayrollSettingService;
import in.anytimework.atwbackend.payroll.application.PayrollSettingView;
import in.anytimework.atwbackend.payroll.domain.PayrollSettingKey;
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
 * Payroll policy-switch CRUD (see {@link PayrollSettingKey} for the full list - just
 * {@code GROSS_PAY_CAP_ENFORCEMENT} this phase). Same immutable-version/no-edit/no-delete shape as
 * {@link AdminPayrollRateController} - see that controller's and {@code PayrollSetting}'s Javadoc. Every
 * endpoint requires the matching {@code payroll_setting.*} permission.
 */
@RestController
@RequestMapping(ApiVersions.V1 + "/admin/payroll-settings")
@Tag(name = "Payroll - Settings", description = "Admin-configurable payroll policy switches (e.g. whether "
        + "exceeding the gross-pay cap only warns or blocks a payroll run), effective from a given date. Rows "
        + "are IMMUTABLE once created and this entity has NO edit and NO delete/bulk-delete endpoint at all - a "
        + "correction is always a brand-new `create` carrying its own `effectiveFrom`, never an in-place edit.")
public class AdminPayrollSettingController {

    private final PayrollSettingService payrollSettingService;

    public AdminPayrollSettingController(PayrollSettingService payrollSettingService) {
        this.payrollSettingService = payrollSettingService;
    }

    @GetMapping
    @PreAuthorize("@authz.has('payroll_setting.view')")
    @Operation(summary = "List payroll settings", description = """
            Permission: `payroll_setting.view`.

            Paginated, multiselect-filterable, sortable list of every version of every setting key - use \
            `GET /current` for the "one row per key" view. Default sort is `effectiveFrom,desc`. Allowed `sort` \
            values: `settingKey`, `effectiveFrom`, `settingValue`, `status`, `createdAt`.""")
    public ApiResponse<PageResponse<PayrollSettingResponse>> list(
            @RequestParam(required = false) Set<PayrollSettingKey> settingKeys,
            @RequestParam(required = false) Set<ActiveStatus> statuses,
            @PageableDefault(sort = "effectiveFrom", direction = Sort.Direction.DESC) Pageable pageable) {
        PageResponse<PayrollSettingView> page = payrollSettingService.list(new PayrollSettingSearchCriteria(settingKeys, statuses), pageable);
        return ApiResponse.ok(mapPage(page, AdminPayrollSettingController::toResponse));
    }

    @GetMapping("/current")
    @PreAuthorize("@authz.has('payroll_setting.view')")
    @Operation(summary = "List the current value for every setting key", description = """
            Permission: `payroll_setting.view`.

            Exactly ONE row per `settingKey` - whichever version is currently in force as of `asOf` (defaults \
            to today). Allowed `sort` values: `settingKey`, `effectiveFrom`, `settingValue`, `createdAt`.""")
    public ApiResponse<PageResponse<PayrollSettingResponse>> listCurrent(
            @RequestParam(required = false) Set<PayrollSettingKey> settingKeys,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf,
            @PageableDefault(sort = "effectiveFrom", direction = Sort.Direction.DESC) Pageable pageable) {
        PageResponse<PayrollSettingView> page = payrollSettingService.listCurrent(new PayrollSettingSearchCriteria(settingKeys, null), asOf, pageable);
        return ApiResponse.ok(mapPage(page, AdminPayrollSettingController::toResponse));
    }

    @GetMapping("/{id}")
    @PreAuthorize("@authz.has('payroll_setting.view')")
    @Operation(summary = "Get a payroll setting by id", description = "Permission: `payroll_setting.view`.")
    public ApiResponse<PayrollSettingResponse> get(@PathVariable UUID id) {
        return ApiResponse.ok(toResponse(payrollSettingService.get(id)));
    }

    @PostMapping
    @PreAuthorize("@authz.has('payroll_setting.create')")
    @Operation(summary = "Create a new payroll setting version", description = """
            Permission: `payroll_setting.create`.

            Always creates a new, independent, immutable version. Validation: `settingKey` required; \
            `settingValue` required, non-blank, max 20 chars (its allowed token set is enforced by the \
            database, not here - see `CreatePayrollSettingRequest`'s Javadoc); `effectiveFrom` required.

            Business rule: an `ACTIVE` setting for this exact (`settingKey`, `effectiveFrom`) combination must \
            not already exist.""")
    public ApiResponse<PayrollSettingResponse> create(@Valid @RequestBody CreatePayrollSettingRequest request) {
        return ApiResponse.ok(toResponse(payrollSettingService.create(toCommand(request))));
    }

    @PostMapping("/{id}/status")
    @PreAuthorize("@authz.has('payroll_setting.toggle_status')")
    @Operation(summary = "Set a setting's status", description = "Permission: `payroll_setting.toggle_status`. "
            + "Explicit target status, not a blind toggle.")
    public ApiResponse<PayrollSettingResponse> updateStatus(@PathVariable UUID id, @Valid @RequestBody UpdateActiveStatusRequest request) {
        return ApiResponse.ok(toResponse(payrollSettingService.updateStatus(id, request.status())));
    }

    @PostMapping("/bulk-status")
    @PreAuthorize("@authz.has('payroll_setting.toggle_status')")
    @Operation(summary = "Set status for several settings at once", description = "Permission: "
            + "`payroll_setting.toggle_status`. Partial success is normal; check `data.failures` for any id "
            + "that was skipped and why.")
    public ApiResponse<BulkActionResult> bulkUpdateStatus(@Valid @RequestBody BulkUpdatePayrollSettingStatusRequest request) {
        return ApiResponse.ok(payrollSettingService.bulkUpdateStatus(request.ids(), request.status()));
    }

    private static CreatePayrollSettingCommand toCommand(CreatePayrollSettingRequest request) {
        return new CreatePayrollSettingCommand(request.settingKey(), request.settingValue(), request.effectiveFrom());
    }

    private static PayrollSettingResponse toResponse(PayrollSettingView view) {
        return new PayrollSettingResponse(view.id(), view.settingKey(), view.settingValue(), view.effectiveFrom(), view.status());
    }

    private static <T, R> PageResponse<R> mapPage(PageResponse<T> page, Function<T, R> mapper) {
        return new PageResponse<>(page.content().stream().map(mapper).toList(), page.page(), page.size(),
                page.totalElements(), page.totalPages(), page.first(), page.last());
    }
}
