package in.anytimework.atwbackend.payroll.api.admin;

import in.anytimework.atwbackend.payroll.api.admin.dto.PayrollAnomalyResponse;
import in.anytimework.atwbackend.payroll.api.admin.dto.ResolveAnomalyRequest;
import in.anytimework.atwbackend.payroll.application.PayrollAnomalySearchCriteria;
import in.anytimework.atwbackend.payroll.application.PayrollAnomalyService;
import in.anytimework.atwbackend.payroll.application.PayrollAnomalyView;
import in.anytimework.atwbackend.payroll.domain.PayrollAnomalyType;
import in.anytimework.atwbackend.shared.api.ApiResponse;
import in.anytimework.atwbackend.shared.api.ApiVersions;
import in.anytimework.atwbackend.shared.api.PageResponse;
import in.anytimework.atwbackend.shared.security.jwt.CurrentAdmin;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.SortDefault;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * Governing spec Sec 9.5's live anomaly worklist: "payroll never stops" - every row here is raised
 * automatically by the payroll credit code when it posts credits; this controller only lists and
 * resolves, it never creates or deletes one. A single permission ({@code payroll.manage_anomalies}) gates
 * both actions - its own V58 migration label already reads "View and resolve", not two separate concerns.
 * A MONTH_NET_NEGATIVE (plan §18 AS-62) resolves by itself and is refused here (422).
 */
@Tag(name = "Payroll - Anomalies", description = "The Sec 9.5 worklist (missing UAN/ESIC, missing date of "
        + "birth, negative net, deduction-wall capping, a correction limited by the wage ceiling, deductions over "
        + "the wall after a correction, a worker's month net below zero, a trial release the running totals "
        + "couldn't take, a late notice's arrears payroll couldn't work out automatically) - inline fixes and "
        + "ageing, never a reason payroll itself stops.")
@RestController
@RequestMapping(ApiVersions.V1 + "/admin/payroll/anomalies")
public class AdminPayrollAnomalyController {

    private final PayrollAnomalyService anomalyService;
    private final CurrentAdmin currentAdmin;

    public AdminPayrollAnomalyController(PayrollAnomalyService anomalyService, CurrentAdmin currentAdmin) {
        this.anomalyService = anomalyService;
        this.currentAdmin = currentAdmin;
    }

    @Operation(summary = "List payroll anomalies", description = """
            **Permission:** `payroll.manage_anomalies`.

            Paginated, filterable worklist. "Ageing" is read directly off `detectedAt` by the caller - no \
            separate ageing computation exists server-side. Default sort is `detectedAt,desc`. Allowed `sort` \
            values: `anomalyType`, `detectedAt`, `resolved`.

            A `MONTH_NET_NEGATIVE` row is about one worker's payroll month (`periodMonth`, e.g. `2026-10`) whose \
            payable net (their Pending and Released credits of that month, at every company) is below zero; it \
            names the credit that took the month below zero and resolves by itself, with no admin, once the \
            month's net is back at zero or more. `periodMonth` is left out for every other kind.

            An `ARREARS_NOT_AUTOMATIC` row names a credit whose late-notice arrears payroll couldn't work out by \
            itself (a statutory line capped at a ceiling, moved at an age or cut by an earlier correction, a \
            notice that changes more than rates for that credit, or a saved calculation that can't be read; the \
            credit then gets no arrears on any row): staff settle that credit's arrears by hand, then \
            resolve the row. `statutoryCategoryVersionId` names the late notice (left out for every other kind); \
            a notice raises it at most once per credit, even after it was resolved.""")
    @GetMapping
    @PreAuthorize("@authz.has('payroll.manage_anomalies')")
    public ApiResponse<PageResponse<PayrollAnomalyResponse>> list(
            @RequestParam(required = false) UUID companyId,
            @RequestParam(required = false) UUID workerId,
            @RequestParam(required = false) PayrollAnomalyType anomalyType,
            @RequestParam(required = false) Boolean resolved,
            @SortDefault(sort = "detectedAt", direction = Sort.Direction.DESC) Pageable pageable) {
        PayrollAnomalySearchCriteria criteria = new PayrollAnomalySearchCriteria(companyId, workerId, anomalyType, resolved);
        PageResponse<PayrollAnomalyView> page = anomalyService.list(criteria, pageable);
        return ApiResponse.ok(new PageResponse<>(page.content().stream().map(PayrollAnomalyResponse::from).toList(),
                page.page(), page.size(), page.totalElements(), page.totalPages(), page.first(), page.last()));
    }

    @Operation(summary = "Resolve an anomaly", description = """
            **Permission:** `payroll.manage_anomalies`.

            Marks this worklist entry fixed, with an optional free-text note on how. Rejected (422) if \
            already resolved - resolution is a one-way action. A `MONTH_NET_NEGATIVE` is always rejected \
            (422): it resolves by itself once the worker's net for the month is back at zero or more.""")
    @Parameter(name = "id", description = "Payroll anomaly id.")
    @PostMapping("/{id}/resolve")
    @PreAuthorize("@authz.has('payroll.manage_anomalies')")
    public ApiResponse<PayrollAnomalyResponse> resolve(@PathVariable UUID id, @Valid @RequestBody ResolveAnomalyRequest request) {
        return ApiResponse.ok(PayrollAnomalyResponse.from(
                anomalyService.resolve(id, currentAdmin.id().orElse(null), request.resolutionNote())));
    }
}
