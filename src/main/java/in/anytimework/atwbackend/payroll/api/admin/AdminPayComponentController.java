package in.anytimework.atwbackend.payroll.api.admin;

import in.anytimework.atwbackend.payroll.api.admin.dto.BulkUpdatePayComponentStatusRequest;
import in.anytimework.atwbackend.payroll.api.admin.dto.BulkUpdatePayComponentStatutoryMappingStatusRequest;
import in.anytimework.atwbackend.payroll.api.admin.dto.CreatePayComponentRequest;
import in.anytimework.atwbackend.payroll.api.admin.dto.CreatePayComponentStatutoryMappingRequest;
import in.anytimework.atwbackend.payroll.api.admin.dto.PayComponentResponse;
import in.anytimework.atwbackend.payroll.api.admin.dto.PayComponentStatutoryMappingResponse;
import in.anytimework.atwbackend.payroll.api.admin.dto.UpdateActiveStatusRequest;
import in.anytimework.atwbackend.payroll.application.CreatePayComponentCommand;
import in.anytimework.atwbackend.payroll.application.CreatePayComponentStatutoryMappingCommand;
import in.anytimework.atwbackend.payroll.application.PayComponentSearchCriteria;
import in.anytimework.atwbackend.payroll.application.PayComponentService;
import in.anytimework.atwbackend.payroll.application.PayComponentStatutoryMappingSearchCriteria;
import in.anytimework.atwbackend.payroll.application.PayComponentStatutoryMappingView;
import in.anytimework.atwbackend.payroll.application.PayComponentView;
import in.anytimework.atwbackend.payroll.domain.StatutoryHead;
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
 * Covers BOTH halves of this module's third admin concept - the simple pay-component catalog
 * ({@code /pay-components}) and its versioned statutory mapping ({@code /pay-components/statutory-mappings})
 * - the same way a single {@code AdminPayrollRateController} handles its one concept elsewhere in this module. Two independent
 * permission modules gate the two halves ({@code pay_component.*} / {@code pay_component_statutory_mapping.*}),
 * even though one controller serves both - see {@link PayComponentService}'s Javadoc.
 */
@RestController
@RequestMapping(ApiVersions.V1 + "/admin/pay-components")
@Tag(name = "Payroll - Pay Components", description = "The pay-component catalog (e.g. BONUS, EL allowance, "
        + "Night Allowance) and, under `/statutory-mappings`, which components are excluded from a given "
        + "statutory test's base (e.g. the minimum-wage comparison base: rate minus bonus minus EL). The "
        + "catalog itself is a simple, NOT effective-dated reference list (a component exists or it doesn't); "
        + "the statutory mapping is versioned/effective-dated, immutable once created, with no edit/delete - "
        + "same shape as Payroll Rates/Settings.")
public class AdminPayComponentController {

    private final PayComponentService payComponentService;

    public AdminPayComponentController(PayComponentService payComponentService) {
        this.payComponentService = payComponentService;
    }

    // ================================================================================================
    // pay_component
    // ================================================================================================

    @GetMapping
    @PreAuthorize("@authz.has('pay_component.view')")
    @Operation(summary = "List pay components", description = """
            Permission: `pay_component.view`.

            Paginated, status-filterable, free-text-searchable (over `code`/`name`) list. Default sort is \
            `displayOrder,asc`. Allowed `sort` values: `code`, `name`, `displayOrder`, `status`, `createdAt`.""")
    public ApiResponse<PageResponse<PayComponentResponse>> listComponents(
            @RequestParam(required = false) Set<ActiveStatus> statuses,
            @RequestParam(required = false) String search,
            @PageableDefault(sort = "displayOrder") Pageable pageable) {
        PageResponse<PayComponentView> page = payComponentService.listComponents(new PayComponentSearchCriteria(statuses, search), pageable);
        return ApiResponse.ok(mapPage(page, AdminPayComponentController::toResponse));
    }

    @GetMapping("/{id}")
    @PreAuthorize("@authz.has('pay_component.view')")
    @Operation(summary = "Get a pay component by id", description = "Permission: `pay_component.view`.")
    public ApiResponse<PayComponentResponse> getComponent(@PathVariable UUID id) {
        return ApiResponse.ok(toResponse(payComponentService.getComponent(id)));
    }

