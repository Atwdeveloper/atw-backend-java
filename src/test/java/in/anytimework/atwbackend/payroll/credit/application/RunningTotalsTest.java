package in.anytimework.atwbackend.payroll.credit.application;

import in.anytimework.atwbackend.payroll.credit.domain.PayrollRunningTotal;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollRunningTotalRepository;
import in.anytimework.atwbackend.payroll.engine.BenefitPayout;
import in.anytimework.atwbackend.payroll.engine.PayResult;
import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.beans.BeanUtils;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link RunningTotals}: a worker's running totals for one month (plan §9.5, §18 AI-13/AI-14). {@code lock} creates the
 * missing rows and locks them, always in the same order, so two credits of the same worker and month queue up instead
 * of both using the same headroom; {@code peek} only reads (a HELD trial credit); only locked totals can grow, and
 * only locked totals take a correction's signed lines ({@code applySigned}, plan §18 AS: netted per row, never below
 * zero). The repository is a Mockito mock and the rows are real {@link PayrollRunningTotal} entities, so the tests see
 * exactly what the transaction would save. No Spring, no database.
 */
class RunningTotalsTest {

    private static final UUID WORKER = UUID.fromString("5a9d1c7e-0000-4000-8000-000000000001");
    private static final YearMonth NOVEMBER = YearMonth.of(2026, 11);
    private static final LocalDate FIRST_OF_NOVEMBER = LocalDate.of(2026, 11, 1);
    /**
     * Two statutory rows whose order differs between {@link UUID#compareTo} (signed numbers: this one's first half is
     * negative) and their text ("8..." sorts after "1..."). Postgres orders uuids like their text.
     */
    private static final UUID HIGH = UUID.fromString("80000000-0000-4000-8000-000000000001");
    private static final UUID LOW = UUID.fromString("10000000-0000-4000-8000-000000000001");
    private static final UUID EMPLOYER_EPF = UUID.fromString("20000000-0000-4000-8000-000000000001");

    private final PayrollRunningTotalRepository repository = mock(PayrollRunningTotalRepository.class);
    private final RunningTotals runningTotals = new RunningTotals(repository);

    /** A saved running-total row (the entity has no public constructor: JPA creates it). */
    private static PayrollRunningTotal row(UUID componentId, String baseUsed, String amountUsed) {
        PayrollRunningTotal total = BeanUtils.instantiateClass(PayrollRunningTotal.class);
        ReflectionTestUtils.setField(total, "id", UUID.randomUUID());
        ReflectionTestUtils.setField(total, "workerId", WORKER);
        ReflectionTestUtils.setField(total, "periodMonth", FIRST_OF_NOVEMBER);
        ReflectionTestUtils.setField(total, "statutoryComponentId", componentId);
        ReflectionTestUtils.setField(total, "baseUsed", new BigDecimal(baseUsed));
        ReflectionTestUtils.setField(total, "amountUsed", new BigDecimal(amountUsed));
        return total;
    }

    /** An engine result that has only these statutory rows. */
    private static PayResult resultWithRows(PayResult.StatutoryRow... rows) {
        BigDecimal zero = BigDecimal.ZERO;
        PayResult.Totals totals = new PayResult.Totals(zero, zero, zero, zero, zero, zero, zero, zero, zero, zero,
                zero, zero);
        return new PayResult(null, zero, zero, zero, false, false, BenefitPayout.WITH_EACH_CREDIT, List.of(),
                List.of(rows), totals, null, List.of(), List.of());
    }

    private static PayResult.StatutoryRow statutoryRow(UUID componentId, PaidBy paidBy, String base, String amount) {
        UUID category = UUID.fromString("c0000000-0000-4000-8000-000000000001");
        return new PayResult.StatutoryRow(category, "EPF", "EPF", componentId, "row", paidBy, new BigDecimal(base),
                new BigDecimal("12"), new BigDecimal(amount), null);
    }

