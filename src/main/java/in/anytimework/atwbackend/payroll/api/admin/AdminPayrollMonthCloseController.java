package in.anytimework.atwbackend.payroll.api.admin;

import in.anytimework.atwbackend.payroll.api.admin.dto.MonthReleaseAllResponse;
import in.anytimework.atwbackend.payroll.api.admin.dto.PayrollMonthCloseResponse;
import in.anytimework.atwbackend.payroll.api.admin.dto.PayrollMonthOverviewRowResponse;
import in.anytimework.atwbackend.payroll.api.admin.dto.RecordChallanDetailsRequest;
import in.anytimework.atwbackend.payroll.application.PayrollMonthCloseService;
import in.anytimework.atwbackend.payroll.application.PayrollMonthOverviewRowView;
import in.anytimework.atwbackend.payroll.domain.PayrollMonthCloseState;
import in.anytimework.atwbackend.shared.api.ApiResponse;
import in.anytimework.atwbackend.shared.api.ApiVersions;
import in.anytimework.atwbackend.shared.api.PageResponse;
import in.anytimework.atwbackend.shared.security.jwt.CurrentAdmin;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.data.domain.Pageable;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.YearMonth;
import java.util.UUID;

/**
 * A company's payroll month after it ends (spec §9.2, plan §18 AJ-20, AR-4 to AR-7): "Release last month" (the
 * earnings close, which releases the month's Pending Salary pay), for one company or every company at once, then
 * "Close fully"; the month view, the month overview of every company, and the challan details. The nightly job
 * releases on billing day a month nobody released; nothing fully closes a month but an admin.
 *
 * <p>Every endpoint requires {@code payroll.close_month}, the reads too: seeing where a month stands is part of
 * deciding what to do with it, not a reporting concern (that is {@link AdminPayrollReportController}'s
 * {@code payroll.view_reports}). The acting admin is recorded on what they release or close.</p>
 *
 * <p>{@code /all-companies/{yearMonth}/close-earnings} has a literal first segment, so Spring always prefers it to
 * {@code /{companyId}/{yearMonth}/close-earnings} (a company id is a UUID, never "all-companies").</p>
 */
@Tag(name = "Payroll - Month close", description = "A company's month after it ends: Release last month (the "
        + "earnings close, which releases its Pending Salary pay), for one company or all, then Close fully; the month "
        + "view and overview, and the manually-entered post-filing TRRN/challan details.")
@RestController
@RequestMapping(ApiVersions.V1 + "/admin/payroll/month-close")
public class AdminPayrollMonthCloseController {

    private final PayrollMonthCloseService monthCloseService;
    private final CurrentAdmin currentAdmin;

    public AdminPayrollMonthCloseController(PayrollMonthCloseService monthCloseService, CurrentAdmin currentAdmin) {
        this.monthCloseService = monthCloseService;
        this.currentAdmin = currentAdmin;
    }

    @Operation(summary = "Month overview: every company's month", description = """
            **Permission:** `payroll.close_month`.

            One row per company that has `PENDING` or `RELEASED` credits paid in `yearMonth` (its `payrollMonth`), \
            deleted companies included ("Unknown company"): its month's `state` (`OPEN` also when the company has \
            no close row), when and by whom it was released (`earningsClosedBy`: an admin, or System for the \
            nightly release on billing day), when it was fully closed, `pendingNet` and `releasedNet` (each \
            worker's month total rounded up to the paisa, then added up) and `pendingCredits`.

            Works for any month: the current month shows the Pending so far. Paginated (default size 100). The \
            order is fixed, highest `pendingNet` first, then company id: a `sort` parameter answers **400** \
            `VALIDATION_ERROR` "The month overview has a fixed order (most Pending first) and can't be sorted.". \
            A bad `yearMonth` or `state` is a 400 too.""")
    @Parameter(name = "yearMonth", description = "The payroll month, `yyyy-MM` (required).")
    @Parameter(name = "state", description = "Only the companies whose month is in this state: `OPEN` (also no "
            + "close row), `EARNINGS_CLOSED` or `FULLY_CLOSED`. Leave it out for all.")
    @GetMapping
    @PreAuthorize("@authz.has('payroll.close_month')")
    public ApiResponse<PageResponse<PayrollMonthOverviewRowResponse>> list(
            @RequestParam @DateTimeFormat(pattern = "yyyy-MM") YearMonth yearMonth,
            @RequestParam(required = false) PayrollMonthCloseState state,
            Pageable pageable) {
        PageResponse<PayrollMonthOverviewRowView> page = monthCloseService.list(yearMonth, state, pageable);
        return ApiResponse.ok(new PageResponse<>(
                page.content().stream().map(PayrollMonthOverviewRowResponse::from).toList(),
                page.page(), page.size(), page.totalElements(), page.totalPages(), page.first(), page.last()));
    }

