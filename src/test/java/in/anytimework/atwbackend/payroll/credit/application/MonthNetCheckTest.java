package in.anytimework.atwbackend.payroll.credit.application;

import in.anytimework.atwbackend.payroll.application.lookup.PayrollMonthNetCheckService.MonthNetRecheck;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCredit;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatus;
import in.anytimework.atwbackend.payroll.domain.PayrollAnomalyRepository;
import in.anytimework.atwbackend.payroll.domain.PayrollAnomalyRepository.MonthNetCandidate;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link MonthNetCheck}, the MONTH_NET_NEGATIVE anomaly (plan §18 AS-62, brief §6.2 item 1), without Spring or a
 * database: which months a posting checks and in what order, which credit and company a raised anomaly names, the exact
 * details and resolution texts, and what the nightly {@link MonthNetCheck#recheck} counts.
 *
 * <p>The repository is a Mockito mock and the credits are mocks with only the fields the check reads. The real sum, the
 * INSERT that does nothing while one is open and the resolving UPDATE run against PostgreSQL in
 * {@code MonthNetNegativeIntegrationTest}.</p>
 */
class MonthNetCheckTest {

    private static final Instant NOW = Instant.parse("2026-12-25T06:30:00Z");
    private static final YearMonth OCTOBER = YearMonth.of(2026, 10);
    private static final YearMonth NOVEMBER = YearMonth.of(2026, 11);
    private static final LocalDate OCT_1 = OCTOBER.atDay(1);
    private static final LocalDate NOV_1 = NOVEMBER.atDay(1);

    private static final UUID WORKER = id("worker");
    private static final UUID COMPANY = id("company");
    private static final UUID OTHER_COMPANY = id("other company");
    private static final UUID CREDIT = id("credit");

    /** What every details text ends with after the amount (AS-62). */
    private static final String DETAILS_END = " below zero after this credit. It resolves by itself once the month's"
            + " net is back at zero or more.";
    private static final String OCTOBER_DETAILS = "The worker's net pay for October 2026 is ";
    private static final String NOTE = "Resolved automatically: the month's net is back at ";

    private final PayrollAnomalyRepository anomalies = mock(PayrollAnomalyRepository.class);
    private final MonthNetCheck check = new MonthNetCheck(anomalies, Clock.fixed(NOW, ZoneOffset.UTC),
            mock(ReleasedPayWatch.class));

    // ---- check: one worker-month ----

    @Test
    void aMonthNetBelowZero_raisesTheAnomalyOnTheTriggeringCreditAndCompany_afterFlushingThePosting() {
        when(anomalies.sumPayableNet(WORKER, OCT_1)).thenReturn(new BigDecimal("-50.250000"));

        check.check(WORKER, OCTOBER, CREDIT, COMPANY);

        // The sum is a native query, so the posting's unsaved credits must be flushed before it reads.
        InOrder order = inOrder(anomalies);
        order.verify(anomalies).flush();
        order.verify(anomalies).sumPayableNet(WORKER, OCT_1);
        order.verify(anomalies).raiseMonthNetOnce(WORKER, COMPANY, CREDIT, OCT_1, NOW,
                OCTOBER_DETAILS + "₹50.25" + DETAILS_END);
        verifyNoMoreInteractions(anomalies);
    }

    @Test
    void aMonthNetBackAtZero_resolvesTheOpenAnomalyByItself_withTheNetInTheNote() {
        when(anomalies.sumPayableNet(WORKER, OCT_1)).thenReturn(new BigDecimal("0.000000"));

        check.check(WORKER, OCTOBER, CREDIT, COMPANY);

        InOrder order = inOrder(anomalies);
        order.verify(anomalies).flush();
        order.verify(anomalies).sumPayableNet(WORKER, OCT_1);
        order.verify(anomalies).resolveOpenMonthNet(WORKER, OCT_1, NOW, NOTE + "₹0.00.");
        verifyNoMoreInteractions(anomalies);
    }

    @Test
    void aMonthNetAboveZero_resolvesWithTheNetGroupedInLakhs() {
        when(anomalies.sumPayableNet(WORKER, OCT_1)).thenReturn(new BigDecimal("123456.705000"));

        check.check(WORKER, OCTOBER, CREDIT, COMPANY);

        verify(anomalies).resolveOpenMonthNet(WORKER, OCT_1, NOW, NOTE + "₹1,23,456.71.");
        verify(anomalies, never()).raiseMonthNetOnce(any(), any(), any(), any(), any(), any());
    }

    /** AS-62: the payable net is the exact sum, not rounded first, so a fraction of a paisa below zero still counts. */
    @Test
    void aMonthNetBelowZeroByLessThanAPaisa_stillRaises_becauseTheSumIsNotRounded() {
        when(anomalies.sumPayableNet(WORKER, OCT_1)).thenReturn(new BigDecimal("-0.004000"));

        check.check(WORKER, OCTOBER, CREDIT, COMPANY);

        verify(anomalies).raiseMonthNetOnce(eq(WORKER), eq(COMPANY), eq(CREDIT), eq(OCT_1), eq(NOW), anyString());
        verify(anomalies, never()).resolveOpenMonthNet(any(), any(), any(), any());
    }

    @Test
    void check_refusesEachMissingArgumentByName_beforeReadingAnything() {
        assertThatNullPointerException().isThrownBy(() -> check.check(null, OCTOBER, CREDIT, COMPANY))
                .withMessage("workerId");
        assertThatNullPointerException().isThrownBy(() -> check.check(WORKER, null, CREDIT, COMPANY))
                .withMessage("month");
        assertThatNullPointerException().isThrownBy(() -> check.check(WORKER, OCTOBER, null, COMPANY))
                .withMessage("triggeringCreditId");
        assertThatNullPointerException().isThrownBy(() -> check.check(WORKER, OCTOBER, CREDIT, null))
                .withMessage("companyId");
        verifyNoInteractions(anomalies);
    }

    // ---- checkPosted: the months of one posting ----

    /** HELD and FORFEITED credits aren't in the payable net, so a month that got only those didn't change. */
    @Test
    void checkPosted_leavesOutHeldAndForfeitedCredits_soAMonthWithOnlyThoseIsNotChecked() {
        check.checkPosted(List.of());
        check.checkPosted(List.of(
                credit(id("held refund"), WORKER, COMPANY, OCTOBER, PayrollCreditStatus.HELD, "-500.00"),
                credit(id("forfeited day"), WORKER, COMPANY, NOVEMBER, PayrollCreditStatus.FORFEITED, "-200.00")));

        verifyNoInteractions(anomalies);
    }

    @Test
    void checkPosted_checksEachWorkerMonthOnce_oldestMonthFirst_namingItsFirstCreditBelowZero() {
        UUID novemberDay = id("november day");
        UUID octoberDay = id("october day");
        UUID octoberRefund = id("october refund");
        UUID secondRefund = id("second october refund");
        when(anomalies.sumPayableNet(WORKER, OCT_1)).thenReturn(new BigDecimal("-160.000000"));
        when(anomalies.sumPayableNet(WORKER, NOV_1)).thenReturn(new BigDecimal("800.000000"));

        check.checkPosted(List.of(
                credit(novemberDay, WORKER, COMPANY, NOVEMBER, PayrollCreditStatus.RELEASED, "800.00"),
                credit(octoberDay, WORKER, COMPANY, OCTOBER, PayrollCreditStatus.PENDING, "300.00"),
                credit(octoberRefund, WORKER, OTHER_COMPANY, OCTOBER, PayrollCreditStatus.PENDING, "-450.00"),
                credit(secondRefund, WORKER, COMPANY, OCTOBER, PayrollCreditStatus.PENDING, "-10.00")));

        InOrder order = inOrder(anomalies);
        order.verify(anomalies).sumPayableNet(WORKER, OCT_1);
        order.verify(anomalies).raiseMonthNetOnce(WORKER, OTHER_COMPANY, octoberRefund, OCT_1, NOW,
                OCTOBER_DETAILS + "₹160.00" + DETAILS_END);
        order.verify(anomalies).sumPayableNet(WORKER, NOV_1);
        order.verify(anomalies).resolveOpenMonthNet(WORKER, NOV_1, NOW, NOTE + "₹800.00.");
        verify(anomalies, times(2)).flush();
        verifyNoMoreInteractions(anomalies);
    }

    /**
     * A month with no credit below zero is named by its last credit. Two workers in the same month are checked in a
     * fixed order, by the text of their ids (not {@link UUID#compareTo}, which would put "ffffffff-…" first).
     */
    @Test
    void checkPosted_namesTheLastCreditWhenNoneIsBelowZero_andChecksWorkersOfAMonthByTheirIdText() {
        UUID firstWorker = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID secondWorker = UUID.fromString("ffffffff-0000-0000-0000-000000000001");
        UUID secondWorkersDay = id("second worker's day");
        UUID earlyDay = id("first worker's early day");
        UUID lateDay = id("first worker's late day");
        when(anomalies.sumPayableNet(firstWorker, OCT_1)).thenReturn(new BigDecimal("-75.500000"));
        when(anomalies.sumPayableNet(secondWorker, OCT_1)).thenReturn(new BigDecimal("-1.000000"));

        check.checkPosted(List.of(
                credit(secondWorkersDay, secondWorker, COMPANY, OCTOBER, PayrollCreditStatus.PENDING, "10.00"),
                credit(earlyDay, firstWorker, COMPANY, OCTOBER, PayrollCreditStatus.PENDING, "40.00"),
                credit(lateDay, firstWorker, OTHER_COMPANY, OCTOBER, PayrollCreditStatus.RELEASED, "0.00")));

        InOrder order = inOrder(anomalies);
        order.verify(anomalies).raiseMonthNetOnce(firstWorker, OTHER_COMPANY, lateDay, OCT_1, NOW,
                OCTOBER_DETAILS + "₹75.50" + DETAILS_END);
        order.verify(anomalies).raiseMonthNetOnce(secondWorker, COMPANY, secondWorkersDay, OCT_1, NOW,
                OCTOBER_DETAILS + "₹1.00" + DETAILS_END);
    }

    // ---- recheck: the nightly step ----

    @Test
    void recheck_raisesAMissingOneOnTheNewestCredit_resolvesAStaleOne_andLeavesTheRest() {
        Instant since = NOW.minusSeconds(36 * 3600);
        UUID belowWithNoneOpen = id("below zero, none open");
        UUID backAtZeroWithOneOpen = id("back at zero, one open");
        UUID belowWithOneOpen = id("below zero, one open");
        UUID aboveWithNoneOpen = id("above zero, none open");
        UUID belowWithNoCredit = id("below zero, no payable credit");
        UUID newestCredit = id("newest payable credit");
        when(anomalies.findMonthNetCandidates(since)).thenReturn(List.of(
                new Candidate(belowWithNoneOpen, OCT_1, new BigDecimal("-12.500000"), newestCredit, OTHER_COMPANY,
                        false),
                new Candidate(backAtZeroWithOneOpen, NOV_1, new BigDecimal("0.000000"), id("some credit"), COMPANY,
                        true),
                new Candidate(belowWithOneOpen, OCT_1, new BigDecimal("-3.000000"), id("another credit"), COMPANY,
                        true),
                new Candidate(aboveWithNoneOpen, OCT_1, new BigDecimal("7.000000"), id("a third credit"), COMPANY,
                        false),
                new Candidate(belowWithNoCredit, OCT_1, new BigDecimal("-1.000000"), null, null, null)));
        when(anomalies.raiseMonthNetOnce(any(), any(), any(), any(), any(), any())).thenReturn(1);
        when(anomalies.resolveOpenMonthNet(any(), any(), any(), any())).thenReturn(1);

        MonthNetRecheck result = check.recheck(since);

        assertThat(result).isEqualTo(new MonthNetRecheck(5, 1, 1));
        verify(anomalies).findMonthNetCandidates(since);
        verify(anomalies).raiseMonthNetOnce(belowWithNoneOpen, OTHER_COMPANY, newestCredit, OCT_1, NOW,
                OCTOBER_DETAILS + "₹12.50" + DETAILS_END);
        verify(anomalies).resolveOpenMonthNet(backAtZeroWithOneOpen, NOV_1, NOW, NOTE + "₹0.00.");
        verifyNoMoreInteractions(anomalies);
    }

    /** A posting that raised or resolved it first makes the INSERT or UPDATE change no row; that isn't counted. */
    @Test
    void recheck_countsOnlyTheRowsTheDatabaseChanged() {
        when(anomalies.findMonthNetCandidates(NOW)).thenReturn(List.of(
                new Candidate(id("worker below zero"), OCT_1, new BigDecimal("-5.000000"), CREDIT, COMPANY, false),
                new Candidate(id("worker back at zero"), OCT_1, new BigDecimal("5.000000"), CREDIT, COMPANY, true)));

        assertThat(check.recheck(NOW)).isEqualTo(new MonthNetRecheck(2, 0, 0));
    }

    @Test
    void recheck_refusesAMissingStartTime_beforeReadingAnything() {
        assertThatNullPointerException().isThrownBy(() -> check.recheck(null)).withMessage("touchedSince");
        verifyNoInteractions(anomalies);
    }

    // ---- the texts ----

    @Test
    void theDetailsAndTheNote_nameTheMonthAndTheAmountRoundedHalfUpToPaise() {
        assertThat(MonthNetCheck.details(YearMonth.of(2027, 1), new BigDecimal("-123456.785")))
                .isEqualTo("The worker's net pay for January 2027 is ₹1,23,456.79" + DETAILS_END);
        assertThat(MonthNetCheck.resolutionNote(new BigDecimal("0.004"))).isEqualTo(NOTE + "₹0.00.");
        assertThat(MonthNetCheck.resolutionNote(new BigDecimal("2500.5"))).isEqualTo(NOTE + "₹2,500.50.");
    }

    // ---- helpers ----

    /** A posted credit with only what the check reads. */
    private static PayrollCredit credit(UUID id, UUID workerId, UUID companyId, YearMonth payrollMonth,
                                        PayrollCreditStatus status, String net) {
        PayrollCredit credit = mock(PayrollCredit.class);
        when(credit.getId()).thenReturn(id);
        when(credit.getWorkerId()).thenReturn(workerId);
        when(credit.getCompanyId()).thenReturn(companyId);
        when(credit.getPayrollYearMonth()).thenReturn(payrollMonth);
        when(credit.getStatus()).thenReturn(status);
        when(credit.getNetAmount()).thenReturn(new BigDecimal(net));
        return credit;
    }

    private static UUID id(String name) {
        return UUID.nameUUIDFromBytes(("month-net-check:" + name).getBytes(StandardCharsets.UTF_8));
    }

    /** One worker-month as the nightly query returns it. */
    private record Candidate(UUID getWorkerId, LocalDate getPayrollMonth, BigDecimal getPayableNet,
                             UUID getNewestCreditId, UUID getNewestCompanyId, Boolean getOpenAnomaly)
            implements MonthNetCandidate {
    }
}
