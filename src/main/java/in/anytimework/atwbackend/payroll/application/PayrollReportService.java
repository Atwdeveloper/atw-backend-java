package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.company.application.lookup.CompanyLookupService;
import in.anytimework.atwbackend.company.application.lookup.CompanySummary;
import in.anytimework.atwbackend.payroll.application.lookup.DeductionAmount;
import in.anytimework.atwbackend.payroll.domain.CreditType;
import in.anytimework.atwbackend.payroll.domain.PayrollCredit;
import in.anytimework.atwbackend.payroll.domain.PayrollCreditRepository;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.worker.application.lookup.WorkerLookupService;
import in.anytimework.atwbackend.worker.application.lookup.WorkerStatutorySummary;
import in.anytimework.atwbackend.worker.application.lookup.WorkerSummary;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.YearMonth;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * The four Sec 9.4 outputs - plain, bounded (one worker's or one company's one calendar month) query
 * reports against {@link PayrollCreditRepository}, never an aggregation/BI system, mirroring {@code
 * attendance.application.AttendanceReportService}'s own "batch-resolve names once per call, never once per
 * row" shape. Reads {@code PayrollCredit} rows regardless of their {@code status} (OPEN, closed, or
 * pending-wallet) - these are historical/current-period reports, not a month-close gate.
 */
@Service
@Transactional(readOnly = true)
public class PayrollReportService {

    private final PayrollCreditRepository payrollCredits;
    private final WorkerLookupService workerLookup;
    private final CompanyLookupService companyLookup;
    private final DeductionBreakdownResolver deductionBreakdown;

    public PayrollReportService(PayrollCreditRepository payrollCredits, WorkerLookupService workerLookup,
                                CompanyLookupService companyLookup, DeductionBreakdownResolver deductionBreakdown) {
        this.payrollCredits = payrollCredits;
        this.workerLookup = workerLookup;
        this.companyLookup = companyLookup;
        this.deductionBreakdown = deductionBreakdown;
    }

    /** Sec 9.4 pay slip - see {@link PayslipView}'s own Javadoc for why this is per WORKER, never per company. */
    public PayslipView payslip(UUID workerId, YearMonth yearMonth) {
        WorkerSummary worker = workerLookup.get(workerId);
        List<PayrollCredit> credits = payrollCredits.findByWorkerIdAndCreditDateBetweenOrderByCreditDateAsc(
                workerId, yearMonth.atDay(1), yearMonth.atEndOfMonth());

        BigDecimal totalGross = ZERO, totalBasic = ZERO, totalHra = ZERO, totalConveyance = ZERO, totalBonus = ZERO, totalEl = ZERO,
                totalEmployeePf = ZERO, totalEmployeeEsic = ZERO, totalEmployerPf = ZERO, totalEmployerEsic = ZERO, totalGratuity = ZERO,
                totalDeductions = ZERO, totalOvertimeGross = ZERO, totalNet = ZERO;
        for (PayrollCredit c : credits) {
            totalGross = totalGross.add(nullToZero(c.getGrossEarning()));
            totalBasic = totalBasic.add(nullToZero(c.getBasic()));
            totalHra = totalHra.add(nullToZero(c.getHra()));
            totalConveyance = totalConveyance.add(nullToZero(c.getConveyance()));
            totalBonus = totalBonus.add(nullToZero(c.getBonus()));
            totalEl = totalEl.add(nullToZero(c.getEl()));
            totalEmployeePf = totalEmployeePf.add(nullToZero(c.getEmployeePf()));
            totalEmployeeEsic = totalEmployeeEsic.add(nullToZero(c.getEmployeeEsic()));
            totalEmployerPf = totalEmployerPf.add(nullToZero(c.getEmployerPfTotal()));
            totalEmployerEsic = totalEmployerEsic.add(nullToZero(c.getEmployerEsic()));
            totalGratuity = totalGratuity.add(nullToZero(c.getGratuity()));
            totalDeductions = totalDeductions.add(nullToZero(c.getTotalDeductionsApplied()));
            totalNet = totalNet.add(nullToZero(c.getNetAmount()));
            if (c.getCreditType() == CreditType.OVERTIME) {
                totalOvertimeGross = totalOvertimeGross.add(nullToZero(c.getGrossEarning()));
            }
        }
        return new PayslipView(workerId, worker.workerCode(), worker.fullName(), yearMonth, roundUpAtMonthEnd(totalGross),
                roundUpAtMonthEnd(totalBasic), roundUpAtMonthEnd(totalHra), roundUpAtMonthEnd(totalConveyance),
                roundUpAtMonthEnd(totalBonus), roundUpAtMonthEnd(totalEl), roundUpAtMonthEnd(totalEmployeePf),
                roundUpAtMonthEnd(totalEmployeeEsic), roundUpAtMonthEnd(totalEmployerPf), roundUpAtMonthEnd(totalEmployerEsic),
                roundUpAtMonthEnd(totalGratuity), roundUpAtMonthEnd(totalDeductions), roundUpAtMonthEnd(totalOvertimeGross),
                roundUpAtMonthEnd(totalNet), credits.stream().map(PayrollReportService::toCreditView).toList());
    }

