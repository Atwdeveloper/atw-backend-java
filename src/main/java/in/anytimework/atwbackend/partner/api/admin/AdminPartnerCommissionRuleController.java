package in.anytimework.atwbackend.partner.api.admin;

import in.anytimework.atwbackend.partner.api.admin.dto.ApplyRuleToPartnersRequest;
import in.anytimework.atwbackend.partner.api.admin.dto.CreatePartnerCommissionRuleRequest;
import in.anytimework.atwbackend.partner.api.admin.dto.PartnerCommissionRuleResponse;
import in.anytimework.atwbackend.partner.api.admin.dto.PartnerRuleApplyResultResponse;
import in.anytimework.atwbackend.partner.api.admin.dto.PartnerRuleImpactResponse;
import in.anytimework.atwbackend.partner.api.admin.dto.UpdateActiveStatusRequest;
import in.anytimework.atwbackend.partner.api.admin.dto.UpdatePartnerCommissionRuleRequest;
import in.anytimework.atwbackend.partner.application.CreatePartnerCommissionRuleCommand;
import in.anytimework.atwbackend.partner.application.PartnerCommissionRuleSearchCriteria;
import in.anytimework.atwbackend.partner.application.PartnerCommissionRuleService;
import in.anytimework.atwbackend.partner.application.PartnerCommissionRuleView;
import in.anytimework.atwbackend.partner.application.PartnerRuleApplyResult;
import in.anytimework.atwbackend.partner.application.PartnerRuleAssignmentService;
import in.anytimework.atwbackend.partner.application.PartnerRuleImpactView;
import in.anytimework.atwbackend.partner.application.UpdatePartnerCommissionRuleCommand;
import in.anytimework.atwbackend.shared.api.ApiResponse;
import in.anytimework.atwbackend.shared.api.ApiVersions;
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
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;

/**
 * Partner commission-rule catalog (spec 12.7). Reads need {@code partner.view}; every write is
 * Super-Admin-only ({@code @authz.isSuperAdmin()}) because a rule decides how much money every partner on
 * it earns - holding any {@code partner.*} permission is NOT enough to change one. There is no delete:
 * rules are retired via status, so commissions computed with them stay explainable.
 */
@RestController
@RequestMapping(ApiVersions.V1 + "/admin/partner-commission-rules")
@Tag(name = "Partner - Commission Rules", description = "Named partner commission plans: the share of ATW's "
        + "service fee a partner earns on companies they hold and on workers they sourced, with an optional "
        + "monthly cap per company. Exactly one ACTIVE rule is the default, and every newly registered partner "
        + "is bound to it. A rule's percentages and cap can never be edited - a change of terms is a new rule.")
public class AdminPartnerCommissionRuleController {

    private final PartnerCommissionRuleService ruleService;
    private final PartnerRuleAssignmentService assignmentService;

    public AdminPartnerCommissionRuleController(PartnerCommissionRuleService ruleService,
                                                PartnerRuleAssignmentService assignmentService) {
        this.ruleService = ruleService;
        this.assignmentService = assignmentService;
    }

    @GetMapping
    @PreAuthorize("@authz.has('partner.view')")
    @Operation(summary = "List commission rules", description = """
            Permission: `partner.view`.

            Paginated list with optional multiselect `statuses` and a case-insensitive `search` on the name. \
            Default sort is `name,asc`. Allowed `sort` values: `name`, `companySharePercent`, \
            `workerSharePercent`, `status`, `createdAt`.""")
    public ApiResponse<PageResponse<PartnerCommissionRuleResponse>> list(
            @RequestParam(required = false) Set<ActiveStatus> statuses,
            @RequestParam(required = false) String search,
            @PageableDefault(sort = "name", direction = Sort.Direction.ASC) Pageable pageable) {
        PageResponse<PartnerCommissionRuleView> page =
                ruleService.list(new PartnerCommissionRuleSearchCriteria(statuses, search), pageable);
        return ApiResponse.ok(PartnerResponses.mapPage(page, AdminPartnerCommissionRuleController::toResponse));
    }

    @GetMapping("/{id}")
    @PreAuthorize("@authz.has('partner.view')")
    @Operation(summary = "Get a commission rule by id", description = "Permission: `partner.view`.")
    public ApiResponse<PartnerCommissionRuleResponse> get(@PathVariable UUID id) {
        return ApiResponse.ok(toResponse(ruleService.get(id)));
    }

    @PostMapping
    @PreAuthorize("@authz.isSuperAdmin()")
    @Operation(summary = "Create a commission rule (Super-Admin only)", description = """
            Permission: Super-Admin only.

            Creates an ACTIVE rule that is NOT the default (use `POST /{id}/make-default`). Validation: `name` \
            required, max 100, unique ignoring case (409 if taken); both percentages required, 0-100 with two \
            decimals, and together at most 100; `monthlyCapPerCompany` optional, > 0.""")
    public ApiResponse<PartnerCommissionRuleResponse> create(@Valid @RequestBody CreatePartnerCommissionRuleRequest request) {
        return ApiResponse.ok(toResponse(ruleService.create(new CreatePartnerCommissionRuleCommand(request.name(),
                request.description(), request.companySharePercent(), request.workerSharePercent(),
                request.monthlyCapPerCompany()))));
    }

