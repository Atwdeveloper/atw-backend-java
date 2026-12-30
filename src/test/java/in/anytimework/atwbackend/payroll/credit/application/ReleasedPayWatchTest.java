package in.anytimework.atwbackend.payroll.credit.application;

import in.anytimework.atwbackend.payroll.application.lookup.CorrectionPreview;
import in.anytimework.atwbackend.payroll.application.lookup.ReleasedPayGuard;
import in.anytimework.atwbackend.payroll.credit.domain.CreditType;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCredit;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatus;
import in.anytimework.atwbackend.payroll.credit.domain.WorkerEarningsRepository;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link ReleasedPayWatch} (wallet v1, slice 3): which RELEASED pay a correction, a posting or a release lowers, and
 * that only then is the wallet's {@link ReleasedPayGuard} asked. Reporting more workers than needed is harmless, fewer
 * never is; these tests pin the rules down.
 */
class ReleasedPayWatchTest {

    private static final YearMonth OCTOBER = YearMonth.of(2026, 10);
    private static final YearMonth NOVEMBER = YearMonth.of(2026, 11);
    private static final UUID WORKER = id("worker");
    private static final UUID OTHER_WORKER = id("other worker");

    private final ReleasedPayGuard guard = mock(ReleasedPayGuard.class);
    private final WorkerEarningsRepository workerCredits = mock(WorkerEarningsRepository.class);
    private final PayrollCreditRepository credits = mock(PayrollCreditRepository.class);
    private final ReleasedPayWatch watch = new ReleasedPayWatch(guard, workerCredits, credits);

    // ---- a correction ----

    @Test
    void theReleasedChange_sumsOnlyTheChangesThatStartReleased_byPayrollMonth() {
        CorrectionPreview preview = preview(
                change("RELEASED", OCTOBER, "-100.250000"),
                change("RELEASED", OCTOBER, "40.000000"),
                change("RELEASED", NOVEMBER, "-5.000000"),
                change("PENDING", OCTOBER, "-900.000000"),
                change("HELD", NOVEMBER, "-70.000000"));

        Map<YearMonth, BigDecimal> byMonth = ReleasedPayWatch.releasedChangeByMonth(preview);

        assertThat(byMonth).containsOnlyKeys(OCTOBER, NOVEMBER);
        assertThat(byMonth.get(OCTOBER)).isEqualByComparingTo("-60.25");
        assertThat(byMonth.get(NOVEMBER)).isEqualByComparingTo("-5");
    }

    @Test
    void aCorrectionThatLowersNoReleasedMonth_isNeitherPreviewedNorChecked_byTheWallet() {
        CorrectionPreview preview = preview(change("RELEASED", OCTOBER, "25.000000"),
                change("PENDING", OCTOBER, "-500.000000"), change("HELD", OCTOBER, "-80.000000"));

        assertThat(watch.impactOfCorrection(WORKER, preview)).isNull();
        watch.requireCorrectionKeepsBalance(WORKER, preview);

        verifyNoInteractions(guard);
    }

    @Test
    void aCorrectionThatLowersAReleasedMonth_isPreviewedAndChecked_withItsMonthlyChange() {
        CorrectionPreview preview = preview(change("RELEASED", OCTOBER, "-12.345678"),
                change("PENDING", NOVEMBER, "-1.000000"));
        ReleasedPayGuard.BalanceImpact impact = new ReleasedPayGuard.BalanceImpact(new BigDecimal("10.00"),
                new BigDecimal("-12.35"), new BigDecimal("-2.35"), true, "blocked");
        when(guard.impactOf(WORKER, Map.of(OCTOBER, new BigDecimal("-12.345678")))).thenReturn(impact);

        assertThat(watch.impactOfCorrection(WORKER, preview)).isSameAs(impact);
        watch.requireCorrectionKeepsBalance(WORKER, preview);

        verify(guard).requireNotBelowZero(WORKER, Map.of(OCTOBER, new BigDecimal("-12.345678")));
    }

