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
 * The four Sec 9.4 outputs, read-only, one calendar month at a time - thin unwrapping of
 * {@link PayrollReportService}'s own View records into API DTOs, same convention as every other admin
 * controller in this module. All four share one permission, `payroll.view_reports`, per its own V58
 * migration label.
 */
@Tag(name = "Payroll - Reports", description = "Pay slip, earning calendar, salary sheet/register, and the "
        + "ECR/ESIC file's structured data (governing spec Sec 9.4) - one calendar month at a time.")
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
            credit under this month - not per company. Bonus and EL appear as their own total lines, plus the \
            full list of underlying credit rows (`lineItems`).""")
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

            Day-wise rows for one worker's one month: company, job type, gross, PF, ESIC, each deduction with \
            its own reason, net. Check-in/check-out are deliberately NOT here - combine with the attendance \
            module's own `GET /admin/attendance/reports/monthly` by date for the full picture (see \
            `EarningCalendarRowView`'s own Javadoc for why this module cannot include them directly).""")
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

            Per company, that company's days only - one row per worker, totaled across that worker's credits \
            for this company+month.""")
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

            The correct DATA every field names (UAN/ESIC number, employee/employer PF and ESIC totals), one \
            row per worker for this company+month - not a literal upload-ready file in the real EPFO/ESIC \
            portal's exact format (that format is not in the governing spec and is not guessed here). A null \
            `uanNumber`/`esicNumber` means that number is missing on file - already surfaced as a \
            `payroll.manage_anomalies` worklist entry by the credit engine itself.""")
    @Parameter(name = "companyId", description = "Company id.")
    @Parameter(name = "month", description = "Calendar month, `yyyy-MM`.")
    @GetMapping("/ecr-esic-file")
    @PreAuthorize("@authz.has('payroll.view_reports')")
    public ApiResponse<List<EcrEsicRowResponse>> ecrEsicFile(@RequestParam UUID companyId,
            @RequestParam @DateTimeFormat(pattern = "yyyy-MM") YearMonth month) {
        return ApiResponse.ok(reportService.ecrEsicFile(companyId, month).stream().map(EcrEsicRowResponse::from).toList());
    }
}
