package in.anytimework.atwbackend.partner.api.admin;

import in.anytimework.atwbackend.partner.api.admin.dto.BulkUpdatePartnerStatusRequest;
import in.anytimework.atwbackend.partner.api.admin.dto.CreatePartnerRequest;
import in.anytimework.atwbackend.partner.api.admin.dto.PartnerExportRequest;
import in.anytimework.atwbackend.partner.api.admin.dto.PartnerFilterOptionsResponse;
import in.anytimework.atwbackend.partner.api.admin.dto.PartnerResponse;
import in.anytimework.atwbackend.partner.api.admin.dto.PartnerStatusHistoryResponse;
import in.anytimework.atwbackend.partner.api.admin.dto.PartnerSummaryResponse;
import in.anytimework.atwbackend.partner.api.admin.dto.UpdatePartnerRequest;
import in.anytimework.atwbackend.partner.api.admin.dto.UpdatePartnerStatusRequest;
import in.anytimework.atwbackend.partner.application.CreatePartnerCommand;
import in.anytimework.atwbackend.partner.application.PartnerFilterOptionsService;
import in.anytimework.atwbackend.partner.application.PartnerFilterOptionsView;
import in.anytimework.atwbackend.partner.application.PartnerSearchCriteria;
import in.anytimework.atwbackend.partner.application.PartnerService;
import in.anytimework.atwbackend.partner.application.PartnerStatusHistoryView;
import in.anytimework.atwbackend.partner.application.PartnerStatusService;
import in.anytimework.atwbackend.partner.application.PartnerSummaryView;
import in.anytimework.atwbackend.partner.application.UpdatePartnerCommand;
import in.anytimework.atwbackend.partner.domain.PartnerStatus;
import in.anytimework.atwbackend.shared.api.ApiResponse;
import in.anytimework.atwbackend.shared.api.ApiVersions;
import in.anytimework.atwbackend.shared.api.BulkActionResult;
import in.anytimework.atwbackend.shared.api.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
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
 * Admin partner management: register, list, view, edit, status lifecycle, audit trail and Excel export.
 * Addresses/KYC/bank details live on {@link AdminPartnerProfileController}, commission-rule changes on
 * {@link AdminPartnerRuleAssignmentController}. Every endpoint needs a {@code partner.*} permission (Super Admin
 * passes every check).
 */
@RestController
@RequestMapping(ApiVersions.V1 + "/admin/partners")
@Tag(name = "Partner - Partners", description = "Partners are individuals who onboard companies and workers and "
        + "earn a commission from ATW's service fee. Registered by an admin (manually here, or through the Aadhaar "
        + "e-KYC wizard) in PENDING_APPROVAL; approval needs verified KYC. Aadhaar/PAN/bank account numbers are "
        + "stored encrypted and shown masked unless the caller holds partner.view_sensitive.")
public class AdminPartnerController {

    private static final MediaType XLSX =
            MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");

    private final PartnerService partnerService;
    private final PartnerStatusService statusService;
    private final PartnerFilterOptionsService filterOptionsService;

    public AdminPartnerController(PartnerService partnerService, PartnerStatusService statusService,
                                  PartnerFilterOptionsService filterOptionsService) {
        this.partnerService = partnerService;
        this.statusService = statusService;
        this.filterOptionsService = filterOptionsService;
    }