    // ---- lock ---------------------------------------------------------------------------------------------------

    @Test
    void lock_createsTheMissingRowsInTheirTextOrder_thenLocksThemAll() {
        runningTotals.lock(WORKER, NOVEMBER, List.of(HIGH, LOW, HIGH));

        InOrder order = inOrder(repository);
        order.verify(repository).insertIfMissing(WORKER, FIRST_OF_NOVEMBER, LOW);
        order.verify(repository).insertIfMissing(WORKER, FIRST_OF_NOVEMBER, HIGH);
        order.verify(repository).lockAll(WORKER, FIRST_OF_NOVEMBER, List.of(LOW, HIGH));
        verify(repository, times(2)).insertIfMissing(any(), any(), any());
        verify(repository, never()).findByWorkerIdAndPeriodMonthAndStatutoryComponentIdIn(any(), any(), any());
    }

    @Test
    void lock_givesWhatEachRowAlreadyTookThisMonth() {
        when(repository.lockAll(WORKER, FIRST_OF_NOVEMBER, List.of(LOW, HIGH)))
                .thenReturn(List.of(row(LOW, "14583.33", "1750"), row(HIGH, "0", "0")));

        RunningTotals.Month month = runningTotals.lock(WORKER, NOVEMBER, List.of(HIGH, LOW));

        assertThat(month.already()).hasSize(2);
        assertThat(month.already().get(LOW)).isEqualByComparingTo("1750");
        assertThat(month.already().get(HIGH)).isEqualByComparingTo("0");
    }

    @Test
    void lock_withNoCappedRows_readsNothing() {
        RunningTotals.Month month = runningTotals.lock(WORKER, NOVEMBER, List.of());

        assertThat(month.already()).isEmpty();
        verifyNoInteractions(repository);
    }

    // ---- peek ---------------------------------------------------------------------------------------------------

    @Test
    void peek_readsTheRows_withoutCreatingOrLockingThem() {
        when(repository.findByWorkerIdAndPeriodMonthAndStatutoryComponentIdIn(WORKER, FIRST_OF_NOVEMBER,
                Set.of(LOW, HIGH))).thenReturn(List.of(row(LOW, "14583.33", "1750")));

        RunningTotals.Month month = runningTotals.peek(WORKER, NOVEMBER, List.of(HIGH, LOW));

        assertThat(month.already()).hasSize(1);
        assertThat(month.already().get(LOW)).isEqualByComparingTo("1750");
        verify(repository, never()).insertIfMissing(any(), any(), any());
        verify(repository, never()).lockAll(any(), any(), any());
    }

    @Test
    void peek_withNoCappedRows_readsNothing() {
        assertThat(runningTotals.peek(WORKER, NOVEMBER, List.of()).already()).isEmpty();
        verifyNoInteractions(repository);
    }

    // ---- add ----------------------------------------------------------------------------------------------------

    @Test
    void add_isRefusedOnTotalsThatWereOnlyPeekedAt() {
        PayrollRunningTotal pf = row(LOW, "14583.33", "1750");
        when(repository.findByWorkerIdAndPeriodMonthAndStatutoryComponentIdIn(any(), any(), any()))
                .thenReturn(List.of(pf));
        RunningTotals.Month peeked = runningTotals.peek(WORKER, NOVEMBER, List.of(LOW));

        assertThatThrownBy(() -> peeked.add(List.of(new RunningTotals.Month.Line(LOW, new BigDecimal("700"),
                new BigDecimal("50"))))).isInstanceOf(IllegalStateException.class)
                .hasMessage("Only locked totals can grow");
        assertThatThrownBy(() -> peeked.add(resultWithRows(statutoryRow(LOW, PaidBy.WORKER, "700", "50"))))
                .isInstanceOf(IllegalStateException.class);
        assertThat(pf.getAmountUsed()).isEqualByComparingTo("1750");
    }

