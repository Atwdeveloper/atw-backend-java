package in.anytimework.atwbackend.payroll.application;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import in.anytimework.atwbackend.payroll.application.MonthReleaser.MonthReleaseOutcome;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollRateNotConfiguredException;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollSettingLookup;
import in.anytimework.atwbackend.payroll.application.lookup.SalaryReleaseRun;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditRepository.CompanyMonth;
import in.anytimework.atwbackend.payroll.domain.PayrollMonthClose;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Pure unit tests for {@link PayrollSalaryReleaseServiceImpl}, the nightly Salary release (plan §18 AJ-20, AR-8): which
 * months are due on a date (the previous month from its billing day, the one before until then), each due
 * company-month released by the System in a transaction of its own and counted only when something happened, a
 * failure counted and logged without stopping the others, a night without a Billing day setting skipped with a WARN,
 * and the refusal to run inside a caller's transaction.
 */
class PayrollSalaryReleaseServiceImplTest {

    private static final YearMonth OCTOBER = YearMonth.of(2026, 10);
    private static final YearMonth NOVEMBER = YearMonth.of(2026, 11);

    private final PayrollSettingLookup settings = mock(PayrollSettingLookup.class);
    private final PayrollCreditRepository credits = mock(PayrollCreditRepository.class);
    private final MonthReleaser releaser = mock(MonthReleaser.class);
    private final PayrollSalaryReleaseServiceImpl service = new PayrollSalaryReleaseServiceImpl(settings, credits,
            releaser);

    private final Logger logger = (Logger) LoggerFactory.getLogger(PayrollSalaryReleaseServiceImpl.class);
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();