    // ---- a posting ----

    @Test
    void afterAPosting_onlyTheWorkersWithAReleasedCreditBelowZero_areReported_namedByTheFirstSuchCredit_afterAFlush() {
        List<PayrollCredit> posted = List.of(
                credit(WORKER, PayrollCreditStatus.RELEASED, CreditType.DAY, "50.000000"),
                credit(WORKER, PayrollCreditStatus.RELEASED, CreditType.MONTH_END_ADJUSTMENT, "-10.000000"),
                credit(WORKER, PayrollCreditStatus.RELEASED, CreditType.CORRECTION, "-3.000000"),
                credit(OTHER_WORKER, PayrollCreditStatus.PENDING, CreditType.CORRECTION, "-99.000000"),
                credit(OTHER_WORKER, PayrollCreditStatus.HELD, CreditType.DAY, "-1.000000"));

        watch.afterPosting(posted);

        InOrder order = inOrder(credits, guard);
        order.verify(credits).flush();
        order.verify(guard).mayHaveFallen(Map.of(WORKER, "MONTH_END_ADJUSTMENT"));
    }

    @Test
    void afterAPostingWithNoReleasedCreditBelowZero_nothingIsReported_andNothingFlushed() {
        watch.afterPosting(List.of(credit(WORKER, PayrollCreditStatus.RELEASED, CreditType.ROUNDING, "0.400000"),
                credit(WORKER, PayrollCreditStatus.PENDING, CreditType.CORRECTION, "-20.000000")));

        verifyNoInteractions(guard);
        verify(credits, never()).flush();
    }

    // ---- a release ----

    @Test
    void aRelease_reportsTheWorkersFoundBeforeIt_withItsSource() {
        UUID company = id("company");
        when(workerCredits.findWorkersLoweredByMonthRelease(company, LocalDate.of(2026, 11, 1)))
                .thenReturn(List.of(WORKER));

        List<UUID> lowered = watch.loweredByMonthRelease(company, NOVEMBER);
        watch.afterRelease(lowered, ReleasedPayWatch.MONTH_RELEASE);

        verify(guard).mayHaveFallen(Map.of(WORKER, "MONTH_RELEASE"));
    }

    @Test
    void aReleaseThatLowersNoOne_reportsNothing() {
        watch.afterRelease(List.of(), ReleasedPayWatch.EXIT_RELEASE);

        verify(guard, never()).mayHaveFallen(anyMap());
        verify(guard, never()).impactOf(any(), anyMap());
    }

    // ---- helpers ----

    private static CorrectionPreview preview(CorrectionPreview.CreditCorrection... changes) {
        return new CorrectionPreview(id("assignment"), LocalDate.of(2026, 10, 5), List.of(changes), List.of(),
                List.of(), BigDecimal.ZERO, BigDecimal.ZERO, "0".repeat(64));
    }

    private static CorrectionPreview.CreditCorrection change(String status, YearMonth month, String net) {
        return new CorrectionPreview.CreditCorrection(UUID.randomUUID(), "DAY", month, status,
                "RELEASED".equals(status) ? "AT_ONCE" : null, new BigDecimal(net), BigDecimal.ZERO, BigDecimal.ZERO,
                BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal(net), List.of(), List.of(), List.of());
    }

    private static PayrollCredit credit(UUID workerId, PayrollCreditStatus status, CreditType type, String net) {
        PayrollCredit credit = mock(PayrollCredit.class);
        when(credit.getWorkerId()).thenReturn(workerId);
        when(credit.getStatus()).thenReturn(status);
        when(credit.getCreditType()).thenReturn(type);
        when(credit.getNetAmount()).thenReturn(new BigDecimal(net));
        return credit;
    }

    private static UUID id(String name) {
        return UUID.nameUUIDFromBytes(("released-pay-watch:" + name).getBytes(StandardCharsets.UTF_8));
    }
}