    @PostMapping
    @PreAuthorize("@authz.has('pay_component.create')")
    @Operation(summary = "Create a pay component", description = """
            Permission: `pay_component.create`.

            Validation: `code` required, non-blank, max 40 chars, must be unique; `name` required, non-blank, \
            max 100 chars; `displayOrder` required, >= 0.""")
    public ApiResponse<PayComponentResponse> createComponent(@Valid @RequestBody CreatePayComponentRequest request) {
        return ApiResponse.ok(toResponse(payComponentService.createComponent(toCommand(request))));
    }

    @PostMapping("/{id}/status")
    @PreAuthorize("@authz.has('pay_component.toggle_status')")
    @Operation(summary = "Set a pay component's status", description = "Permission: `pay_component.toggle_status`. "
            + "Explicit target status, not a blind toggle.")
    public ApiResponse<PayComponentResponse> updateComponentStatus(@PathVariable UUID id, @Valid @RequestBody UpdateActiveStatusRequest request) {
        return ApiResponse.ok(toResponse(payComponentService.updateComponentStatus(id, request.status())));
    }

    @PostMapping("/bulk-status")
    @PreAuthorize("@authz.has('pay_component.toggle_status')")
    @Operation(summary = "Set status for several pay components at once", description = "Permission: "
            + "`pay_component.toggle_status`. Partial success is normal; check `data.failures` for any id that "
            + "was skipped and why.")
    public ApiResponse<BulkActionResult> bulkUpdateComponentStatus(@Valid @RequestBody BulkUpdatePayComponentStatusRequest request) {
        return ApiResponse.ok(payComponentService.bulkUpdateComponentStatus(request.ids(), request.status()));
    }

    // ================================================================================================
    // pay_component_statutory_mapping
    // ================================================================================================

    @GetMapping("/statutory-mappings")
    @PreAuthorize("@authz.has('pay_component_statutory_mapping.view')")
    @Operation(summary = "List pay-component statutory mappings", description = """
            Permission: `pay_component_statutory_mapping.view`.

            Paginated, multiselect-filterable, sortable list of every version of every (pay component, \
            statutory head) pair - use `GET /statutory-mappings/current` for the "one row per pair" view. \
            Default sort is `effectiveFrom,desc`. Allowed `sort` values: `payComponentId`, `statutoryHead`, \
            `effectiveFrom`, `excluded`, `status`, `createdAt`.""")
    public ApiResponse<PageResponse<PayComponentStatutoryMappingResponse>> listMappings(
            @RequestParam(required = false) Set<UUID> payComponentIds,
            @RequestParam(required = false) Set<StatutoryHead> statutoryHeads,
            @RequestParam(required = false) Set<ActiveStatus> statuses,
            @PageableDefault(sort = "effectiveFrom", direction = Sort.Direction.DESC) Pageable pageable) {
        PageResponse<PayComponentStatutoryMappingView> page = payComponentService.listMappings(
                new PayComponentStatutoryMappingSearchCriteria(payComponentIds, statutoryHeads, statuses), pageable);
        return ApiResponse.ok(mapPage(page, AdminPayComponentController::toResponse));
    }

    @GetMapping("/statutory-mappings/current")
    @PreAuthorize("@authz.has('pay_component_statutory_mapping.view')")
    @Operation(summary = "List the current statutory mapping for every (pay component, statutory head) pair", description = """
            Permission: `pay_component_statutory_mapping.view`.

            Exactly ONE row per (pay component, statutory head) pair - whichever version is currently in force \
            as of `asOf` (defaults to today). A pair with no `ACTIVE` row in force simply does not appear.""")
    public ApiResponse<PageResponse<PayComponentStatutoryMappingResponse>> listCurrentMappings(
            @RequestParam(required = false) Set<UUID> payComponentIds,
            @RequestParam(required = false) Set<StatutoryHead> statutoryHeads,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf,
            @PageableDefault(sort = "effectiveFrom", direction = Sort.Direction.DESC) Pageable pageable) {
        PageResponse<PayComponentStatutoryMappingView> page = payComponentService.listCurrentMappings(
                new PayComponentStatutoryMappingSearchCriteria(payComponentIds, statutoryHeads, null), asOf, pageable);
        return ApiResponse.ok(mapPage(page, AdminPayComponentController::toResponse));
    }