    @BeforeEach
    void captureLogs() {
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void stopCapturingLogs() {
        logger.detachAppender(logs);
        logs.stop();
    }

    /**
     * The last due month: the previous one from billing day on, the one before it until then. Billing day is 2 to 7
     * (the setting's range), so the previous month's billing day never falls past a short month's end.
     */
    @ParameterizedTest
    @CsvSource({
            "5, 2027-01-04, 2026-11",
            "5, 2027-01-05, 2026-12",
            "5, 2027-01-31, 2026-12",
            "2, 2027-01-01, 2026-11",
            "2, 2027-01-02, 2026-12",
            "7, 2026-03-06, 2026-01",
            "7, 2026-03-07, 2026-02"
    })
    void releasedThrough_isThePreviousMonthFromBillingDay_andTheOneBeforeUntilThen(int billingDay, LocalDate today,
                                                                                  YearMonth expected) {
        assertThat(PayrollSalaryReleaseServiceImpl.releasedThrough(today, billingDay)).isEqualTo(expected);
    }

    @Test
    void releaseDue_readsTheBillingDayInForceToday_andAsksForTheMonthsDueThroughTheLastDueMonth() {
        LocalDate today = LocalDate.of(2026, 12, 4);
        when(settings.getNumber(PayrollSettingKey.BILLING_DAY, today)).thenReturn(new BigDecimal("5"));
        when(credits.findCompanyMonthsDueForRelease(LocalDate.of(2026, 10, 1))).thenReturn(List.of());

        SalaryReleaseRun run = service.releaseDue(today);

        assertThat(run).isEqualTo(new SalaryReleaseRun(false, OCTOBER, 0, 0, 0));
        verify(credits).findCompanyMonthsDueForRelease(LocalDate.of(2026, 10, 1));
        verifyNoInteractions(releaser);
    }

    /**
     * Each due company-month is released by the System (no admin) in a transaction of its own, oldest first as the
     * query lists them: one counts when it changed or released a credit, a raced one (an admin got there first)
     * counts nowhere, and a failure is counted - a business rule logged as a WARN, anything else as an ERROR with its
     * stack trace - while the others still run.
     */
    @Test
    void releaseDue_releasesEachDueCompanyMonthAsTheSystem_countingWhatHappened() {
        LocalDate today = LocalDate.of(2026, 12, 5);
        UUID late = UUID.randomUUID();
        UUID first = UUID.randomUUID();
        UUID raced = UUID.randomUUID();
        UUID businessFailure = UUID.randomUUID();
        UUID unexpectedFailure = UUID.randomUUID();
        when(settings.getNumber(PayrollSettingKey.BILLING_DAY, today)).thenReturn(new BigDecimal("5"));
        when(credits.findCompanyMonthsDueForRelease(LocalDate.of(2026, 11, 1))).thenReturn(List.of(
                due(late, OCTOBER), due(first, NOVEMBER), due(raced, NOVEMBER), due(businessFailure, NOVEMBER),
                due(unexpectedFailure, NOVEMBER)));
        when(releaser.releaseInNewTransaction(late, OCTOBER, null)).thenReturn(outcome(false, 2));
        when(releaser.releaseInNewTransaction(first, NOVEMBER, null)).thenReturn(outcome(true, 31));
        when(releaser.releaseInNewTransaction(raced, NOVEMBER, null)).thenReturn(outcome(false, 0));
        when(releaser.releaseInNewTransaction(businessFailure, NOVEMBER, null))
                .thenThrow(new BusinessRuleException("Some business rule."));
        when(releaser.releaseInNewTransaction(unexpectedFailure, NOVEMBER, null))
                .thenThrow(new IllegalStateException("connection reset"));

        SalaryReleaseRun run = service.releaseDue(today);

        assertThat(run.skipped()).isFalse();
        assertThat(run.releasedThrough()).isEqualTo(NOVEMBER);
        assertThat(run.monthsReleased()).as("the late October credits and the first November").isEqualTo(2);
        assertThat(run.creditsReleased()).isEqualTo(33);
        assertThat(run.failed()).isEqualTo(2);

        var order = inOrder(releaser);
        order.verify(releaser).releaseInNewTransaction(late, OCTOBER, null);
        order.verify(releaser).releaseInNewTransaction(first, NOVEMBER, null);
        order.verify(releaser).releaseInNewTransaction(unexpectedFailure, NOVEMBER, null);
        verify(releaser, never()).release(any(), any(), any());

        assertThat(logs.list).extracting(ILoggingEvent::getLevel).containsExactly(Level.WARN, Level.ERROR);
        assertThat(logs.list.get(0).getFormattedMessage()).isEqualTo("Salary release of 2026-11 failed for company "
                + businessFailure + ": Some business rule.");
        assertThat(logs.list.get(1).getFormattedMessage())
                .isEqualTo("Salary release of 2026-11 failed for company " + unexpectedFailure);
        assertThat(logs.list.get(1).getThrowableProxy()).as("with the stack trace").isNotNull();
    }

    /** Without a Billing day in force the night is skipped (the job logs it) instead of failing. */
    @Test
    void releaseDue_withoutABillingDaySetting_isSkipped_withAWarning() {
        LocalDate today = LocalDate.of(2026, 12, 5);
        when(settings.getNumber(PayrollSettingKey.BILLING_DAY, today)).thenThrow(new PayrollRateNotConfiguredException(
                "No value for the payroll setting BILLING_DAY (Billing day) on 2026-12-05."));

        SalaryReleaseRun run = service.releaseDue(today);

        assertThat(run).isEqualTo(SalaryReleaseRun.skippedRun());
        assertThat(run.skipped()).isTrue();
        assertThat(run.releasedThrough()).isNull();
        verifyNoInteractions(credits, releaser);
        assertThat(logs.list).singleElement().satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.WARN);
            assertThat(event.getFormattedMessage()).isEqualTo("Salary release skipped: No value for the payroll "
                    + "setting BILLING_DAY (Billing day) on 2026-12-05.");
        });
    }

    /** Each company-month needs its own transaction, committed before the next, so a caller's transaction is refused. */
    @Test
    void releaseDue_insideATransaction_isRefused() {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            assertThatThrownBy(() -> service.releaseDue(LocalDate.of(2026, 12, 5)))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("The Salary release runs each company-month in its own transaction; call it outside "
                            + "any transaction.");
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
        verifyNoInteractions(settings, credits, releaser);
    }

    private static CompanyMonth due(UUID companyId, YearMonth month) {
        return new DueMonth(companyId, month.atDay(1));
    }

    private static MonthReleaseOutcome outcome(boolean changed, int creditsReleased) {
        PayrollMonthClose close = new PayrollMonthClose(UUID.randomUUID(), NOVEMBER);
        close.closeEarnings(Instant.parse("2026-12-04T19:30:00Z"), null);
        return new MonthReleaseOutcome(close, changed, creditsReleased);
    }

    /** A due company-month as the native query returns it. */
    private record DueMonth(UUID getCompanyId, LocalDate getPayrollMonth) implements CompanyMonth {
    }
}
