package in.anytimework.atwbackend.partner.api.admin;

import in.anytimework.atwbackend.partner.api.admin.dto.AssignPartnerRuleRequest;
import in.anytimework.atwbackend.partner.api.admin.dto.CancelPartnerRuleAssignmentRequest;
import in.anytimework.atwbackend.partner.api.admin.dto.PartnerRuleAssignmentResponse;
import in.anytimework.atwbackend.partner.application.AssignPartnerRuleCommand;
import in.anytimework.atwbackend.partner.application.PartnerRuleAssignmentService;
import in.anytimework.atwbackend.shared.api.ApiResponse;
import in.anytimework.atwbackend.shared.api.ApiVersions;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * One partner's commission-rule timeline. Reading needs {@code partner.view}; scheduling or cancelling a change
 * is Super-Admin-only, because it changes how much money the partner earns.
 */
@RestController
@RequestMapping(ApiVersions.V1 + "/admin/partners/{partnerId}/commission-rules")
@Tag(name = "Partner - Commission Rule Assignments", description = "Which commission rule a partner is on from "
        + "which date. Changes are always future-dated and can be cancelled until they start.")
public class AdminPartnerRuleAssignmentController {

    private final PartnerRuleAssignmentService assignmentService;

    public AdminPartnerRuleAssignmentController(PartnerRuleAssignmentService assignmentService) {
        this.assignmentService = assignmentService;
    }

    @GetMapping
    @PreAuthorize("@authz.has('partner.view')")
    @Operation(summary = "A partner's rule timeline", description = "Permission: `partner.view`. Newest start date "
            + "first; each entry's `state` is CURRENT, UPCOMING, PAST or CANCELLED as of today.")
    public ApiResponse<List<PartnerRuleAssignmentResponse>> list(@PathVariable UUID partnerId) {
        return ApiResponse.ok(assignmentService.list(partnerId).stream().map(PartnerResponses::toResponse).toList());
    }

    @PostMapping
    @PreAuthorize("@authz.isSuperAdmin()")
    @Operation(summary = "Schedule a rule change (Super-Admin only)", description = """
            Permission: Super-Admin only.

            From `effectiveFrom` (tomorrow or later, else 400) the partner earns under `commissionRuleId` (must be \
            ACTIVE, else 422). 409 if the partner already has a change starting that day; 422 if they are already on \
            that rule on that day, or are TERMINATED. `reason` is required.""")
    public ApiResponse<PartnerRuleAssignmentResponse> assign(@PathVariable UUID partnerId,
                                                             @Valid @RequestBody AssignPartnerRuleRequest request) {
        return ApiResponse.ok(PartnerResponses.toResponse(assignmentService.assign(partnerId,
                new AssignPartnerRuleCommand(request.commissionRuleId(), request.effectiveFrom(), request.reason()))));
    }

    @PostMapping("/{assignmentId}/cancel")
    @PreAuthorize("@authz.isSuperAdmin()")
    @Operation(summary = "Cancel a scheduled rule change (Super-Admin only)", description = """
            Permission: Super-Admin only.

            Only a change that has not started yet (state UPCOMING) can be cancelled (422 otherwise). The row is \
            kept, marked CANCELLED with who/when/why.""")
    public ApiResponse<PartnerRuleAssignmentResponse> cancel(@PathVariable UUID partnerId,
                                                             @PathVariable UUID assignmentId,
                                                             @Valid @RequestBody CancelPartnerRuleAssignmentRequest request) {
        return ApiResponse.ok(PartnerResponses.toResponse(assignmentService.cancel(partnerId, assignmentId,
                request.reason())));
    }
}
