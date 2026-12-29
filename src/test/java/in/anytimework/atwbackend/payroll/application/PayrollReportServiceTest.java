package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.company.application.lookup.CompanyLookupService;
import in.anytimework.atwbackend.company.application.lookup.CompanySummary;
import in.anytimework.atwbackend.payroll.application.lookup.DeductionAmount;
import in.anytimework.atwbackend.payroll.credit.application.DeductionBreakdownResolver;
import in.anytimework.atwbackend.payroll.credit.application.DeductionBreakdownResolver.DeductionTotal;
import in.anytimework.atwbackend.payroll.credit.application.PayrollCreditView;
import in.anytimework.atwbackend.payroll.credit.domain.CreditType;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCorrectionRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCredit;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditEarning;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditEarningRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditEarningRepository.WorkerComponentTotal;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditRepository.WorkerDays;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditRepository.WorkerTotals;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatus;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatutory;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatutoryRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatutoryRepository.WorkerRateTotal;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatutoryRepository.WorkerReportFieldTotal;
import in.anytimework.atwbackend.payroll.engine.PayDestination;
import in.anytimework.atwbackend.payroll.monthend.application.MonthFiguresService;
import in.anytimework.atwbackend.payroll.monthend.application.MonthFiguresStatus;
import in.anytimework.atwbackend.payroll.engine.PayResult;
import in.anytimework.atwbackend.payroll.paystructure.application.PayComponentNameReader;
import in.anytimework.atwbackend.payroll.paystructure.application.PayComponentNameReader.ComponentName;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.PaySection;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryRateReader;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryRateReader.RateDetail;
import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryRounding;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.worker.application.lookup.WorkerLookupService;
import in.anytimework.atwbackend.worker.application.lookup.WorkerStatutorySummary;
import in.anytimework.atwbackend.worker.application.lookup.WorkerSummary;
import in.anytimework.atwbackend.worker.domain.WorkerStatus;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Pure unit tests (no Spring, no DB) for {@link PayrollReportService} on the credit lines (design §20.4): which
 * credits each report reads, how the lines are grouped and named, and the spec §9.1 month-end rounding ("daily
 * figures are kept to the paisa and rounded once at month end, per worker, upward").
 *
 * <p>The pay slip, salary sheet and ECR read by payroll month (the 1st of the month the credits are paid in); the
 * earning calendar by work date (plan §18 AJ-17, AL-9). Payable means PENDING or RELEASED (step 1i, plan §18 AR-1); the
 * pay slip and the salary sheet split the net into the two, each rounded up on its own.</p>
 *
 * <p>Most money figures carry a tiny remainder past 2 decimals (a trailing {@code ...0001} at the 6th decimal), so
 * {@code CEILING} and {@code HALF_UP} disagree: a test asserting the {@code CEILING} value would not pass under the
 * wrong rounding mode by coincidence. Day figures (the calendar rows, the pay slip's line items) are never "month end"
 * and keep their 6 decimals.</p>
 */
class PayrollReportServiceTest {

    private static final List<PayrollCreditStatus> PAYABLE = List.of(PayrollCreditStatus.PENDING,
            PayrollCreditStatus.RELEASED);
    /** When the test credits were written (a released one is released then). */
    private static final Instant WRITTEN_AT = Instant.parse("2026-02-01T04:30:00Z");

    private final PayrollCreditRepository payrollCredits = mock(PayrollCreditRepository.class);
    private final PayrollCreditEarningRepository earningLines = mock(PayrollCreditEarningRepository.class);
    private final PayrollCreditStatutoryRepository statutoryLines = mock(PayrollCreditStatutoryRepository.class);
    private final PayComponentNameReader componentNames = mock(PayComponentNameReader.class);
    private final StatutoryRateReader statutoryRates = mock(StatutoryRateReader.class);
    private final DeductionBreakdownResolver deductionBreakdown = mock(DeductionBreakdownResolver.class);
    private final WorkerLookupService workerLookup = mock(WorkerLookupService.class);
    private final CompanyLookupService companyLookup = mock(CompanyLookupService.class);
    private final PayrollCorrectionRepository corrections = mock(PayrollCorrectionRepository.class);
    private final MonthFiguresService monthFigures = mock(MonthFiguresService.class);

    {
        // These tests read months fully closed before step 2c (the interim rule); rule P has its own tests
        // (MonthRoundingTest, MonthEndRoundingIntegrationTest).
        when(monthFigures.status(any(), any())).thenReturn(MonthFiguresStatus.CLOSED_BEFORE_ROUNDING);
        when(monthFigures.forCompany(any(), any())).thenReturn(new MonthFiguresService.CompanyMonthFigures(
                MonthFiguresStatus.CLOSED_BEFORE_ROUNDING, Map.of()));
    }

    private final UUID workerId = UUID.randomUUID();
    private final UUID companyId = UUID.randomUUID();
    private final YearMonth yearMonth = YearMonth.of(2026, 1);
    /** What the pay slip, salary sheet and ECR read by: the payroll month, as its 1st. */
    private final LocalDate payrollMonth = LocalDate.of(2026, 1, 1);
    /** What the earning calendar reads by: the work dates of the month. */
    private final LocalDate from = yearMonth.atDay(1);
    private final LocalDate to = yearMonth.atEndOfMonth();

    // Two versions of one Pay Structure: version 2 renamed Basic's payslip name.
    private final UUID version1 = UUID.randomUUID();
    private final UUID version2 = UUID.randomUUID();
    private final UUID basic = UUID.randomUUID();
    private final UUID hra = UUID.randomUUID();
    private final UUID bonus = UUID.randomUUID();

    // Statutory rows and the rate rows that priced them.
    private final UUID employeePf = UUID.randomUUID();
    private final UUID employerEpf = UUID.randomUUID();
    private final UUID employeePfRate = UUID.randomUUID();
    private final UUID employeePfNewRate = UUID.randomUUID();
    private final UUID employerEpfRate = UUID.randomUUID();
    private final UUID epfCategory = UUID.randomUUID();

    private PayrollReportService service() {
        return new PayrollReportService(payrollCredits, earningLines, statutoryLines, componentNames, statutoryRates,
                deductionBreakdown, workerLookup, companyLookup, corrections, monthFigures);
    }

    // =================================================================================================================
    // Fixtures
    // =================================================================================================================

    /** A credit paid in its work month (the usual case). */
    private PayrollCredit credit(LocalDate date, CreditType type, UUID versionId, boolean trial, boolean held,
                                 String gross, String workerStatutory, String companyStatutory, String fund,
                                 String deductions) {
        return credit(date, YearMonth.from(date), type, versionId, trial, held, gross, workerStatutory,
                companyStatutory, fund, deductions);
    }

    /**
     * A credit paid in {@code paidIn}: a later month than its work date when it was made after its work month's full
     * close (plan §18 AJ-17). A DAY credit is a Daily vacancy's (RELEASED at once); every other type a Salary
     * vacancy's, PENDING while its month isn't released (HELD when {@code held}).
     */
    private PayrollCredit credit(LocalDate date, YearMonth paidIn, CreditType type, UUID versionId, boolean trial,
                                 boolean held, String gross, String workerStatutory, String companyStatutory,
                                 String fund, String deductions) {
        return credit(date, paidIn, type, versionId, trial, held, false, gross, workerStatutory, companyStatutory,
                fund, deductions);
    }

    /** The same, written while its payroll month was already released ({@code monthReleased}: a Salary credit then
     *  starts RELEASED, kind MONTH_RELEASE). */
    private PayrollCredit credit(LocalDate date, YearMonth paidIn, CreditType type, UUID versionId, boolean trial,
                                 boolean held, boolean monthReleased, String gross, String workerStatutory,
                                 String companyStatutory, String fund, String deductions) {
        PayStructureType vacancyType = type == CreditType.DAY ? PayStructureType.DAILY : PayStructureType.SALARY;
        PayrollCredit credit = new PayrollCredit(new PayrollCredit.Draft(UUID.randomUUID(), workerId, companyId, null,
                date, paidIn, type, trial, UUID.randomUUID(), versionId, UUID.randomUUID(), "{}",
                new BigDecimal(gross), new BigDecimal(workerStatutory), new BigDecimal(companyStatutory),
                new BigDecimal(fund), new BigDecimal(deductions), BigDecimal.ZERO, false, null, vacancyType, held,
                monthReleased, false, WRITTEN_AT));
        // A credit read back from the database always has an id; the line lookups key off it.
        ReflectionTestUtils.setField(credit, "id", UUID.randomUUID());
        return credit;
    }

    private PayrollCredit payable(LocalDate date, UUID versionId, String gross, String workerStatutory,
                                  String companyStatutory, String fund, String deductions) {
        return credit(date, CreditType.SALARY_DAY, versionId, false, false, gross, workerStatutory, companyStatutory,
                fund, deductions);
    }

    private static PayrollCreditEarning earning(PayrollCredit credit, UUID componentId, PaySection section,
                                                PayDestination goesTo, String amount) {
        return PayrollCreditEarning.component(credit.getId(), new PayResult.Line(componentId, "ignored", "ignored",
                section, ComponentKind.ALLOWANCE, new BigDecimal(amount), "", section == PaySection.PAY_RATE_BREAKUP,
                true, goesTo, false));
    }

    private static PayrollCreditStatutory statutory(PayrollCredit credit, UUID componentId, UUID rateId,
                                                    PaidBy paidBy, String base, String amount) {
        return new PayrollCreditStatutory(credit.getId(), componentId, rateId, paidBy, new BigDecimal(base),
                new BigDecimal(amount), null);
    }

    private RateDetail rate(UUID rateId, UUID componentId, String categoryCode, String name, PaidBy paidBy,
                            String reportField) {
        return new RateDetail(rateId, componentId, epfCategory, categoryCode, categoryCode, name, paidBy, reportField,
                new BigDecimal("12.0000"), null, StatutoryRounding.NONE);
    }

    /** Version 1 labels Basic "Basic Pay"; version 2 (newer) labels it "Basic Salary" and also has HRA and Bonus. */
    private PayComponentNameReader.Names names() {
        return new PayComponentNameReader.Names(Map.of(version1, 1, version2, 2), List.of(
                new ComponentName(version1, 1, basic, "Basic", "Basic Pay", ComponentKind.BASIC_PAY,
                        PaySection.PAY_RATE_BREAKUP, 1),
                new ComponentName(version2, 2, basic, "Basic", "Basic Salary", ComponentKind.BASIC_PAY,
                        PaySection.PAY_RATE_BREAKUP, 1),
                new ComponentName(version2, 2, hra, "House Rent Allowance", "HRA", ComponentKind.ALLOWANCE,
                        PaySection.PAY_RATE_BREAKUP, 2),
                new ComponentName(version2, 2, bonus, "Statutory Bonus", "Bonus", ComponentKind.STATUTORY_BONUS,
                        PaySection.BENEFITS, 1)));
    }

    private void stubWorker() {
        when(workerLookup.get(workerId)).thenReturn(new WorkerSummary(workerId, "W-001", "Test Worker",
                WorkerStatus.ACTIVE));
    }

    private void stubPayableCredits(PayrollCredit... credits) {
        when(payrollCredits.findByWorkerIdAndPayrollMonthAndStatusInOrderByCreditDateAsc(workerId, payrollMonth,
                PAYABLE)).thenReturn(List.of(credits));
    }

    // =================================================================================================================
    // Pay slip
    // =================================================================================================================

    @Test
    void payslip_groupsEarningsByComponentAndDestination_labelledFromTheNewestVersion_roundedUp() {
        stubWorker();
        PayrollCredit day1 = payable(LocalDate.of(2026, 1, 10), version1, "100.001", "12.001", "2.001",
                "4.166", "10.251");
        PayrollCredit day2 = payable(LocalDate.of(2026, 1, 11), version2, "100.001", "12.001", "2.001",
                "4.166", "10.250");
        stubPayableCredits(day1, day2);
        when(componentNames.read(anyCollection())).thenReturn(names());
        when(earningLines.findByPayrollCreditIdIn(List.of(day1.getId(), day2.getId()))).thenReturn(List.of(
                earning(day1, bonus, PaySection.BENEFITS, PayDestination.FUND, "4.166"),
                earning(day1, basic, PaySection.PAY_RATE_BREAKUP, PayDestination.WALLET, "50.001"),
                earning(day2, basic, PaySection.PAY_RATE_BREAKUP, PayDestination.WALLET, "50.001"),
                earning(day2, hra, PaySection.PAY_RATE_BREAKUP, PayDestination.WALLET, "25.001"),
                earning(day2, bonus, PaySection.BENEFITS, PayDestination.FUND, "4.166"),
                earning(day2, bonus, PaySection.BENEFITS, PayDestination.WALLET, "1.000000")));
        when(statutoryLines.findByPayrollCreditIdIn(List.of(day1.getId(), day2.getId()))).thenReturn(List.of());
        when(statutoryRates.details(anyCollection())).thenReturn(Map.of());
        when(deductionBreakdown.totalsForCredits(List.of(day1.getId(), day2.getId()))).thenReturn(List.of());

        PayslipView view = service().payslip(workerId, yearMonth);

        assertThat(view.earnings()).extracting(EarningAmountView::name, EarningAmountView::goesTo)
                .as("by section, then the component's place, then wallet before fund")
                .containsExactly(
                        tuple("Basic Salary", PayDestination.WALLET),
                        tuple("HRA", PayDestination.WALLET),
                        tuple("Bonus", PayDestination.WALLET),
                        tuple("Bonus", PayDestination.FUND));
        EarningAmountView basicLine = view.earnings().get(0);
        assertThat(basicLine.payComponentId()).isEqualTo(basic);
        assertThat(basicLine.kind()).isEqualTo(ComponentKind.BASIC_PAY);
        assertThat(basicLine.section()).isEqualTo(PaySection.PAY_RATE_BREAKUP);
        assertThat(basicLine.amount()).as("100.002 rounds up").isEqualByComparingTo("100.01");
        assertThat(view.earnings().get(1).amount()).isEqualByComparingTo("25.01");
        assertThat(view.earnings().get(2).amount()).isEqualByComparingTo("1.00");
        assertThat(view.earnings().get(3).amount()).as("8.332 into the fund rounds up").isEqualByComparingTo("8.34");
        assertThat(view.earnings().get(3).kind()).isEqualTo(ComponentKind.STATUTORY_BONUS);

        assertThat(view.workerCode()).isEqualTo("W-001");
        assertThat(view.workerName()).isEqualTo("Test Worker");
        assertThat(view.yearMonth()).isEqualTo(yearMonth);
        assertThat(view.totalGross()).isEqualByComparingTo("200.01");
        assertThat(view.totalWorkerStatutory()).isEqualByComparingTo("24.01");
        assertThat(view.totalCompanyStatutory()).isEqualByComparingTo("4.01");
        assertThat(view.totalToFunds()).isEqualByComparingTo("8.34");
        assertThat(view.totalDeductions()).isEqualByComparingTo("20.51");
        // net per credit = gross - worker statutory - fund - deductions: 73.583 + 73.584 = 147.167
        assertThat(view.totalNet()).isEqualByComparingTo("147.17");
    }

    @Test
    void payslip_sumsStatutoryPerRowAndPayer_namedByTheRateRowOfTheLatestCredit() {
        stubWorker();
        PayrollCredit day1 = payable(LocalDate.of(2026, 1, 10), version1, "100", "12", "2", "0", "0");
        PayrollCredit day2 = payable(LocalDate.of(2026, 1, 20), version1, "100", "12", "2", "0", "0");
        stubPayableCredits(day1, day2);
        when(componentNames.read(anyCollection())).thenReturn(names());
        when(earningLines.findByPayrollCreditIdIn(anyCollection())).thenReturn(List.of());
        // The law changed mid-month: day 2's Employee PF line was priced by a newer rate row with a new name.
        when(statutoryLines.findByPayrollCreditIdIn(List.of(day1.getId(), day2.getId()))).thenReturn(List.of(
                statutory(day2, employeePf, employeePfNewRate, PaidBy.WORKER, "100", "6.001"),
                statutory(day1, employeePf, employeePfRate, PaidBy.WORKER, "100", "6.001"),
                statutory(day1, employerEpf, employerEpfRate, PaidBy.COMPANY, "100", "2.001"),
                statutory(day2, employerEpf, employerEpfRate, PaidBy.COMPANY, "100", "2.001")));
        when(statutoryRates.details(anyCollection())).thenReturn(Map.of(
                employeePfRate, rate(employeePfRate, employeePf, "EPF", "Employee PF", PaidBy.WORKER,
                        "ECR: employee share"),
                employeePfNewRate, rate(employeePfNewRate, employeePf, "EPF", "Employee Provident Fund",
                        PaidBy.WORKER, "ECR: employee share"),
                employerEpfRate, rate(employerEpfRate, employerEpf, "EPF", "Employer EPF", PaidBy.COMPANY,
                        "ECR: employer EPF")));
        when(deductionBreakdown.totalsForCredits(List.of(day1.getId(), day2.getId()))).thenReturn(List.of());

        PayslipView view = service().payslip(workerId, yearMonth);

        assertThat(view.workerStatutory()).singleElement().satisfies(row -> {
            assertThat(row.statutoryComponentId()).isEqualTo(employeePf);
            assertThat(row.categoryCode()).isEqualTo("EPF");
            assertThat(row.name()).isEqualTo("Employee Provident Fund");
            assertThat(row.amount()).isEqualByComparingTo("12.01");
        });
        assertThat(view.companyStatutory()).singleElement().satisfies(row -> {
            assertThat(row.name()).isEqualTo("Employer EPF");
            assertThat(row.amount()).isEqualByComparingTo("4.01");
        });
    }

    @Test
    void payslip_listsEachAppliedDeduction_withPayslipNameAndReason_roundedUp() {
        stubWorker();
        PayrollCredit day1 = payable(LocalDate.of(2026, 1, 10), version1, "100", "0", "0", "0", "20.501");
        stubPayableCredits(day1);
        when(componentNames.read(anyCollection())).thenReturn(names());
        when(earningLines.findByPayrollCreditIdIn(anyCollection())).thenReturn(List.of());
        when(statutoryLines.findByPayrollCreditIdIn(anyCollection())).thenReturn(List.of());
        when(statutoryRates.details(anyCollection())).thenReturn(Map.of());
        UUID deductionId = UUID.randomUUID();
        UUID typeId = UUID.randomUUID();
        when(deductionBreakdown.totalsForCredits(List.of(day1.getId()))).thenReturn(List.of(
                new DeductionTotal(deductionId, typeId, "Canteen", "Daily canteen charge", new BigDecimal("20.501"))));

        PayslipView view = service().payslip(workerId, yearMonth);

        assertThat(view.deductions()).singleElement().satisfies(d -> {
            assertThat(d.deductionId()).isEqualTo(deductionId);
            assertThat(d.deductionTypeId()).isEqualTo(typeId);
            assertThat(d.payslipName()).isEqualTo("Canteen");
            assertThat(d.reason()).isEqualTo("Daily canteen charge");
            assertThat(d.amount()).isEqualByComparingTo("20.51");
        });
    }

    @Test
    void payslip_lineItems_keepFullSixDecimalPrecision_neverRounded() {
        stubWorker();
        PayrollCredit day1 = payable(LocalDate.of(2026, 1, 10), version1, "100.000001", "12.000001", "2.000001",
                "4.165001", "10.250001");
        stubPayableCredits(day1);
        when(componentNames.read(anyCollection())).thenReturn(names());
        when(earningLines.findByPayrollCreditIdIn(anyCollection())).thenReturn(List.of());
        when(statutoryLines.findByPayrollCreditIdIn(anyCollection())).thenReturn(List.of());
        when(statutoryRates.details(anyCollection())).thenReturn(Map.of());
        when(deductionBreakdown.totalsForCredits(List.of(day1.getId()))).thenReturn(List.of());

        PayslipView view = service().payslip(workerId, yearMonth);

        assertThat(view.lineItems()).singleElement().satisfies(item -> {
            assertThat(item.id()).isEqualTo(day1.getId());
            assertThat(item.grossAmount()).isEqualByComparingTo("100.000001");
            assertThat(item.fundTotal()).isEqualByComparingTo("4.165001");
            assertThat(item.netAmount()).isEqualByComparingTo("73.584998");
        });
    }

    @Test
    void payslip_readsOnlyPayableCredits_andRunsNoLineQueries_forAnEmptyMonth() {
        stubWorker();
        stubPayableCredits();

        PayslipView view = service().payslip(workerId, yearMonth);

        verify(payrollCredits).findByWorkerIdAndPayrollMonthAndStatusInOrderByCreditDateAsc(workerId, payrollMonth,
                PAYABLE);
        verify(payrollCredits, never()).findByWorkerIdAndCreditDateBetweenOrderByCreditDateAsc(any(), any(), any());
        verifyNoInteractions(earningLines, statutoryLines, componentNames, statutoryRates, deductionBreakdown,
                corrections);
        assertThat(view.earnings()).isEmpty();
        assertThat(view.workerStatutory()).isEmpty();
        assertThat(view.companyStatutory()).isEmpty();
        assertThat(view.deductions()).isEmpty();
        assertThat(view.corrections()).isEmpty();
        assertThat(view.lineItems()).isEmpty();
        assertThat(view.totalGross()).isEqualByComparingTo("0.00");
        assertThat(view.totalNet()).isEqualByComparingTo("0.00");
        assertThat(view.totalPendingNet()).isEqualByComparingTo("0.00");
        assertThat(view.totalReleasedNet()).isEqualByComparingTo("0.00");
        assertThat(view.toRecover()).isEqualByComparingTo("0.00");
    }

    /**
     * Step 1i (plan §18 AR-1): the payable credits are PENDING and RELEASED - never HELD (an unpaid trial not decided
     * yet) or FORFEITED - and the slip splits the net between the two. Each part is a month total rounded up on its
     * own: 100.004 Pending and 50.001 Released show 100.01 and 50.01, while the net, 150.005, shows 150.01.
     */
    @Test
    void payslip_splitsTheNetIntoPendingAndReleased_eachRoundedUpOnItsOwn() {
        assertThat(PayrollReportService.PAYABLE).containsExactly(PayrollCreditStatus.PENDING,
                PayrollCreditStatus.RELEASED);
        stubWorker();
        PayrollCredit pendingSalaryDay = payable(LocalDate.of(2026, 1, 10), version1, "100.004", "0", "0", "0", "0");
        PayrollCredit releasedDailyDay = credit(LocalDate.of(2026, 1, 11), CreditType.DAY, version1, false, false,
                "50.001", "0", "0", "0", "0");
        PayrollCredit releasedSalaryDay = credit(LocalDate.of(2026, 1, 12), yearMonth, CreditType.SALARY_DAY,
                version1, false, false, true, "0", "0", "0", "0", "0");
        assertThat(pendingSalaryDay.getStatus()).isEqualTo(PayrollCreditStatus.PENDING);
        assertThat(releasedDailyDay.getStatus()).isEqualTo(PayrollCreditStatus.RELEASED);
        assertThat(releasedSalaryDay.getStatus()).isEqualTo(PayrollCreditStatus.RELEASED);
        stubPayableCredits(pendingSalaryDay, releasedDailyDay, releasedSalaryDay);
        when(componentNames.read(anyCollection())).thenReturn(names());
        when(earningLines.findByPayrollCreditIdIn(anyCollection())).thenReturn(List.of());
        when(statutoryLines.findByPayrollCreditIdIn(anyCollection())).thenReturn(List.of());
        when(statutoryRates.details(anyCollection())).thenReturn(Map.of());
        when(deductionBreakdown.totalsForCredits(List.of(pendingSalaryDay.getId(), releasedDailyDay.getId(),
                releasedSalaryDay.getId()))).thenReturn(List.of());

        PayslipView view = service().payslip(workerId, yearMonth);

        assertThat(view.totalPendingNet()).isEqualByComparingTo("100.01");
        assertThat(view.totalReleasedNet()).isEqualByComparingTo("50.01");
        assertThat(view.totalNet()).as("rounded on its own: a paisa less than the two parts")
                .isEqualByComparingTo("150.01");
        assertThat(view.lineItems()).extracting(PayrollCreditView::status).containsExactly(
                PayrollCreditStatus.PENDING, PayrollCreditStatus.RELEASED, PayrollCreditStatus.RELEASED);
    }

    /**
     * Plan §18 AJ-17, AL-9: the slip holds the credits paid in the month. A December day credited after December's full
     * close is paid in January, so it is on January's slip, oldest work date first, keeping its own work date.
     */
    @Test
    void payslip_readsThePayrollMonth_aLateDayKeepsItsWorkDateAndShowsTheMonthItIsPaidIn() {
        stubWorker();
        LocalDate december29 = LocalDate.of(2025, 12, 29);
        LocalDate january5 = LocalDate.of(2026, 1, 5);
        PayrollCredit lateDecemberDay = credit(december29, yearMonth, CreditType.DAY, version1, false, false, "800",
                "0", "0", "0", "0");
        PayrollCredit januaryDay = credit(january5, CreditType.DAY, version1, false, false, "1000", "0", "0", "0",
                "0");
        stubPayableCredits(lateDecemberDay, januaryDay);
        when(componentNames.read(anyCollection())).thenReturn(names());
        when(earningLines.findByPayrollCreditIdIn(anyCollection())).thenReturn(List.of());
        when(statutoryLines.findByPayrollCreditIdIn(anyCollection())).thenReturn(List.of());
        when(statutoryRates.details(anyCollection())).thenReturn(Map.of());
        when(deductionBreakdown.totalsForCredits(List.of(lateDecemberDay.getId(), januaryDay.getId())))
                .thenReturn(List.of());

        PayslipView view = service().payslip(workerId, yearMonth);

        assertThat(view.yearMonth()).isEqualTo(yearMonth);
        assertThat(view.lineItems()).extracting(PayrollCreditView::creditDate, PayrollCreditView::payrollMonth)
                .containsExactly(tuple(december29, yearMonth), tuple(january5, yearMonth));
        assertThat(view.totalGross()).isEqualByComparingTo("1800.00");
        verify(payrollCredits, never()).findByWorkerIdAndCreditDateBetweenOrderByCreditDateAsc(any(), any(), any());
    }

    @Test
    void payslip_unknownWorker_isNotFound() {
        when(workerLookup.get(workerId)).thenThrow(new ResourceNotFoundException("Worker not found"));

        assertThatThrownBy(() -> service().payslip(workerId, yearMonth)).isInstanceOf(ResourceNotFoundException.class);
        verifyNoInteractions(payrollCredits);
    }

    // =================================================================================================================
    // Earning calendar - every credit, day figures, never rounded (a single day is never "month end")
    // =================================================================================================================

    @Test
    void earningCalendar_listsEveryCreditWithStatusAndTrial_inDateThenTypeOrder_keepingSixDecimals() {
        PayrollCredit weekOff = credit(LocalDate.of(2026, 1, 4), CreditType.WEEK_OFF_WORK, version1, false, false,
                "50.000001", "6.000001", "1", "0", "0");
        PayrollCredit sameDay = credit(LocalDate.of(2026, 1, 4), CreditType.SALARY_DAY, version1, false, false,
                "100.000001", "12.000001", "2", "4.165001", "10.250001");
        PayrollCredit heldTrial = credit(LocalDate.of(2026, 1, 2), CreditType.SALARY_DAY, version1, true, true,
                "100", "0", "0", "0", "0");
        when(payrollCredits.findByWorkerIdAndCreditDateBetweenOrderByCreditDateAsc(workerId, from, to))
                .thenReturn(List.of(heldTrial, weekOff, sameDay));
        when(companyLookup.getExisting(any())).thenReturn(Map.of(companyId,
                new CompanySummary(companyId, "C-001", "Test Company", null)));
        UUID deductionId = UUID.randomUUID();
        DeductionAmount canteen = new DeductionAmount(deductionId, UUID.randomUUID(), "Food",
                new BigDecimal("10.250001"), true, "Daily canteen charge");
        when(deductionBreakdown.resolveForCredits(any())).thenReturn(Map.of(sameDay.getId(), List.of(canteen)));
        when(statutoryLines.findByPayrollCreditIdInAndPaidBy(any(), eq(PaidBy.WORKER)))
                .thenReturn(List.of(statutory(sameDay, employeePf, employeePfRate, PaidBy.WORKER, "100", "12.000001"),
                        statutory(weekOff, employeePf, employeePfRate, PaidBy.WORKER, "50", "6.000001")));
        when(statutoryRates.details(anyCollection())).thenReturn(Map.of(employeePfRate,
                rate(employeePfRate, employeePf, "EPF", "Employee PF", PaidBy.WORKER, "ECR: employee share")));

        List<EarningCalendarRowView> rows = service().earningCalendar(workerId, yearMonth);

        assertThat(rows).extracting(EarningCalendarRowView::creditId)
                .containsExactly(heldTrial.getId(), sameDay.getId(), weekOff.getId());
        EarningCalendarRowView trialRow = rows.get(0);
        assertThat(trialRow.status()).isEqualTo(PayrollCreditStatus.HELD);
        assertThat(trialRow.trial()).isTrue();
        assertThat(trialRow.workerStatutory()).isEmpty();
        assertThat(trialRow.deductions()).isEmpty();

        EarningCalendarRowView day = rows.get(1);
        assertThat(day.creditDate()).isEqualTo(LocalDate.of(2026, 1, 4));
        assertThat(day.payrollMonth()).as("paid in its work month").isEqualTo(yearMonth);
        assertThat(day.jobType()).isEqualTo(CreditType.SALARY_DAY);
        assertThat(day.status()).as("a Salary day of a month not released yet").isEqualTo(PayrollCreditStatus.PENDING);
        assertThat(day.trial()).isFalse();
        assertThat(day.companyId()).isEqualTo(companyId);
        assertThat(day.companyName()).isEqualTo("Test Company");
        assertThat(day.gross()).isEqualByComparingTo("100.000001");
        assertThat(day.workerStatutory()).singleElement().satisfies(line -> {
            assertThat(line.statutoryComponentId()).isEqualTo(employeePf);
            assertThat(line.categoryCode()).isEqualTo("EPF");
            assertThat(line.name()).isEqualTo("Employee PF");
            assertThat(line.amount()).isEqualByComparingTo("12.000001");
        });
        assertThat(day.workerStatutoryTotal()).isEqualByComparingTo("12.000001");
        assertThat(day.fundTotal()).isEqualByComparingTo("4.165001");
        assertThat(day.deductions()).containsExactly(canteen);
        assertThat(day.totalDeductionsApplied()).isEqualByComparingTo("10.250001");
        assertThat(day.net()).isEqualByComparingTo("73.584998");

        assertThat(rows.get(2).jobType()).isEqualTo(CreditType.WEEK_OFF_WORK);
        assertThat(rows.get(2).workerStatutory()).extracting(StatutoryAmountView::amount)
                .containsExactly(new BigDecimal("6.000001"));
    }

    /**
     * Plan §18 AJ-17, AL-9: the calendar stays by work date. On 30 Jan the day was credited in January, and its
     * overtime was approved after January's full close, so the OVERTIME credit is paid in February: both rows stay on
     * January's calendar, on their work date, and each shows the month it is paid in.
     */
    @Test
    void earningCalendar_staysByWorkDate_eachRowShowsTheMonthItIsPaidIn() {
        LocalDate january30 = LocalDate.of(2026, 1, 30);
        PayrollCredit overtimePaidInFebruary = credit(january30, YearMonth.of(2026, 2), CreditType.OVERTIME, version1,
                false, false, "200", "0", "0", "0", "0");
        PayrollCredit dayPaidInJanuary = credit(january30, CreditType.DAY, version1, false, false, "800", "0", "0",
                "0", "0");
        when(payrollCredits.findByWorkerIdAndCreditDateBetweenOrderByCreditDateAsc(workerId, from, to))
                .thenReturn(List.of(overtimePaidInFebruary, dayPaidInJanuary));
        when(companyLookup.getExisting(any())).thenReturn(Map.of());
        when(deductionBreakdown.resolveForCredits(any())).thenReturn(Map.of());
        when(statutoryLines.findByPayrollCreditIdInAndPaidBy(any(), any())).thenReturn(List.of());

        List<EarningCalendarRowView> rows = service().earningCalendar(workerId, yearMonth);

        assertThat(rows).extracting(EarningCalendarRowView::creditDate, EarningCalendarRowView::jobType,
                        EarningCalendarRowView::payrollMonth)
                .containsExactly(
                        tuple(january30, CreditType.DAY, yearMonth),
                        tuple(january30, CreditType.OVERTIME, YearMonth.of(2026, 2)));
        verify(payrollCredits, never()).findByWorkerIdAndPayrollMonthAndStatusInOrderByCreditDateAsc(any(), any(),
                any());
    }

    @Test
    void earningCalendar_namesAMissingCompany_unknownCompany() {
        PayrollCredit day = credit(LocalDate.of(2026, 1, 5), CreditType.DAY, version1, false, false, "10", "0", "0",
                "0", "0");
        when(payrollCredits.findByWorkerIdAndCreditDateBetweenOrderByCreditDateAsc(workerId, from, to))
                .thenReturn(List.of(day));
        when(companyLookup.getExisting(any())).thenReturn(Map.of());
        when(deductionBreakdown.resolveForCredits(any())).thenReturn(Map.of());
        when(statutoryLines.findByPayrollCreditIdInAndPaidBy(any(), any())).thenReturn(List.of());

        List<EarningCalendarRowView> rows = service().earningCalendar(workerId, yearMonth);

        assertThat(rows).singleElement().extracting(EarningCalendarRowView::companyName).isEqualTo("Unknown company");
        verifyNoInteractions(statutoryRates);
    }

    @Test
    void earningCalendar_emptyMonth_runsNoOtherQuery() {
        when(payrollCredits.findByWorkerIdAndCreditDateBetweenOrderByCreditDateAsc(workerId, from, to))
                .thenReturn(List.of());

        assertThat(service().earningCalendar(workerId, yearMonth)).isEmpty();
        verifyNoInteractions(companyLookup, deductionBreakdown, statutoryLines, statutoryRates);
    }

    // =================================================================================================================
    // Salary sheet - summed by the database, one row per worker
    // =================================================================================================================

    @Test
    void salarySheet_buildsOneRowPerWorker_fromTheAggregates_namedAndRoundedUp_orderedByWorkerCode() {
        UUID otherWorker = UUID.randomUUID();
        when(companyLookup.exists(companyId)).thenReturn(true);
        when(payrollCredits.sumByWorker(companyId, payrollMonth, PAYABLE)).thenReturn(List.of(
                totals(workerId, 21L, "2100.001", "87.001", "252.001", "42.001", "20.501", "1740.498",
                        "1657.598", "82.9", 20L),
                totals(otherWorker, 3L, "300", "0", "0", "0", "0", "300", "0", "300", 0L)));
        when(payrollCredits.countSalarySheetDays(companyId, payrollMonth)).thenReturn(List.of(
                days(workerId, 21L), days(otherWorker, 3L)));
        when(earningLines.sumByWorkerAndComponent(companyId, payrollMonth, PAYABLE)).thenReturn(List.of(
                componentTotal(workerId, bonus, PaySection.BENEFITS, PayDestination.FUND, "87.001"),
                componentTotal(workerId, basic, PaySection.PAY_RATE_BREAKUP, PayDestination.WALLET, "1050.001"),
                componentTotal(otherWorker, basic, PaySection.PAY_RATE_BREAKUP, PayDestination.WALLET, "300")));
        when(payrollCredits.findPayStructureVersionIds(companyId, payrollMonth, PAYABLE))
                .thenReturn(List.of(version1, version2));
        when(componentNames.read(List.of(version1, version2))).thenReturn(names());
        // Employee PF was priced by two rate rows this month (a law change on the 16th): one statutory row, summed,
        // named by the rate row used last.
        when(statutoryLines.sumByWorkerAndRate(companyId, payrollMonth, PAYABLE)).thenReturn(List.of(
                rateTotal(workerId, employerEpf, employerEpfRate, PaidBy.COMPANY, "42.001", 31),
                rateTotal(workerId, employeePf, employeePfNewRate, PaidBy.WORKER, "126.001", 31),
                rateTotal(workerId, employeePf, employeePfRate, PaidBy.WORKER, "126", 15)));
        when(statutoryRates.details(anyCollection())).thenReturn(Map.of(
                employeePfRate, rate(employeePfRate, employeePf, "EPF", "Employee PF", PaidBy.WORKER,
                        "ECR: employee share"),
                employeePfNewRate, rate(employeePfNewRate, employeePf, "EPF", "Employee Provident Fund",
                        PaidBy.WORKER, "ECR: employee share"),
                employerEpfRate, rate(employerEpfRate, employerEpf, "EPF", "Employer EPF", PaidBy.COMPANY,
                        "ECR: employer EPF")));
        when(workerLookup.getAll(any())).thenReturn(Map.of(
                workerId, new WorkerSummary(workerId, "W-002", "Second Worker", WorkerStatus.ACTIVE),
                otherWorker, new WorkerSummary(otherWorker, "W-001", "First Worker", WorkerStatus.ACTIVE)));

        List<SalarySheetRowView> rows = service().salarySheet(companyId, yearMonth);

        assertThat(rows).extracting(SalarySheetRowView::workerCode).containsExactly("W-001", "W-002");
        SalarySheetRowView row = rows.get(1);
        assertThat(row.workerId()).isEqualTo(workerId);
        assertThat(row.workerName()).isEqualTo("Second Worker");
        assertThat(row.creditDaysCount()).isEqualTo(21);
        assertThat(row.totalGross()).isEqualByComparingTo("2100.01");
        assertThat(row.totalToFunds()).isEqualByComparingTo("87.01");
        assertThat(row.totalWorkerStatutory()).isEqualByComparingTo("252.01");
        assertThat(row.totalCompanyStatutory()).isEqualByComparingTo("42.01");
        assertThat(row.totalDeductions()).isEqualByComparingTo("20.51");
        assertThat(row.totalNet()).isEqualByComparingTo("1740.50");
        assertThat(row.pendingNet()).as("1657.598 rounds up on its own").isEqualByComparingTo("1657.60");
        assertThat(row.releasedNet()).isEqualByComparingTo("82.90");
        assertThat(rows.get(0).pendingNet()).isEqualByComparingTo("0.00");
        assertThat(rows.get(0).releasedNet()).isEqualByComparingTo("300.00");

        assertThat(row.earnings()).extracting(EarningAmountView::name).as("the component's name, not the payslip name")
                .containsExactly("Basic", "Statutory Bonus");
        assertThat(row.earnings().get(0).amount()).isEqualByComparingTo("1050.01");
        assertThat(row.earnings().get(1).goesTo()).isEqualTo(PayDestination.FUND);
        assertThat(row.earnings().get(1).amount()).isEqualByComparingTo("87.01");

        assertThat(row.statutory()).hasSize(2);
        SalarySheetRowView.Statutory workerPf = row.statutory().get(0);
        assertThat(workerPf.statutoryComponentId()).isEqualTo(employeePf);
        assertThat(workerPf.paidBy()).isEqualTo(PaidBy.WORKER);
        assertThat(workerPf.name()).isEqualTo("Employee Provident Fund");
        assertThat(workerPf.amount()).isEqualByComparingTo("252.01");
        SalarySheetRowView.Statutory companyEpf = row.statutory().get(1);
        assertThat(companyEpf.paidBy()).isEqualTo(PaidBy.COMPANY);
        assertThat(companyEpf.name()).isEqualTo("Employer EPF");
        assertThat(companyEpf.categoryCode()).isEqualTo("EPF");
        assertThat(companyEpf.amount()).isEqualByComparingTo("42.01");

        assertThat(rows.get(0).statutory()).isEmpty();
        assertThat(rows.get(0).earnings()).singleElement().extracting(EarningAmountView::amount)
                .isEqualTo(new BigDecimal("300.00"));
    }

    @Test
    void salarySheet_namesAMissingWorker_unknown() {
        when(companyLookup.exists(companyId)).thenReturn(true);
        when(payrollCredits.sumByWorker(companyId, payrollMonth, PAYABLE)).thenReturn(List.of(
                totals(workerId, 1L, "10", "0", "0", "0", "0", "10")));
        when(earningLines.sumByWorkerAndComponent(companyId, payrollMonth, PAYABLE)).thenReturn(List.of());
        when(payrollCredits.findPayStructureVersionIds(companyId, payrollMonth, PAYABLE)).thenReturn(List.of(version1));
        when(componentNames.read(any())).thenReturn(names());
        when(statutoryLines.sumByWorkerAndRate(companyId, payrollMonth, PAYABLE)).thenReturn(List.of());
        when(statutoryRates.details(anyCollection())).thenReturn(Map.of());
        when(workerLookup.getAll(any())).thenReturn(Map.of());

        assertThat(service().salarySheet(companyId, yearMonth)).singleElement().satisfies(row -> {
            assertThat(row.workerCode()).isEqualTo("Unknown");
            assertThat(row.workerName()).isEqualTo("Unknown worker");
        });
    }

    /**
     * Plan §18 AJ-17: the sheet sums the credits paid in the month, so January's sheet can count more days than January
     * has: 31 January days plus 2 December days credited after December's full close, each a day credit paid in
     * January (the day count of plan §18 AS-64, read by payroll month too).
     */
    @Test
    void salarySheet_readsThePayrollMonth_soItsCreditDaysCanExceedTheDaysInTheMonth() {
        when(companyLookup.exists(companyId)).thenReturn(true);
        when(payrollCredits.sumByWorker(companyId, payrollMonth, PAYABLE)).thenReturn(List.of(
                totals(workerId, 33L, "33000", "0", "0", "0", "0", "33000")));
        when(payrollCredits.countSalarySheetDays(companyId, payrollMonth)).thenReturn(List.of(days(workerId, 33L)));
        when(earningLines.sumByWorkerAndComponent(companyId, payrollMonth, PAYABLE)).thenReturn(List.of());
        when(payrollCredits.findPayStructureVersionIds(companyId, payrollMonth, PAYABLE)).thenReturn(List.of(version1));
        when(componentNames.read(any())).thenReturn(names());
        when(statutoryLines.sumByWorkerAndRate(companyId, payrollMonth, PAYABLE)).thenReturn(List.of());
        when(statutoryRates.details(anyCollection())).thenReturn(Map.of());
        when(workerLookup.getAll(any())).thenReturn(Map.of(
                workerId, new WorkerSummary(workerId, "W-001", "Test Worker", WorkerStatus.ACTIVE)));

        assertThat(service().salarySheet(companyId, yearMonth)).singleElement().satisfies(row -> {
            assertThat(row.creditDaysCount()).isEqualTo(33);
            assertThat(row.totalGross()).isEqualByComparingTo("33000.00");
        });
        verify(payrollCredits).sumByWorker(companyId, LocalDate.of(2026, 1, 1), PAYABLE);
        verify(payrollCredits).countSalarySheetDays(companyId, LocalDate.of(2026, 1, 1));
    }

    @Test
    void salarySheet_emptyMonth_runsNoLineQueries() {
        when(companyLookup.exists(companyId)).thenReturn(true);
        when(payrollCredits.sumByWorker(companyId, payrollMonth, PAYABLE)).thenReturn(List.of());

        assertThat(service().salarySheet(companyId, yearMonth)).isEmpty();
        verifyNoInteractions(earningLines, statutoryLines, componentNames, workerLookup);
        verify(payrollCredits, never()).countSalarySheetDays(any(), any());
    }

    @Test
    void salarySheet_unknownCompany_isNotFound() {
        when(companyLookup.exists(companyId)).thenReturn(false);

        assertThatThrownBy(() -> service().salarySheet(companyId, yearMonth))
                .isInstanceOf(ResourceNotFoundException.class);
        verifyNoInteractions(payrollCredits);
    }

    // =================================================================================================================
    // ECR / ESIC file - EPF and ESIC report fields, summed by the database
    // =================================================================================================================

    @Test
    void ecrEsicFile_groupsReportFieldsPerWorker_withUanAndEsicNumbers_roundedUp_inFileOrder() {
        UUID otherWorker = UUID.randomUUID();
        when(companyLookup.exists(companyId)).thenReturn(true);
        when(statutoryLines.sumByWorkerAndReportField(companyId, payrollMonth, PAYABLE, List.of("EPF", "ESIC")))
                .thenReturn(List.of(
                        fieldTotal(workerId, "ESIC", "ESIC file: employer share", PaidBy.COMPANY, "2100", "68.251"),
                        fieldTotal(workerId, "EPF", "ECR: employer EPF", PaidBy.COMPANY, "2100.001", "77.071"),
                        fieldTotal(workerId, "ESIC", "ESIC file: IP share", PaidBy.WORKER, "2100", "15.751"),
                        fieldTotal(workerId, "EPF", "ECR: employee share", PaidBy.WORKER, "2100.001", "252.001"),
                        fieldTotal(otherWorker, "EPF", "ECR: employee share", PaidBy.WORKER, "300", "36")));
        when(workerLookup.getAll(any())).thenReturn(Map.of(
                workerId, new WorkerSummary(workerId, "W-002", "Second Worker", WorkerStatus.ACTIVE),
                otherWorker, new WorkerSummary(otherWorker, "W-001", "First Worker", WorkerStatus.ACTIVE)));
        when(workerLookup.statutoryDetails(any())).thenReturn(Map.of(
                workerId, new WorkerStatutorySummary("100200300400", "3100200300")));

        List<EcrEsicRowView> rows = service().ecrEsicFile(companyId, yearMonth);

        assertThat(rows).extracting(EcrEsicRowView::workerCode).containsExactly("W-001", "W-002");
        assertThat(rows.get(0).uanNumber()).as("no statutory details on file").isNull();
        assertThat(rows.get(0).esicNumber()).isNull();
        EcrEsicRowView row = rows.get(1);
        assertThat(row.workerName()).isEqualTo("Second Worker");
        assertThat(row.uanNumber()).isEqualTo("100200300400");
        assertThat(row.esicNumber()).isEqualTo("3100200300");
        assertThat(row.fields()).extracting(EcrEsicRowView.Field::reportField).as("EPF then ESIC, worker share first")
                .containsExactly("ECR: employee share", "ECR: employer EPF", "ESIC file: IP share",
                        "ESIC file: employer share");
        EcrEsicRowView.Field employeeShare = row.fields().get(0);
        assertThat(employeeShare.categoryCode()).isEqualTo("EPF");
        assertThat(employeeShare.paidBy()).isEqualTo(PaidBy.WORKER);
        assertThat(employeeShare.wages()).isEqualByComparingTo("2100.01");
        assertThat(employeeShare.amount()).isEqualByComparingTo("252.01");
        assertThat(row.fields().get(3).wages()).isEqualByComparingTo("2100.00");
        assertThat(row.fields().get(3).amount()).isEqualByComparingTo("68.26");
    }

    @Test
    void ecrEsicFile_emptyMonth_runsNoWorkerLookups() {
        when(companyLookup.exists(companyId)).thenReturn(true);
        when(statutoryLines.sumByWorkerAndReportField(companyId, payrollMonth, PAYABLE, List.of("EPF", "ESIC")))
                .thenReturn(List.of());

        assertThat(service().ecrEsicFile(companyId, yearMonth)).isEmpty();
        verify(statutoryLines).sumByWorkerAndReportField(companyId, LocalDate.of(2026, 1, 1), PAYABLE,
                List.of("EPF", "ESIC"));
        verifyNoInteractions(workerLookup);
    }

    @Test
    void ecrEsicFile_unknownCompany_isNotFound() {
        when(companyLookup.exists(companyId)).thenReturn(false);

        assertThatThrownBy(() -> service().ecrEsicFile(companyId, yearMonth))
                .isInstanceOf(ResourceNotFoundException.class);
        verifyNoInteractions(statutoryLines);
    }

    // =================================================================================================================
    // Month-end rounding
    // =================================================================================================================

    @Test
    void roundUpAtMonthEnd_roundsARemainderUp_movesANegativeTowardZero_andReadsNullAsZero() {
        assertThat(PayrollReportService.roundUpAtMonthEnd(new BigDecimal("10.0051"))).isEqualByComparingTo("10.01");
        assertThat(PayrollReportService.roundUpAtMonthEnd(new BigDecimal("10.0005"))).isEqualByComparingTo("10.01");
        assertThat(PayrollReportService.roundUpAtMonthEnd(new BigDecimal("1083.333330"))).isEqualByComparingTo("1083.34");
        assertThat(PayrollReportService.roundUpAtMonthEnd(new BigDecimal("10.000000"))).isEqualByComparingTo("10.00");
        assertThat(PayrollReportService.roundUpAtMonthEnd(new BigDecimal("-10.004"))).isEqualByComparingTo("-10.00");
        assertThat(PayrollReportService.roundUpAtMonthEnd(null)).isEqualByComparingTo("0.00");
        assertThat(PayrollReportService.roundUpAtMonthEnd(new BigDecimal("1.5")).scale()).isEqualTo(2);
    }

    /**
     * Step 1f review: a full Salary month is exactly the salary on the payslip. Each day line keeps 6 decimals, so a
     * ₹15,000 Salary over October's 31 days sums to 15000.000008 (Basic 50% 7500.000004, HRA and Conveyance
     * 3750.000002 each); the leftovers of the day rounding must not round the month up by a paisa.
     */
    @Test
    void roundUpAtMonthEnd_theLeftoversOfSixDecimalDayLines_neverRoundAFullMonthUpByAPaisa() {
        BigDecimal day = new BigDecimal("15000").divide(new BigDecimal("31"), 6, RoundingMode.HALF_UP); // 483.870968
        BigDecimal month = day.multiply(new BigDecimal("31"));
        assertThat(month).isEqualByComparingTo("15000.000008");
        assertThat(PayrollReportService.roundUpAtMonthEnd(month)).isEqualByComparingTo("15000.00");
        assertThat(PayrollReportService.roundUpAtMonthEnd(new BigDecimal("7500.000004"))).isEqualByComparingTo("7500.00");
        assertThat(PayrollReportService.roundUpAtMonthEnd(new BigDecimal("3750.000002"))).isEqualByComparingTo("3750.00");
        // 310 day lines (10 components x 31 days), each off by the most 6-decimal rounding allows, still round right.
        assertThat(PayrollReportService.roundUpAtMonthEnd(new BigDecimal("15000.000155"))).isEqualByComparingTo("15000.00");
    }

    // =================================================================================================================
    // Aggregate rows (what Spring Data fills from the queries' column aliases)
    // =================================================================================================================

    /** A worker's totals with every credit still PENDING (a Salary month not released yet). */
    private static WorkerTotals totals(UUID workerId, Long creditDays, String gross, String fund,
                                       String workerStatutory, String companyStatutory, String deductions,
                                       String net) {
        return totals(workerId, creditDays, gross, fund, workerStatutory, companyStatutory, deductions, net, net,
                "0", creditDays);
    }

    private static WorkerTotals totals(UUID workerId, Long creditDays, String gross, String fund,
                                       String workerStatutory, String companyStatutory, String deductions,
                                       String net, String pendingNet, String releasedNet, Long pendingCredits) {
        return new WorkerTotals() {
            @Override public UUID getWorkerId() { return workerId; }
            @Override public Long getCreditDays() { return creditDays; }
            @Override public BigDecimal getGross() { return new BigDecimal(gross); }
            @Override public BigDecimal getFundTotal() { return new BigDecimal(fund); }
            @Override public BigDecimal getWorkerStatutory() { return new BigDecimal(workerStatutory); }
            @Override public BigDecimal getCompanyStatutory() { return new BigDecimal(companyStatutory); }
            @Override public BigDecimal getDeductions() { return new BigDecimal(deductions); }
            @Override public BigDecimal getNet() { return new BigDecimal(net); }
            @Override public BigDecimal getPendingNet() { return new BigDecimal(pendingNet); }
            @Override public BigDecimal getReleasedNet() { return new BigDecimal(releasedNet); }
            @Override public Long getPendingCredits() { return pendingCredits; }
        };
    }

    /** A worker's salary sheet days (plan §18 AS-64). */
    private static WorkerDays days(UUID workerId, Long days) {
        return new WorkerDays() {
            @Override public UUID getWorkerId() { return workerId; }
            @Override public Long getCreditDays() { return days; }
        };
    }

    private static WorkerComponentTotal componentTotal(UUID workerId, UUID componentId, PaySection section,
                                                       PayDestination goesTo, String amount) {
        return new WorkerComponentTotal() {
            @Override public UUID getWorkerId() { return workerId; }
            @Override public UUID getPayComponentId() { return componentId; }
            @Override public PaySection getSection() { return section; }
            @Override public PayDestination getGoesTo() { return goesTo; }
            @Override public BigDecimal getAmount() { return new BigDecimal(amount); }
        };
    }

    private static WorkerRateTotal rateTotal(UUID workerId, UUID componentId, UUID rateId, PaidBy paidBy,
                                             String amount, int lastDayOfJanuary) {
        return new WorkerRateTotal() {
            @Override public UUID getWorkerId() { return workerId; }
            @Override public UUID getStatutoryComponentId() { return componentId; }
            @Override public UUID getStatutoryComponentRateId() { return rateId; }
            @Override public PaidBy getPaidBy() { return paidBy; }
            @Override public BigDecimal getAmount() { return new BigDecimal(amount); }
            @Override public LocalDate getLastCreditDate() { return LocalDate.of(2026, 1, lastDayOfJanuary); }
        };
    }

    private static WorkerReportFieldTotal fieldTotal(UUID workerId, String categoryCode, String reportField,
                                                     PaidBy paidBy, String wages, String amount) {
        return new WorkerReportFieldTotal() {
            @Override public UUID getWorkerId() { return workerId; }
            @Override public String getCategoryCode() { return categoryCode; }
            @Override public String getReportField() { return reportField; }
            @Override public PaidBy getPaidBy() { return paidBy; }
            @Override public BigDecimal getWages() { return new BigDecimal(wages); }
            @Override public BigDecimal getAmount() { return new BigDecimal(amount); }
        };
    }
}