    @PutMapping("/{id}")
    @PreAuthorize("@authz.isSuperAdmin()")
    @Operation(summary = "Rename a commission rule (Super-Admin only)", description = """
            Permission: Super-Admin only.

            Full replace of `name` and `description` only. The percentages and the cap can never change - \
            create a new rule instead.""")
    public ApiResponse<PartnerCommissionRuleResponse> update(@PathVariable UUID id,
                                                             @Valid @RequestBody UpdatePartnerCommissionRuleRequest request) {
        return ApiResponse.ok(toResponse(ruleService.update(id,
                new UpdatePartnerCommissionRuleCommand(request.name(), request.description()))));
    }

    @PostMapping("/{id}/make-default")
    @PreAuthorize("@authz.isSuperAdmin()")
    @Operation(summary = "Make a rule the default (Super-Admin only)", description = """
            Permission: Super-Admin only.

            This rule becomes the one default rule and the previous default stops being the default. Only \
            affects partners registered from now on. The rule must be ACTIVE (422 otherwise). Calling it on \
            the current default changes nothing.""")
    public ApiResponse<PartnerCommissionRuleResponse> makeDefault(@PathVariable UUID id) {
        return ApiResponse.ok(toResponse(ruleService.makeDefault(id)));
    }

    @PostMapping("/{id}/status")
    @PreAuthorize("@authz.isSuperAdmin()")
    @Operation(summary = "Set a rule's status (Super-Admin only)", description = """
            Permission: Super-Admin only.

            Explicit target status, not a toggle. INACTIVE retires the rule: it can no longer be newly \
            assigned, while partners already on it keep it. The default rule cannot be deactivated (422) - \
            make another rule the default first.""")
    public ApiResponse<PartnerCommissionRuleResponse> updateStatus(@PathVariable UUID id,
                                                                   @Valid @RequestBody UpdateActiveStatusRequest request) {
        return ApiResponse.ok(toResponse(ruleService.updateStatus(id, request.status())));
    }

    @GetMapping("/{id}/impact-preview")
    @PreAuthorize("@authz.has('partner.view')")
    @Operation(summary = "Preview applying a rule to all existing partners", description = """
            Permission: `partner.view`.

            Dry run - nothing is written. For `effectiveFrom` (tomorrow or later, else 400): how many non-TERMINATED \
            partners would move to this rule, how many are already on it, how many would be skipped because they \
            already have a different change on exactly that date, and which rules they are on now. The rule must be \
            ACTIVE (422).""")
    public ApiResponse<PartnerRuleImpactResponse> previewImpact(
            @PathVariable UUID id,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate effectiveFrom) {
        PartnerRuleImpactView view = assignmentService.previewImpact(id, effectiveFrom);
        return ApiResponse.ok(new PartnerRuleImpactResponse(view.ruleId(), view.effectiveFrom(), view.eligiblePartners(),
                view.willMove(), view.alreadyOnRule(), view.sameDateConflicts(),
                view.currentRules().stream().map(c -> new PartnerRuleImpactResponse.CurrentRuleCount(c.ruleId(),
                        c.ruleName(), c.partnerCount())).toList()));
    }

    @PostMapping("/{id}/apply-to-partners")
    @PreAuthorize("@authz.isSuperAdmin()")
    @Operation(summary = "Apply a rule to all existing partners (Super-Admin only)", description = """
            Permission: Super-Admin only.

            Schedules this rule from `effectiveFrom` (tomorrow or later) for every partner who is not TERMINATED - \
            the "existing partners" scope. For "new partners" use `make-default`; for both, call both. Each partner \
            is processed on its own: partners already on the rule, or with a different change on that exact date, \
            are skipped and counted. Safe to run again. Check `impact-preview` first.""")
    public ApiResponse<PartnerRuleApplyResultResponse> applyToPartners(@PathVariable UUID id,
                                                                       @Valid @RequestBody ApplyRuleToPartnersRequest request) {
        PartnerRuleApplyResult result = assignmentService.applyToPartners(id, request.effectiveFrom(), request.reason());
        return ApiResponse.ok(new PartnerRuleApplyResultResponse(result.ruleId(), result.effectiveFrom(),
                result.processedPartners(), result.assigned(), result.alreadyOnRule(),
                result.skippedSameDateConflicts(), result.skippedTerminated(), result.failures()));
    }

    private static PartnerCommissionRuleResponse toResponse(PartnerCommissionRuleView view) {
        return new PartnerCommissionRuleResponse(view.id(), view.name(), view.description(),
                view.companySharePercent(), view.workerSharePercent(), view.monthlyCapPerCompany(),
                view.defaultRule(), view.status(), view.createdAt(), view.updatedAt());
    }
}
