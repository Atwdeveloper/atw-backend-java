package in.anytimework.atwbackend.payroll.credit.api.admin;

import in.anytimework.atwbackend.payroll.credit.api.admin.dto.PayrollCreditDetailResponse;
import in.anytimework.atwbackend.payroll.credit.api.admin.dto.PayrollCreditResponse;
import in.anytimework.atwbackend.payroll.credit.application.PayrollCreditQueryService;
import in.anytimework.atwbackend.payroll.credit.application.PayrollCreditSearchCriteria;
import in.anytimework.atwbackend.payroll.credit.application.PayrollCreditView;
import in.anytimework.atwbackend.payroll.credit.domain.CreditType;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatus;
import in.anytimework.atwbackend.shared.api.ApiResponse;
import in.anytimework.atwbackend.shared.api.ApiVersions;
import in.anytimework.atwbackend.shared.api.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.SortDefault;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Set;
import java.util.UUID;

/**
 * Read-only admin access to payroll credits (design §5.6, §20.4). There is no create, update or delete here on purpose:
 * credits are only made by payroll's credit writer (as each attendance day becomes final, plan §18 AJ-10, AL-4, and by
 * the payroll sweep, {@code POST /admin/payroll/credits/sweep} in the attendance module) and only advanced by the
 * trial's release or forfeit, the month's release ({@code AdminPayrollMonthCloseController}, or the nightly job on
 * billing day) and the release at the worker's exit (plan §18 AJ-19 to AJ-21).
 *
 * <p>Shares the {@code /admin/payroll/credits} path with the attendance module's sweep endpoint: a different HTTP
 * method and a literal sub-path, so {@code GET /{id}} and {@code POST /sweep} never collide.</p>
 */
@Tag(name = "Payroll - Credits", description = "Read-only access to payroll credits: one row per (assignment, day, "
        + "credit type), each explained by its earning, statutory and deduction lines.")
@RestController
@RequestMapping(ApiVersions.V1 + "/admin/payroll/credits")
public class AdminPayrollCreditController {

    private final PayrollCreditQueryService creditQueryService;

    public AdminPayrollCreditController(PayrollCreditQueryService creditQueryService) {
        this.creditQueryService = creditQueryService;
    }

