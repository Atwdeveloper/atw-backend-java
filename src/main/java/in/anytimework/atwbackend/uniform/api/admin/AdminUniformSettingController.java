package in.anytimework.atwbackend.uniform.api.admin;

import in.anytimework.atwbackend.shared.api.ApiResponse;
import in.anytimework.atwbackend.shared.api.ApiVersions;
import in.anytimework.atwbackend.shared.api.PageResponse;
import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import in.anytimework.atwbackend.uniform.api.admin.dto.CreateUniformSettingRequest;
import in.anytimework.atwbackend.uniform.api.admin.dto.UniformSettingResponse;
import in.anytimework.atwbackend.uniform.api.admin.dto.UpdateActiveStatusRequest;
import in.anytimework.atwbackend.uniform.application.CreateUniformSettingCommand;
import in.anytimework.atwbackend.uniform.application.UniformSettingSearchCriteria;
import in.anytimework.atwbackend.uniform.application.UniformSettingService;
import in.anytimework.atwbackend.uniform.application.UniformSettingView;
import in.anytimework.atwbackend.uniform.domain.UniformSettingType;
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
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/**
 * Admin-adjustable uniform-program threshold CRUD (requirement #1 - days-worked-for-first-free, free
 * units/year). No update/edit of an existing setting's value and no delete - a correction is always a new
 * effective-dated version (see {@code UniformSettingService}'s own Javadoc). The create and status-toggle
 * endpoints are Super-Admin-only - no amount of regular {@code uniform_setting.*} permission grants them,
 * same precedent {@code AdminDesignationController}'s {@code statutory-settings} endpoint already
 * establishes: these settings change the free-uniform cost/eligibility rule for every worker
 * platform-wide, not just one row.
 */
@RestController
@RequestMapping(ApiVersions.V1 + "/admin/uniform/settings")
@Tag(name = "Uniform - Settings", description = "Admin-adjustable uniform-program thresholds (days worked for first free uniform, free units per year).")
public class AdminUniformSettingController {

    private final UniformSettingService uniformSettingService;

    public AdminUniformSettingController(UniformSettingService uniformSettingService) {
        this.uniformSettingService = uniformSettingService;
    }

    @GetMapping
    @PreAuthorize("@authz.has('uniform_setting.view')")
    @Operation(summary = "List uniform settings", description = """
            Permission: `uniform_setting.view`.

            Every version of every setting type, not just the currently-effective one - use `GET /current` \
            for the "one row per type" view. Allowed `sort` values: `settingType`, `effectiveFrom`, \
            `settingValue`, `status`, `createdAt`.""")
    public ApiResponse<PageResponse<UniformSettingResponse>> list(
            @RequestParam(required = false) Set<UniformSettingType> settingTypes,
            @RequestParam(required = false) Set<ActiveStatus> statuses,
            @PageableDefault(sort = "effectiveFrom", direction = Sort.Direction.DESC) Pageable pageable) {
        PageResponse<UniformSettingView> page = uniformSettingService.list(new UniformSettingSearchCriteria(settingTypes, statuses), pageable);
        return ApiResponse.ok(mapPage(page, AdminUniformSettingController::toResponse));
    }

    @GetMapping("/current")
    @PreAuthorize("@authz.has('uniform_setting.view')")
    @Operation(summary = "Get the current value of every setting type", description = """
            Permission: `uniform_setting.view`.

            Exactly ONE row per `settingType` - whichever version is currently in force as of `asOf` \
            (defaults to today). A type with no `ACTIVE` row in force as of `asOf` simply does not appear.""")
    public ApiResponse<List<UniformSettingResponse>> listCurrent(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf) {
        return ApiResponse.ok(uniformSettingService.listCurrent(asOf).stream().map(AdminUniformSettingController::toResponse).toList());
    }

    @GetMapping("/{id}")
    @PreAuthorize("@authz.has('uniform_setting.view')")
    @Operation(summary = "Get a uniform setting by id", description = "Permission: `uniform_setting.view`.")
    public ApiResponse<UniformSettingResponse> get(@PathVariable UUID id) {
        return ApiResponse.ok(toResponse(uniformSettingService.get(id)));
    }

    @PostMapping
    @PreAuthorize("@authz.isSuperAdmin()")
    @Operation(summary = "Create a new uniform setting version (Super-Admin only)", description = """
            Permission: Super-Admin only - holding `uniform_setting.view` is NOT enough.

            Always creates a new, independent, immutable version. Business rule: an `ACTIVE` setting for \
            this exact (`settingType`, `effectiveFrom`) combination must not already exist.""")
    public ApiResponse<UniformSettingResponse> create(@Valid @RequestBody CreateUniformSettingRequest request) {
        CreateUniformSettingCommand command = new CreateUniformSettingCommand(request.settingType(), request.settingValue(), request.effectiveFrom());
        return ApiResponse.ok(toResponse(uniformSettingService.create(command)));
    }

    @PostMapping("/{id}/status")
    @PreAuthorize("@authz.isSuperAdmin()")
    @Operation(summary = "Set a uniform setting's status (Super-Admin only)", description = """
            Permission: Super-Admin only - holding `uniform_setting.view` is NOT enough. The only way to \
            retract a wrongly-entered setting version.""")
    public ApiResponse<UniformSettingResponse> updateStatus(@PathVariable UUID id, @Valid @RequestBody UpdateActiveStatusRequest request) {
        return ApiResponse.ok(toResponse(uniformSettingService.updateStatus(id, request.status())));
    }

    private static UniformSettingResponse toResponse(UniformSettingView view) {
        return new UniformSettingResponse(view.id(), view.settingType(), view.settingValue(), view.effectiveFrom(), view.status());
    }

    /** No {@code PageResponse.map(...)} exists on purpose (it is a plain transport record, not a functor) - mirrors {@code AdminPayrollRateController}'s identical helper. */
    private static <T, R> PageResponse<R> mapPage(PageResponse<T> page, Function<T, R> mapper) {
        return new PageResponse<>(page.content().stream().map(mapper).toList(), page.page(), page.size(),
                page.totalElements(), page.totalPages(), page.first(), page.last());
    }
}
