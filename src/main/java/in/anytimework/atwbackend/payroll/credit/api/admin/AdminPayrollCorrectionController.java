package in.anytimework.atwbackend.payroll.credit.api.admin;

import in.anytimework.atwbackend.payroll.credit.api.admin.dto.PayrollCorrectionRowResponse;
import in.anytimework.atwbackend.payroll.credit.application.PayrollCorrectionRowView;
import in.anytimework.atwbackend.payroll.credit.application.PayrollCreditQueryService;
import in.anytimework.atwbackend.payroll.credit.domain.CorrectionSource;
import in.anytimework.atwbackend.shared.api.ApiResponse;
import in.anytimework.atwbackend.shared.api.ApiVersions;
import in.anytimework.atwbackend.shared.api.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.data.domain.Pageable;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.YearMonth;
import java.util.UUID;

/**
 * Read-only admin list of posted corrections (plan §18 AS-65, step 2a-2). A correction is posted when an attendance
 * correction is approved, or by payroll itself for a late government notice's arrears (step 2a-3, filter
 * {@code source}); this list shows its money, one row per (correction, payroll month), so it uses the credits'
 * permission ({@code payroll.view_credits}) like the credits list (no new permission, AR-14). The approvals queue and
 * the checker's preview live in attendance, under the attendance permissions.
 *
 * <p>Flow: {@link #list} → {@link PayrollCreditQueryService#listCorrections} → one grouped native query (with its count
 * query) on {@code payroll_credit} joined to {@code payroll_correction}, then one batched admin-name lookup.</p>
 */
@Tag(name = "Payroll - Corrections", description = "Read-only list of posted corrections: what an approved "
        + "attendance correction, or a late government notice's arrears, changed in pay, per payroll month.")
@RestController
@RequestMapping(ApiVersions.V1 + "/admin/payroll/corrections")
public class AdminPayrollCorrectionController {

    private final PayrollCreditQueryService creditQueryService;

    public AdminPayrollCorrectionController(PayrollCreditQueryService creditQueryService) {
        this.creditQueryService = creditQueryService;
    }

    @Operation(summary = "List posted corrections", description = """
            **Permission:** `payroll.view_credits`.

            One row per posted correction and payroll month (the month its correction credits are paid in): the \
            corrected day (`workDate`) of the assignment (`vacancyApplicationId`, `workerId`, `companyId`), the \
            `reason`, what changed (`changeSummary`, times in IST), the maker (`requestedByAdminId`, \
            `requestedBy`), the checker (`approvedByAdminId`, `approvedBy`), `selfApproved`, `postedAt`, the \
            `status` the row's credits share (a correction's credits of one month move together: `PENDING` and \
            `RELEASED` are payable and on the pay slip, `HELD` waits for an unpaid trial's release, `FORFEITED` \
            is never paid), and the sums over those credits: `creditCount`, `grossChange` and `netChange` \
            (signed changes, 6 decimals). `toRecover` is the net of the row's `RELEASED` credits that are below \
            zero, as a positive amount (0 when none): pay already released that is owed back. It is already inside \
            the released totals, so it already lowers what the worker can withdraw (wallet v1).

            A correction's credits can be paid in different months (each goes into the month of the credit it \
            corrects, or the first later month not yet released; an unpaid trial's held credits move at the \
            trial's release); the correction then has a row in each. A correction with no correction credits \
            isn't listed: one that changed no money (for example of a forfeited day), or one that only made new \
            pay payable (for example overtime the day had none of: normal crediting pays it as its own credit \
            after the approval, so it is on the credits list). To see a row's credits, list the \
            credits with its `vacancyApplicationId`, `creditTypes=CORRECTION` and `creditDateFrom` = \
            `creditDateTo` = its `workDate`; open one for the full chain.

            **Late-notice arrears (step 2a-3).** Each row has a `source`: `ATTENDANCE` (an approved attendance \
            correction) or `LATE_NOTICE` (the arrears payroll posted itself for a late government notice, one \
            correction per assignment and day, with the notice's `statutoryCategoryVersionId`). A `LATE_NOTICE` \
            row has no maker, checker or approval: `requestedByAdminId`, `requestedBy`, `approvedByAdminId` and \
            `approvedBy` are left out and `selfApproved` is false; its `changeSummary` names the rate changes. \
            Filter with `source`; the progress of each notice is on `GET /api/v1/admin/payroll/late-notices`.

            Paginated (default size 100, at most 500). The order is fixed, newest `postedAt` first, then \
            `payrollCorrectionId`, then `payrollMonth`; a `sort` parameter is ignored. A bad `companyId`, \
            `month` or `source` is a 400.""")
    @Parameter(name = "companyId", description = "Only this company's corrections. Leave it out for every company.")
    @Parameter(name = "month", description = "Only the correction credits paid in this payroll month, `yyyy-MM`. "
            + "Leave it out for every month.")
    @Parameter(name = "source", description = "Only attendance corrections (`ATTENDANCE`) or only late-notice "
            + "arrears (`LATE_NOTICE`). Leave it out for both.")
    @GetMapping
    @PreAuthorize("@authz.has('payroll.view_credits')")
    public ApiResponse<PageResponse<PayrollCorrectionRowResponse>> list(
            @RequestParam(required = false) UUID companyId,
            @RequestParam(required = false) @DateTimeFormat(pattern = "yyyy-MM") YearMonth month,
            @RequestParam(required = false) CorrectionSource source,
            Pageable pageable) {
        PageResponse<PayrollCorrectionRowView> page = creditQueryService.listCorrections(companyId, month, source,
                pageable);
        return ApiResponse.ok(new PageResponse<>(
                page.content().stream().map(PayrollCorrectionRowResponse::from).toList(),
                page.page(), page.size(), page.totalElements(), page.totalPages(), page.first(), page.last()));
    }
}