    @GetMapping("/statutory-mappings/{id}")
    @PreAuthorize("@authz.has('pay_component_statutory_mapping.view')")
    @Operation(summary = "Get a pay-component statutory mapping by id", description = "Permission: `pay_component_statutory_mapping.view`.")
    public ApiResponse<PayComponentStatutoryMappingResponse> getMapping(@PathVariable UUID id) {
        return ApiResponse.ok(toResponse(payComponentService.getMapping(id)));
    }

    @PostMapping("/statutory-mappings")
    @PreAuthorize("@authz.has('pay_component_statutory_mapping.create')")
    @Operation(summary = "Create a new pay-component statutory mapping version", description = """
            Permission: `pay_component_statutory_mapping.create`.

            Always creates a new, independent, immutable version. Validation: `payComponentId` required, must \
            be an existing pay component; `statutoryHead` required; `excluded` required; `effectiveFrom` \
            required.

            Business rule: an `ACTIVE` mapping for this exact (`payComponentId`, `statutoryHead`, \
            `effectiveFrom`) combination must not already exist.""")
    public ApiResponse<PayComponentStatutoryMappingResponse> createMapping(@Valid @RequestBody CreatePayComponentStatutoryMappingRequest request) {
        return ApiResponse.ok(toResponse(payComponentService.createStatutoryMapping(toCommand(request))));
    }

    @PostMapping("/statutory-mappings/{id}/status")
    @PreAuthorize("@authz.has('pay_component_statutory_mapping.toggle_status')")
    @Operation(summary = "Set a mapping's status", description = "Permission: `pay_component_statutory_mapping.toggle_status`. "
            + "Explicit target status, not a blind toggle.")
    public ApiResponse<PayComponentStatutoryMappingResponse> updateMappingStatus(@PathVariable UUID id, @Valid @RequestBody UpdateActiveStatusRequest request) {
        return ApiResponse.ok(toResponse(payComponentService.updateMappingStatus(id, request.status())));
    }

    @PostMapping("/statutory-mappings/bulk-status")
    @PreAuthorize("@authz.has('pay_component_statutory_mapping.toggle_status')")
    @Operation(summary = "Set status for several mappings at once", description = "Permission: "
            + "`pay_component_statutory_mapping.toggle_status`. Partial success is normal; check `data.failures` "
            + "for any id that was skipped and why.")
    public ApiResponse<BulkActionResult> bulkUpdateMappingStatus(@Valid @RequestBody BulkUpdatePayComponentStatutoryMappingStatusRequest request) {
        return ApiResponse.ok(payComponentService.bulkUpdateMappingStatus(request.ids(), request.status()));
    }

    // ---- mapping helpers --------------------------------------------------------------------------

    private static CreatePayComponentStatutoryMappingCommand toCommand(CreatePayComponentStatutoryMappingRequest request) {
        return new CreatePayComponentStatutoryMappingCommand(request.payComponentId(), request.statutoryHead(), request.excluded(), request.effectiveFrom());
    }

    private static PayComponentStatutoryMappingResponse toResponse(PayComponentStatutoryMappingView view) {
        return new PayComponentStatutoryMappingResponse(view.id(), view.payComponentId(), view.statutoryHead(), view.excluded(), view.effectiveFrom(), view.status());
    }

    // ---- component helpers -------------------------------------------------------------------------

    private static CreatePayComponentCommand toCommand(CreatePayComponentRequest request) {
        return new CreatePayComponentCommand(request.code(), request.name(), request.displayOrder());
    }

    private static PayComponentResponse toResponse(PayComponentView view) {
        return new PayComponentResponse(view.id(), view.code(), view.name(), view.displayOrder(), view.status());
    }

    private static <T, R> PageResponse<R> mapPage(PageResponse<T> page, Function<T, R> mapper) {
        return new PageResponse<>(page.content().stream().map(mapper).toList(), page.page(), page.size(),
                page.totalElements(), page.totalPages(), page.first(), page.last());
    }
}
