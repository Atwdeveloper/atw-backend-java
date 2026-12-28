package in.anytimework.atwbackend.partner.api.admin;

import in.anytimework.atwbackend.partner.api.admin.dto.EndPartnerLinkRequest;
import in.anytimework.atwbackend.partner.api.admin.dto.OnboardPartnerCompanyRequest;
import in.anytimework.atwbackend.partner.api.admin.dto.OnboardPartnerWorkerRequest;
import in.anytimework.atwbackend.partner.api.admin.dto.PartnerLinkBulkResultResponse;
import in.anytimework.atwbackend.partner.api.admin.dto.PartnerLinkResponse;
import in.anytimework.atwbackend.partner.api.admin.dto.TransferPartnerLinkRequest;
import in.anytimework.atwbackend.partner.application.PartnerCompanyLinkService;
import in.anytimework.atwbackend.partner.application.PartnerLinkBulkService;
import in.anytimework.atwbackend.partner.application.PartnerWorkerLinkService;
import in.anytimework.atwbackend.shared.api.ApiResponse;
import in.anytimework.atwbackend.shared.api.ApiVersions;
import in.anytimework.atwbackend.shared.api.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * Slice 3: which partner holds which company and which worker. Reading needs {@code partner.view}; every change
 * needs {@code partner.manage_links}. Onboarding, transfer and end all take effect today (India date).
 */
@RestController
@RequestMapping(ApiVersions.V1 + "/admin")
@Tag(name = "Partner - Company & Worker Links", description = "Which partner holds which company and which worker, "
        + "from which date. A company or worker is onboarded once in its life; a link can later be transferred to "
        + "another ACTIVE partner or ended. Rows are never deleted - together they are the history.")
public class AdminPartnerLinkController {

    private static final String MANAGE = "@authz.has('partner.manage_links')";
    private static final String VIEW = "@authz.has('partner.view')";

    private final PartnerCompanyLinkService companyLinks;
    private final PartnerWorkerLinkService workerLinks;
    private final PartnerLinkBulkService bulkLinks;

    public AdminPartnerLinkController(PartnerCompanyLinkService companyLinks, PartnerWorkerLinkService workerLinks,
                                      PartnerLinkBulkService bulkLinks) {
        this.companyLinks = companyLinks;
        this.workerLinks = workerLinks;
        this.bulkLinks = bulkLinks;
    }

    // ------------------------------------------------------------------------------------------ company links

    @PostMapping("/partners/{partnerId}/company-links")
    @PreAuthorize(MANAGE)
    @Operation(summary = "Onboard a company", description = """
            Permission: `partner.manage_links`.

            Records that the partner brought this company to ATW, from today. The partner must be ACTIVE (422); the \
            company must exist (404) and still be PENDING_VERIFICATION (422 - approved companies earn no partner \
            commission); it must never have been onboarded before, by anyone (409).""")
    public ApiResponse<PartnerLinkResponse> onboardCompany(@PathVariable UUID partnerId,
                                                           @Valid @RequestBody OnboardPartnerCompanyRequest request) {
        return ApiResponse.ok(PartnerResponses.toResponse(companyLinks.onboard(partnerId, request.companyId(),
                request.note())));
    }

    @GetMapping("/partners/{partnerId}/company-links")
    @PreAuthorize(VIEW)
    @Operation(summary = "A partner's company links", description = "Permission: `partner.view`. `current=true` only "
            + "current links, `false` only closed ones, absent = all. Sort: `effectiveFrom` (default, newest first), "
            + "`effectiveTo`, `createdAt`.")
    public ApiResponse<PageResponse<PartnerLinkResponse>> listCompanyLinks(
            @PathVariable UUID partnerId,
            @RequestParam(required = false) Boolean current,
            @PageableDefault(sort = "effectiveFrom", direction = Sort.Direction.DESC) Pageable pageable) {
        return ApiResponse.ok(PartnerResponses.mapPage(companyLinks.listForPartner(partnerId, current, pageable),
                PartnerResponses::toResponse));
    }

    @PostMapping("/partner-company-links/{linkId}/transfer")
    @PreAuthorize(MANAGE)
    @Operation(summary = "Transfer a company link", description = """
            Permission: `partner.manage_links`.

            Closes the link today (TRANSFERRED) and opens a TRANSFER link for `toPartnerId` from today, in one \
            transaction. Returns the NEW link. 422 if the link already ended, `toPartnerId` already holds it, or \
            the target partner is not ACTIVE; 404 for an unknown link or partner.""")
    public ApiResponse<PartnerLinkResponse> transferCompanyLink(@PathVariable UUID linkId,
                                                                @Valid @RequestBody TransferPartnerLinkRequest request) {
        return ApiResponse.ok(PartnerResponses.toResponse(companyLinks.transfer(linkId, request.toPartnerId(),
                request.reason())));
    }

    @PostMapping("/partner-company-links/{linkId}/end")
    @PreAuthorize(MANAGE)
    @Operation(summary = "End a company link", description = "Permission: `partner.manage_links`. Closes the link "
            + "today (ENDED): from today nobody holds the company and ATW keeps the share. The company can never be "
            + "onboarded again. 422 if the link already ended.")
    public ApiResponse<PartnerLinkResponse> endCompanyLink(@PathVariable UUID linkId,
                                                           @Valid @RequestBody EndPartnerLinkRequest request) {
        return ApiResponse.ok(PartnerResponses.toResponse(companyLinks.end(linkId, request.reason())));
    }

