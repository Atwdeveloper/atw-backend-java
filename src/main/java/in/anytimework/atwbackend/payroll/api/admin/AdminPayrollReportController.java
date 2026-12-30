package in.anytimework.atwbackend.payroll.api.admin;

import in.anytimework.atwbackend.payroll.api.admin.dto.EarningCalendarRowResponse;
import in.anytimework.atwbackend.payroll.api.admin.dto.EcrEsicRowResponse;
import in.anytimework.atwbackend.payroll.api.admin.dto.MinWageReportRowResponse;
import in.anytimework.atwbackend.payroll.api.admin.dto.PayslipResponse;
import in.anytimework.atwbackend.payroll.api.admin.dto.SalarySheetRowResponse;
import in.anytimework.atwbackend.payroll.application.MinWageReportService;
import in.anytimework.atwbackend.payroll.application.PayrollReportService;
import in.anytimework.atwbackend.shared.api.ApiResponse;
import in.anytimework.atwbackend.shared.api.ApiVersions;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

/**
 * The four Sec 9.4 outputs, read-only, one calendar month at a time, built from the credit lines (design §20.4) - thin
 * unwrapping of {@link PayrollReportService}'s own View records into API DTOs, same convention as every other admin
 * controller in this module. All four share one permission, `payroll.view_reports`, per its own V58
 * migration label. The pay slip, salary sheet and ECR / ESIC file read the month's credits by payroll month (the month
 * each credit is paid in); the earning calendar by work date (plan §18 AJ-17, AL-9).
 */
@Tag(name = "Payroll - Reports", description = "Pay slip, earning calendar, salary sheet/register, and the "
        + "ECR/ESIC file's structured data (governing spec Sec 9.4) - one calendar month at a time, built from each "
        + "credit's earning, statutory and deduction lines. The pay slip, salary sheet and ECR/ESIC file show the "
        + "credits paid in the month (their payrollMonth); the earning calendar shows the days worked in it. Month "
        + "figures are rounded up to the paisa; day figures keep 6 decimals.")
@RestController
@RequestMapping(ApiVersions.V1 + "/admin/payroll/reports")
public class AdminPayrollReportController {

    private final PayrollReportService reportService;
    private final MinWageReportService minWageReportService;

    public AdminPayrollReportController(PayrollReportService reportService,
                                        MinWageReportService minWageReportService) {
        this.reportService = reportService;
        this.minWageReportService = minWageReportService;
    }

