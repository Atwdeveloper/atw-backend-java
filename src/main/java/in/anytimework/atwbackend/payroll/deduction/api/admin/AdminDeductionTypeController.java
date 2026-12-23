package in.anytimework.atwbackend.payroll.deduction.api.admin;

import in.anytimework.atwbackend.payroll.api.admin.dto.UpdateActiveStatusRequest;
import in.anytimework.atwbackend.payroll.deduction.api.admin.dto.DeductionTypeChangeResponse;
import in.anytimework.atwbackend.payroll.deduction.api.admin.dto.DeductionTypeRequest;
import in.anytimework.atwbackend.payroll.deduction.api.admin.dto.DeductionTypeResponse;
import in.anytimework.atwbackend.payroll.deduction.application.DeductionTypeCommand;
import in.anytimework.atwbackend.payroll.deduction.application.DeductionTypeService;
import in.anytimework.atwbackend.shared.api.ApiResponse;
import in.anytimework.atwbackend.shared.api.ApiVersions;
import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import in.anytimework.atwbackend.shared.security.PermissionChecker;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * Payroll Setup → Deduction Types (plan §4.3, §10). Thin: maps requests to commands and views to responses;
 * {@link DeductionTypeService} holds every rule, including the Super Admin rule for types without approval (it
 * needs the type's current value, so the service gets {@code actorIsSuperAdmin} from here).
 */
@RestController
@RequestMapping(ApiVersions.V1 + "/admin/payroll/deduction-types")
@Tag(name = "Payroll Setup - Deduction Types", description = "The list of deduction types (Food, Accommodation, "
        + "Travel, Custom…), grown without a code change. Types are never deleted; an Inactive type can't be used for "
        + "new deductions, while existing ones keep applying. Rule problems come back as 422 "
        + "`BUSINESS_RULE_VIOLATION` with one `fieldErrors` entry per problem.")
public class AdminDeductionTypeController {

    private final DeductionTypeService typeService;
    private final PermissionChecker authz;

    public AdminDeductionTypeController(DeductionTypeService typeService, PermissionChecker authz) {
        this.typeService = typeService;
        this.authz = authz;
    }

    @GetMapping
    @PreAuthorize("@authz.has('payroll.deduction_type_manage') or @authz.has('deduction.view') "
            + "or @authz.has('deduction.create')")
    @Operation(summary = "List deduction types", description = """
            **Permission:** `payroll.deduction_type_manage`, `deduction.view` or `deduction.create` (the deduction \
            screens need the list for their type picker and filter).

            Every type in screen order; `status=ACTIVE` for a picker.""")
    public ApiResponse<List<DeductionTypeResponse>> list(
            @Parameter(description = "Only types with this status.") @RequestParam(required = false) ActiveStatus status) {
        return ApiResponse.ok(typeService.list(status).stream().map(DeductionTypeResponse::from).toList());
    }

    @PostMapping
    @PreAuthorize("@authz.has('payroll.deduction_type_manage')")
    @Operation(summary = "Add a deduction type", description = """
            **Permission:** `payroll.deduction_type_manage`; a type with `needsApproval: false` needs a Super Admin \
            (403 otherwise).

            Rules: a name, unique ignoring capital letters and spaces (`“Food” already exists (names ignore capital \
            letters and spaces).`); the payslip name defaults to the name; `needsApproval` is required. The new \
            type goes last and is Active.""")
    public ApiResponse<DeductionTypeChangeResponse> create(@Valid @RequestBody DeductionTypeRequest request) {
        return ApiResponse.ok(DeductionTypeChangeResponse.from(typeService.create(toCommand(request), authz.isSuperAdmin())));
    }

    @PutMapping("/{id}")
    @PreAuthorize("@authz.has('payroll.deduction_type_manage')")
    @Operation(summary = "Edit a deduction type", description = """
            **Permission:** `payroll.deduction_type_manage`; switching `needsApproval` from `true` to `false` needs a \
            Super Admin (403 otherwise).

            Same rules as Add. Deductions already made keep the approval they started with; a rename shows on old \
            credits too (the name is not copied onto them).""")
    public ApiResponse<DeductionTypeChangeResponse> update(@PathVariable UUID id,
                                                           @Valid @RequestBody DeductionTypeRequest request) {
        return ApiResponse.ok(DeductionTypeChangeResponse.from(
                typeService.update(id, toCommand(request), authz.isSuperAdmin())));
    }

    @PatchMapping("/{id}/status")
    @PreAuthorize("@authz.has('payroll.deduction_type_manage')")
    @Operation(summary = "Make a deduction type Active or Inactive", description = """
            **Permission:** `payroll.deduction_type_manage`.

            An explicit target, never a toggle. Inactive: new deductions can't use the type (422 on create); \
            existing deductions of the type keep applying.""")
    public ApiResponse<DeductionTypeChangeResponse> changeStatus(@PathVariable UUID id,
                                                                 @Valid @RequestBody UpdateActiveStatusRequest request) {
        return ApiResponse.ok(DeductionTypeChangeResponse.from(typeService.changeStatus(id, request.status())));
    }

    private static DeductionTypeCommand toCommand(DeductionTypeRequest request) {
        return new DeductionTypeCommand(request.name(), request.payslipName(), request.needsApproval());
    }
}