    @Test
    void add_onLockedTotals_growsOnlyTheRowsThatWereLocked() {
        PayrollRunningTotal pf = row(LOW, "10000", "1200");
        when(repository.lockAll(WORKER, FIRST_OF_NOVEMBER, List.of(LOW))).thenReturn(List.of(pf));
        RunningTotals.Month month = runningTotals.lock(WORKER, NOVEMBER, List.of(LOW));

        month.add(List.of(new RunningTotals.Month.Line(LOW, new BigDecimal("1000"), new BigDecimal("120")),
                new RunningTotals.Month.Line(EMPLOYER_EPF, new BigDecimal("1000"), new BigDecimal("36.70"))));

        assertThat(pf.getBaseUsed()).isEqualByComparingTo("11000");
        assertThat(pf.getAmountUsed()).isEqualByComparingTo("1320");
        assertThat(month.already()).containsOnlyKeys(LOW);
    }

    @Test
    void add_aCreditsResult_addsItsCappedRowsOnly() {
        PayrollRunningTotal pf = row(LOW, "10000", "1200");
        when(repository.lockAll(WORKER, FIRST_OF_NOVEMBER, List.of(LOW))).thenReturn(List.of(pf));
        RunningTotals.Month month = runningTotals.lock(WORKER, NOVEMBER, List.of(LOW));

        month.add(resultWithRows(statutoryRow(LOW, PaidBy.WORKER, "600", "72"),
                statutoryRow(EMPLOYER_EPF, PaidBy.COMPANY, "600", "22.02")));

        assertThat(pf.getBaseUsed()).isEqualByComparingTo("10600");
        assertThat(pf.getAmountUsed()).isEqualByComparingTo("1272");
    }

    @Test
    void already_showsWhatEarlierCreditsOfTheSameTransactionAdded() {
        when(repository.lockAll(WORKER, FIRST_OF_NOVEMBER, List.of(LOW)))
                .thenReturn(List.of(row(LOW, "14583.33", "1750")));
        RunningTotals.Month month = runningTotals.lock(WORKER, NOVEMBER, List.of(LOW));
        assertThat(month.already().get(LOW)).isEqualByComparingTo("1750");

        month.add(List.of(new RunningTotals.Month.Line(LOW, new BigDecimal("250"), new BigDecimal("30"))));

        // The day's next credit (e.g. its week-off work credit) is capped against 1,780, not 1,750.
        assertThat(month.already().get(LOW)).isEqualByComparingTo("1780");
    }

    // ---- applySigned (a correction, and a release from HELD: plan §18 AS) -----------------------------------------

    private static RunningTotals.Month.Line line(UUID componentId, String base, String amount) {
        return new RunningTotals.Month.Line(componentId, new BigDecimal(base), new BigDecimal(amount));
    }

