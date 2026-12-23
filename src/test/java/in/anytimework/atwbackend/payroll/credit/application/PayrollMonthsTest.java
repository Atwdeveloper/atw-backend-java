package in.anytimework.atwbackend.payroll.credit.application;

import in.anytimework.atwbackend.payroll.domain.PayrollMonthCloseRepository;
import in.anytimework.atwbackend.payroll.domain.PayrollMonthCloseState;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.sql.Connection;
import java.time.YearMonth;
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
 * month the company hasn't fully closed; each month looked at is locked for the credit before its state is read, and a
 * REPEATABLE READ or SERIALIZABLE transaction is refused. Also the one (company, month) lock key that the credits and
 * the month close share. The repository is a Mockito mock, where a month with no stubbed close row is open. No Spring,
 * no database.
 */
class PayrollMonthsTest {

    private static final UUID COMPANY = UUID.fromString("6f1c2b9e-3d4a-4e5f-8a7b-9c0d1e2f3a4b");
    private static final YearMonth OCTOBER = YearMonth.of(2026, 10);
    private static final YearMonth NOVEMBER = YearMonth.of(2026, 11);
    private static final YearMonth DECEMBER = YearMonth.of(2026, 12);
    private static final String NOT_READ_COMMITTED = "The payroll month must be picked in a READ COMMITTED"
            + " transaction: an older snapshot can't see a month close that committed while the credit waited for it.";

    private final PayrollMonthCloseRepository monthCloses = mock(PayrollMonthCloseRepository.class);
    private final PayrollMonths payrollMonths = new PayrollMonths(monthCloses);

    @AfterEach
    void clearTheIsolationLevel() {
        TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(null);
    }

    /** Gives the company's {@code month} a close row in {@code state}. */
    private void monthIs(YearMonth month, PayrollMonthCloseState state, UUID closeId) {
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

    @Test
    void lockOpenMonth_withNoCloseRow_isTheWorkMonth_lockedBeforeItsStateIsRead() {
        PayrollMonths.OpenMonth month = payrollMonths.lockOpenMonth(COMPANY, NOVEMBER);

        assertThat(month).isEqualTo(new PayrollMonths.OpenMonth(NOVEMBER, null));
        InOrder order = inOrder(monthCloses);
        order.verify(monthCloses).lockMonthForCredit(COMPANY, NOVEMBER);
        order.verify(monthCloses).findStatusByCompanyIdAndPeriodMonth(COMPANY, NOVEMBER.atDay(1));
        verify(monthCloses, never()).lockMonthForCredit(COMPANY, DECEMBER);
        verify(monthCloses, never()).lockMonthForClose(any(), any());
    }

    @Test
    void lockOpenMonth_withAnOpenCloseRow_isTheWorkMonth_withoutAClose() {
        monthIs(NOVEMBER, PayrollMonthCloseState.OPEN, UUID.randomUUID());

        assertThat(payrollMonths.lockOpenMonth(COMPANY, NOVEMBER))
                .isEqualTo(new PayrollMonths.OpenMonth(NOVEMBER, null));
    }

    @Test
    void lockOpenMonth_whenTheWorkMonthsEarningsAreClosed_isTheWorkMonth_withItsClose() {
        // Between the 1st and the billing day a credit still counts in the month, earnings-closed with its close.
        UUID close = UUID.randomUUID();
        monthIs(NOVEMBER, PayrollMonthCloseState.EARNINGS_CLOSED, close);

        assertThat(payrollMonths.lockOpenMonth(COMPANY, NOVEMBER))
                .isEqualTo(new PayrollMonths.OpenMonth(NOVEMBER, close));
        verify(monthCloses, never()).lockMonthForCredit(COMPANY, DECEMBER);
    }

    @Test
    void lockOpenMonth_skipsEveryFullyClosedMonth_lockingEachMonthInTurn() {
        monthIs(OCTOBER, PayrollMonthCloseState.FULLY_CLOSED, UUID.randomUUID());
        monthIs(NOVEMBER, PayrollMonthCloseState.FULLY_CLOSED, UUID.randomUUID());

        PayrollMonths.OpenMonth month = payrollMonths.lockOpenMonth(COMPANY, OCTOBER);

        assertThat(month).isEqualTo(new PayrollMonths.OpenMonth(DECEMBER, null));
        InOrder order = inOrder(monthCloses);
        order.verify(monthCloses).lockMonthForCredit(COMPANY, OCTOBER);
        order.verify(monthCloses).findStatusByCompanyIdAndPeriodMonth(COMPANY, OCTOBER.atDay(1));
        order.verify(monthCloses).lockMonthForCredit(COMPANY, NOVEMBER);
        order.verify(monthCloses).findStatusByCompanyIdAndPeriodMonth(COMPANY, NOVEMBER.atDay(1));
        order.verify(monthCloses).lockMonthForCredit(COMPANY, DECEMBER);
        order.verify(monthCloses).findStatusByCompanyIdAndPeriodMonth(COMPANY, DECEMBER.atDay(1));
    }

    @Test
    void lockOpenMonth_pastAFullyClosedMonth_intoOneWhoseEarningsAreClosed_carriesThatMonthsClose() {
        UUID novemberClose = UUID.randomUUID();
        monthIs(OCTOBER, PayrollMonthCloseState.FULLY_CLOSED, UUID.randomUUID());
        monthIs(NOVEMBER, PayrollMonthCloseState.EARNINGS_CLOSED, novemberClose);

        assertThat(payrollMonths.lockOpenMonth(COMPANY, OCTOBER))
                .isEqualTo(new PayrollMonths.OpenMonth(NOVEMBER, novemberClose));
    }

    @Test
    void lockOpenMonth_insideARepeatableReadOrSerializableTransaction_isRefused_beforeAnyLock() {
        TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(Connection.TRANSACTION_REPEATABLE_READ);
        assertThatThrownBy(() -> payrollMonths.lockOpenMonth(COMPANY, NOVEMBER))
                .isInstanceOf(IllegalStateException.class).hasMessage(NOT_READ_COMMITTED);

        TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(Connection.TRANSACTION_SERIALIZABLE);
        assertThatThrownBy(() -> payrollMonths.lockOpenMonth(COMPANY, NOVEMBER))
                .isInstanceOf(IllegalStateException.class).hasMessage(NOT_READ_COMMITTED);

        verifyNoInteractions(monthCloses);
    }

    @Test
    void lockOpenMonth_insideAReadCommittedTransaction_works() {
        TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(Connection.TRANSACTION_READ_COMMITTED);

        assertThat(payrollMonths.lockOpenMonth(COMPANY, NOVEMBER))
                .isEqualTo(new PayrollMonths.OpenMonth(NOVEMBER, null));
    }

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