    /**
     * Sec 9.4 earning calendar - see {@link EarningCalendarRowView}'s own Javadoc for the deliberate in/out
     * omission. {@code deductions} is read from each credit's own stored {@link
     * in.anytimework.atwbackend.payroll.domain.PayrollCreditDeduction} breakdown (one batch query for the
     * whole month, via {@link DeductionBreakdownResolver}) - NEVER re-derived as "what's currently active"
     * for that date, which would silently go empty for a day that consumed a ONE_TIME deduction (see that
     * entity's own Javadoc).
     */
    public List<EarningCalendarRowView> earningCalendar(UUID workerId, YearMonth yearMonth) {
        List<PayrollCredit> credits = payrollCredits.findByWorkerIdAndCreditDateBetweenOrderByCreditDateAsc(
                workerId, yearMonth.atDay(1), yearMonth.atEndOfMonth());
        Map<UUID, String> companyNames = resolveCompanyNames(credits.stream().map(PayrollCredit::getCompanyId).distinct().toList());
        Map<UUID, List<DeductionAmount>> deductionsByCredit = deductionBreakdown.resolveForCredits(
                credits.stream().map(PayrollCredit::getId).toList());
        return credits.stream().map(c -> new EarningCalendarRowView(c.getCreditDate(), c.getCompanyId(),
                companyNames.getOrDefault(c.getCompanyId(), "Unknown company"), c.getCreditType(), c.getGrossEarning(),
                c.getEmployeePf(), c.getEmployeeEsic(),
                deductionsByCredit.getOrDefault(c.getId(), List.of()),
                c.getTotalDeductionsApplied(), c.getNetAmount())).toList();
    }