    @Operation(summary = "List payroll credits", description = """
            **Permission:** `payroll.view_credits`.

            Paginated, filterable, sortable list of payroll credits (the header of each credit; open one for its \
            lines). Default sort is `creditDate,desc`. Allowed `sort` values: `creditDate`, `payrollMonth`, \
            `creditType`, `status`, `netAmount`, `createdAt`.

            `creditTypes` (multi-select): `DAY` (a worked day of a Daily, Hourly or Piece Rate vacancy), `SALARY_DAY` \
            (every employed day of a Salary month, worked days and week-offs alike), `OVERTIME`, `WEEK_OFF_WORK` (the \
            extra pay for working on a week-off, on top of the day's own credit), `FESTIVAL_WORK` (the extra pay for \
            working on a company festival, step 2f, at the festival's multiplier), `CORRECTION`, made by an approved attendance correction (step 2a-2): \
            its amounts are signed changes to the credit it corrects (`correctsCreditId`), and \
            `MONTH_END_ADJUSTMENT` (step 2b), the Fixed-mode month-end adjustment: one per Salary assignment and \
            month, plus a difference row per later change; no statutory. It is dated on the month's last employed \
            day with no `attendanceId`, either sign (net = gross), and is a month line, never a day. **Breaking \
            change in step 1f:** the old `TRIAL` and `FESTIVAL` types are gone - a trial day is now a normal credit \
            with `trial = true`.

            `statuses` (multi-select) filters the money state: `HELD` (an unpaid trial's pay, not payable until the \
            trial is passed), `PENDING` (Salary pay waiting for its month's release or the worker's exit), \
            `RELEASED` (officially credited; the worker's wallet counts these) and `FORFEITED` (the unpaid trial \
            failed). **Breaking change in step 1i:** `OPEN`, `EARNINGS_CLOSED` and `PENDING_WALLET_CREDIT` are \
            gone and now answer 400.

            `trial` = `true` lists only trial-window credits, `false` only the others; leave it out for both. \
            `creditDateFrom` / `creditDateTo` filter the work date and may be given together or on their own \
            (inclusive). `payrollMonth` (`yyyy-MM`) lists the credits paid in that month, whatever their work date; \
            it can be combined with the work-date bounds.

            `toppedUp` (step 2g) = `true` lists only credits with a minimum-wage top-up above 0 (`minWageTopUp`), \
            `false` only the others. `belowMinimumWage` = `true` lists only credits flagged below the minimum \
            wage (a Piece Rate day not topped up, because the Piece Rate top-up switch is Off), `false` only the \
            others. Leave either out for both. The minimum-wage report sums them by vacancy.

            Each credit has two dates: `creditDate`, the day worked, and `payrollMonth`, the month it is paid in \
            (its pay slip, salary sheet, ECR/ESIC file and month close). They are the same month unless the \
            company's work month was already fully closed when the credit was made (e.g. a day approved late) or \
            released from `HELD` (a trial that passed late): then it is paid in the first later month that isn't \
            fully closed. A late approval in a month that was already released (Release last month) but not fully \
            closed still counts in that month and starts `RELEASED` (release kind `MONTH_RELEASE`).

            Each row: `vacancyType` (`SALARY`, `DAILY`, `HOURLY`, `PIECE_RATE`: only Salary pay waits), `status`, \
            and once it is `RELEASED` its `releaseKind` (`AT_ONCE` for Daily, Hourly and Piece Rate pay; \
            `MONTH_RELEASE` for Salary pay released with its month; `EXIT` for Salary pay released at the worker's \
            exit) and `releasedAt`; then `grossAmount`, `workerStatutoryTotal`, `companyStatutoryTotal`, \
            `fundTotal` (the part paid into the funds, e.g. Salary Bonus and EL), `totalDeductionsApplied` and \
            `netAmount` (to the wallet = gross − worker statutory − fund total − deductions), all to 6 decimals. \
            **Breaking change in step 1i:** `payrollMonthCloseId` is gone (the company and `payrollMonth` name the \
            month's close).""")
    @Parameter(name = "creditTypes", description = "Credit types to list (any of): `DAY`, `SALARY_DAY`, `OVERTIME`, "
            + "`WEEK_OFF_WORK`, `FESTIVAL_WORK`, `CORRECTION`, `MONTH_END_ADJUSTMENT` (the Fixed-mode month-end "
            + "adjustment: one per Salary assignment and month, plus a difference row per later change; no "
            + "statutory). Any other value is a 400.")
    @Parameter(name = "statuses", description = "Money states to list (any of): `HELD`, `PENDING`, `RELEASED`, "
            + "`FORFEITED`. Any other value is a 400.")
    @Parameter(name = "payrollMonth", description = "Payroll month, `yyyy-MM`: only the credits paid in that month.")
    @Parameter(name = "toppedUp", description = "`true`: only credits with a minimum-wage top-up above 0; `false`: "
            + "only the others.")
    @Parameter(name = "belowMinimumWage", description = "`true`: only credits flagged below the minimum wage (a Piece "
            + "Rate day not topped up); `false`: only the others.")
    @GetMapping
    @PreAuthorize("@authz.has('payroll.view_credits')")
    public ApiResponse<PageResponse<PayrollCreditResponse>> list(
            @RequestParam(required = false) UUID companyId,
            @RequestParam(required = false) UUID workerId,
            @RequestParam(required = false) UUID vacancyApplicationId,
            @RequestParam(required = false) Set<CreditType> creditTypes,
            @RequestParam(required = false) Set<PayrollCreditStatus> statuses,
            @RequestParam(required = false) Boolean trial,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate creditDateFrom,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate creditDateTo,
            @RequestParam(required = false) @DateTimeFormat(pattern = "yyyy-MM") YearMonth payrollMonth,
            @RequestParam(required = false) Boolean toppedUp,
            @RequestParam(required = false) Boolean belowMinimumWage,
            @SortDefault(sort = "creditDate", direction = Sort.Direction.DESC) Pageable pageable) {
        PayrollCreditSearchCriteria criteria = new PayrollCreditSearchCriteria(companyId, workerId,
                vacancyApplicationId, creditTypes, statuses, trial, creditDateFrom, creditDateTo, payrollMonth,
                toppedUp, belowMinimumWage);
        PageResponse<PayrollCreditView> page = creditQueryService.list(criteria, pageable);
        return ApiResponse.ok(new PageResponse<>(page.content().stream().map(PayrollCreditResponse::from).toList(),
                page.page(), page.size(), page.totalElements(), page.totalPages(), page.first(), page.last()));
    }

