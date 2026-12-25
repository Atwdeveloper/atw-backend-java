package in.anytimework.atwbackend.payroll.credit.application;

import in.anytimework.atwbackend.payroll.domain.PayrollMonthCloseRepository;
import in.anytimework.atwbackend.payroll.domain.PayrollMonthCloseState;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.sql.Connection;
import java.time.YearMonth;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link PayrollMonths}: the month a credit is paid in (plan §18 AJ-17, AL-9) is the work month, or the first later
 * month the company hasn't fully closed; each month looked at is locked for the credit before its state is read, and
 * whether its earnings are closed (it was released, step 1i) comes back with it. A correction's month (plan §18 AS,
 * Q1) skips released months too ({@link PayrollMonths#lockUnreleasedMonth}, and {@code findUnreleasedMonth} without
 * locks for the preview). {@link PayrollMonths#lockShared} locks months a change has already found, oldest first. A
 * REPEATABLE READ or SERIALIZABLE transaction is refused before any lock. Also the one (company, month) lock key that
 * the credits and the month close share. The repository is a Mockito mock, where a month with no stubbed close row is
 * open. No Spring, no database.
 */
class PayrollMonthsTest {

    private static final UUID COMPANY = UUID.fromString("6f1c2b9e-3d4a-4e5f-8a7b-9c0d1e2f3a4b");
    private static final YearMonth SEPTEMBER = YearMonth.of(2026, 9);
    private static final YearMonth OCTOBER = YearMonth.of(2026, 10);
    private static final YearMonth NOVEMBER = YearMonth.of(2026, 11);
    private static final YearMonth DECEMBER = YearMonth.of(2026, 12);

    private final PayrollMonthCloseRepository monthCloses = mock(PayrollMonthCloseRepository.class);
    private final PayrollMonths payrollMonths = new PayrollMonths(monthCloses);

    @AfterEach
    void clearTheIsolationLevel() {
        TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(null);
    }

    /** Gives the company's {@code month} a close row in {@code state}. */
    private void monthIs(YearMonth month, PayrollMonthCloseState state) {
        UUID closeId = UUID.randomUUID();
        PayrollMonthCloseRepository.MonthCloseStatus status = new PayrollMonthCloseRepository.MonthCloseStatus() {
            @Override
            public UUID getId() {
                return closeId;
            }

            @Override
            public PayrollMonthCloseState getState() {
                return state;
            }
        };
        when(monthCloses.findStatusByCompanyIdAndPeriodMonth(COMPANY, month.atDay(1))).thenReturn(Optional.of(status));
    }

    // =================================================================================================================
    // lockOpenMonth
    // =================================================================================================================

    @Test
    void lockOpenMonth_withNoCloseRow_isTheWorkMonth_open_lockedBeforeItsStateIsRead() {
        PayrollMonths.OpenMonth month = payrollMonths.lockOpenMonth(COMPANY, NOVEMBER);

        assertThat(month).isEqualTo(new PayrollMonths.OpenMonth(NOVEMBER, false));
        InOrder order = inOrder(monthCloses);
        order.verify(monthCloses).lockMonthForCredit(COMPANY, NOVEMBER);
        order.verify(monthCloses).findStatusByCompanyIdAndPeriodMonth(COMPANY, NOVEMBER.atDay(1));
        verify(monthCloses, never()).lockMonthForCredit(COMPANY, DECEMBER);
        verify(monthCloses, never()).lockMonthForClose(any(), any());
    }

    @Test
    void lockOpenMonth_withAnOpenCloseRow_isTheWorkMonth_open() {
        monthIs(NOVEMBER, PayrollMonthCloseState.OPEN);

        assertThat(payrollMonths.lockOpenMonth(COMPANY, NOVEMBER))
                .isEqualTo(new PayrollMonths.OpenMonth(NOVEMBER, false));
    }

    @Test
    void lockOpenMonth_whenTheWorkMonthWasReleased_isTheWorkMonth_withItsEarningsClosed() {
        // Released (earnings closed) but not fully closed: a credit still counts in the month, and a Salary one starts
        // RELEASED there (plan §18 AR-3).
        monthIs(NOVEMBER, PayrollMonthCloseState.EARNINGS_CLOSED);

        assertThat(payrollMonths.lockOpenMonth(COMPANY, NOVEMBER))
                .isEqualTo(new PayrollMonths.OpenMonth(NOVEMBER, true));
        verify(monthCloses, never()).lockMonthForCredit(COMPANY, DECEMBER);
    }

    @Test
    void lockOpenMonth_skipsEveryFullyClosedMonth_lockingEachMonthInTurn() {
        monthIs(OCTOBER, PayrollMonthCloseState.FULLY_CLOSED);
        monthIs(NOVEMBER, PayrollMonthCloseState.FULLY_CLOSED);

        PayrollMonths.OpenMonth month = payrollMonths.lockOpenMonth(COMPANY, OCTOBER);

        assertThat(month).as("a fully closed month is never the payroll month, and its own state isn't carried")
                .isEqualTo(new PayrollMonths.OpenMonth(DECEMBER, false));
        InOrder order = inOrder(monthCloses);
        order.verify(monthCloses).lockMonthForCredit(COMPANY, OCTOBER);
        order.verify(monthCloses).findStatusByCompanyIdAndPeriodMonth(COMPANY, OCTOBER.atDay(1));
        order.verify(monthCloses).lockMonthForCredit(COMPANY, NOVEMBER);
        order.verify(monthCloses).findStatusByCompanyIdAndPeriodMonth(COMPANY, NOVEMBER.atDay(1));
        order.verify(monthCloses).lockMonthForCredit(COMPANY, DECEMBER);
        order.verify(monthCloses).findStatusByCompanyIdAndPeriodMonth(COMPANY, DECEMBER.atDay(1));
    }

    @Test
    void lockOpenMonth_pastAFullyClosedMonth_intoAReleasedOne_carriesThatMonthsEarningsClosed() {
        monthIs(OCTOBER, PayrollMonthCloseState.FULLY_CLOSED);
        monthIs(NOVEMBER, PayrollMonthCloseState.EARNINGS_CLOSED);

        assertThat(payrollMonths.lockOpenMonth(COMPANY, OCTOBER))
                .isEqualTo(new PayrollMonths.OpenMonth(NOVEMBER, true));
    }

    @Test
    void lockOpenMonth_insideARepeatableReadOrSerializableTransaction_isRefused_beforeAnyLock() {
        TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(Connection.TRANSACTION_REPEATABLE_READ);
        assertThatThrownBy(() -> payrollMonths.lockOpenMonth(COMPANY, NOVEMBER))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageStartingWith("Picking a credit's payroll month")
                .hasMessageContaining("READ COMMITTED");

        TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(Connection.TRANSACTION_SERIALIZABLE);
        assertThatThrownBy(() -> payrollMonths.lockOpenMonth(COMPANY, NOVEMBER))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("READ COMMITTED");

        verifyNoInteractions(monthCloses);
    }

    @Test
    void lockOpenMonth_insideAReadCommittedTransaction_works() {
        TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(Connection.TRANSACTION_READ_COMMITTED);

        assertThat(payrollMonths.lockOpenMonth(COMPANY, NOVEMBER))
                .isEqualTo(new PayrollMonths.OpenMonth(NOVEMBER, false));
    }

    // =================================================================================================================
    // lockUnreleasedMonth / findUnreleasedMonth: a correction's month (plan §18 AS, Q1)
    // =================================================================================================================

    @Test
    void lockUnreleasedMonth_withNoCloseRow_isTheOriginalsMonth_lockedBeforeItsStateIsRead() {
        assertThat(payrollMonths.lockUnreleasedMonth(COMPANY, NOVEMBER)).isEqualTo(NOVEMBER);

        InOrder order = inOrder(monthCloses);
        order.verify(monthCloses).lockMonthForCredit(COMPANY, NOVEMBER);
        order.verify(monthCloses).findStatusByCompanyIdAndPeriodMonth(COMPANY, NOVEMBER.atDay(1));
        verify(monthCloses, never()).lockMonthForCredit(COMPANY, DECEMBER);
        verify(monthCloses, never()).lockMonthForClose(any(), any());
    }

    @Test
    void lockUnreleasedMonth_withAnOpenCloseRow_isTheOriginalsMonth() {
        monthIs(NOVEMBER, PayrollMonthCloseState.OPEN);

        assertThat(payrollMonths.lockUnreleasedMonth(COMPANY, NOVEMBER)).isEqualTo(NOVEMBER);
    }

    @Test
    void lockUnreleasedMonth_skipsAReleasedMonth_unlikeANewCredit_lockingEachMonthInTurn() {
        // A released month keeps what it released: the correction goes into the next month still being built, while a
        // new credit of the same day would still count in the released month (lockOpenMonth).
        monthIs(NOVEMBER, PayrollMonthCloseState.EARNINGS_CLOSED);

        assertThat(payrollMonths.lockUnreleasedMonth(COMPANY, NOVEMBER)).isEqualTo(DECEMBER);

        InOrder order = inOrder(monthCloses);
        order.verify(monthCloses).lockMonthForCredit(COMPANY, NOVEMBER);
        order.verify(monthCloses).findStatusByCompanyIdAndPeriodMonth(COMPANY, NOVEMBER.atDay(1));
        order.verify(monthCloses).lockMonthForCredit(COMPANY, DECEMBER);
        order.verify(monthCloses).findStatusByCompanyIdAndPeriodMonth(COMPANY, DECEMBER.atDay(1));
        assertThat(payrollMonths.lockOpenMonth(COMPANY, NOVEMBER))
                .isEqualTo(new PayrollMonths.OpenMonth(NOVEMBER, true));
    }

    @Test
    void lockUnreleasedMonth_skipsFullyClosedAndReleasedMonths_toTheFirstOpenOne() {
        monthIs(SEPTEMBER, PayrollMonthCloseState.FULLY_CLOSED);
        monthIs(OCTOBER, PayrollMonthCloseState.FULLY_CLOSED);
        monthIs(NOVEMBER, PayrollMonthCloseState.EARNINGS_CLOSED);

        assertThat(payrollMonths.lockUnreleasedMonth(COMPANY, SEPTEMBER)).isEqualTo(DECEMBER);

        InOrder order = inOrder(monthCloses);
        order.verify(monthCloses).lockMonthForCredit(COMPANY, SEPTEMBER);
        order.verify(monthCloses).lockMonthForCredit(COMPANY, OCTOBER);
        order.verify(monthCloses).lockMonthForCredit(COMPANY, NOVEMBER);
        order.verify(monthCloses).lockMonthForCredit(COMPANY, DECEMBER);
    }

    @Test
    void lockUnreleasedMonth_insideARepeatableReadTransaction_isRefused_beforeAnyLock() {
        TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(Connection.TRANSACTION_REPEATABLE_READ);

        assertThatThrownBy(() -> payrollMonths.lockUnreleasedMonth(COMPANY, NOVEMBER))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageStartingWith("Picking a correction's payroll month")
                .hasMessageContaining("READ COMMITTED");
        verifyNoInteractions(monthCloses);
    }

    @Test
    void findUnreleasedMonth_walksTheSameWay_withoutTakingAnyLock() {
        monthIs(OCTOBER, PayrollMonthCloseState.FULLY_CLOSED);
        monthIs(NOVEMBER, PayrollMonthCloseState.EARNINGS_CLOSED);

        assertThat(payrollMonths.findUnreleasedMonth(COMPANY, OCTOBER)).isEqualTo(DECEMBER);
        assertThat(payrollMonths.findUnreleasedMonth(COMPANY, DECEMBER)).isEqualTo(DECEMBER);

        verify(monthCloses, never()).lockMonthForCredit(any(), any());
        verify(monthCloses, never()).lockMonthForClose(any(), any());
    }

    @Test
    void findUnreleasedMonth_insideARepeatableReadTransaction_stillWorks_asItTakesNoLock() {
        // The preview only reads: a snapshot is fine for it (posting picks the month again under its locks).
        TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(Connection.TRANSACTION_REPEATABLE_READ);

        assertThat(payrollMonths.findUnreleasedMonth(COMPANY, NOVEMBER)).isEqualTo(NOVEMBER);
    }

    // =================================================================================================================
    // lockShared
    // =================================================================================================================

    @Test
    void lockShared_locksEachMonthShared_inTheOrderGiven_withoutReadingAnyState() {
        payrollMonths.lockShared(COMPANY, List.of(SEPTEMBER, NOVEMBER, DECEMBER));

        InOrder order = inOrder(monthCloses);
        order.verify(monthCloses).lockMonthForCredit(COMPANY, SEPTEMBER);
        order.verify(monthCloses).lockMonthForCredit(COMPANY, NOVEMBER);
        order.verify(monthCloses).lockMonthForCredit(COMPANY, DECEMBER);
        verify(monthCloses, never()).lockMonthForCredit(COMPANY, OCTOBER);
        verify(monthCloses, never()).lockMonthForClose(any(), any());
        verify(monthCloses, never()).findStatusByCompanyIdAndPeriodMonth(any(), any());
    }

    @Test
    void lockShared_ofNoMonth_locksNothing() {
        payrollMonths.lockShared(COMPANY, List.of());

        verifyNoInteractions(monthCloses);
    }

    @Test
    void lockShared_outOfOrderOrTwice_isRefused_beforeAnyLock() {
        // Oldest first is the lock order: a newer month locked before an older one could wait in a circle.
        assertThatThrownBy(() -> payrollMonths.lockShared(COMPANY, List.of(DECEMBER, NOVEMBER)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("oldest first");
        assertThatThrownBy(() -> payrollMonths.lockShared(COMPANY, List.of(NOVEMBER, NOVEMBER)))
                .isInstanceOf(IllegalArgumentException.class);

        verifyNoInteractions(monthCloses);
    }

    @Test
    void lockShared_insideARepeatableReadTransaction_isRefused_beforeAnyLock() {
        TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(Connection.TRANSACTION_REPEATABLE_READ);

        assertThatThrownBy(() -> payrollMonths.lockShared(COMPANY, List.of(NOVEMBER)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("READ COMMITTED");
        verifyNoInteractions(monthCloses);
    }

    // =================================================================================================================
    // The lock key
    // =================================================================================================================

    @Test
    void monthLockKey_isTheMonthCloseKeyItHadBefore() {
        // The formula PayrollMonthCloseService used before 1h-3 (moved unchanged): a close and a credit of the same
        // month must meet on one key, and a close running on an older build must too.
        UUID company = new UUID(0x0123456789ABCDEFL, 0x1111111111111111L);
        long monthOrdinal = 2026 * 12L + 11;

        assertThat(PayrollMonthCloseRepository.monthLockKey(company, NOVEMBER))
                .isEqualTo(~(company.getMostSignificantBits() ^ company.getLeastSignificantBits() ^ monthOrdinal))
                .isEqualTo(0xEFCDAB8967457C02L);
        assertThat(PayrollMonthCloseRepository.monthLockKey(company, DECEMBER))
                .isNotEqualTo(PayrollMonthCloseRepository.monthLockKey(company, NOVEMBER));
    }

    @Test
    void theCloseAndTheCredits_lockTheSameKey_exclusiveAndShared() {
        doCallRealMethod().when(monthCloses).lockMonthForClose(any(), any());
        doCallRealMethod().when(monthCloses).lockMonthForCredit(any(), any());
        long key = PayrollMonthCloseRepository.monthLockKey(COMPANY, NOVEMBER);

        monthCloses.lockMonthForClose(COMPANY, NOVEMBER);
        monthCloses.lockMonthForCredit(COMPANY, NOVEMBER);

        verify(monthCloses).acquireMonthCloseLock(key);
        verify(monthCloses).acquireMonthCloseLockShared(key);
    }
}