    @Operation(summary = "Get a company's month", description = """
            **Permission:** `payroll.close_month`.

            Always answers for a company that exists: a month with no close row yet is `OPEN`, without an `id` or \
            times (empty fields are left out). With `pendingNet`, `releasedNet` (each worker's month total \
            rounded up to the paisa, then added up) and `pendingCredits` over the credits paid in the month; \
            `changed` is false and `creditsReleased` 0 on a read. **404** "Company not found" for an unknown or \
            deleted company.""")
    @Parameter(name = "companyId", description = "Company id.")
    @Parameter(name = "yearMonth", description = "The payroll month, `yyyy-MM`.")
    @GetMapping("/{companyId}/{yearMonth}")
    @PreAuthorize("@authz.has('payroll.close_month')")
    public ApiResponse<PayrollMonthCloseResponse> get(@PathVariable UUID companyId,
            @PathVariable @DateTimeFormat(pattern = "yyyy-MM") YearMonth yearMonth) {
        return ApiResponse.ok(PayrollMonthCloseResponse.from(monthCloseService.get(companyId, yearMonth)));
    }

    @Operation(summary = "Release last month for every company", description = """
            **Permission:** `payroll.close_month`.

            "Release last month" (see the one-company endpoint) for every company with credits paid in \
            `yearMonth` whose month isn't released yet, deleted companies included. Each company is released in a \
            transaction of its own, with you recorded as the one who released it, so one failure never undoes the \
            others. Safe to repeat: a released company isn't picked again.

            Answers `companiesReleased`, `companiesAlreadyReleased` (counted before the run), `creditsReleased` \
            and `failures` (`id` = the company id, `reason` = the business rule's message, or "Unexpected error; \
            see the server log."). A month with nothing to release answers zeros and no failures.

            **422** `BUSINESS_RULE_VIOLATION` if the month hasn't ended yet (India time), e.g. "December 2026 \
            hasn't ended yet, so it can't be released or closed. It can be released from 1 Jan 2027.".""")
    @Parameter(name = "yearMonth", description = "The payroll month, `yyyy-MM`; it must have ended (India time).")
    @PostMapping("/all-companies/{yearMonth}/close-earnings")
    @PreAuthorize("@authz.has('payroll.close_month')")
    public ApiResponse<MonthReleaseAllResponse> closeEarningsForAllCompanies(
            @PathVariable @DateTimeFormat(pattern = "yyyy-MM") YearMonth yearMonth) {
        return ApiResponse.ok(MonthReleaseAllResponse.from(
                monthCloseService.closeEarningsForAllCompanies(yearMonth, currentAdmin.requireId())));
    }

    @Operation(summary = "Release last month for a company (Sec 9.2 stage 1, the earnings close)", description = """
            **Permission:** `payroll.close_month`.

            "1st, 10:00: Earnings close - no new attendance for the month. Salary workers' approved pending \
            earnings become withdrawable." The month becomes `EARNINGS_CLOSED` (released), with you as the one \
            who released it, and every `PENDING` credit of this company paid in this month (its `payrollMonth`) \
            becomes `RELEASED` (release kind `MONTH_RELEASE`). `HELD` credits (unpaid trials not decided yet) \
            stay `HELD`. Daily, Hourly and Piece Rate pay was released when it was made, so for those the release \
            only closes the month's earnings. A day approved later in the released month (from the 1st to billing \
            day) starts `RELEASED` at once.

            Answers the month view with `changed` (true when this call released the month) and \
            `creditsReleased`. Pressing it again is safe: 200 with `changed` false and `creditsReleased` 0, the \
            first release's time and actor kept. If nobody releases the month, the system does on billing day.

            Checks, in order: **404** "Company not found"; **422** `BUSINESS_RULE_VIOLATION` if the month hasn't \
            ended yet (India time), e.g. "December 2026 hasn't ended yet, so it can't be released or closed. It \
            can be released from 1 Jan 2027.".""")
    @Parameter(name = "companyId", description = "Company id.")
    @Parameter(name = "yearMonth", description = "The payroll month, `yyyy-MM`; it must have ended (India time).")
    @PostMapping("/{companyId}/{yearMonth}/close-earnings")
    @PreAuthorize("@authz.has('payroll.close_month')")
    public ApiResponse<PayrollMonthCloseResponse> closeEarnings(@PathVariable UUID companyId,
            @PathVariable @DateTimeFormat(pattern = "yyyy-MM") YearMonth yearMonth) {
        return ApiResponse.ok(PayrollMonthCloseResponse.from(
                monthCloseService.closeEarnings(companyId, yearMonth, currentAdmin.requireId())));
    }