    /** Sec 9.4 salary sheet/register - per worker, this ONE company's credits only. */
    public List<SalarySheetRowView> salarySheet(UUID companyId, YearMonth yearMonth) {
        if (!companyLookup.exists(companyId)) {
            throw new ResourceNotFoundException("Company not found");
        }
        List<PayrollCredit> credits = payrollCredits.findByCompanyIdAndCreditDateBetweenOrderByCreditDateAsc(
                companyId, yearMonth.atDay(1), yearMonth.atEndOfMonth());
        Map<UUID, List<PayrollCredit>> byWorker = new HashMap<>();
        for (PayrollCredit c : credits) {
            byWorker.computeIfAbsent(c.getWorkerId(), k -> new java.util.ArrayList<>()).add(c);
        }
        Map<UUID, WorkerSummary> workers = resolveWorkers(byWorker.keySet());
        return byWorker.entrySet().stream().map(entry -> {
            UUID workerId = entry.getKey();
            List<PayrollCredit> rows = entry.getValue();
            WorkerSummary worker = workers.get(workerId);
            BigDecimal gross = ZERO, employeePf = ZERO, employeeEsic = ZERO, employerPf = ZERO, employerEsic = ZERO,
                    gratuity = ZERO, deductions = ZERO, net = ZERO;
            for (PayrollCredit c : rows) {
                gross = gross.add(nullToZero(c.getGrossEarning()));
                employeePf = employeePf.add(nullToZero(c.getEmployeePf()));
                employeeEsic = employeeEsic.add(nullToZero(c.getEmployeeEsic()));
                employerPf = employerPf.add(nullToZero(c.getEmployerPfTotal()));
                employerEsic = employerEsic.add(nullToZero(c.getEmployerEsic()));
                gratuity = gratuity.add(nullToZero(c.getGratuity()));
                deductions = deductions.add(nullToZero(c.getTotalDeductionsApplied()));
                net = net.add(nullToZero(c.getNetAmount()));
            }
            String code = worker != null ? worker.workerCode() : "Unknown";
            String name = worker != null ? worker.fullName() : "Unknown worker";
            return new SalarySheetRowView(workerId, code, name, rows.size(), roundUpAtMonthEnd(gross), roundUpAtMonthEnd(employeePf),
                    roundUpAtMonthEnd(employeeEsic), roundUpAtMonthEnd(employerPf), roundUpAtMonthEnd(employerEsic),
                    roundUpAtMonthEnd(gratuity), roundUpAtMonthEnd(deductions), roundUpAtMonthEnd(net));
        }).sorted((a, b) -> a.workerCode().compareTo(b.workerCode())).toList();
    }

    /** Sec 9.4 ECR/ESIC file - structured data only, see {@link EcrEsicRowView}'s own Javadoc on the deliberately-not-built real file format. */
    public List<EcrEsicRowView> ecrEsicFile(UUID companyId, YearMonth yearMonth) {
        if (!companyLookup.exists(companyId)) {
            throw new ResourceNotFoundException("Company not found");
        }
        List<PayrollCredit> credits = payrollCredits.findByCompanyIdAndCreditDateBetweenOrderByCreditDateAsc(
                companyId, yearMonth.atDay(1), yearMonth.atEndOfMonth());
        Map<UUID, List<PayrollCredit>> byWorker = new HashMap<>();
        for (PayrollCredit c : credits) {
            byWorker.computeIfAbsent(c.getWorkerId(), k -> new java.util.ArrayList<>()).add(c);
        }
        Map<UUID, WorkerSummary> workers = resolveWorkers(byWorker.keySet());
        return byWorker.entrySet().stream().map(entry -> {
            UUID workerId = entry.getKey();
            List<PayrollCredit> rows = entry.getValue();
            WorkerSummary worker = workers.get(workerId);
            Optional<WorkerStatutorySummary> statutory = workerLookup.statutoryDetail(workerId);
            BigDecimal employeePf = ZERO, employerPf = ZERO, employeeEsic = ZERO, employerEsic = ZERO;
            for (PayrollCredit c : rows) {
                employeePf = employeePf.add(nullToZero(c.getEmployeePf()));
                employerPf = employerPf.add(nullToZero(c.getEmployerPfTotal()));
                employeeEsic = employeeEsic.add(nullToZero(c.getEmployeeEsic()));
                employerEsic = employerEsic.add(nullToZero(c.getEmployerEsic()));
            }
            String code = worker != null ? worker.workerCode() : "Unknown";
            String name = worker != null ? worker.fullName() : "Unknown worker";
            return new EcrEsicRowView(workerId, code, name, statutory.map(WorkerStatutorySummary::uanNumber).orElse(null),
                    statutory.map(WorkerStatutorySummary::esicNumber).orElse(null), roundUpAtMonthEnd(employeePf),
                    roundUpAtMonthEnd(employerPf), roundUpAtMonthEnd(employeeEsic), roundUpAtMonthEnd(employerEsic));
        }).sorted((a, b) -> a.workerCode().compareTo(b.workerCode())).toList();
    }

