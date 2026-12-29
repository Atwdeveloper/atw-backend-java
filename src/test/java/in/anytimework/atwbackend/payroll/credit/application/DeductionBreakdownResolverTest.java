package in.anytimework.atwbackend.payroll.credit.application;

import in.anytimework.atwbackend.payroll.application.lookup.DeductionAmount;
import in.anytimework.atwbackend.payroll.credit.application.DeductionBreakdownResolver.DeductionTotal;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditDeduction;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditDeductionRepository;
import in.anytimework.atwbackend.payroll.deduction.application.DeductionTypeNames;
import in.anytimework.atwbackend.payroll.deduction.domain.DeductionType;
import in.anytimework.atwbackend.payroll.deduction.domain.DeductionTypeRepository;
import in.anytimework.atwbackend.payroll.domain.WorkerDeduction;
import in.anytimework.atwbackend.payroll.domain.WorkerDeductionRepository;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Pure unit tests (no Spring, no DB) for {@link DeductionBreakdownResolver} - confirms it reads back the
 * stored, per-credit {@link PayrollCreditDeduction} lines rather than re-deriving "what's currently
 * active" (the bug this class exists to avoid - see its own Javadoc), and that the pay slip's per-deduction
 * totals carry the type's payslip name and the deduction's reason.
 */
class DeductionBreakdownResolverTest {

    private final PayrollCreditDeductionRepository creditDeductions = mock(PayrollCreditDeductionRepository.class);
    private final WorkerDeductionRepository deductions = mock(WorkerDeductionRepository.class);
    private final DeductionTypeNames typeNames = mock(DeductionTypeNames.class);
    private final DeductionTypeRepository deductionTypes = mock(DeductionTypeRepository.class);

    private static final UUID FOOD = UUID.randomUUID();
    private static final UUID TRAVEL = UUID.randomUUID();

    private DeductionBreakdownResolver resolver() {
        when(typeNames.of(any())).thenReturn(Map.of(FOOD, "Food", TRAVEL, "Travel"));
        return new DeductionBreakdownResolver(creditDeductions, deductions, typeNames, deductionTypes);
    }

