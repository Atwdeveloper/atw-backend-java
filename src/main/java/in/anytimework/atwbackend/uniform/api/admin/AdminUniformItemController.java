package in.anytimework.atwbackend.uniform.api.admin;

import in.anytimework.atwbackend.shared.api.ApiResponse;
import in.anytimework.atwbackend.shared.api.ApiVersions;
import in.anytimework.atwbackend.shared.api.BulkActionResult;
import in.anytimework.atwbackend.shared.api.BulkIdsRequest;
import in.anytimework.atwbackend.shared.api.PageResponse;
import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import in.anytimework.atwbackend.uniform.api.admin.dto.BulkUpdateUniformItemStatusRequest;
import in.anytimework.atwbackend.uniform.api.admin.dto.CreateUniformItemRequest;
import in.anytimework.atwbackend.uniform.api.admin.dto.UniformItemResponse;
import in.anytimework.atwbackend.uniform.api.admin.dto.UpdateActiveStatusRequest;
import in.anytimework.atwbackend.uniform.api.admin.dto.UpdateUniformItemRequest;
import in.anytimework.atwbackend.uniform.application.UniformItemSearchCriteria;
import in.anytimework.atwbackend.uniform.application.UniformItemService;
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
 * Uniform catalog item (the ATW-admin-priced master price list, requirement #10) CRUD. Shares the
 * {@code uniform_catalog.*} permission namespace with {@link AdminDressTypeController}.
 */
@RestController
@RequestMapping(ApiVersions.V1 + "/admin/uniform/items")
@Tag(name = "Uniform - Catalog Items", description = "ATW-admin-priced uniform catalog (the master price list).")
public class AdminUniformItemController {

    private final UniformItemService uniformItemService;

    public AdminUniformItemController(UniformItemService uniformItemService) {
        this.uniformItemService = uniformItemService;
    }

    @GetMapping
    @PreAuthorize("@authz.has('uniform_catalog.view')")
    @Operation(summary = "List uniform catalog items", description = "Permission: `uniform_catalog.view`. "
            + "Allowed `sort` values: `name`, `price`, `status`, `createdAt`.")
    public ApiResponse<PageResponse<UniformItemResponse>> list(
            @RequestParam(required = false) Set<UUID> dressTypeIds,
            @RequestParam(required = false) Set<ActiveStatus> statuses,
            @RequestParam(required = false) String search,
            @PageableDefault(sort = "name", direction = Sort.Direction.ASC) Pageable pageable) {
        return ApiResponse.ok(uniformItemService.list(new UniformItemSearchCriteria(dressTypeIds, statuses, search), pageable));
    }

    @GetMapping("/{id}")
    @PreAuthorize("@authz.has('uniform_catalog.view')")
    @Operation(summary = "Get a catalog item by id", description = "Permission: `uniform_catalog.view`.")
    public ApiResponse<UniformItemResponse> get(@PathVariable UUID id) {
        return ApiResponse.ok(uniformItemService.get(id));
    }

    @PostMapping
    @PreAuthorize("@authz.has('uniform_catalog.create')")
    @Operation(summary = "Create a catalog item", description = "Permission: `uniform_catalog.create`. "
            + "`name` must be unique within its `dressTypeId`. `price` is ATW-admin-set (requirement #4) - "
            + "there is no company-facing override.")
    public ApiResponse<UniformItemResponse> create(@Valid @RequestBody CreateUniformItemRequest request) {
        return ApiResponse.ok(uniformItemService.create(request));
    }

    @PutMapping("/{id}")
    @PreAuthorize("@authz.has('uniform_catalog.edit')")
    @Operation(summary = "Update a catalog item", description = "Permission: `uniform_catalog.edit`. "
            + "Full replace; does not affect any order already placed (name/price are snapshotted per order line).")
    public ApiResponse<UniformItemResponse> update(@PathVariable UUID id, @Valid @RequestBody UpdateUniformItemRequest request) {
        return ApiResponse.ok(uniformItemService.update(id, request));
    }

    @PostMapping("/{id}/status")
    @PreAuthorize("@authz.has('uniform_catalog.toggle_status')")
    @Operation(summary = "Set a catalog item's status", description = "Permission: `uniform_catalog.toggle_status`. "
            + "An INACTIVE item cannot be newly ordered, but existing orders referencing it are unaffected.")
    public ApiResponse<UniformItemResponse> updateStatus(@PathVariable UUID id, @Valid @RequestBody UpdateActiveStatusRequest request) {
        return ApiResponse.ok(uniformItemService.updateStatus(id, request.status()));
    }

    @PostMapping("/bulk-status")
    @PreAuthorize("@authz.has('uniform_catalog.toggle_status')")
    @Operation(summary = "Set status for several catalog items at once", description = "Permission: `uniform_catalog.toggle_status`. "
            + "Partial success is normal; check `data.failures` for any id that was skipped and why.")
    public ApiResponse<BulkActionResult> bulkUpdateStatus(@Valid @RequestBody BulkUpdateUniformItemStatusRequest request) {
        return ApiResponse.ok(uniformItemService.bulkUpdateStatus(request.ids(), request.status()));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("@authz.has('uniform_catalog.delete')")
    @Operation(summary = "Delete a catalog item", description = "Permission: `uniform_catalog.delete`. "
            + "Rejected with 409 if any order still references it - deactivate it instead.")
    public ApiResponse<Void> delete(@PathVariable UUID id) {
        uniformItemService.delete(id);
        return ApiResponse.ok();
    }

    @PostMapping("/bulk-delete")
    @PreAuthorize("@authz.has('uniform_catalog.delete')")
    @Operation(summary = "Delete several catalog items at once", description = "Permission: `uniform_catalog.delete`. "
            + "Partial success is normal; check `data.failures` for any id that was skipped and why.")
    public ApiResponse<BulkActionResult> bulkDelete(@Valid @RequestBody BulkIdsRequest request) {
        return ApiResponse.ok(uniformItemService.bulkDelete(request.ids()));
    }
}
