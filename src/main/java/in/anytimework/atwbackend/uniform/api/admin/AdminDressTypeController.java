package in.anytimework.atwbackend.uniform.api.admin;

import in.anytimework.atwbackend.shared.api.ApiResponse;
import in.anytimework.atwbackend.shared.api.ApiVersions;
import in.anytimework.atwbackend.shared.api.BulkActionResult;
import in.anytimework.atwbackend.shared.api.BulkIdsRequest;
import in.anytimework.atwbackend.shared.api.PageResponse;
import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import in.anytimework.atwbackend.uniform.api.admin.dto.BulkUpdateDressTypeStatusRequest;
import in.anytimework.atwbackend.uniform.api.admin.dto.CreateDressTypeRequest;
import in.anytimework.atwbackend.uniform.api.admin.dto.DressTypeResponse;
import in.anytimework.atwbackend.uniform.api.admin.dto.UpdateActiveStatusRequest;
import in.anytimework.atwbackend.uniform.api.admin.dto.UpdateDressTypeRequest;
import in.anytimework.atwbackend.uniform.application.DressTypeSearchCriteria;
import in.anytimework.atwbackend.uniform.application.DressTypeService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Set;
import java.util.UUID;

/**
 * Dress-type (Shirt, Trousers, Cap, ...) CRUD - the classification
 * {@link in.anytimework.atwbackend.uniform.domain.UniformItem} catalog entries are grouped under. Shares
 * the {@code uniform_catalog.*} permission namespace with {@link AdminUniformItemController} - see the
 * implementation plan for why both are deliberately under one namespace rather than split per entity.
 */
@RestController
@RequestMapping(ApiVersions.V1 + "/admin/uniform/dress-types")
@Tag(name = "Uniform - Dress Types", description = "Admin-manageable uniform classification catalog (Shirt, Trousers, Cap, ...).")
public class AdminDressTypeController {

    private final DressTypeService dressTypeService;

    public AdminDressTypeController(DressTypeService dressTypeService) {
        this.dressTypeService = dressTypeService;
    }

    @GetMapping
    @PreAuthorize("@authz.has('uniform_catalog.view')")
    @Operation(summary = "List dress types", description = "Permission: `uniform_catalog.view`. "
            + "Allowed `sort` values: `name`, `status`, `createdAt`.")
    public ApiResponse<PageResponse<DressTypeResponse>> list(
            @RequestParam(required = false) Set<ActiveStatus> statuses,
            @RequestParam(required = false) String search,
            @PageableDefault(sort = "name", direction = Sort.Direction.ASC) Pageable pageable) {
        return ApiResponse.ok(dressTypeService.list(new DressTypeSearchCriteria(statuses, search), pageable));
    }

    @GetMapping("/{id}")
    @PreAuthorize("@authz.has('uniform_catalog.view')")
    @Operation(summary = "Get a dress type by id", description = "Permission: `uniform_catalog.view`.")
    public ApiResponse<DressTypeResponse> get(@PathVariable UUID id) {
        return ApiResponse.ok(dressTypeService.get(id));
    }

    @PostMapping
    @PreAuthorize("@authz.has('uniform_catalog.create')")
    @Operation(summary = "Create a dress type", description = "Permission: `uniform_catalog.create`. `name` must be unique.")
    public ApiResponse<DressTypeResponse> create(@Valid @RequestBody CreateDressTypeRequest request) {
        return ApiResponse.ok(dressTypeService.create(request));
    }

    @PutMapping("/{id}")
    @PreAuthorize("@authz.has('uniform_catalog.edit')")
    @Operation(summary = "Rename a dress type", description = "Permission: `uniform_catalog.edit`.")
    public ApiResponse<DressTypeResponse> update(@PathVariable UUID id, @Valid @RequestBody UpdateDressTypeRequest request) {
        return ApiResponse.ok(dressTypeService.update(id, request));
    }

    @PostMapping("/{id}/status")
    @PreAuthorize("@authz.has('uniform_catalog.toggle_status')")
    @Operation(summary = "Set a dress type's status", description = "Permission: `uniform_catalog.toggle_status`.")
    public ApiResponse<DressTypeResponse> updateStatus(@PathVariable UUID id, @Valid @RequestBody UpdateActiveStatusRequest request) {
        return ApiResponse.ok(dressTypeService.updateStatus(id, request.status()));
    }

    @PostMapping("/bulk-status")
    @PreAuthorize("@authz.has('uniform_catalog.toggle_status')")
    @Operation(summary = "Set status for several dress types at once", description = "Permission: `uniform_catalog.toggle_status`. "
            + "Partial success is normal; check `data.failures` for any id that was skipped and why.")
    public ApiResponse<BulkActionResult> bulkUpdateStatus(@Valid @RequestBody BulkUpdateDressTypeStatusRequest request) {
        return ApiResponse.ok(dressTypeService.bulkUpdateStatus(request.ids(), request.status()));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("@authz.has('uniform_catalog.delete')")
    @Operation(summary = "Delete a dress type", description = "Permission: `uniform_catalog.delete`. "
            + "Rejected with 409 if any catalog item still references it - deactivate it instead.")
    public ApiResponse<Void> delete(@PathVariable UUID id) {
        dressTypeService.delete(id);
        return ApiResponse.ok();
    }

    @PostMapping("/bulk-delete")
    @PreAuthorize("@authz.has('uniform_catalog.delete')")
    @Operation(summary = "Delete several dress types at once", description = "Permission: `uniform_catalog.delete`. "
            + "Partial success is normal; check `data.failures` for any id that was skipped and why.")
    public ApiResponse<BulkActionResult> bulkDelete(@Valid @RequestBody BulkIdsRequest request) {
        return ApiResponse.ok(dressTypeService.bulkDelete(request.ids()));
    }
}