    @Operation(summary = "Pay slip", description = """
            **Permission:** `payroll.view_reports`.

            One ATW slip per worker per month, aggregated across EVERY company/assignment this worker had a \
            credit under this month - not per company. Only payable credits count (PENDING, RELEASED): an \
            unpaid trial's HELD credits and FORFEITED ones are left out.

            `month` is the payroll month: the slip holds the credits paid in that month. Normally those are the \
            days worked in it; a day of an earlier month credited (approved late, or an unpaid trial released) \
            after that month was fully closed is paid in the next month that isn't fully closed, so it is on that \
            month's slip. Once a company fully closes a month, its credits in it never change; the slip spans \
            every company the worker had credits under, so it can still change while another of them hasn't \
            fully closed the month. Each line item keeps its work date (`creditDate`) and shows its \
            `payrollMonth`.

            - `earnings`: one entry per (component, `goesTo`), labelled with the payslip name of the newest Pay \
            Structure version used this month; a Benefit paid into its fund (e.g. Salary Bonus, EL) is its own \
            entry with `goesTo = FUND`. These have `lineKind` = `COMPONENT`. After them, one entry per (month \
            adjusted, `goesTo`) for the Fixed-mode month-end adjustments paid this month (step 2b): `lineKind` \
            = `MONTH_END_ADJUSTMENT`, named after the month it adjusts (e.g. "Month-end adjustment (Jan 2027)"), \
            with that month in `workMonth` (earlier than `month` when the difference was posted after that \
            month was released), no `payComponentId` or `kind`, either sign.
            - `workerStatutory` / `companyStatutory`: one entry per statutory row (e.g. Employee PF; Employer \
            EPF, EPS, Employer ESIC, Gratuity).
            - `deductions`: one entry per worker deduction applied this month, with its payslip name and reason.
            - Totals (`totalGross`, `totalWorkerStatutory`, `totalCompanyStatutory`, `totalDeductions`, \
            `totalToFunds`, `totalNet`) and every list amount are month totals rounded up to the paisa, each on \
            its own; `lineItems` are the payable credit rows themselves (6 decimals), oldest work date first.
            - `totalPendingNet` / `totalReleasedNet`: the net split by money state - still `PENDING` (Salary pay \
            waiting for its month's release or the worker's exit) and `RELEASED` (officially credited). Each is \
            rounded up on its own, so together they can differ from `totalNet` by a paisa.
            - `corrections` (step 2a-2): one entry per correction credit paid this month (made by an approved \
            attendance correction): `creditId`, `payrollCorrectionId`, the corrected day (`workDate`, which can \
            be in an earlier month), `correctedCreditType` (the type of the credit corrected), `changeSummary` \
            (what changed, times in IST), `reason`, the signed changes `grossChange`, `workerStatutoryChange` \
            and `netChange` (6 decimals), `status` and `toRecover`. Every total and list above already includes \
            them; this block only shows them on their own. An empty list when none.
            - `toRecover`: pay already released that is owed back - the net of this month's `RELEASED` \
            corrections and month-end adjustments that are below zero, as a positive amount (`0.00` when none). \
            An adjustment counts only when some of its month's Salary day pay was released before it was (a \
            leaver's adjustment posted after the exit, or a difference paid after its month's release); one \
            released together with the month's Salary days was netted in that release. It is already inside `totalReleasedNet`, so it already lowers what the worker can withdraw (wallet v1).
            - Month-end adjustments (step 2b) are credits paid in the month like any other: every total above \
            includes them, and they are in `lineItems` (`creditType` = `MONTH_END_ADJUSTMENT`).

            **404** when the worker doesn't exist.""")
    @Parameter(name = "workerId", description = "Worker id.")
    @Parameter(name = "month", description = "Payroll month (the month the credits are paid in), `yyyy-MM`.")
    @GetMapping("/payslip")
    @PreAuthorize("@authz.has('payroll.view_reports')")
    public ApiResponse<PayslipResponse> payslip(@RequestParam UUID workerId,
            @RequestParam @DateTimeFormat(pattern = "yyyy-MM") YearMonth month) {
        return ApiResponse.ok(PayslipResponse.from(reportService.payslip(workerId, month)));
    }