    @GetMapping
    @PreAuthorize("@authz.has('partner.view')")
    @Operation(summary = "List partners", description = """
            Permission: `partner.view`.

            Optional filters (all ANDed; a multi-value filter matches ANY of its values): `status`, `search` \
            (contains-match on name, partner code, mobile or email), `kycVerified`, `createdFrom`/`createdTo` \
            (whole days, IST), `stateId`/`cityId` (partners with an address there). Default sort `createdAt,desc`; \
            allowed `sort`: `fullName`, `partnerCode`, `status`, `workExperienceYears`, `createdAt`.""")
    public ApiResponse<PageResponse<PartnerSummaryResponse>> list(
            @RequestParam(required = false) Set<PartnerStatus> status,
            @RequestParam(required = false) String search,
            @RequestParam(required = false) Boolean kycVerified,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate createdFrom,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate createdTo,
            @RequestParam(required = false) Set<UUID> stateId,
            @RequestParam(required = false) Set<UUID> cityId,
            @PageableDefault(sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable) {
        PartnerSearchCriteria criteria = new PartnerSearchCriteria(status, search, kycVerified, createdFrom, createdTo,
                stateId, cityId);
        return ApiResponse.ok(PartnerResponses.mapPage(partnerService.list(criteria, pageable),
                AdminPartnerController::toSummaryResponse));
    }

    @GetMapping("/filter-options")
    @PreAuthorize("@authz.has('partner.view')")
    @Operation(summary = "Filter options for the partner list", description = "Permission: `partner.view`. "
            + "Only the states and cities used by at least one partner address.")
    public ApiResponse<PartnerFilterOptionsResponse> filterOptions() {
        PartnerFilterOptionsView view = filterOptionsService.get();
        return ApiResponse.ok(new PartnerFilterOptionsResponse(view.states(), view.cities()));
    }

    @GetMapping("/{id}")
    @PreAuthorize("@authz.has('partner.view')")
    @Operation(summary = "Get a partner", description = "Permission: `partner.view`. Includes KYC, bank details, "
            + "addresses and today's commission rule. Numbers are masked without `partner.view_sensitive`.")
    public ApiResponse<PartnerResponse> get(@PathVariable UUID id) {
        return ApiResponse.ok(PartnerResponses.toResponse(partnerService.get(id)));
    }

    @PostMapping
    @PreAuthorize("@authz.has('partner.create')")
    @Operation(summary = "Register a partner manually", description = """
            Permission: `partner.create`.

            The manual way of adding a partner: the admin types everything (the other way is the Aadhaar e-KYC \
            wizard under `/api/v1/admin/partners/intake`). Creates the partner in PENDING_APPROVAL with their KYC \
            (Aadhaar + PAN, required), date of birth and gender (required), and optional father's name, email and \
            addresses, bound to the current default commission rule from today. 409 if the mobile number or email \
            belongs to another partner who is not TERMINATED, or the Aadhaar/PAN belongs to any partner ever. 422 \
            if the partner is under 18 or no default commission rule exists yet. 400 if a city does not belong to \
            its state.""")
    public ApiResponse<PartnerResponse> create(@Valid @RequestBody CreatePartnerRequest request) {
        return ApiResponse.ok(PartnerResponses.toResponse(partnerService.create(new CreatePartnerCommand(
                request.fullName(), request.dateOfBirth(), request.gender(), request.fatherName(),
                request.mobileNumber(), request.email(), request.workExperienceYears(), request.aadhaarNumber(),
                request.panNumber(), PartnerResponses.toInput(request.permanentAddress()),
                PartnerResponses.toInput(request.currentAddress())))));
    }

    @PutMapping("/{id}")
    @PreAuthorize("@authz.has('partner.edit')")
    @Operation(summary = "Edit a partner's profile", description = """
            Permission: `partner.edit`.

            Full replace of name, date of birth, gender, father's name, mobile, email and work experience. Same \
            409 uniqueness and 422 age rules as registration; 422 if the partner is TERMINATED (read-only). A new \
            mobile number loses its "verified by SMS code" mark. A new name or date of birth removes the KYC's \
            "Aadhaar verified by e-KYC" mark (e-KYC confirmed the old values); the admin's KYC verification stays.""")
    public ApiResponse<PartnerResponse> update(@PathVariable UUID id, @Valid @RequestBody UpdatePartnerRequest request) {
        return ApiResponse.ok(PartnerResponses.toResponse(partnerService.update(id, new UpdatePartnerCommand(
                request.fullName(), request.dateOfBirth(), request.gender(), request.fatherName(),
                request.mobileNumber(), request.email(), request.workExperienceYears()))));
    }

    @PostMapping("/{id}/status")
    @PreAuthorize("@authz.has('partner.manage_status')")
    @Operation(summary = "Change a partner's status", description = """
            Permission: `partner.manage_status`.

            Allowed: PENDING_APPROVAL -> ACTIVE (approve; 422 unless KYC is verified) or REJECTED; REJECTED -> \
            PENDING_APPROVAL (resubmit); ACTIVE -> SUSPENDED or TERMINATED; SUSPENDED -> ACTIVE (reinstate) or \
            TERMINATED. TERMINATED is final. `reason` is required for REJECTED, SUSPENDED and TERMINATED. Any other \
            move is 400.""")
    public ApiResponse<PartnerResponse> updateStatus(@PathVariable UUID id,
                                                     @Valid @RequestBody UpdatePartnerStatusRequest request) {
        return ApiResponse.ok(PartnerResponses.toResponse(statusService.updateStatus(id, request.status(), request.reason())));
    }

    @PostMapping("/bulk-status")
    @PreAuthorize("@authz.has('partner.manage_status')")
    @Operation(summary = "Change the status of many partners", description = """
            Permission: `partner.manage_status`.

            Up to 500 ids. The same rules as the single endpoint, applied to each id on its own: partial success is \
            normal, and every id that failed is listed in `failures` with the reason.""")
    public ApiResponse<BulkActionResult> bulkUpdateStatus(@Valid @RequestBody BulkUpdatePartnerStatusRequest request) {
        return ApiResponse.ok(statusService.bulkUpdateStatus(request.ids(), request.status(), request.reason()));
    }

    @GetMapping("/{id}/status-history")
    @PreAuthorize("@authz.has('partner.view')")
    @Operation(summary = "A partner's status history", description = "Permission: `partner.view`. Every status "
            + "change, newest first, with who made it and why. `sort` accepts only `createdAt` (else 400).")
    public ApiResponse<PageResponse<PartnerStatusHistoryResponse>> statusHistory(@PathVariable UUID id, Pageable pageable) {
        return ApiResponse.ok(PartnerResponses.mapPage(statusService.listStatusHistory(id, pageable),
                AdminPartnerController::toHistoryResponse));
    }

    /** Streams a raw .xlsx file, not the usual {@link ApiResponse} envelope - a file is not JSON. */
    @PostMapping("/export")
    @PreAuthorize("@authz.has('partner.export')")
    @Operation(summary = "Export partners to Excel", description = """
            Permission: `partner.export`.

            **Returns a raw `.xlsx` download, not JSON.** Columns: Partner Code, Full Name, Mobile Number, Email, \
            Work Experience (Years), Status, KYC Verified, Bank Verified, Created At. Aadhaar, PAN and bank account \
            numbers are deliberately never exported. Give `ids` for an exact set (at most 500, else 400), otherwise \
            the other fields filter exactly like List Partners; `{}` exports everyone.""")
    public ResponseEntity<byte[]> export(@Valid @RequestBody PartnerExportRequest request) {
        PartnerSearchCriteria criteria = new PartnerSearchCriteria(request.status(), request.search(),
                request.kycVerified(), request.createdFrom(), request.createdTo(), request.stateId(), request.cityId());
        return ResponseEntity.ok()
                .contentType(XLSX)
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"partners.xlsx\"")
                .body(partnerService.exportToExcel(request.ids(), criteria));
    }

    private static PartnerSummaryResponse toSummaryResponse(PartnerSummaryView view) {
        return new PartnerSummaryResponse(view.id(), view.partnerCode(), view.fullName(), view.mobileNumber(),
                view.email(), view.workExperienceYears(), view.status(), view.kycVerified(), view.currentCompanyLinks(),
                view.currentWorkerLinks(), view.createdAt());
    }

    private static PartnerStatusHistoryResponse toHistoryResponse(PartnerStatusHistoryView view) {
        return new PartnerStatusHistoryResponse(view.id(), view.fromStatus(), view.toStatus(), view.reason(),
                view.changedBy(), view.changedAt());
    }
}
