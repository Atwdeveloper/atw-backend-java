package in.anytimework.atwbackend.payroll.changenotice.api.admin;

import in.anytimework.atwbackend.payroll.changenotice.api.admin.dto.ChangeNoticeDetailResponse;
import in.anytimework.atwbackend.payroll.changenotice.api.admin.dto.ChangeNoticeResponse;
import in.anytimework.atwbackend.payroll.changenotice.application.ChangeNoticeQueryService;
import in.anytimework.atwbackend.payroll.changenotice.application.ChangeNoticeView;
import in.anytimework.atwbackend.payroll.changenotice.domain.ChangeNoticeKind;
import in.anytimework.atwbackend.payroll.changenotice.domain.ChangeSourceKind;
import in.anytimework.atwbackend.shared.api.ApiResponse;
import in.anytimework.atwbackend.shared.api.ApiVersions;
import in.anytimework.atwbackend.shared.api.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.SortDefault;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * Read-only admin list of the payroll change notices (payroll redesign step 2d): the emails sent to the owners of the
 * companies a statutory, Payroll Settings, minimum wage or vacancy pay terms change affects, when it is saved, a few
 * days before it starts, and when it is withdrawn, with who was told. The list is under the payroll setup's view
 * permission ({@code payroll.setup_view}), like the screens where the changes are made (no new permission), and shows
 * no email;
 * a notice's detail shows the owners' emails, so it needs {@code company.view} too (the permission that otherwise shows
 * them, on the company screens).
 *
 * <p>Flow: {@link #list} / {@link #get} → {@link ChangeNoticeQueryService} → the notice and recipient tables.</p>
 */
@Tag(name = "Payroll - Change notices", description = "Read-only list of the emails telling company owners about a "
        + "statutory, Payroll Settings, minimum wage or vacancy pay terms change that affects their vacancies, and who "
        + "was told.")
@RestController
@RequestMapping(ApiVersions.V1 + "/admin/payroll/change-notices")
public class AdminPayrollChangeNoticeController {

    private final ChangeNoticeQueryService changeNotices;

    public AdminPayrollChangeNoticeController(ChangeNoticeQueryService changeNotices) {
        this.changeNotices = changeNotices;
    }

    @Operation(summary = "List change notices", description = """
            **Permission:** `payroll.setup_view`.

            Every change notice, newest first by default, paginated. A notice is one email round about one change \
            to the owners of the companies whose running vacancies it affects: `CHANGE` when the change is saved (a \
            late government notice is told the same way, after the fact, with `lateNotice` true), `REMINDER` a few \
            days before it starts (never for a late notice, nor for a change saved inside the reminder window), and \
            `WITHDRAWN` when a change the companies were told about is cancelled before its date. `sourceKind` and \
            `sourceId` name the change: a statutory category version, a Payroll Settings row, a minimum wage rate or \
            a pay terms change of running vacancies (`VACANCY_PAY_CHANGE`, step 2e).

            `status` is `PENDING` while the notice is going out (a run that failed for a company stays `PENDING` and \
            is tried again; companies already told are never emailed twice) and `DONE` once every affected company \
            was handled. `companiesNotified` counts the companies emailed; `lastSummary` says what the last run did, \
            e.g. how many affected companies had no active owner to email.

            The list shows no email address: a notice's detail shows the owners' emails, under `company.view` too.

            Filters: `sourceKind`, `noticeKind`. Sort by `createdAt` (default, newest first), `effectiveFrom`, \
            `completedAt` or `title`. Fields that don't apply are left out.""")
    @GetMapping
    @PreAuthorize("@authz.has('payroll.setup_view')")
    public ApiResponse<PageResponse<ChangeNoticeResponse>> list(
            @Parameter(description = "Only notices about this kind of change.")
            @RequestParam(required = false) ChangeSourceKind sourceKind,
            @Parameter(description = "Only notices of this kind.")
            @RequestParam(required = false) ChangeNoticeKind noticeKind,
            @SortDefault(sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable) {
        PageResponse<ChangeNoticeView> page = changeNotices.list(sourceKind, noticeKind, pageable);
        return ApiResponse.ok(new PageResponse<>(page.content().stream().map(ChangeNoticeResponse::from).toList(),
                page.page(), page.size(), page.totalElements(), page.totalPages(), page.first(), page.last()));
    }

    @Operation(summary = "Get a change notice with the companies told", description = """
            **Permission:** `payroll.setup_view` and `company.view` (it shows the company owners' emails, which \
            otherwise only the company screens show, under `company.view`). 403 when either is missing.

            One change notice (the fields of the list) with `recipients`: each company told, by company name, with \
            the owner email the notice went to (as it was then), how many of the company's running vacancies the \
            change touched, and when the email was queued (it is sent right after). 404 when no notice has this id.""")
    @Parameter(name = "id", description = "Change notice id.")
    @GetMapping("/{id}")
    @PreAuthorize("@authz.has('payroll.setup_view') and @authz.has('company.view')")
    public ApiResponse<ChangeNoticeDetailResponse> get(@PathVariable UUID id) {
        return ApiResponse.ok(ChangeNoticeDetailResponse.from(changeNotices.get(id)));
    }
}
