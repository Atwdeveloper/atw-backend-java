package in.anytimework.atwbackend.payroll.api.admin;

import in.anytimework.atwbackend.payroll.api.admin.dto.PayrollCreditDetailResponse;
import in.anytimework.atwbackend.payroll.api.admin.dto.PayrollCreditResponse;
import in.anytimework.atwbackend.payroll.application.PayrollCreditSearchCriteria;
import in.anytimework.atwbackend.payroll.application.PayrollCreditService;
import in.anytimework.atwbackend.payroll.application.PayrollCreditView;
import in.anytimework.atwbackend.payroll.domain.CreditType;
import in.anytimework.atwbackend.payroll.domain.PayrollCreditStatus;
import in.anytimework.atwbackend.shared.api.ApiResponse;
import in.anytimework.atwbackend.shared.api.ApiVersions;
import in.anytimework.atwbackend.shared.api.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;

/**
 * Read-only admin surface over the raw {@code payroll_credit} rows {@code PayrollCreditService}'s own
 * attendance-driven sweep computes - the per-credit audit trail behind every derived report
 * ({@link AdminPayrollReportController}). No create/update/delete endpoint exists here on purpose: a credit
 * is only ever produced by {@code AdminPayrollSweepController.sweep} (attendance module) or advanced by
 * {@link AdminPayrollMonthCloseController} - this controller only ever reads.
 *
 * <p>Shares its {@code /admin/payroll/credits} path prefix with {@code
 * attendance.api.admin.AdminPayrollSweepController}'s {@code POST .../sweep} (a different module, a
 * different HTTP method, and a literal sub-path - the same no-routing-ambiguity precedent {@code
 * AdminVacancyController}'s {@code type-field-config} sub-path already established, confirmed again here
 * since {@code GET /{id}} and {@code POST /sweep} can never collide regardless).</p>
 */
@Tag(name = "Payroll - Credits", description = "Read-only access to the per-credit payroll engine output "
        + "(governing spec Sec 9.1) - one row per (assignment, calendar day, credit type).")
@RestController
@RequestMapping(ApiVersions.V1 + "/admin/payroll/credits")
public class AdminPayrollCreditController {

    private final PayrollCreditService payrollCreditService;

    public AdminPayrollCreditController(PayrollCreditService payrollCreditService) {
        this.payrollCreditService = payrollCreditService;
    }

    @Operation(summary = "List payroll credits", description = """
            **Permission:** `payroll.view_credits`.

            Paginated, multiselect-filterable, sortable list of computed payroll credits. Default sort is \
            `creditDate,desc`. Allowed `sort` values: `creditDate`, `creditType`, `status`, `netAmount`, `createdAt`.""")
    @GetMapping
    @PreAuthorize("@authz.has('payroll.view_credits')")
    public ApiResponse<PageResponse<PayrollCreditResponse>> list(
            @RequestParam(required = false) UUID companyId,
            @RequestParam(required = false) UUID workerId,
            @RequestParam(required = false) UUID vacancyApplicationId,
            @RequestParam(required = false) Set<CreditType> creditTypes,
            @RequestParam(required = false) Set<PayrollCreditStatus> statuses,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate creditDateFrom,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate creditDateTo,
            @PageableDefault(sort = "creditDate", direction = Sort.Direction.DESC) Pageable pageable) {
        PayrollCreditSearchCriteria criteria = new PayrollCreditSearchCriteria(companyId, workerId, vacancyApplicationId,
                creditTypes, statuses, creditDateFrom, creditDateTo);
        PageResponse<PayrollCreditView> page = payrollCreditService.list(criteria, pageable);
        return ApiResponse.ok(new PageResponse<>(page.content().stream().map(PayrollCreditResponse::from).toList(),
                page.page(), page.size(), page.totalElements(), page.totalPages(), page.first(), page.last()));
    }

    @Operation(summary = "Get a payroll credit by id", description = """
            **Permission:** `payroll.view_credits`.

            Includes the itemized `deductions` breakdown - which worker deduction(s) actually contributed to \
            this credit's own `totalDeductionsApplied`, how much each one contributed, and why (`reason`).""")
    @Parameter(name = "id", description = "Payroll credit id.")
    @GetMapping("/{id}")
    @PreAuthorize("@authz.has('payroll.view_credits')")
    public ApiResponse<PayrollCreditDetailResponse> get(@PathVariable UUID id) {
        return ApiResponse.ok(PayrollCreditDetailResponse.from(payrollCreditService.get(id)));
    }
}