    @Operation(summary = "Fully close a company's month (Sec 9.2 stage 2)", description = """
            **Permission:** `payroll.close_month`.

            "3rd, billing: Full close." The month becomes `FULLY_CLOSED`, with you as the one who closed it. No \
            credit is touched (`creditsReleased` 0): the release already released the month's Salary pay. After \
            the full close nothing more counts in this month, so its pay slips, salary sheet and ECR/ESIC file \
            never change: a credit made later for one of its days keeps its work date (`creditDate`) but is paid \
            in the next month that isn't fully closed (its `payrollMonth`). Never done automatically.

            Checks, in order: **404** "Company not found"; **422** `BUSINESS_RULE_VIOLATION` if the month hasn't \
            ended yet, with the same message as the release; then, if the month is already `FULLY_CLOSED`, 200 \
            with `changed` false (nothing changes); **422** before the month's billing day, e.g. "December 2026 \
            can't be fully closed before its billing day, 5 Jan 2027: until then companies can still approve its \
            attendance, and on billing day the system approves what is left."; **422** if the month isn't \
            released yet: "December 2026 can't be fully closed yet: it hasn't been released. Release it first \
            ("Release last month"): that closes its earnings and releases its Salary pay.".""")
    @Parameter(name = "companyId", description = "Company id.")
    @Parameter(name = "yearMonth", description = "The payroll month, `yyyy-MM`; it must have ended and its billing "
            + "day come (India time).")
    @PostMapping("/{companyId}/{yearMonth}/close-fully")
    @PreAuthorize("@authz.has('payroll.close_month')")
    public ApiResponse<PayrollMonthCloseResponse> closeFully(@PathVariable UUID companyId,
            @PathVariable @DateTimeFormat(pattern = "yyyy-MM") YearMonth yearMonth) {
        return ApiResponse.ok(PayrollMonthCloseResponse.from(
                monthCloseService.closeFully(companyId, yearMonth, currentAdmin.requireId())));
    }

    @Operation(summary = "Record TRRN/challan details", description = """
            **Permission:** `payroll.close_month`.

            Sec 9.4: "last page carries TRRN and challan details (second edition after challan)" - these come \
            from an external government-portal filing step this codebase cannot automate, so they are always \
            a manual admin entry here, never computed. At least one of `trrn`/`challanNumber`/`challanFiledAt` \
            must be given (else 400); every call replaces all three. Not validated against the month's close \
            state - a correction may need recording before or after close - but the month needs a close row \
            (404 "No month-close record yet for this company and month." until it is released). Answers the \
            month view (`changed` false, `creditsReleased` 0).""")
    @Parameter(name = "companyId", description = "Company id.")
    @Parameter(name = "yearMonth", description = "The payroll month, `yyyy-MM`.")
    @PostMapping("/{companyId}/{yearMonth}/challan-details")
    @PreAuthorize("@authz.has('payroll.close_month')")
    public ApiResponse<PayrollMonthCloseResponse> recordChallanDetails(@PathVariable UUID companyId,
            @PathVariable @DateTimeFormat(pattern = "yyyy-MM") YearMonth yearMonth,
            @Valid @RequestBody RecordChallanDetailsRequest request) {
        return ApiResponse.ok(PayrollMonthCloseResponse.from(monthCloseService.recordChallanDetails(
                companyId, yearMonth, request.trrn(), request.challanNumber(), request.challanFiledAt())));
    }
}
