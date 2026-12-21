package in.anytimework.atwbackend.payroll.statutory.api.admin;

import in.anytimework.atwbackend.payroll.statutory.api.admin.dto.DesignationStatutoryChangeResponse;
import in.anytimework.atwbackend.payroll.statutory.api.admin.dto.DesignationStatutoryResponse;
import in.anytimework.atwbackend.payroll.statutory.api.admin.dto.ScheduleDesignationSwitchRequest;
import in.anytimework.atwbackend.payroll.statutory.application.DesignationStatutoryService;
import in.anytimework.atwbackend.payroll.statutory.application.DesignationSwitchChange;
import in.anytimework.atwbackend.payroll.statutory.application.ScheduleDesignationSwitchCommand;
import in.anytimework.atwbackend.shared.api.ApiResponse;
import in.anytimework.atwbackend.shared.api.ApiVersions;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Designation statutory switches (plan §4.2 condition 3, §10; V72 moved them here from masterdata's
 * {@code PUT /admin/masterdata/designations/{id}/statutory-settings}). Thin: maps requests to commands and views to
 * responses; {@link DesignationStatutoryService} holds every rule.
 */
@RestController
@RequestMapping(ApiVersions.V1 + "/admin/payroll/designations/{designationId}/statutory")
@Tag(name = "Payroll Setup - Designation statutory switches", description = "Switch a statutory category (EPF, ESIC, "
        + "Gratuity, …) On or Off for one designation, from a date. With no change a category is On. A category applies "
        + "to a credit only if it is also active in the law and switched on in the vacancy's Pay Structure. Rule "
        + "problems come back as 422 `BUSINESS_RULE_VIOLATION` with one `fieldErrors` entry per problem.")
public class AdminDesignationStatutoryController {

    private final DesignationStatutoryService service;

    public AdminDesignationStatutoryController(DesignationStatutoryService service) {
        this.service = service;
    }

    @GetMapping
    @PreAuthorize("@authz.has('payroll.setup_view')")
    @Operation(summary = "A designation's statutory switches", description = """
            **Permission:** `payroll.setup_view`.

            Every statutory category in tab order, with the switch in force on `asOf` (default today) and the \
            scheduled changes after it. 404 for an unknown designation.""")
    public ApiResponse<DesignationStatutoryResponse> view(
            @Parameter(description = "Designation id.") @PathVariable UUID designationId,
            @Parameter(description = "The date to show (default today).")
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf) {
        return ApiResponse.ok(DesignationStatutoryResponse.from(service.view(designationId, asOf)));
    }

    @PutMapping
    @PreAuthorize("@authz.isSuperAdmin()")
    @Operation(summary = "Switch categories On or Off from a date (Super Admin)", description = """
            **Permission:** Super Admin only (it changes the cost and pay of every vacancy under the designation).

            Rules: a reason; a future date; at least one category, each listed once with `enabled`; no other change \
            for the same category on that date (`A change for EPF from 01-Jan-2027 is already scheduled. Cancel it \
            first.`); not the switch already in force on that date (`EPF is already Off on 01-Jan-2027.`). Earlier \
            dates keep the old switches.""")
    public ApiResponse<DesignationStatutoryChangeResponse> schedule(
            @Parameter(description = "Designation id.") @PathVariable UUID designationId,
            @Valid @RequestBody ScheduleDesignationSwitchRequest request) {
        List<DesignationSwitchChange> changes = request.switches() == null ? null : request.switches().stream()
                .map(s -> s == null ? null : new DesignationSwitchChange(s.statutoryCategoryId(), s.enabled()))
                .toList();
        return ApiResponse.ok(DesignationStatutoryChangeResponse.from(service.schedule(designationId,
                new ScheduleDesignationSwitchCommand(request.effectiveFrom(), request.reason(), changes))));
    }

    @DeleteMapping("/{switchId}")
    @PreAuthorize("@authz.isSuperAdmin()")
    @Operation(summary = "Cancel a scheduled switch change (Super Admin)", description = """
            **Permission:** Super Admin only.

            Only a change still ahead of its date: one in force can't be cancelled (schedule a new change instead). \
            The row stays as CANCELLED for the audit trail. Warns when a later change of the same category exists.""")
    public ApiResponse<DesignationStatutoryChangeResponse> cancel(
            @Parameter(description = "Designation id.") @PathVariable UUID designationId,
            @Parameter(description = "The switch row id (`current`/`upcoming[].id`).") @PathVariable UUID switchId) {
        return ApiResponse.ok(DesignationStatutoryChangeResponse.from(service.cancel(designationId, switchId)));
    }
}