    private WorkerDeduction workerDeduction(UUID id, UUID type, boolean recurring, String reason) {
        WorkerDeduction deduction = new WorkerDeduction(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), type,
                false, new BigDecimal("50.00"), recurring, java.time.LocalDate.of(2026, 11, 1), null, UUID.randomUUID(),
                reason);
        ReflectionTestUtils.setField(deduction, "id", id);
        return deduction;
    }

    private static DeductionType deductionType(UUID id, String name, String payslipName) {
        DeductionType type = new DeductionType(name, payslipName, false, 1);
        ReflectionTestUtils.setField(type, "id", id);
        return type;
    }

    @Test
    void resolveForCredit_returnsEmpty_whenNoLinesExist() {
        UUID creditId = UUID.randomUUID();
        when(creditDeductions.findByPayrollCreditIdIn(List.of(creditId))).thenReturn(List.of());

        assertThat(resolver().resolveForCredit(creditId)).isEmpty();
    }

    @Test
    void resolveForCredits_runsNoQuery_forNoCredits() {
        assertThat(resolver().resolveForCredits(List.of())).isEmpty();
        verifyNoInteractions(creditDeductions, deductions);
    }

    @Test
    void resolveForCredit_returnsTheActualAppliedAmount_notTheDeductionsNominalAmount_withItsTypeAndReason() {
        UUID creditId = UUID.randomUUID();
        UUID deductionId = UUID.randomUUID();
        // The stored line's amount (18.75) is deliberately different from the WorkerDeduction's own nominal
        // amount (50.00) - it is the capped figure the credit writer actually applied.
        when(creditDeductions.findByPayrollCreditIdIn(List.of(creditId)))
                .thenReturn(List.of(new PayrollCreditDeduction(creditId, deductionId, new BigDecimal("18.75"))));
        when(deductions.findAllById(List.of(deductionId)))
                .thenReturn(List.of(workerDeduction(deductionId, FOOD, true, "Daily canteen charge")));

        List<DeductionAmount> result = resolver().resolveForCredit(creditId);

        assertThat(result).hasSize(1);
        DeductionAmount line = result.get(0);
        assertThat(line.deductionId()).isEqualTo(deductionId);
        assertThat(line.deductionTypeId()).isEqualTo(FOOD);
        assertThat(line.deductionTypeName()).isEqualTo("Food");
        assertThat(line.amount()).isEqualByComparingTo("18.75");
        assertThat(line.recurring()).isTrue();
        assertThat(line.reason()).isEqualTo("Daily canteen charge");
    }

    @Test
    void resolveForCredits_groupsLinesByCredit_inOneBatch() {
        UUID creditA = UUID.randomUUID();
        UUID creditB = UUID.randomUUID();
        UUID deductionA = UUID.randomUUID();
        UUID deductionB = UUID.randomUUID();
        when(creditDeductions.findByPayrollCreditIdIn(List.of(creditA, creditB))).thenReturn(List.of(
                new PayrollCreditDeduction(creditA, deductionA, new BigDecimal("10.00")),
                new PayrollCreditDeduction(creditB, deductionB, new BigDecimal("20.00"))));
        when(deductions.findAllById(List.of(deductionA, deductionB))).thenReturn(List.of(
                workerDeduction(deductionA, FOOD, true, "food"),
                workerDeduction(deductionB, TRAVEL, false, "travel")));

        Map<UUID, List<DeductionAmount>> byCredit = resolver().resolveForCredits(List.of(creditA, creditB));

        assertThat(byCredit.get(creditA)).hasSize(1);
        assertThat(byCredit.get(creditA).get(0).amount()).isEqualByComparingTo("10.00");
        assertThat(byCredit.get(creditB)).hasSize(1);
        assertThat(byCredit.get(creditB).get(0).amount()).isEqualByComparingTo("20.00");
        assertThat(byCredit.get(creditB).get(0).deductionTypeName()).isEqualTo("Travel");
    }

    @Test
    void totalsForCredits_sumsEachDeductionAcrossCredits_inFirstTakenOrder_withPayslipNameAndReason() {
        UUID day1 = UUID.randomUUID();
        UUID day2 = UUID.randomUUID();
        UUID canteen = UUID.randomUUID();
        UUID bus = UUID.randomUUID();
        // The repository returns the lines in no particular order: bus (first taken on day 2) comes back first.
        when(creditDeductions.findByPayrollCreditIdIn(List.of(day1, day2))).thenReturn(List.of(
                new PayrollCreditDeduction(day2, bus, new BigDecimal("15.000000")),
                new PayrollCreditDeduction(day2, canteen, new BigDecimal("10.250000")),
                new PayrollCreditDeduction(day1, canteen, new BigDecimal("10.250001"))));
        when(deductions.findAllById(anyCollection())).thenReturn(List.of(
                workerDeduction(canteen, FOOD, true, "Daily canteen charge"),
                workerDeduction(bus, TRAVEL, false, "Bus pass")));
        when(deductionTypes.findAllById(anyCollection())).thenReturn(List.of(
                deductionType(FOOD, "Food", "Canteen"),
                deductionType(TRAVEL, "Travel", "  ")));

        List<DeductionTotal> totals = resolver().totalsForCredits(List.of(day1, day2));

        assertThat(totals).hasSize(2);
        DeductionTotal first = totals.get(0);
        assertThat(first.deductionId()).isEqualTo(canteen);
        assertThat(first.deductionTypeId()).isEqualTo(FOOD);
        assertThat(first.payslipName()).isEqualTo("Canteen");
        assertThat(first.reason()).isEqualTo("Daily canteen charge");
        assertThat(first.amount()).isEqualByComparingTo("20.500001"); // exact: the caller rounds
        DeductionTotal second = totals.get(1);
        assertThat(second.deductionId()).isEqualTo(bus);
        assertThat(second.payslipName()).as("a blank payslip name falls back to the type's name").isEqualTo("Travel");
        assertThat(second.reason()).isEqualTo("Bus pass");
        assertThat(second.amount()).isEqualByComparingTo("15");
    }

    @Test
    void totalsForCredits_isEmpty_whenNothingWasDeducted() {
        UUID creditId = UUID.randomUUID();
        when(creditDeductions.findByPayrollCreditIdIn(List.of(creditId))).thenReturn(List.of());

        assertThat(resolver().totalsForCredits(List.of(creditId))).isEmpty();
        verifyNoInteractions(deductions, deductionTypes);
    }
}
