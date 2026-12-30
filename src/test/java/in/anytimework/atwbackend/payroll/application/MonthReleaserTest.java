package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.payroll.credit.application.ReleasedPayWatch;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import in.anytimework.atwbackend.payroll.application.MonthReleaser.MonthReleaseOutcome;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditRepository;
import in.anytimework.atwbackend.payroll.domain.PayrollMonthClose;
import in.anytimework.atwbackend.payroll.domain.PayrollMonthCloseRepository;
import in.anytimework.atwbackend.payroll.domain.PayrollMonthCloseState;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.slf4j.LoggerFactory;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.sql.Connection;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Pure unit tests for {@link MonthReleaser}, the one "Release last month" routine behind an admin's release, the
 * all-companies release and the nightly release (plan §18 AJ-20, AR-4, AR-19): the month's lock is taken exclusively
 * before the close row is found (or created) and locked, an OPEN month's earnings are closed with who did it, and the
 * month's Pending credits are released by one bulk UPDATE that names the releaser ("system" for the nightly job). A
 * month already released keeps its first time and actor and changes nothing, but the UPDATE still runs, so a stray
 * Pending credit is released and logged. A REPEATABLE READ caller is refused before any lock, and the per-company
 * variant runs in a transaction of its own.
 *
 * <p>The repositories and the transaction manager are mocks; the real locking and SQL are covered by
 * {@code payroll.credit.SalaryReleaseIntegrationTest} and {@code SalaryReleaseConcurrencyIntegrationTest}.</p>
 */
class MonthReleaserTest {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    /** 2 Nov 2026, 10:00 IST. */
    private static final Instant NOW = Instant.parse("2026-11-02T04:30:00Z");
    private static final Instant EARLIER = Instant.parse("2026-11-01T04:30:00Z");
    private static final YearMonth OCTOBER = YearMonth.of(2026, 10);
    private static final LocalDate OCT_1 = LocalDate.of(2026, 10, 1);

    private final PayrollMonthCloseRepository monthCloses = mock(PayrollMonthCloseRepository.class);
    private final PayrollCreditRepository credits = mock(PayrollCreditRepository.class);
    private final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
    private final MonthReleaser releaser = new MonthReleaser(monthCloses, credits, mock(ReleasedPayWatch.class),
            Clock.fixed(NOW, IST), transactionManager);

    private final UUID companyId = UUID.randomUUID();
    private final UUID adminId = UUID.randomUUID();
    /** Whatever was saved last; {@code findByIdForUpdate} returns it. */
    private final AtomicReference<PayrollMonthClose> stored = new AtomicReference<>();

    private final Logger logger = (Logger) LoggerFactory.getLogger(MonthReleaser.class);
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();