    @Operation(summary = "Earning calendar", description = """
            **Permission:** `payroll.view_reports`.

            One row per credit of one worker's month, whatever its status (HELD and FORFEITED included, with \
            `status` and the `trial` flag): company, job type (the credit type), gross, the worker's own \
            statutory lines (`workerStatutory`, e.g. Employee PF and Employee ESIC) with their total, the part \
            paid into the funds (`fundTotal`), each deduction with its own reason, net. Amounts keep 6 decimals. \
            A worked week-off has two rows on the same date. Check-in/check-out are deliberately NOT here - \
            combine with the attendance module's own `GET /admin/attendance/reports/monthly` by date for the \
            full picture (see `EarningCalendarRowView`'s own Javadoc for why this module cannot include them \
            directly).

            `month` is the work month: the calendar lists the credits for the days worked in it, whatever month \
            they are paid in. Each row shows its `payrollMonth`: normally the same month, but a day credited \
            (approved late, or an unpaid trial released) after its month was fully closed is paid in the next \
            month that isn't fully closed, and is on that month's pay slip, salary sheet and ECR/ESIC file.

            A correction credit (step 2a-2, made by an approved attendance correction) is a row of its own on the \
            day it corrects, after that day's own rows: `jobType` = `CORRECTION`, `correction` = `true`, \
            `correctsCreditId` = the credit it corrects, signed amounts, and its `payrollMonth` (the corrected \
            day's month, or a later one when that month was already released).

            A month-end adjustment (step 2b: in Fixed Month days mode, the change to the cut for the month's \
            unpaid absences) is a month line, not a day worked: a row of its own dated on the month's last \
            employed day, after everything else on that date: `jobType` = `MONTH_END_ADJUSTMENT`, signed \
            amounts, no statutory lines and no deductions, `trial` = whether it is held with the month's \
            undecided unpaid-trial days. A later difference row of the same month is dated the same way, after \
            the earlier ones on that date. It never adds a day to any day count.""")
    @Parameter(name = "workerId", description = "Worker id.")
    @Parameter(name = "month", description = "Work month (the days worked), `yyyy-MM`.")
    @GetMapping("/earning-calendar")
    @PreAuthorize("@authz.has('payroll.view_reports')")
    public ApiResponse<List<EarningCalendarRowResponse>> earningCalendar(@RequestParam UUID workerId,
            @RequestParam @DateTimeFormat(pattern = "yyyy-MM") YearMonth month) {
        return ApiResponse.ok(reportService.earningCalendar(workerId, month).stream().map(EarningCalendarRowResponse::from).toList());
    }

    @Operation(summary = "Salary sheet / register", description = """
            **Permission:** `payroll.view_reports`.

            Per company, that company's days only - one row per worker (ordered by worker code), totaled across \
            that worker's payable credits for this company+month (`PENDING` and `RELEASED`; HELD and FORFEITED \
            left out). Each row has the earnings per (component, `goesTo`), the statutory amounts per (statutory \
            row, `paidBy`), and the totals, with the net split into `pendingNet` (Salary pay waiting for its \
            month's release or the worker's exit) and `releasedNet`; every amount is rounded up to the paisa, \
            each on its own.

            `month` is the payroll month: the credits paid in that month, including any day of an earlier month \
            credited after that month was fully closed (see the pay slip); the pay slip's line items show each \
            credit's work date. Correction credits paid in the month are in every amount (signed), and so are the \
            Fixed-mode month-end adjustments (step 2b, either sign): they add one earnings entry per worker, \
            "Month-end adjustment" (`lineKind` = `MONTH_END_ADJUSTMENT`, no component), after the component \
            entries, adding up every adjustment paid in the month whatever month it adjusts (the pay slip shows \
            them per month).

            `creditDaysCount` (step 2a-2) counts a date only when the worker has a `DAY` or `SALARY_DAY` credit \
            for it paid in this month and that credit plus its corrections paid in this month nets above zero in \
            gross: a day corrected to Absent drops out, a date whose only credit paid this month is extra pay \
            (e.g. overtime approved a month late) doesn't count, and a worked week-off is one day. A correction \
            paid in a later month never adds or removes a day here - a closed month never changes; the later \
            month shows the money only. Days of an earlier month paid this month count too, so it can exceed the \
            days in the month. A month-end adjustment is never a day. Interim rule, for the CA to confirm.

            **404** when the company doesn't exist.""")
    @Parameter(name = "companyId", description = "Company id.")
    @Parameter(name = "month", description = "Payroll month (the month the credits are paid in), `yyyy-MM`.")
    @GetMapping("/salary-sheet")
    @PreAuthorize("@authz.has('payroll.view_reports')")
    public ApiResponse<List<SalarySheetRowResponse>> salarySheet(@RequestParam UUID companyId,
            @RequestParam @DateTimeFormat(pattern = "yyyy-MM") YearMonth month) {
        return ApiResponse.ok(reportService.salarySheet(companyId, month).stream().map(SalarySheetRowResponse::from).toList());
    }

