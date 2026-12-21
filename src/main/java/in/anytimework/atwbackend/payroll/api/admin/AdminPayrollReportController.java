package in.anytimework.atwbackend.payroll.api.admin;

import in.anytimework.atwbackend.payroll.api.admin.dto.EarningCalendarRowResponse;
import in.anytimework.atwbackend.payroll.api.admin.dto.EcrEsicRowResponse;
import in.anytimework.atwbackend.payroll.api.admin.dto.PayslipResponse;
import in.anytimework.atwbackend.payroll.api.admin.dto.SalarySheetRowResponse;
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
 * migration label.
 */
@Tag(name = "Payroll - Reports", description = "Pay slip, earning calendar, salary sheet/register, and the "
        + "ECR/ESIC file's structured data (governing spec Sec 9.4) - one calendar month at a time, built from each "
        + "credit's earning, statutory and deduction lines. Month figures are rounded up to the paisa; day figures "
        + "keep 6 decimals.")
@RestController
@RequestMapping(ApiVersions.V1 + "/admin/payroll/reports")
public class AdminPayrollReportController {

    private final PayrollReportService reportService;

    public AdminPayrollReportController(PayrollReportService reportService) {
        this.reportService = reportService;
    }

    @Operation(summary = "Pay slip", description = """
            **Permission:** `payroll.view_reports`.

            One ATW slip per worker per month, aggregated across EVERY company/assignment this worker had a \
            credit under this month - not per company. Only payable credits count (OPEN, EARNINGS_CLOSED, \
            PENDING_WALLET_CREDIT): an unpaid trial's HELD credits and FORFEITED ones are left out.

            - `earnings`: one entry per (component, `goesTo`), labelled with the payslip name of the newest Pay \
            Structure version used this month; a Benefit paid into its fund (e.g. Salary Bonus, EL) is its own \
            entry with `goesTo = FUND`.
            - `workerStatutory` / `companyStatutory`: one entry per statutory row (e.g. Employee PF; Employer \
            EPF, EPS, Employer ESIC, Gratuity).
            - `deductions`: one entry per worker deduction applied this month, with its payslip name and reason.
            - Totals (`totalGross`, `totalWorkerStatutory`, `totalCompanyStatutory`, `totalDeductions`, \
            `totalToFunds`, `totalNet`) and every list amount are month totals rounded up to the paisa, each on \
            its own; `lineItems` are the payable credit rows themselves (6 decimals).

            **404** when the worker doesn't exist.""")
    @Parameter(name = "workerId", description = "Worker id.")
    @Parameter(name = "month", description = "Calendar month, `yyyy-MM`.")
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
            directly).""")
    @Parameter(name = "workerId", description = "Worker id.")
    @Parameter(name = "month", description = "Calendar month, `yyyy-MM`.")
    @GetMapping("/earning-calendar")
    @PreAuthorize("@authz.has('payroll.view_reports')")
    public ApiResponse<List<EarningCalendarRowResponse>> earningCalendar(@RequestParam UUID workerId,
            @RequestParam @DateTimeFormat(pattern = "yyyy-MM") YearMonth month) {
        return ApiResponse.ok(reportService.earningCalendar(workerId, month).stream().map(EarningCalendarRowResponse::from).toList());
    }

    @Operation(summary = "Salary sheet / register", description = """
            **Permission:** `payroll.view_reports`.

            Per company, that company's days only - one row per worker (ordered by worker code), totaled across \
            that worker's payable credits for this company+month (HELD and FORFEITED left out). Each row has \
            the earnings per (component, `goesTo`), the statutory amounts per (statutory row, `paidBy`), and the \
            totals; every amount is rounded up to the paisa.

            **404** when the company doesn't exist.""")
    @Parameter(name = "companyId", description = "Company id.")
    @Parameter(name = "month", description = "Calendar month, `yyyy-MM`.")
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

            **404** when the company doesn't exist.""")
    @Parameter(name = "companyId", description = "Company id.")
    @Parameter(name = "month", description = "Calendar month, `yyyy-MM`.")
    @GetMapping("/ecr-esic-file")
    @PreAuthorize("@authz.has('payroll.view_reports')")
    public ApiResponse<List<EcrEsicRowResponse>> ecrEsicFile(@RequestParam UUID companyId,
            @RequestParam @DateTimeFormat(pattern = "yyyy-MM") YearMonth month) {
        return ApiResponse.ok(reportService.ecrEsicFile(companyId, month).stream().map(EcrEsicRowResponse::from).toList());
    }
}
