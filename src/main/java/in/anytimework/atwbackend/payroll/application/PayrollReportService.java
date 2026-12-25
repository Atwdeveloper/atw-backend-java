package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.company.application.lookup.CompanyLookupService;
import in.anytimework.atwbackend.company.application.lookup.CompanySummary;
import in.anytimework.atwbackend.payroll.application.lookup.DeductionAmount;
import in.anytimework.atwbackend.payroll.credit.application.DeductionBreakdownResolver;
import in.anytimework.atwbackend.payroll.credit.application.PayrollCreditView;
import in.anytimework.atwbackend.payroll.credit.domain.CreditType;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCorrection;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCorrectionRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCredit;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditEarning;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditEarningRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditEarningRepository.WorkerComponentTotal;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditRepository.CreditTypeOf;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditRepository.WorkerDays;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditRepository.WorkerTotals;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatus;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatutory;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatutoryRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatutoryRepository.WorkerRateTotal;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatutoryRepository.WorkerReportFieldTotal;
import in.anytimework.atwbackend.payroll.engine.PayDestination;
import in.anytimework.atwbackend.payroll.paystructure.application.PayComponentNameReader;
import in.anytimework.atwbackend.payroll.paystructure.application.PayComponentNameReader.ComponentName;
import in.anytimework.atwbackend.payroll.paystructure.domain.PaySection;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryRateReader;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryRateReader.RateDetail;
import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.worker.application.lookup.WorkerLookupService;
import in.anytimework.atwbackend.worker.application.lookup.WorkerStatutorySummary;
import in.anytimework.atwbackend.worker.application.lookup.WorkerSummary;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The four spec §9.4 outputs, built from the credit lines (design §6, §20.4): the pay slip and the earning calendar
 * (one worker's month) and the salary sheet and the ECR / ESIC file data (one company's month). Bounded reads, never a
 * BI system: every lookup is batched (one query per table, never one per row or per worker), and the two company
 * reports are summed by the database.
 *
 * <p><b>Which credits count</b> (plan §18 AI-18, AR-1): the pay slip, salary sheet and ECR read only payable credits
 * ({@link #PAYABLE}): PENDING (Salary pay waiting for its month's release or the worker's exit) and RELEASED. A HELD
 * credit (an unpaid trial not decided yet) and a FORFEITED one are left out. The pay slip and the salary sheet also
 * split the net into what is still Pending and what is Released. The earning calendar lists every credit with its
 * status.</p>
 *
 * <p><b>Which month</b> (plan §18 AJ-17, AL-9): the pay slip, salary sheet and ECR read a month's credits by their
 * payroll month ({@code payroll_credit.payroll_month}, the month each credit is paid in), so they show the days worked
 * in the month plus any day of an earlier month credited, or released from HELD, after that month was fully closed;
 * a fully closed month's outputs never change. The earning calendar stays by work date (it is day-wise and read next
 * to the attendance register by date) and shows each credit's payroll month.</p>
 *
 * <p><b>Rounding</b> (spec §9.1 "daily figures are kept to the paisa and rounded once at month end, per worker,
 * upward"): every month figure is rounded up to 2 decimals ({@link #roundUpAtMonthEnd}); day figures (the calendar rows,
 * the pay slip's line items and its Corrections block) keep their 6 decimals.</p>
 *
 * <p><b>Corrections</b> (plan §18 AS-23, step 2a-2): a correction credit is a credit of the month it is paid in, with
 * signed amounts, so every money figure includes it. On top of that, the pay slip lists the month's corrections in
 * their own block with the amount "to recover" (AS-10, AS-65), the earning calendar marks a correction row, and the
 * salary sheet counts a date as a day only while its day pay, plus its corrections paid in the same month, is above
 * zero (AS-64). The ECR / ESIC file needs no special case: a correction's statutory lines carry the base and amount
 * differences, so they count in the month the correction is paid.</p>
 *
 * <p>Permissions are checked by the controller ({@code payroll.view_reports}).</p>
 */
@Service
@Transactional(readOnly = true)
public class PayrollReportService {

    /**
     * The credits a worker is paid for: PENDING (earned, waiting for its release) and RELEASED; never HELD (unpaid
     * trial not decided) or FORFEITED.
     */
    static final List<PayrollCreditStatus> PAYABLE = List.of(PayrollCreditStatus.PENDING,
            PayrollCreditStatus.RELEASED);

    /** The statutory categories the ECR / ESIC file covers, in file order (design §20.4). */
    static final List<String> ECR_CATEGORY_CODES = List.of("EPF", "ESIC");

    private static final BigDecimal ZERO = BigDecimal.ZERO;
    private static final String UNKNOWN_CODE = "Unknown";
    private static final String UNKNOWN_WORKER = "Unknown worker";
    private static final String UNKNOWN_COMPANY = "Unknown company";

    /** Statutory rows on a report: by category, then by name. */
    private static final Comparator<StatutoryAmountView> STATUTORY_AMOUNT_ORDER = Comparator
            .comparing(StatutoryAmountView::categoryCode, Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(StatutoryAmountView::name, Comparator.nullsLast(Comparator.naturalOrder()));

    private final PayrollCreditRepository payrollCredits;
    private final PayrollCreditEarningRepository earningLines;
    private final PayrollCreditStatutoryRepository statutoryLines;
    private final PayComponentNameReader componentNames;
    private final StatutoryRateReader statutoryRates;
    private final DeductionBreakdownResolver deductionBreakdown;
    private final WorkerLookupService workerLookup;
    private final CompanyLookupService companyLookup;
    private final PayrollCorrectionRepository corrections;

    public PayrollReportService(PayrollCreditRepository payrollCredits, PayrollCreditEarningRepository earningLines,
                                PayrollCreditStatutoryRepository statutoryLines, PayComponentNameReader componentNames,
                                StatutoryRateReader statutoryRates, DeductionBreakdownResolver deductionBreakdown,
                                WorkerLookupService workerLookup, CompanyLookupService companyLookup,
                                PayrollCorrectionRepository corrections) {
        this.payrollCredits = payrollCredits;
        this.earningLines = earningLines;
        this.statutoryLines = statutoryLines;
        this.componentNames = componentNames;
        this.statutoryRates = statutoryRates;
        this.deductionBreakdown = deductionBreakdown;
        this.workerLookup = workerLookup;
        this.companyLookup = companyLookup;
        this.corrections = corrections;
    }

    // =================================================================================================================
    // Pay slip
    // =================================================================================================================

    /**
     * Spec §9.4 pay slip: one worker's payroll month across every company, from the payable credits paid in it (see
     * {@link PayslipView}). Queries: the worker, the credits, then (only when there are credits) one each for the
     * earning lines, the component names, the statutory lines, the rate rows, and the deduction lines; and only when
     * the month has corrections, one for their headers and at most one for the types of the credits they correct.
     *
     * @throws ResourceNotFoundException when the worker doesn't exist
     */
    public PayslipView payslip(UUID workerId, YearMonth yearMonth) {
        WorkerSummary worker = workerLookup.get(workerId);
        List<PayrollCredit> credits = payrollCredits.findByWorkerIdAndPayrollMonthAndStatusInOrderByCreditDateAsc(
                workerId, yearMonth.atDay(1), PAYABLE);
        List<UUID> creditIds = credits.stream().map(PayrollCredit::getId).toList();

        BigDecimal gross = ZERO;
        BigDecimal workerStatutory = ZERO;
        BigDecimal companyStatutory = ZERO;
        BigDecimal deductions = ZERO;
        BigDecimal toFunds = ZERO;
        BigDecimal net = ZERO;
        BigDecimal pendingNet = ZERO;
        BigDecimal releasedNet = ZERO;
        // The net of the RELEASED corrections below zero (AS-10): already inside releasedNet, shown on its own.
        BigDecimal recoverableNet = ZERO;
        for (PayrollCredit c : credits) {
            gross = gross.add(c.getGrossAmount());
            workerStatutory = workerStatutory.add(c.getWorkerStatutoryTotal());
            companyStatutory = companyStatutory.add(c.getCompanyStatutoryTotal());
            deductions = deductions.add(c.getTotalDeductionsApplied());
            toFunds = toFunds.add(c.getFundTotal());
            net = net.add(c.getNetAmount());
            if (c.getStatus() == PayrollCreditStatus.PENDING) {
                pendingNet = pendingNet.add(c.getNetAmount());
            } else {
                releasedNet = releasedNet.add(c.getNetAmount());
            }
            if (PayrollCreditView.isToRecover(c)) {
                recoverableNet = recoverableNet.add(c.getNetAmount());
            }
        }

        List<EarningAmountView> earnings = List.of();
        List<StatutoryAmountView> workerRows = List.of();
        List<StatutoryAmountView> companyRows = List.of();
        List<PayslipView.Deduction> deductionRows = List.of();
        List<PayslipView.Correction> correctionRows = List.of();
        if (!creditIds.isEmpty()) {
            earnings = payslipEarnings(credits, creditIds);
            Map<StatutoryKey, StatutoryTotal> statutory = payslipStatutory(credits, creditIds);
            workerRows = statutoryAmounts(statutory, PaidBy.WORKER);
            companyRows = statutoryAmounts(statutory, PaidBy.COMPANY);
            deductionRows = deductionBreakdown.totalsForCredits(creditIds).stream()
                    .map(d -> new PayslipView.Deduction(d.deductionId(), d.deductionTypeId(), d.payslipName(),
                            d.reason(), roundUpAtMonthEnd(d.amount())))
                    .toList();
            correctionRows = payslipCorrections(credits);
        }
        // "To recover" is rounded like the negative net it is (toward zero, spec §9.1), then shown as a positive amount.
        return new PayslipView(workerId, worker.workerCode(), worker.fullName(), yearMonth, earnings, workerRows,
                companyRows, deductionRows, roundUpAtMonthEnd(gross), roundUpAtMonthEnd(workerStatutory),
                roundUpAtMonthEnd(companyStatutory), roundUpAtMonthEnd(deductions), roundUpAtMonthEnd(toFunds),
                roundUpAtMonthEnd(net), roundUpAtMonthEnd(pendingNet), roundUpAtMonthEnd(releasedNet),
                roundUpAtMonthEnd(recoverableNet).negate(), correctionRows,
                credits.stream().map(PayrollCreditView::from).toList());
    }

    /**
     * The pay slip's Corrections block (plan §18 AS-23): one entry per correction credit of the month, by work date,
     * then when it was posted, unrounded. Each names the type of the credit it corrects: from the month's own credits
     * when that credit is paid in this month too, else from one batched query. The reason and what changed come from
     * the correction headers, in one query. A month with no correction runs no query here.
     */
    private List<PayslipView.Correction> payslipCorrections(List<PayrollCredit> credits) {
        List<PayrollCredit> fixes = credits.stream()
                .filter(PayrollCredit::isCorrection)
                .sorted(Comparator.comparing(PayrollCredit::getCreditDate)
                        .thenComparing(PayrollCredit::getCreatedAt, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(PayrollCredit::getId))
                .toList();
        if (fixes.isEmpty()) {
            return List.of();
        }
        Map<UUID, CreditType> typeById = new HashMap<>();
        for (PayrollCredit c : credits) {
            typeById.put(c.getId(), c.getCreditType());
        }
        List<UUID> otherMonths = fixes.stream()
                .map(PayrollCredit::getCorrectsCreditId)
                .filter(id -> id != null && !typeById.containsKey(id))
                .distinct()
                .toList();
        if (!otherMonths.isEmpty()) {
            for (CreditTypeOf row : payrollCredits.findCreditTypesOf(otherMonths)) {
                typeById.put(row.getId(), row.getCreditType());
            }
        }
        Map<UUID, PayrollCorrection> headers = new HashMap<>();
        for (PayrollCorrection header : corrections.findAllById(fixes.stream()
                .map(PayrollCredit::getPayrollCorrectionId)
                .filter(id -> id != null)
                .distinct()
                .toList())) {
            headers.put(header.getId(), header);
        }
        return fixes.stream().map(c -> {
            PayrollCorrection header = headers.get(c.getPayrollCorrectionId());
            return new PayslipView.Correction(c.getId(), c.getPayrollCorrectionId(), c.getCreditDate(),
                    c.getCorrectsCreditId() == null ? null : typeById.get(c.getCorrectsCreditId()),
                    header == null ? null : header.getChangeSummary(), header == null ? null : header.getReason(),
                    c.getGrossAmount(), c.getWorkerStatutoryTotal(), c.getNetAmount(), c.getStatus(),
                    PayrollCreditView.isToRecover(c));
        }).toList();
    }

    /** The month's earning lines summed per (component, destination), labelled with the newest version's payslip name. */
    private List<EarningAmountView> payslipEarnings(List<PayrollCredit> credits, List<UUID> creditIds) {
        PayComponentNameReader.Names names = componentNames.read(credits.stream()
                .map(PayrollCredit::getPayStructureVersionId).distinct().toList());
        Map<EarningKey, EarningTotal> totals = new LinkedHashMap<>();
        for (PayrollCreditEarning line : earningLines.findByPayrollCreditIdIn(creditIds)) {
            totals.merge(new EarningKey(line.getPayComponentId(), line.getGoesTo()),
                    new EarningTotal(line.getSection(), line.getAmount()), EarningTotal::plus);
        }
        return earningAmounts(totals, names, ComponentName::payslipLabel);
    }

    /**
     * The month's statutory lines summed per (statutory row, payer). Each row is named by the rate row of its latest
     * credit (a month that crosses a law change shows the newer name).
     */
    private Map<StatutoryKey, StatutoryTotal> payslipStatutory(List<PayrollCredit> credits, List<UUID> creditIds) {
        Map<UUID, LocalDate> dateByCredit = credits.stream()
                .collect(Collectors.toMap(PayrollCredit::getId, PayrollCredit::getCreditDate));
        List<PayrollCreditStatutory> lines = statutoryLines.findByPayrollCreditIdIn(creditIds);
        Map<UUID, RateDetail> rates = statutoryRates.details(lines.stream()
                .map(PayrollCreditStatutory::getStatutoryComponentRateId).distinct().toList());
        Map<StatutoryKey, StatutoryTotal> totals = new LinkedHashMap<>();
        for (PayrollCreditStatutory line : lines) {
            totals.merge(new StatutoryKey(line.getStatutoryComponentId(), line.getPaidBy()),
                    new StatutoryTotal(rates.get(line.getStatutoryComponentRateId()),
                            dateByCredit.get(line.getPayrollCreditId()), line.getAmount()),
                    StatutoryTotal::plus);
        }
        return totals;
    }

    private static List<StatutoryAmountView> statutoryAmounts(Map<StatutoryKey, StatutoryTotal> totals, PaidBy paidBy) {
        return totals.entrySet().stream()
                .filter(e -> e.getKey().paidBy() == paidBy)
                .map(e -> new StatutoryAmountView(e.getKey().statutoryComponentId(), e.getValue().categoryCode(),
                        e.getValue().name(), roundUpAtMonthEnd(e.getValue().amount())))
                .sorted(STATUTORY_AMOUNT_ORDER)
                .toList();
    }

    // =================================================================================================================
    // Earning calendar
    // =================================================================================================================

    /**
     * Spec §9.4 earning calendar: one row per credit for a day worked in the worker's month (by work date, whatever
     * month it is paid in), any status (see {@link EarningCalendarRowView}), by date and then credit type (a
     * correction, the last type, after the day's own credits; several corrections of one day by when they were posted).
     * A correction row is marked and points at the credit it corrects (plan §18 AS-23). The deductions are the ones
     * saved with each credit ({@link DeductionBreakdownResolver}), never worked out again. Queries: the credits, then
     * one each for the company names, the deduction lines (3), the worker's statutory lines and their rate rows (3).
     */
    public List<EarningCalendarRowView> earningCalendar(UUID workerId, YearMonth yearMonth) {
        List<PayrollCredit> credits = new ArrayList<>(payrollCredits.findByWorkerIdAndCreditDateBetweenOrderByCreditDateAsc(
                workerId, yearMonth.atDay(1), yearMonth.atEndOfMonth()));
        if (credits.isEmpty()) {
            return List.of();
        }
        credits.sort(Comparator.comparing(PayrollCredit::getCreditDate).thenComparing(PayrollCredit::getCreditType)
                .thenComparing(PayrollCredit::getCreatedAt, Comparator.nullsLast(Comparator.naturalOrder())));
        List<UUID> creditIds = credits.stream().map(PayrollCredit::getId).toList();
        Map<UUID, String> companyNames = resolveCompanyNames(credits.stream().map(PayrollCredit::getCompanyId).toList());
        Map<UUID, List<DeductionAmount>> deductionsByCredit = deductionBreakdown.resolveForCredits(creditIds);
        Map<UUID, List<StatutoryAmountView>> workerStatutoryByCredit = workerStatutoryByCredit(creditIds);
        return credits.stream().map(c -> new EarningCalendarRowView(c.getId(), c.getCreditDate(),
                c.getPayrollYearMonth(), c.getCompanyId(), companyNames.getOrDefault(c.getCompanyId(), UNKNOWN_COMPANY),
                c.getCreditType(), c.isCorrection(), c.getCorrectsCreditId(), c.isTrial(), c.getStatus(),
                c.getGrossAmount(), workerStatutoryByCredit.getOrDefault(c.getId(), List.of()),
                c.getWorkerStatutoryTotal(), c.getFundTotal(), deductionsByCredit.getOrDefault(c.getId(), List.of()),
                c.getTotalDeductionsApplied(), c.getNetAmount())).toList();
    }

    /** The worker's own statutory lines of each credit (one query for the whole month), unrounded. */
    private Map<UUID, List<StatutoryAmountView>> workerStatutoryByCredit(List<UUID> creditIds) {
        List<PayrollCreditStatutory> lines = statutoryLines.findByPayrollCreditIdInAndPaidBy(creditIds, PaidBy.WORKER);
        if (lines.isEmpty()) {
            return Map.of();
        }
        Map<UUID, RateDetail> rates = statutoryRates.details(lines.stream()
                .map(PayrollCreditStatutory::getStatutoryComponentRateId).distinct().toList());
        Map<UUID, List<StatutoryAmountView>> byCredit = new HashMap<>();
        for (PayrollCreditStatutory line : lines) {
            RateDetail rate = rates.get(line.getStatutoryComponentRateId());
            byCredit.computeIfAbsent(line.getPayrollCreditId(), k -> new ArrayList<>())
                    .add(new StatutoryAmountView(line.getStatutoryComponentId(), rate == null ? null : rate.categoryCode(),
                            rate == null ? null : rate.name(), line.getAmount()));
        }
        byCredit.values().forEach(list -> list.sort(STATUTORY_AMOUNT_ORDER));
        return byCredit;
    }

    // =================================================================================================================
    // Salary sheet
    // =================================================================================================================

    /**
     * Spec §9.4 salary sheet / register: one row per worker over this company's payable credits paid in the month (its
     * payroll month), ordered by worker code. Summed by the database with four aggregate queries (per worker; the days
     * per worker; per worker, component and destination; per worker, statutory row, rate row and payer), whatever the
     * number of credits; then one query each for the versions used, their component names, the rate rows (3) and the
     * workers.
     *
     * <p>The days ({@code creditDaysCount}) follow plan §18 AS-64 ({@link PayrollCreditRepository#countSalarySheetDays}):
     * a date counts only while its {@code DAY} or {@code SALARY_DAY} credit paid this month, plus its corrections paid
     * this month, nets above zero in gross. A worker whose month has money but no such date shows 0 days.</p>
     *
     * @throws ResourceNotFoundException when the company doesn't exist
     */
    public List<SalarySheetRowView> salarySheet(UUID companyId, YearMonth yearMonth) {
        requireCompany(companyId);
        LocalDate payrollMonth = yearMonth.atDay(1);
        List<WorkerTotals> totals = payrollCredits.sumByWorker(companyId, payrollMonth, PAYABLE);
        if (totals.isEmpty()) {
            return List.of();
        }
        Map<UUID, Long> daysByWorker = new HashMap<>();
        for (WorkerDays d : payrollCredits.countSalarySheetDays(companyId, payrollMonth)) {
            daysByWorker.put(d.getWorkerId(), d.getCreditDays());
        }

        Map<UUID, Map<EarningKey, EarningTotal>> earningsByWorker = new HashMap<>();
        for (WorkerComponentTotal t : earningLines.sumByWorkerAndComponent(companyId, payrollMonth, PAYABLE)) {
            earningsByWorker.computeIfAbsent(t.getWorkerId(), k -> new LinkedHashMap<>())
                    .merge(new EarningKey(t.getPayComponentId(), t.getGoesTo()),
                            new EarningTotal(t.getSection(), t.getAmount()), EarningTotal::plus);
        }
        PayComponentNameReader.Names names = componentNames.read(
                payrollCredits.findPayStructureVersionIds(companyId, payrollMonth, PAYABLE));

        List<WorkerRateTotal> rateTotals = statutoryLines.sumByWorkerAndRate(companyId, payrollMonth, PAYABLE);
        Map<UUID, RateDetail> rates = statutoryRates.details(rateTotals.stream()
                .map(WorkerRateTotal::getStatutoryComponentRateId).distinct().toList());
        Map<UUID, Map<StatutoryKey, StatutoryTotal>> statutoryByWorker = new HashMap<>();
        for (WorkerRateTotal t : rateTotals) {
            statutoryByWorker.computeIfAbsent(t.getWorkerId(), k -> new LinkedHashMap<>())
                    .merge(new StatutoryKey(t.getStatutoryComponentId(), t.getPaidBy()),
                            new StatutoryTotal(rates.get(t.getStatutoryComponentRateId()), t.getLastCreditDate(),
                                    t.getAmount()),
                            StatutoryTotal::plus);
        }

        Map<UUID, WorkerSummary> workers = workerLookup.getAll(totals.stream().map(WorkerTotals::getWorkerId).toList());
        return totals.stream()
                .map(t -> salarySheetRow(t, daysByWorker.get(t.getWorkerId()), workers.get(t.getWorkerId()),
                        earningsByWorker.getOrDefault(t.getWorkerId(), Map.of()),
                        statutoryByWorker.getOrDefault(t.getWorkerId(), Map.of()), names))
                .sorted(Comparator.comparing(SalarySheetRowView::workerCode,
                        Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();
    }

    /** One worker's sheet row; {@code days} is the worker's AS-64 day count, {@code null} when no date counted. */
    private static SalarySheetRowView salarySheetRow(WorkerTotals t, Long days, WorkerSummary worker,
                                                     Map<EarningKey, EarningTotal> earnings,
                                                     Map<StatutoryKey, StatutoryTotal> statutory,
                                                     PayComponentNameReader.Names names) {
        List<SalarySheetRowView.Statutory> statutoryRows = statutory.entrySet().stream()
                .map(e -> new SalarySheetRowView.Statutory(e.getKey().statutoryComponentId(),
                        e.getValue().categoryCode(), e.getValue().name(), e.getKey().paidBy(),
                        roundUpAtMonthEnd(e.getValue().amount())))
                .sorted(Comparator.comparing(SalarySheetRowView.Statutory::categoryCode,
                                Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(s -> s.paidBy() == PaidBy.WORKER ? 0 : 1)
                        .thenComparing(SalarySheetRowView.Statutory::name,
                                Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();
        return new SalarySheetRowView(t.getWorkerId(), worker != null ? worker.workerCode() : UNKNOWN_CODE,
                worker != null ? worker.fullName() : UNKNOWN_WORKER,
                days == null ? 0 : days.intValue(), roundUpAtMonthEnd(t.getGross()),
                earningAmounts(earnings, names, ComponentName::name), roundUpAtMonthEnd(t.getFundTotal()),
                roundUpAtMonthEnd(t.getWorkerStatutory()), roundUpAtMonthEnd(t.getCompanyStatutory()), statutoryRows,
                roundUpAtMonthEnd(t.getDeductions()), roundUpAtMonthEnd(t.getNet()),
                roundUpAtMonthEnd(t.getPendingNet()), roundUpAtMonthEnd(t.getReleasedNet()));
    }

    // =================================================================================================================
    // ECR / ESIC file
    // =================================================================================================================

    /**
     * Spec §9.4 ECR / ESIC file data: one row per worker with EPF or ESIC lines on this company's payable credits paid
     * in the month (its payroll month), each report field summed by the database (wages = the lines' bases, amount =
     * their amounts), ordered by worker code. UAN and ESIC numbers come from one batched worker lookup (see
     * {@link EcrEsicRowView}).
     *
     * @throws ResourceNotFoundException when the company doesn't exist
     */
    public List<EcrEsicRowView> ecrEsicFile(UUID companyId, YearMonth yearMonth) {
        requireCompany(companyId);
        List<WorkerReportFieldTotal> sums = new ArrayList<>(statutoryLines.sumByWorkerAndReportField(companyId,
                yearMonth.atDay(1), PAYABLE, ECR_CATEGORY_CODES));
        if (sums.isEmpty()) {
            return List.of();
        }
        sums.sort(Comparator.comparingInt((WorkerReportFieldTotal t) -> ECR_CATEGORY_CODES.indexOf(t.getCategoryCode()))
                .thenComparingInt(t -> t.getPaidBy() == PaidBy.WORKER ? 0 : 1)
                .thenComparing(WorkerReportFieldTotal::getReportField, Comparator.nullsLast(Comparator.naturalOrder())));
        Map<UUID, List<EcrEsicRowView.Field>> fieldsByWorker = new LinkedHashMap<>();
        for (WorkerReportFieldTotal t : sums) {
            fieldsByWorker.computeIfAbsent(t.getWorkerId(), k -> new ArrayList<>())
                    .add(new EcrEsicRowView.Field(t.getReportField(), t.getCategoryCode(), t.getPaidBy(),
                            roundUpAtMonthEnd(t.getWages()), roundUpAtMonthEnd(t.getAmount())));
        }
        List<UUID> workerIds = List.copyOf(fieldsByWorker.keySet());
        Map<UUID, WorkerSummary> workers = workerLookup.getAll(workerIds);
        Map<UUID, WorkerStatutorySummary> numbers = workerLookup.statutoryDetails(workerIds);
        return fieldsByWorker.entrySet().stream()
                .map(e -> {
                    WorkerSummary worker = workers.get(e.getKey());
                    WorkerStatutorySummary statutory = numbers.get(e.getKey());
                    return new EcrEsicRowView(e.getKey(), worker != null ? worker.workerCode() : UNKNOWN_CODE,
                            worker != null ? worker.fullName() : UNKNOWN_WORKER,
                            statutory != null ? statutory.uanNumber() : null,
                            statutory != null ? statutory.esicNumber() : null, List.copyOf(e.getValue()));
                })
                .sorted(Comparator.comparing(EcrEsicRowView::workerCode, Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();
    }

    // =================================================================================================================
    // Shared helpers
    // =================================================================================================================

    /**
     * Earning totals as report entries: by section, then the component's place on the newest version, then wallet
     * before fund; each named (with {@code label}) and given its kind from the newest version used, and rounded up.
     */
    private static List<EarningAmountView> earningAmounts(Map<EarningKey, EarningTotal> totals,
                                                          PayComponentNameReader.Names names,
                                                          Function<ComponentName, String> label) {
        return totals.entrySet().stream()
                .sorted(Comparator.comparingInt((Map.Entry<EarningKey, EarningTotal> e) -> e.getValue().section().ordinal())
                        .thenComparingInt(e -> names.newest(e.getKey().payComponentId())
                                .map(ComponentName::displayOrder).orElse(Integer.MAX_VALUE))
                        .thenComparingInt(e -> e.getKey().goesTo().ordinal())
                        .thenComparing(e -> String.valueOf(e.getKey().payComponentId())))
                .map(e -> {
                    Optional<ComponentName> name = names.newest(e.getKey().payComponentId());
                    return new EarningAmountView(e.getKey().payComponentId(), name.map(label).orElse(null),
                            name.map(ComponentName::kind).orElse(null), e.getValue().section(), e.getKey().goesTo(),
                            roundUpAtMonthEnd(e.getValue().amount()));
                })
                .toList();
    }

    private void requireCompany(UUID companyId) {
        if (!companyLookup.exists(companyId)) {
            throw new ResourceNotFoundException("Company not found");
        }
    }

    /**
     * Company names in one batch. {@link CompanyLookupService#getExisting} leaves out an id it can't find instead of
     * throwing: a lookup that throws inside this read-only transaction would mark it rollback-only and fail the whole
     * report, even if the exception were caught here.
     */
    private Map<UUID, String> resolveCompanyNames(Collection<UUID> companyIds) {
        List<UUID> distinctIds = companyIds.stream().distinct().toList();
        Map<UUID, CompanySummary> existing = companyLookup.getExisting(distinctIds);
        Map<UUID, String> result = new HashMap<>();
        for (UUID companyId : distinctIds) {
            CompanySummary company = existing.get(companyId);
            result.put(companyId, company != null ? company.name() : UNKNOWN_COMPANY);
        }
        return result;
    }

    /**
     * Spec §9.1's month-end rounding: "daily figures are kept to the paisa and rounded once at month end, per worker,
     * upward". Applied once to each month figure the reports return, each on its own (so a total can differ from the
     * sum of its rounded parts by a paisa or two, as is normal in payroll). {@link RoundingMode#CEILING}, not HALF_UP:
     * a remainder rounds up (10.0051 → 10.01), and a negative net moves toward zero (-10.004 → -10.00).
     *
     * <p>Our day lines keep 6 decimals, not the paisa, so each carries a rounding leftover of up to half a millionth of
     * a rupee. Summed over a month those leftovers must not round a whole paisa up: a ₹15,000 Salary over 31 days sums
     * to 15000.000008, which is the salary, not ₹15,000.01. So the month figure is first rounded to 3 decimals
     * (HALF_UP), which drops anything below half a tenth of a paisa, and only then rounded up (step 1f review).</p>
     */
    static BigDecimal roundUpAtMonthEnd(BigDecimal value) {
        return (value != null ? value : ZERO).setScale(3, RoundingMode.HALF_UP).setScale(2, RoundingMode.CEILING);
    }

    /** One earning group: a component (empty for a system line) and where its money goes. */
    private record EarningKey(UUID payComponentId, PayDestination goesTo) {
    }

    /** An earning group's running sum (the section is the component's, the same on every line). */
    private record EarningTotal(PaySection section, BigDecimal amount) {

        EarningTotal plus(EarningTotal other) {
            return new EarningTotal(section, amount.add(other.amount));
        }
    }

    /** One statutory group: a statutory row and who pays it. */
    private record StatutoryKey(UUID statutoryComponentId, PaidBy paidBy) {
    }

    /**
     * A statutory group's running sum, with the rate row used on the latest date (it names the group).
     *
     * @param lastUsed the latest credit date the rate row was used on
     */
    private record StatutoryTotal(RateDetail rate, LocalDate lastUsed, BigDecimal amount) {

        StatutoryTotal plus(StatutoryTotal other) {
            boolean otherIsNewer = other.lastUsed != null && (lastUsed == null || other.lastUsed.isAfter(lastUsed));
            return new StatutoryTotal(otherIsNewer ? other.rate : rate, otherIsNewer ? other.lastUsed : lastUsed,
                    amount.add(other.amount));
        }

        String categoryCode() {
            return rate == null ? null : rate.categoryCode();
        }

        String name() {
            return rate == null ? null : rate.name();
        }
    }
}