    @Operation(summary = "ECR/ESIC file data", description = """
            **Permission:** `payroll.view_reports`.

            The correct DATA every field names, one row per worker with EPF or ESIC lines on this \
            company+month's payable credits (ordered by worker code) - not a literal upload-ready file in the \
            real EPFO/ESIC portal's exact format (that format is not in the governing spec and is not guessed \
            here). `fields` has one entry per (category, report field, `paidBy`), where the report field is the \
            statutory rate row's own (e.g. `ECR: employee share`, `ESIC file: IP share`): `wages` = the bases \
            the rates were applied to, `amount` = the contributions, both rounded up to the paisa. A null \
            `uanNumber`/`esicNumber` means that number is missing on file - already surfaced as a \
            `payroll.manage_anomalies` worklist entry by the credit engine itself.

            `month` is the payroll month: the EPF/ESIC lines of the credits paid in that month, including any day \
            of an earlier month credited after that month was fully closed (see the pay slip); a fully closed \
            month's file never changes. A correction's statutory lines (step 2a-2) count in the month the \
            correction is paid: their signed base and amount differences are added to that month's fields. A \
            month-end adjustment (step 2b) carries no statutory lines for now, so it is never in the file.

            **404** when the company doesn't exist.""")
    @Parameter(name = "companyId", description = "Company id.")
    @Parameter(name = "month", description = "Payroll month (the month the credits are paid in), `yyyy-MM`.")
    @GetMapping("/ecr-esic-file")
    @PreAuthorize("@authz.has('payroll.view_reports')")
    public ApiResponse<List<EcrEsicRowResponse>> ecrEsicFile(@RequestParam UUID companyId,
            @RequestParam @DateTimeFormat(pattern = "yyyy-MM") YearMonth month) {
        return ApiResponse.ok(reportService.ecrEsicFile(companyId, month).stream().map(EcrEsicRowResponse::from).toList());
    }

    @Operation(summary = "Minimum-wage report", description = """
            **Permission:** `payroll.view_reports`.

            Step 2g (spec §8: "Admin and RM see a list of worker-days below minimum wage by company, so RMs can \
            push rates up"). One row per company and vacancy whose pay fell below the minimum wage in the month, \
            by company name then vacancy code:

            - `toppedUpDays` and `topUpTotal`: the worker-days the engine topped up to the minimum wage and the \
              money it added (every type but Piece Rate). The top-up is already inside the workers' pay.
            - `belowMinimumDays`: Piece Rate worker-days that stayed below the minimum wage. The Piece Rate top-up \
              switch is Off, so nothing was added to them.

            A new minimum wage changes nothing for a vacancy whose rate is already at or above it. A new vacancy \
            can't be published below it. A running vacancy keeps its rate, the engine tops its days up, and the \
            vacancy shows here until its rate is raised.

            `month` is the payroll month, read like the salary sheet: a day counts from its own credit paid in \
            the month, with its corrections paid in the month (a day corrected so it needs no top-up drops out); \
            a correction paid later to an earlier day adds its money only. FORFEITED credits (a failed unpaid \
            trial) are left out; HELD ones (a trial not decided yet) count. Leave out `companyId` for every \
            company. No row: nothing fell below the minimum wage. Read live, never stored.

            **404** when `companyId` names no company.""")
    @Parameter(name = "month", description = "Payroll month (the month the credits are paid in), `yyyy-MM`.")
    @Parameter(name = "companyId", description = "One company only; leave out for every company.")
    @GetMapping("/min-wage")
    @PreAuthorize("@authz.has('payroll.view_reports')")
    public ApiResponse<List<MinWageReportRowResponse>> minWage(
            @RequestParam @DateTimeFormat(pattern = "yyyy-MM") YearMonth month,
            @RequestParam(required = false) UUID companyId) {
        return ApiResponse.ok(minWageReportService.report(month, companyId).stream()
                .map(MinWageReportRowResponse::from).toList());
    }
}