    @Operation(summary = "Get a payroll credit by id", description = """
            **Permission:** `payroll.view_credits`.

            The credit with everything that explains it: `versions` (the vacancy lock period, the Pay Structure \
            version and its number, the minimum wage rate), `earnings` (one line per component paid, named as on \
            that Pay Structure version; `goesTo` = `WALLET` or `FUND`), `statutory` (one line per statutory row \
            with its rate row, report field, base and amount; a ₹0 line is kept when its `note` explains it), \
            `deductions` (what each worker deduction actually took from this credit after the walls, and why) and \
            `snapshot` (the settings and facts the engine used, as saved with the credit).

            **The correction chain (step 2a-2).** A `CORRECTION` credit (made by an approved attendance correction) \
            also has `payrollCorrectionId`, `correction` (the approval record: `attendanceApprovalId`, `reason`, \
            `changeSummary`, the maker `requestedByAdminId` / `requestedBy`, the checker `approvedByAdminId` / \
            `approvedBy`, `selfApproved` and `postedAt`) and `original` (the credit it corrects: its type, day, \
            payroll month, status, gross and net). Every other credit has `corrections`: the corrections posted \
            against it, oldest first, each with its payroll month, status, signed gross and net, `toRecover` and \
            `createdAt` (an empty list when none). `toRecover` = `true` marks a `RELEASED` correction whose net is \
            below zero: pay already released that is owed back, already inside the released totals, so it already \
            lowers what the worker can withdraw (wallet v1). A statutory line's `lineKind` is `CALCULATED` (worked out by the engine), \
            `CORRECTION` (a correction's change on that row, either sign) or `ARREARS` (a late government notice's \
            rate change on the original's saved base, either sign; `baseAmount` 0, the note says the base and both \
            rates). A field that doesn't apply is left out.

            **Late-notice arrears (step 2a-3).** A `CORRECTION` credit posted for a late government notice has \
            `correction.source` = `LATE_NOTICE` and `correction.statutoryCategoryVersionId` (the notice); it has no \
            approval and no maker or checker (payroll posts it itself), so those fields are left out and \
            `selfApproved` is false. An attendance correction has `source` = `ATTENDANCE`.

            **Month-end adjustment (step 2b).** A `MONTH_END_ADJUSTMENT` credit also has `monthEndAdjustment`: how \
            its amount was worked out - `workMonth`, `trigger`, `salary`, `daysInMonth`, `fixedDays`, \
            `absenceDivisor`, `employedDays`, `unpaidAbsenceDates`, `paidLeaveDates`, `waitingDates`, \
            `paidSalary`, `formulaAdjustment`, `floorApplied`, `target`, `postedBefore` and `difference` (this \
            credit's amount = `target` − `postedBefore`). Its one earning line has `lineKind` = \
            `MONTH_END_ADJUSTMENT` and no component; it has no statutory lines and no deductions, and its \
            `corrections` list is always empty (a later change to the month posts a new difference row). Its \
            `toRecover` is `true` when it is `RELEASED` with a net below zero and some of its month's Salary day \
            pay was released before it was (a leaver's adjustment posted after the exit, or a difference paid \
            after its month's release); one released together with the month's Salary days was netted there. Every other credit leaves `monthEndAdjustment` out.""")
    @Parameter(name = "id", description = "Payroll credit id.")
    @GetMapping("/{id}")
    @PreAuthorize("@authz.has('payroll.view_credits')")
    public ApiResponse<PayrollCreditDetailResponse> get(@PathVariable UUID id) {
        return ApiResponse.ok(PayrollCreditDetailResponse.from(creditQueryService.get(id)));
    }
}
