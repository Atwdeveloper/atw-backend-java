package in.anytimework.atwbackend.wallet.application;

import in.anytimework.atwbackend.payroll.application.lookup.ReleasedPayGuard.BalanceImpact;
import in.anytimework.atwbackend.payroll.application.lookup.WorkerEarningsLookup;
import in.anytimework.atwbackend.payroll.application.lookup.WorkerEarningsLookup.ReleasedChange;
import in.anytimework.atwbackend.shared.exception.ApplicationException;
import in.anytimework.atwbackend.wallet.domain.WalletWithdrawalRepository;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.YearMonth;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The wallet's below-zero rule for payroll ({@link WalletReleasedPayGuard}, wallet v1, slice 3), with payroll's
 * figures and the withdrawals stubbed: Available = Released − the withdrawals on their way and paid, before and after
 * the change. A change is blocked only when it lowers the balance and leaves it below zero.
 */
class WalletReleasedPayGuardTest {

    private static final UUID WORKER = id("worker");
    private static final Map<YearMonth, BigDecimal> CHANGE = Map.of(YearMonth.of(2026, 10),
            new BigDecimal("-400.000000"));

    private final WorkerEarningsLookup earnings = mock(WorkerEarningsLookup.class);
    private final WalletWithdrawalRepository withdrawals = mock(WalletWithdrawalRepository.class);
    private final NegativeBalanceService negativeBalances = mock(NegativeBalanceService.class);
    private final WalletReleasedPayGuard guard = new WalletReleasedPayGuard(earnings, withdrawals, negativeBalances);

    @Test
    void aChangeThatDoesntLowerTheBalance_hasNoImpact_evenBelowZero() {
        given("1000.00", "1200.00", "1500.00");

        assertThat(guard.impactOf(WORKER, CHANGE)).as("raises a balance already below zero").isNull();
        assertThatCode(() -> guard.requireNotBelowZero(WORKER, CHANGE)).doesNotThrowAnyException();
    }

    @Test
    void aChangeThatLowersTheBalanceButKeepsItAtZeroOrMore_isNotBlocked() {
        given("1000.00", "600.00", "600.00");

        BalanceImpact impact = guard.impactOf(WORKER, CHANGE);

        assertThat(impact.availableNow()).isEqualByComparingTo("400.00");
        assertThat(impact.change()).isEqualByComparingTo("-400.00");
        assertThat(impact.availableAfter()).isEqualByComparingTo("0.00");
        assertThat(impact.blocked()).isFalse();
        assertThat(impact.message()).isEqualTo("This correction takes back ₹400.00 of pay the worker already has. "
                + "Their available balance goes from ₹400.00 to ₹0.00.");
        assertThatCode(() -> guard.requireNotBelowZero(WORKER, CHANGE)).doesNotThrowAnyException();
    }

    @Test
    void aChangeThatLeavesTheBalanceBelowZero_isBlocked_withTheAmountsInWords() {
        given("1000.00", "600.00", "700.00");

        BalanceImpact impact = guard.impactOf(WORKER, CHANGE);

        assertThat(impact.availableNow()).isEqualByComparingTo("300.00");
        assertThat(impact.availableAfter()).isEqualByComparingTo("-100.00");
        assertThat(impact.blocked()).isTrue();
        assertThat(impact.message()).startsWith("This correction takes back ₹400.00 of pay the worker already has, "
                + "and their available balance is ₹300.00, so it would go to −₹100.00.");
    }

    @Test
    void aChangeThatLowersABalanceAlreadyBelowZero_isBlocked() {
        given("1000.00", "990.00", "1050.00");

        assertThat(guard.impactOf(WORKER, CHANGE).blocked()).isTrue();
    }

    @Test
    void theCheck_takesTheWorkersWalletLockBeforeReading_andRefusesWith422() {
        given("1000.00", "600.00", "700.00");

        assertThatThrownBy(() -> guard.requireNotBelowZero(WORKER, CHANGE))
                .isInstanceOfSatisfying(ApplicationException.class, e -> {
                    assertThat(e.getStatus().value()).isEqualTo(422);
                    assertThat(e.getCode()).isEqualTo(WalletException.CORRECTION_MAKES_BALANCE_NEGATIVE);
                });
        InOrder order = inOrder(withdrawals, earnings);
        order.verify(withdrawals).lockWorker(WithdrawalService.workerLockKey(WORKER));
        order.verify(earnings).releasedWithChange(WORKER, CHANGE);
    }

    /** Several workers are refreshed in the wallet's lock order, each with its own source, never keeping an old one. */
    @Test
    void afterAnAutomaticPosting_eachWorkerIsRefreshed_inTheLockOrder() {
        Map<UUID, String> sources = new LinkedHashMap<>();
        Stream.of("a", "b", "c", "d").forEach(name -> sources.put(id(name), "SOURCE " + name));

        guard.mayHaveFallen(sources);

        List<UUID> expectedOrder = sources.keySet().stream().sorted(NegativeBalanceService.LOCK_ORDER).toList();
        InOrder order = inOrder(negativeBalances);
        for (UUID workerId : expectedOrder) {
            order.verify(negativeBalances).refresh(workerId, sources.get(workerId), false);
        }
        verify(negativeBalances, org.mockito.Mockito.times(4)).refresh(org.mockito.ArgumentMatchers.any(),
                anyString(), anyBoolean());
    }

    // ---- helpers ----

    /** Released before and after the change, and what has left or is leaving the worker's Available. */
    private void given(String releasedBefore, String releasedAfter, String outgoing) {
        when(earnings.releasedWithChange(eq(WORKER), eq(CHANGE)))
                .thenReturn(new ReleasedChange(new BigDecimal(releasedBefore), new BigDecimal(releasedAfter)));
        when(negativeBalances.outgoing(WORKER)).thenReturn(new BigDecimal(outgoing));
    }

    private static UUID id(String name) {
        return UUID.nameUUIDFromBytes(("wallet-guard:" + name).getBytes(StandardCharsets.UTF_8));
    }
}