    /**
     * One {@link WorkerLookupService#getAll} call, never one lookup per id - deliberately NOT a loop
     * calling {@link WorkerLookupService#get} per id inside a try/catch: {@code get}'s
     * {@code ResourceNotFoundException}, thrown from {@code WorkerLookupServiceImpl}'s own
     * {@code @Transactional} boundary, marks THIS method's ambient read transaction rollback-only the
     * instant it propagates out of that bean, poisoning the whole report even though the exception
     * looked fully handled here (same failure {@code VacancyApplicationService.resolveWorkers} hit from
     * the identical pattern). {@code getAll} simply omits an id that doesn't resolve, so a worker later
     * soft-deleted still can't fail the whole report, without ever throwing in the first place.
     */
    private Map<UUID, WorkerSummary> resolveWorkers(java.util.Collection<UUID> workerIds) {
        return workerLookup.getAll(workerIds);
    }

    /** Same batch, non-throwing approach as {@link #resolveWorkers} and for the identical reason, via {@link CompanyLookupService#getExisting}. */
    private Map<UUID, String> resolveCompanyNames(List<UUID> companyIds) {
        List<UUID> distinctIds = companyIds.stream().distinct().toList();
        Map<UUID, CompanySummary> existing = companyLookup.getExisting(distinctIds);
        Map<UUID, String> result = new HashMap<>();
        for (UUID companyId : distinctIds) {
            CompanySummary company = existing.get(companyId);
            result.put(companyId, company != null ? company.name() : "Unknown company");
        }
        return result;
    }

    private static final BigDecimal ZERO = BigDecimal.ZERO;

    private static BigDecimal nullToZero(BigDecimal value) {
        return value != null ? value : ZERO;
    }

    /**
     * Sec 9.1's own closing rule, finally applied: "Daily figures are kept to the paisa and rounded once at
     * month end, per worker, upward." Every per-credit figure stays at full 6dp precision right up until a
     * month-end OUTPUT is generated (see {@link PayrollCredit}/{@link PayrollSplitCalculator}'s own Javadoc
     * on why rounding is deliberately deferred that far) - this is that one rounding step, applied HERE, once,
     * to each worker-level monthly total {@link #payslip}/{@link #salarySheet}/{@link #ecrEsicFile} return.
     * {@link RoundingMode#CEILING}, not {@code HALF_UP}: "upward" means toward the worker's benefit even for
     * the rare negative-net case ({@link in.anytimework.atwbackend.payroll.domain.PayrollAnomalyType#NEGATIVE_NET}) -
     * CEILING rounds e.g. -10.004 to -10.00 (less negative, i.e. still "upward"), exactly mirroring the
     * ordinary positive case where e.g. 10.001 rounds up to 10.01.
     *
     * <p>Deliberately NOT applied to a payslip's own {@code lineItems} (each is one day's own credit, not a
     * month-end aggregate - full precision there is correct, same reasoning {@link PayrollCredit}'s Javadoc
     * already gives) nor to {@link #earningCalendar}'s day-wise rows (same reasoning - a single day is never
     * "month end"). Each total below is rounded INDEPENDENTLY, so they will not always cross-foot to the
     * exact paisa against each other afterward (e.g. gross-minus-deductions-minus-PF-minus-ESIC can differ
     * from the separately-rounded net by a paisa or two) - standard, accepted practice in real payroll
     * systems, not reconciled further this phase.</p>
     */
    private static BigDecimal roundUpAtMonthEnd(BigDecimal value) {
        return nullToZero(value).setScale(2, RoundingMode.CEILING);
    }

    private static PayrollCreditView toCreditView(PayrollCredit c) {
        return new PayrollCreditView(c.getId(), c.getVacancyApplicationId(), c.getWorkerId(), c.getCompanyId(), c.getAttendanceId(),
                c.getCreditDate(), c.getCreditType(), c.getGrossEarning(), c.getBasic(), c.getHra(), c.getConveyance(), c.getBonus(),
                c.getEl(), c.getEmployeePf(), c.getEmployeeEsic(), c.getEmployerPfTotal(), c.getEmployerEsic(), c.getGratuity(),
                c.getTotalDeductionsApplied(), c.getNetAmount(), c.getOvertimeMinutes(), c.getStatus(), c.getPayrollMonthCloseId(),
                c.getCreatedAt());
    }
}
