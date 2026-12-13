package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.company.application.lookup.CompanyLookupService;
import in.anytimework.atwbackend.company.application.lookup.CompanySummary;
import in.anytimework.atwbackend.payroll.domain.CreditType;
import in.anytimework.atwbackend.payroll.domain.PayrollCredit;
import in.anytimework.atwbackend.payroll.domain.PayrollCreditRepository;
import in.anytimework.atwbackend.worker.application.lookup.WorkerLookupService;
import in.anytimework.atwbackend.worker.application.lookup.WorkerSummary;
import in.anytimework.atwbackend.worker.domain.WorkerStatus;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Pure unit tests (no Spring, no DB) for {@link PayrollReportService} - specifically the Sec 9.1 month-end
 * rounding rule this phase ADDS: "Daily figures are kept to the paisa and rounded once at month end, per
 * worker, upward." Every {@link PayrollCredit} row already carries full 6dp precision (never rounded per
 * credit - see that entity's own Javadoc); THIS class's job is the one place that rounding is finally
 * applied, to the monthly aggregate totals only, using {@link java.math.RoundingMode#CEILING} ("upward"),
 * never {@code HALF_UP} - the two differ whenever a non-terminating remainder is smaller than half a paisa,
 * which {@code HALF_UP} would truncate away and {@code CEILING} still rounds up. Day-wise/per-credit figures
 * (a payslip's own {@code lineItems}, the earning calendar's rows) are never "month end" themselves and so
 * deliberately keep full, unrounded precision - confirmed here too.
 */
class PayrollReportServiceTest {

    private final PayrollCreditRepository payrollCredits = mock(PayrollCreditRepository.class);
    private final WorkerLookupService workerLookup = mock(WorkerLookupService.class);
    private final CompanyLookupService companyLookup = mock(CompanyLookupService.class);
    private final DeductionBreakdownResolver deductionBreakdown = mock(DeductionBreakdownResolver.class);

    private final UUID workerId = UUID.randomUUID();
    private final UUID companyId = UUID.randomUUID();
    private final YearMonth yearMonth = YearMonth.of(2026, 1);

    private PayrollReportService service() {
        return new PayrollReportService(payrollCredits, workerLookup, companyLookup, deductionBreakdown);
    }

    /**
     * Every money field carries a deliberate tiny remainder beyond 2dp (a trailing {@code ...0001} at the
     * 6th decimal) - just enough that {@code CEILING} and {@code HALF_UP} disagree (HALF_UP truncates such a
     * small remainder away; CEILING always rounds any nonzero remainder up), so a test asserting the
     * {@code CEILING} value would NOT also pass under the old/wrong rounding mode by coincidence.
     */
    private PayrollCredit oneCreditWithTinyRemainderEverywhere() {
        PayrollCredit credit = new PayrollCredit(UUID.randomUUID(), workerId, companyId, null, LocalDate.of(2026, 1, 10), CreditType.DAY,
                new BigDecimal("100.000001"), new BigDecimal("50.000001"), new BigDecimal("25.000001"),
                new BigDecimal("18.335001"), new BigDecimal("4.165001"), new BigDecimal("2.500001"),
                new BigDecimal("6.000001"), new BigDecimal("0.375001"), new BigDecimal("6.500001"),
                new BigDecimal("1.625001"), new BigDecimal("2.405001"), BigDecimal.ZERO,
                new BigDecimal("93.625001"), null);
        // Every real PayrollCredit read back from the repository already has an id (Hibernate assigns one on
        // insert) - earningCalendar's own deduction-breakdown lookup keys off it, so this fixture needs one too.
        ReflectionTestUtils.setField(credit, "id", UUID.randomUUID());
        return credit;
    }

    private void stubWorker() {
        when(workerLookup.get(workerId)).thenReturn(new WorkerSummary(workerId, "W-001", "Test Worker", WorkerStatus.ACTIVE));
    }

    // =================================================================================================
    // payslip
    // =================================================================================================

    @Test
    void payslip_roundsAggregateTotalsUpward_toThePaisa_neverHalfUp() {
        stubWorker();
        PayrollCredit credit = oneCreditWithTinyRemainderEverywhere();
        when(payrollCredits.findByWorkerIdAndCreditDateBetweenOrderByCreditDateAsc(workerId, yearMonth.atDay(1), yearMonth.atEndOfMonth()))
                .thenReturn(List.of(credit));

        PayslipView view = service().payslip(workerId, yearMonth);

        // Every total below would be the "...00" figure (not "...01") under HALF_UP, since 0.000001 is far
        // below the half-paisa threshold HALF_UP would need to round up - CEILING rounds it up regardless.
        assertThat(view.totalGrossEarning()).isEqualByComparingTo("100.01");
        assertThat(view.totalBasic()).isEqualByComparingTo("50.01");
        assertThat(view.totalHra()).isEqualByComparingTo("25.01");
        assertThat(view.totalConveyance()).isEqualByComparingTo("18.34");
        assertThat(view.totalBonus()).isEqualByComparingTo("4.17");
        assertThat(view.totalEl()).isEqualByComparingTo("2.51");
        assertThat(view.totalEmployeePf()).isEqualByComparingTo("6.01");
        assertThat(view.totalEmployeeEsic()).isEqualByComparingTo("0.38");
        assertThat(view.totalEmployerPf()).isEqualByComparingTo("6.51");
        assertThat(view.totalEmployerEsic()).isEqualByComparingTo("1.63");
        assertThat(view.totalGratuity()).isEqualByComparingTo("2.41");
        assertThat(view.totalNet()).isEqualByComparingTo("93.63");
    }

    @Test
    void payslip_lineItems_keepFullSixDecimalPrecision_neverRounded() {
        stubWorker();
        PayrollCredit credit = oneCreditWithTinyRemainderEverywhere();
        when(payrollCredits.findByWorkerIdAndCreditDateBetweenOrderByCreditDateAsc(workerId, yearMonth.atDay(1), yearMonth.atEndOfMonth()))
                .thenReturn(List.of(credit));

        PayslipView view = service().payslip(workerId, yearMonth);

        assertThat(view.lineItems()).hasSize(1);
        assertThat(view.lineItems().get(0).netAmount()).isEqualByComparingTo("93.625001");
        assertThat(view.lineItems().get(0).grossEarning()).isEqualByComparingTo("100.000001");
    }

    @Test
    void payslip_sumOfTwoCredits_stillRoundsUpward_evenWhenTheRemainderIsTinier() {
        stubWorker();
        // Two credits whose net sums to 187.250002 - truncates to 187.25 under HALF_UP (3rd decimal is 0),
        // but CEILING must still push it up to 187.26 since the remainder past 2dp is nonzero.
        PayrollCredit c1 = oneCreditWithTinyRemainderEverywhere();
        PayrollCredit c2 = oneCreditWithTinyRemainderEverywhere();
        when(payrollCredits.findByWorkerIdAndCreditDateBetweenOrderByCreditDateAsc(workerId, yearMonth.atDay(1), yearMonth.atEndOfMonth()))
                .thenReturn(List.of(c1, c2));

        PayslipView view = service().payslip(workerId, yearMonth);

        assertThat(view.totalNet()).isEqualByComparingTo("187.26");
    }

    // =================================================================================================
    // salarySheet
    // =================================================================================================

    @Test
    void salarySheet_roundsEachWorkerRowUpward_toThePaisa() {
        PayrollCredit credit = oneCreditWithTinyRemainderEverywhere();
        when(companyLookup.exists(companyId)).thenReturn(true);
        when(payrollCredits.findByCompanyIdAndCreditDateBetweenOrderByCreditDateAsc(companyId, yearMonth.atDay(1), yearMonth.atEndOfMonth()))
                .thenReturn(List.of(credit));
        when(workerLookup.getAll(any())).thenReturn(Map.of(workerId, new WorkerSummary(workerId, "W-001", "Test Worker", WorkerStatus.ACTIVE)));

        List<SalarySheetRowView> rows = service().salarySheet(companyId, yearMonth);

        assertThat(rows).hasSize(1);
        SalarySheetRowView row = rows.get(0);
        assertThat(row.creditDaysCount()).isEqualTo(1);
        assertThat(row.totalGrossEarning()).isEqualByComparingTo("100.01");
        assertThat(row.totalEmployeePf()).isEqualByComparingTo("6.01");
        assertThat(row.totalNet()).isEqualByComparingTo("93.63");
    }

    // =================================================================================================
    // ecrEsicFile
    // =================================================================================================

    @Test
    void ecrEsicFile_roundsPfAndEsicTotalsUpward_toThePaisa() {
        PayrollCredit credit = oneCreditWithTinyRemainderEverywhere();
        when(companyLookup.exists(companyId)).thenReturn(true);
        when(payrollCredits.findByCompanyIdAndCreditDateBetweenOrderByCreditDateAsc(companyId, yearMonth.atDay(1), yearMonth.atEndOfMonth()))
                .thenReturn(List.of(credit));
        when(workerLookup.getAll(any())).thenReturn(Map.of(workerId, new WorkerSummary(workerId, "W-001", "Test Worker", WorkerStatus.ACTIVE)));

        List<EcrEsicRowView> rows = service().ecrEsicFile(companyId, yearMonth);

        assertThat(rows).hasSize(1);
        EcrEsicRowView row = rows.get(0);
        assertThat(row.totalEmployeePf()).isEqualByComparingTo("6.01");
        assertThat(row.totalEmployerPf()).isEqualByComparingTo("6.51");
        assertThat(row.totalEmployeeEsic()).isEqualByComparingTo("0.38");
        assertThat(row.totalEmployerEsic()).isEqualByComparingTo("1.63");
    }

    // =================================================================================================
    // earningCalendar - day-wise, deliberately NEVER rounded (a single day is never "month end").
    // =================================================================================================

    @Test
    void earningCalendar_rowsKeepFullSixDecimalPrecision_neverRounded() {
        PayrollCredit credit = oneCreditWithTinyRemainderEverywhere();
        when(payrollCredits.findByWorkerIdAndCreditDateBetweenOrderByCreditDateAsc(workerId, yearMonth.atDay(1), yearMonth.atEndOfMonth()))
                .thenReturn(List.of(credit));
        when(deductionBreakdown.resolveForCredits(any())).thenReturn(Map.of());
        when(companyLookup.getExisting(any())).thenReturn(Map.of(companyId, new CompanySummary(companyId, "C-001", "Test Company", null)));

        List<EarningCalendarRowView> rows = service().earningCalendar(workerId, yearMonth);

        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).gross()).isEqualByComparingTo("100.000001");
        assertThat(rows.get(0).net()).isEqualByComparingTo("93.625001");
    }
}
