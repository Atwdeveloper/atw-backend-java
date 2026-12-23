package in.anytimework.atwbackend.payroll.api.admin;

import in.anytimework.atwbackend.payroll.api.admin.dto.PayrollMonthCloseResponse;
import in.anytimework.atwbackend.payroll.api.admin.dto.RecordChallanDetailsRequest;
import in.anytimework.atwbackend.payroll.application.PayrollMonthCloseService;
import in.anytimework.atwbackend.shared.api.ApiResponse;
import in.anytimework.atwbackend.shared.api.ApiVersions;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.YearMonth;
import java.util.UUID;

/**
 * Governing spec Sec 9.2's "two-step month close" - an admin, not a scheduler, decides when the 1st-10:00
 * earnings-close and the 3rd billing full-close actually happen (see {@code PayrollMonthCloseService}'s own
 * Javadoc on why no {@code @Scheduled} trigger exists this round). Every endpoint requires
 * {@code payroll.close_month}, including the plain read - seeing a month's current close state is part of
 * deciding whether to advance it further, not a separate reporting concern (that is
 * {@link AdminPayrollReportController}'s own {@code payroll.view_reports}).
 */
@Tag(name = "Payroll - Month close", description = "Per-company, per-calendar-month OPEN -> EARNINGS_CLOSED -> "
        + "FULLY_CLOSED state machine, plus the manually-entered post-filing TRRN/challan details.")
@RestController
@RequestMapping(ApiVersions.V1 + "/admin/payroll/month-close")
public class AdminPayrollMonthCloseController {

    private final PayrollMonthCloseService monthCloseService;

    public AdminPayrollMonthCloseController(PayrollMonthCloseService monthCloseService) {
        this.monthCloseService = monthCloseService;
    }

    @Operation(summary = "Get a company's month-close state", description = """
            **Permission:** `payroll.close_month`.

            404 if nothing has been closed yet for this company+month (a month with only `OPEN` credits has \
            no `payroll_month_close` row at all until the first close action is taken).""")
    @Parameter(name = "companyId", description = "Company id.")
    @Parameter(name = "yearMonth", description = "Calendar month, `yyyy-MM`.")
    @GetMapping("/{companyId}/{yearMonth}")
    @PreAuthorize("@authz.has('payroll.close_month')")
    public ApiResponse<PayrollMonthCloseResponse> get(@PathVariable UUID companyId,
            @PathVariable @DateTimeFormat(pattern = "yyyy-MM") YearMonth yearMonth) {
        return ApiResponse.ok(PayrollMonthCloseResponse.from(monthCloseService.get(companyId, yearMonth)));
    }

    @Operation(summary = "Close earnings for a company's month (Sec 9.2 stage 1)", description = """
            **Permission:** `payroll.close_month`.

            "1st, 10:00: Earnings close - no new attendance for the month. Salary workers' approved pending \
            earnings become withdrawable." Every still-`OPEN` credit of this company paid in this month (its \
            `payrollMonth`) moves to `EARNINGS_CLOSED`: the month's own days, and any earlier month's day paid \
            in this month; a HELD credit (an unpaid trial not decided yet) is left as it is. Creates the \
            `payroll_month_close` row if this is the first close action taken for this company+month.

            A day approved after the earnings close and before the full close (from the 1st to billing day) \
            still counts in this month: its credit is made `EARNINGS_CLOSED` at once and the full close moves it.

            Checks, in order: **404** if the company doesn't exist; **422** `BUSINESS_RULE_VIOLATION` if the \
            month hasn't ended yet (India time), e.g. "December 2026 hasn't ended yet, so it can't be closed. \
            Its earnings can be closed from 1 Jan 2027."; then rejected (500, an operator-mistake guard) if \
            this month is not currently `OPEN`.""")
    @Parameter(name = "companyId", description = "Company id.")
    @Parameter(name = "yearMonth", description = "Calendar month, `yyyy-MM`; it must have ended (India time).")
    @PostMapping("/{companyId}/{yearMonth}/close-earnings")
    @PreAuthorize("@authz.has('payroll.close_month')")
    public ApiResponse<PayrollMonthCloseResponse> closeEarnings(@PathVariable UUID companyId,
            @PathVariable @DateTimeFormat(pattern = "yyyy-MM") YearMonth yearMonth) {
        return ApiResponse.ok(PayrollMonthCloseResponse.from(monthCloseService.closeEarnings(companyId, yearMonth)));
    }

    @Operation(summary = "Fully close a company's month (Sec 9.2 stage 2)", description = """
            **Permission:** `payroll.close_month`.

            "3rd, billing: Full close - remaining items system-approved at billing." Every credit of this \
            company paid in this month (its `payrollMonth`) that is not already `PENDING_WALLET_CREDIT` (both \
            still-`OPEN` and `EARNINGS_CLOSED`) moves there; HELD credits are left as they are.

            After the full close nothing more counts in this month, so its pay slips, salary sheet and ECR/ESIC \
            file never change. A credit made later for one of its days (a late approval, or an unpaid trial that \
            passes later) keeps its work date (`creditDate`) but is paid in the next month that isn't fully \
            closed (its `payrollMonth`). A credit being written for this month while the close runs either \
            finishes first and is moved by the close, or waits for the close and then goes to that next month.

            Checks, in order: **404** if the company doesn't exist; **422** `BUSINESS_RULE_VIOLATION` if the \
            month hasn't ended yet (India time), with the same message as close-earnings; then rejected (500, an \
            operator-mistake guard) unless this month is currently `EARNINGS_CLOSED`.""")
    @Parameter(name = "companyId", description = "Company id.")
    @Parameter(name = "yearMonth", description = "Calendar month, `yyyy-MM`; it must have ended (India time).")
    @PostMapping("/{companyId}/{yearMonth}/close-fully")
    @PreAuthorize("@authz.has('payroll.close_month')")
    public ApiResponse<PayrollMonthCloseResponse> closeFully(@PathVariable UUID companyId,
            @PathVariable @DateTimeFormat(pattern = "yyyy-MM") YearMonth yearMonth) {
        return ApiResponse.ok(PayrollMonthCloseResponse.from(monthCloseService.closeFully(companyId, yearMonth)));
    }

    @Operation(summary = "Record TRRN/challan details", description = """
            **Permission:** `payroll.close_month`.

            Sec 9.4: "last page carries TRRN and challan details (second edition after challan)" - these come \
            from an external government-portal filing step this codebase cannot automate, so they are always \
            a manual admin entry here, never computed. At least one of `trrn`/`challanNumber`/`challanFiledAt` \
            must be given. Not validated against the month's close state - a correction may need recording \
            before or after close.""")
    @Parameter(name = "companyId", description = "Company id.")
    @Parameter(name = "yearMonth", description = "Calendar month, `yyyy-MM`.")
    @PostMapping("/{companyId}/{yearMonth}/challan-details")
    @PreAuthorize("@authz.has('payroll.close_month')")
    public ApiResponse<PayrollMonthCloseResponse> recordChallanDetails(@PathVariable UUID companyId,
            @PathVariable @DateTimeFormat(pattern = "yyyy-MM") YearMonth yearMonth,
            @Valid @RequestBody RecordChallanDetailsRequest request) {
        return ApiResponse.ok(PayrollMonthCloseResponse.from(monthCloseService.recordChallanDetails(
                companyId, yearMonth, request.trrn(), request.challanNumber(), request.challanFiledAt())));
    }
}
