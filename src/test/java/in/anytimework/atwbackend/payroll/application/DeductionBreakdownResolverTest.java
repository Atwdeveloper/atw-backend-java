package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.payroll.application.lookup.DeductionAmount;
import in.anytimework.atwbackend.payroll.deduction.application.DeductionTypeNames;
import in.anytimework.atwbackend.payroll.domain.PayrollCreditDeduction;
import in.anytimework.atwbackend.payroll.domain.PayrollCreditDeductionRepository;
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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Pure unit tests (no Spring, no DB) for {@link DeductionBreakdownResolver} - confirms it reads back the
 * stored, per-credit {@link PayrollCreditDeduction} snapshot rather than re-deriving "what's currently
 * active" (the bug this class exists to avoid - see its own Javadoc).
 */
class DeductionBreakdownResolverTest {

    private final PayrollCreditDeductionRepository creditDeductions = mock(PayrollCreditDeductionRepository.class);
    private final WorkerDeductionRepository deductions = mock(WorkerDeductionRepository.class);
    private final DeductionTypeNames typeNames = mock(DeductionTypeNames.class);

    private static final UUID FOOD = UUID.randomUUID();
    private static final UUID TRAVEL = UUID.randomUUID();

    private DeductionBreakdownResolver resolver() {
        when(typeNames.of(any())).thenReturn(Map.of(FOOD, "Food", TRAVEL, "Travel"));
        return new DeductionBreakdownResolver(creditDeductions, deductions, typeNames);
    }

    private WorkerDeduction workerDeduction(UUID id, UUID type, boolean recurring, String reason) {
        WorkerDeduction deduction = new WorkerDeduction(UUID.randomUUID(), UUID.randomUUID(), null, type, false,
                new BigDecimal("50.00"), recurring, UUID.randomUUID(), reason);
        ReflectionTestUtils.setField(deduction, "id", id);
        return deduction;
    }

    @Test
    void resolveForCredit_returnsEmpty_whenNoLinesExist() {
        UUID creditId = UUID.randomUUID();
        when(creditDeductions.findByPayrollCreditIdIn(List.of(creditId))).thenReturn(List.of());

        assertThat(resolver().resolveForCredit(creditId)).isEmpty();
    }

    @Test
    void resolveForCredit_returnsTheActualAppliedAmount_notTheDeductionsNominalAmount_withItsTypeAndReason() {
        UUID creditId = UUID.randomUUID();
        UUID deductionId = UUID.randomUUID();
        // The stored line's amount (18.75) is deliberately different from the WorkerDeduction's own nominal
        // amount (50.00) - it is the proportionally-capped figure PayrollCreditService actually applied.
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
}