    @GetMapping("/partner-company-links")
    @PreAuthorize(VIEW)
    @Operation(summary = "A company's partner history", description = "Permission: `partner.view`. Every link of this "
            + "company, newest first (empty if it was never onboarded). For the company detail page.")
    public ApiResponse<List<PartnerLinkResponse>> companyHistory(@RequestParam UUID companyId) {
        return ApiResponse.ok(companyLinks.history(companyId).stream().map(PartnerResponses::toResponse).toList());
    }

    // ------------------------------------------------------------------------------------------- worker links

    @PostMapping("/partners/{partnerId}/worker-links")
    @PreAuthorize(MANAGE)
    @Operation(summary = "Onboard a worker", description = """
            Permission: `partner.manage_links`.

            Records that the partner sourced this worker, from today. The partner must be ACTIVE (422); the worker \
            must exist (404) and still be REGISTERED or KYC_PENDING (422); the worker must not be the partner \
            themselves - same mobile number, or same email when both have one (422); it must never have been \
            onboarded before, by anyone (409).""")
    public ApiResponse<PartnerLinkResponse> onboardWorker(@PathVariable UUID partnerId,
                                                          @Valid @RequestBody OnboardPartnerWorkerRequest request) {
        return ApiResponse.ok(PartnerResponses.toResponse(workerLinks.onboard(partnerId, request.workerId(),
                request.note())));
    }

    @GetMapping("/partners/{partnerId}/worker-links")
    @PreAuthorize(VIEW)
    @Operation(summary = "A partner's worker links", description = "Permission: `partner.view`. Same filters and sort "
            + "as the company links.")
    public ApiResponse<PageResponse<PartnerLinkResponse>> listWorkerLinks(
            @PathVariable UUID partnerId,
            @RequestParam(required = false) Boolean current,
            @PageableDefault(sort = "effectiveFrom", direction = Sort.Direction.DESC) Pageable pageable) {
        return ApiResponse.ok(PartnerResponses.mapPage(workerLinks.listForPartner(partnerId, current, pageable),
                PartnerResponses::toResponse));
    }

    @PostMapping("/partner-worker-links/{linkId}/transfer")
    @PreAuthorize(MANAGE)
    @Operation(summary = "Transfer a worker link", description = "Permission: `partner.manage_links`. Same rules as "
            + "transferring a company link. Returns the NEW link.")
    public ApiResponse<PartnerLinkResponse> transferWorkerLink(@PathVariable UUID linkId,
                                                               @Valid @RequestBody TransferPartnerLinkRequest request) {
        return ApiResponse.ok(PartnerResponses.toResponse(workerLinks.transfer(linkId, request.toPartnerId(),
                request.reason())));
    }

    @PostMapping("/partner-worker-links/{linkId}/end")
    @PreAuthorize(MANAGE)
    @Operation(summary = "End a worker link", description = "Permission: `partner.manage_links`. Same rules as ending "
            + "a company link.")
    public ApiResponse<PartnerLinkResponse> endWorkerLink(@PathVariable UUID linkId,
                                                          @Valid @RequestBody EndPartnerLinkRequest request) {
        return ApiResponse.ok(PartnerResponses.toResponse(workerLinks.end(linkId, request.reason())));
    }

    @GetMapping("/partner-worker-links")
    @PreAuthorize(VIEW)
    @Operation(summary = "A worker's partner history", description = "Permission: `partner.view`. Every link of this "
            + "worker, newest first (empty if it was never onboarded). For the worker detail page.")
    public ApiResponse<List<PartnerLinkResponse>> workerHistory(@RequestParam UUID workerId) {
        return ApiResponse.ok(workerLinks.history(workerId).stream().map(PartnerResponses::toResponse).toList());
    }

    // ------------------------------------------------------------------------------------ all links of a partner

    @PostMapping("/partners/{partnerId}/transfer-all-links")
    @PreAuthorize(MANAGE)
    @Operation(summary = "Transfer all of a partner's links", description = """
            Permission: `partner.manage_links`.

            Moves every current company and worker link of the partner to `toPartnerId` (must be ACTIVE and \
            different, else 422), each link in its own small transaction: one failure never undoes the others. \
            The result lists per-link failures. Safe to run again. Use it before terminating a partner.""")
    public ApiResponse<PartnerLinkBulkResultResponse> transferAll(@PathVariable UUID partnerId,
                                                                  @Valid @RequestBody TransferPartnerLinkRequest request) {
        return ApiResponse.ok(PartnerResponses.toResponse(bulkLinks.transferAll(partnerId, request.toPartnerId(),
                request.reason())));
    }

    @PostMapping("/partners/{partnerId}/end-all-links")
    @PreAuthorize(MANAGE)
    @Operation(summary = "End all of a partner's links", description = """
            Permission: `partner.manage_links`.

            Ends every current company and worker link of the partner today, each in its own small transaction. \
            From today ATW keeps those shares, and none of those companies or workers can be onboarded again. \
            Safe to run again. Use it before terminating a partner who has no successor.""")
    public ApiResponse<PartnerLinkBulkResultResponse> endAll(@PathVariable UUID partnerId,
                                                             @Valid @RequestBody EndPartnerLinkRequest request) {
        return ApiResponse.ok(PartnerResponses.toResponse(bulkLinks.endAll(partnerId, request.reason())));
    }
}