    @BeforeEach
    void stubTheRepositoryAndCaptureLogs() {
        when(monthCloses.save(any())).thenAnswer(inv -> {
            PayrollMonthClose m = inv.getArgument(0);
            if (m.getId() == null) {
                ReflectionTestUtils.setField(m, "id", UUID.randomUUID());
            }
            stored.set(m);
            return m;
        });
        when(monthCloses.findByIdForUpdate(any())).thenAnswer(inv -> Optional.ofNullable(stored.get()));
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void stopCapturingLogs() {
        logger.detachAppender(logs);
        logs.stop();
    }

    /** A close row that already exists, in {@code state}; released (and fully closed) at {@code EARLIER}. */
    private PayrollMonthClose existing(PayrollMonthCloseState state, UUID firstAdminId) {
        PayrollMonthClose close = new PayrollMonthClose(companyId, OCTOBER);
        if (state != PayrollMonthCloseState.OPEN) {
            close.closeEarnings(EARLIER, firstAdminId);
        }
        if (state == PayrollMonthCloseState.FULLY_CLOSED) {
            close.closeFully(EARLIER, firstAdminId);
        }
        ReflectionTestUtils.setField(close, "id", UUID.randomUUID());
        stored.set(close);
        when(monthCloses.findByCompanyIdAndPeriodMonth(companyId, OCT_1)).thenReturn(Optional.of(close));
        return close;
    }

    @Test
    void anOpenMonth_isReleasedByTheAdmin_andItsPendingCreditsAreReleasedByOneUpdateInTheirName() {
        PayrollMonthClose close = existing(PayrollMonthCloseState.OPEN, null);
        when(credits.releasePendingOfMonth(companyId, OCT_1, NOW, adminId.toString())).thenReturn(3);

        MonthReleaseOutcome outcome = releaser.release(companyId, OCTOBER, adminId);

        assertThat(outcome.changed()).isTrue();
        assertThat(outcome.creditsReleased()).isEqualTo(3);
        assertThat(outcome.close()).isSameAs(close);
        assertThat(close.getState()).isEqualTo(PayrollMonthCloseState.EARNINGS_CLOSED);
        assertThat(close.getEarningsClosedAt()).isEqualTo(NOW);
        assertThat(close.getEarningsClosedByAdminId()).isEqualTo(adminId);
        assertThat(close.getFullyClosedAt()).isNull();

        InOrder order = inOrder(monthCloses, credits);
        order.verify(monthCloses).lockMonthForClose(companyId, OCTOBER);
        order.verify(monthCloses).findByCompanyIdAndPeriodMonth(companyId, OCT_1);
        order.verify(monthCloses).findByIdForUpdate(close.getId());
        order.verify(monthCloses).save(close);
        order.verify(credits).releasePendingOfMonth(companyId, OCT_1, NOW, adminId.toString());
        assertThat(logs.list).extracting(ILoggingEvent::getLevel).containsExactly(Level.INFO);
        assertThat(logs.list.get(0).getFormattedMessage()).isEqualTo("Released 2026-10 for company " + companyId
                + ": 3 credit(s) (manual by admin " + adminId + ")");
    }

    /**
     * The nightly release of a month nobody touched: its close row is created under the exclusive lock (never before
     * it), then locked, and the System releases it: no admin on the row, "system" on the credits.
     */
    @Test
    void aMonthWithoutACloseRow_getsOneCreatedUnderTheLock_andTheSystemReleasesIt() {
        when(monthCloses.findByCompanyIdAndPeriodMonth(companyId, OCT_1)).thenReturn(Optional.empty());
        when(credits.releasePendingOfMonth(companyId, OCT_1, NOW, MonthReleaser.SYSTEM_AUDITOR)).thenReturn(0);

        MonthReleaseOutcome outcome = releaser.release(companyId, OCTOBER, null);

        assertThat(outcome.changed()).as("a Daily-only month is released too, with no money moving").isTrue();
        assertThat(outcome.creditsReleased()).isZero();
        PayrollMonthClose created = outcome.close();
        assertThat(created.getCompanyId()).isEqualTo(companyId);
        assertThat(created.getYearMonth()).isEqualTo(OCTOBER);
        assertThat(created.getState()).isEqualTo(PayrollMonthCloseState.EARNINGS_CLOSED);
        assertThat(created.getEarningsClosedAt()).isEqualTo(NOW);
        assertThat(created.getEarningsClosedByAdminId()).as("the System").isNull();

        InOrder order = inOrder(monthCloses, credits);
        order.verify(monthCloses).lockMonthForClose(companyId, OCTOBER);
        order.verify(monthCloses).findByCompanyIdAndPeriodMonth(companyId, OCT_1);
        order.verify(monthCloses).save(any(PayrollMonthClose.class));
        order.verify(monthCloses).findByIdForUpdate(created.getId());
        order.verify(credits).releasePendingOfMonth(companyId, OCT_1, NOW, "system");
        assertThat(logs.list).singleElement().extracting(ILoggingEvent::getFormattedMessage)
                .isEqualTo("Released 2026-10 for company " + companyId + ": 0 credit(s) (automatic)");
    }

    /**
     * Pressing Release again, or the nightly job after an admin: the month keeps its first time and actor, nothing is
     * saved, and with nothing Pending left nothing is logged.
     */
    @ParameterizedTest
    @EnumSource(value = PayrollMonthCloseState.class, names = {"EARNINGS_CLOSED", "FULLY_CLOSED"})
    void anAlreadyReleasedMonth_changesNothing(PayrollMonthCloseState state) {
        UUID firstAdmin = UUID.randomUUID();
        PayrollMonthClose close = existing(state, firstAdmin);
        when(credits.releasePendingOfMonth(eq(companyId), eq(OCT_1), eq(NOW), anyString())).thenReturn(0);

        MonthReleaseOutcome outcome = releaser.release(companyId, OCTOBER, adminId);

        assertThat(outcome.changed()).isFalse();
        assertThat(outcome.creditsReleased()).isZero();
        assertThat(close.getState()).isEqualTo(state);
        assertThat(close.getEarningsClosedAt()).as("the first release's time").isEqualTo(EARLIER);
        assertThat(close.getEarningsClosedByAdminId()).as("and its actor").isEqualTo(firstAdmin);
        verify(monthCloses, never()).save(any());
        verify(credits).releasePendingOfMonth(companyId, OCT_1, NOW, adminId.toString());
        assertThat(logs.list).isEmpty();
    }

    /**
     * Plan §18 AR-19: a Pending credit found in a month that is already released (it should have started Released)
     * is released by the next release of the month, and the WARN says so; the month itself still doesn't change.
     */
    @ParameterizedTest
    @EnumSource(value = PayrollMonthCloseState.class, names = {"EARNINGS_CLOSED", "FULLY_CLOSED"})
    void aStrayPendingCreditInAReleasedMonth_isReleasedAnyway_withAWarning(PayrollMonthCloseState state) {
        PayrollMonthClose close = existing(state, adminId);
        when(credits.releasePendingOfMonth(companyId, OCT_1, NOW, MonthReleaser.SYSTEM_AUDITOR)).thenReturn(1);

        MonthReleaseOutcome outcome = releaser.release(companyId, OCTOBER, null);

        assertThat(outcome.changed()).isFalse();
        assertThat(outcome.creditsReleased()).isEqualTo(1);
        assertThat(close.getState()).isEqualTo(state);
        assertThat(logs.list).extracting(ILoggingEvent::getLevel).containsExactly(Level.WARN, Level.INFO);
        assertThat(logs.list.get(0).getFormattedMessage()).isEqualTo("Month 2026-10 of company " + companyId
                + " was already " + state + " but still had 1 Pending credit(s); released them now (they should "
                + "have started Released).");
    }

    /**
     * Under REPEATABLE READ the UPDATE would read a snapshot from before the lock wait and miss the credits committed
     * meanwhile, so such a caller is refused before any lock is taken.
     */
    @Test
    void aRepeatableReadCaller_isRefusedBeforeAnyLock() {
        TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(Connection.TRANSACTION_REPEATABLE_READ);
        try {
            assertThatThrownBy(() -> releaser.release(companyId, OCTOBER, adminId))
                    .isInstanceOf(IllegalStateException.class);
        } finally {
            TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(null);
        }
        verifyNoInteractions(monthCloses, credits);
    }

    @Test
    void releaseInNewTransaction_runsTheReleaseInATransactionOfItsOwn_andCommitsIt() {
        SimpleTransactionStatus status = new SimpleTransactionStatus();
        when(transactionManager.getTransaction(any())).thenReturn(status);
        existing(PayrollMonthCloseState.OPEN, null);
        when(credits.releasePendingOfMonth(companyId, OCT_1, NOW, adminId.toString())).thenReturn(2);

        MonthReleaseOutcome outcome = releaser.releaseInNewTransaction(companyId, OCTOBER, adminId);

        assertThat(outcome.changed()).isTrue();
        assertThat(outcome.creditsReleased()).isEqualTo(2);
        ArgumentCaptor<TransactionDefinition> definition = ArgumentCaptor.forClass(TransactionDefinition.class);
        verify(transactionManager).getTransaction(definition.capture());
        assertThat(definition.getValue().getPropagationBehavior())
                .isEqualTo(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        assertThat(definition.getValue().getIsolationLevel()).as("the database's own: READ COMMITTED")
                .isEqualTo(TransactionDefinition.ISOLATION_DEFAULT);
        verify(transactionManager).commit(status);
    }

    @Test
    void releaseInNewTransaction_aFailure_rollsItsTransactionBack_andIsRethrown() {
        SimpleTransactionStatus status = new SimpleTransactionStatus();
        when(transactionManager.getTransaction(any())).thenReturn(status);
        existing(PayrollMonthCloseState.OPEN, null);
        when(credits.releasePendingOfMonth(any(), any(), any(), any()))
                .thenThrow(new IllegalStateException("database gone"));

        assertThatThrownBy(() -> releaser.releaseInNewTransaction(companyId, OCTOBER, adminId))
                .isInstanceOf(IllegalStateException.class).hasMessage("database gone");

        verify(transactionManager).rollback(status);
        verify(transactionManager, never()).commit(any());
    }
}