    @Test
    void applySigned_isRefusedOnTotalsThatWereOnlyPeekedAt() {
        PayrollRunningTotal pf = row(LOW, "1000", "120");
        when(repository.findByWorkerIdAndPeriodMonthAndStatutoryComponentIdIn(any(), any(), any()))
                .thenReturn(List.of(pf));
        RunningTotals.Month peeked = runningTotals.peek(WORKER, NOVEMBER, List.of(LOW));

        assertThatThrownBy(() -> peeked.applySigned(List.of(line(LOW, "-100", "-12"))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Only locked totals can change");
        assertThat(pf.getAmountUsed()).isEqualByComparingTo("120");
    }

    @Test
    void applySigned_addsAnIncrease_andTakesADecreaseOff_onTheLockedRowsOnly() {
        PayrollRunningTotal pf = row(LOW, "10000", "1200");
        when(repository.lockAll(WORKER, FIRST_OF_NOVEMBER, List.of(LOW))).thenReturn(List.of(pf));
        RunningTotals.Month month = runningTotals.lock(WORKER, NOVEMBER, List.of(LOW));

        assertThat(month.applySigned(List.of(line(LOW, "250", "30"), line(EMPLOYER_EPF, "250", "9.175")))).isEmpty();
        assertThat(pf.getBaseUsed()).isEqualByComparingTo("10250");
        assertThat(pf.getAmountUsed()).isEqualByComparingTo("1230");

        assertThat(month.applySigned(List.of(line(LOW, "-500", "-60")))).isEmpty();
        assertThat(pf.getBaseUsed()).isEqualByComparingTo("9750");
        assertThat(pf.getAmountUsed()).isEqualByComparingTo("1170");
        assertThat(month.already()).containsOnlyKeys(LOW);
        assertThat(month.already().get(LOW)).as("the day's next correction sees the lower total")
                .isEqualByComparingTo("1170");
    }

    @Test
    void applySigned_neverTakesARowBelowZero_andReturnsWhatItCouldNotTakeOff() {
        PayrollRunningTotal pf = row(LOW, "100", "12");
        when(repository.lockAll(WORKER, FIRST_OF_NOVEMBER, List.of(LOW))).thenReturn(List.of(pf));
        RunningTotals.Month month = runningTotals.lock(WORKER, NOVEMBER, List.of(LOW));

        Map<UUID, PayrollRunningTotal.Shortfall> shortfalls = month.applySigned(List.of(line(LOW, "-250", "-30")));

        assertThat(pf.getBaseUsed()).isEqualByComparingTo("0");
        assertThat(pf.getAmountUsed()).isEqualByComparingTo("0");
        assertThat(shortfalls).containsOnlyKeys(LOW);
        assertThat(shortfalls.get(LOW).base()).isEqualByComparingTo("150");
        assertThat(shortfalls.get(LOW).amount()).isEqualByComparingTo("18");
    }

    @Test
    void applySigned_netsEachRowsLinesFirst_soTheOrderOfTheCreditsNeverMatters() {
        // A release from HELD: a correction's −20 may come before its original's +60 (same day, any order). Netted,
        // the month gains 40; applied one by one, the −20 would first stop at zero and the month would gain 60.
        PayrollRunningTotal pf = row(LOW, "0", "0");
        when(repository.lockAll(WORKER, FIRST_OF_NOVEMBER, List.of(LOW))).thenReturn(List.of(pf));
        RunningTotals.Month month = runningTotals.lock(WORKER, NOVEMBER, List.of(LOW));

        assertThat(month.applySigned(List.of(line(LOW, "-166.666667", "-20"), line(LOW, "500", "60")))).isEmpty();

        assertThat(pf.getBaseUsed()).isEqualByComparingTo("333.333333");
        assertThat(pf.getAmountUsed()).isEqualByComparingTo("40");
    }

    @Test
    void applySigned_ofNoLine_changesNothing() {
        PayrollRunningTotal pf = row(LOW, "100", "12");
        when(repository.lockAll(WORKER, FIRST_OF_NOVEMBER, List.of(LOW))).thenReturn(List.of(pf));

        assertThat(runningTotals.lock(WORKER, NOVEMBER, List.of(LOW)).applySigned(List.of())).isEmpty();
        assertThat(pf.getAmountUsed()).isEqualByComparingTo("12");
    }

    @Test
    void aRunningTotalNeverShrinks() {
        PayrollRunningTotal pf = row(LOW, "100", "12");
        when(repository.lockAll(WORKER, FIRST_OF_NOVEMBER, List.of(LOW))).thenReturn(List.of(pf));
        RunningTotals.Month month = runningTotals.lock(WORKER, NOVEMBER, List.of(LOW));

        assertThatThrownBy(() -> month.add(List.of(new RunningTotals.Month.Line(LOW, new BigDecimal("-1"),
                new BigDecimal("0"))))).isInstanceOf(IllegalArgumentException.class);
        assertThat(pf.getAmountUsed()).isEqualByComparingTo("12");
    }
}
