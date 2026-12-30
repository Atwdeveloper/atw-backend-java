package in.anytimework.atwbackend.payroll.credit;

import in.anytimework.atwbackend.payroll.application.PayrollAnomalySearchCriteria;
import in.anytimework.atwbackend.payroll.application.PayrollAnomalyService;
import in.anytimework.atwbackend.payroll.application.PayrollAnomalyView;
import in.anytimework.atwbackend.payroll.application.PayrollMonthCloseService;
import in.anytimework.atwbackend.payroll.application.lookup.CorrectionResult;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCreditIngestionService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollMonthNetCheckService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollMonthNetCheckService.MonthNetRecheck;
import in.anytimework.atwbackend.payroll.credit.CorrectionPostings.Credited;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.Assignment;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.Company;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.CreditRow;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.StatutoryLine;
import in.anytimework.atwbackend.payroll.credit.application.PayrollCorrectionRowView;
import in.anytimework.atwbackend.payroll.credit.application.PayrollCreditQueryService;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatus;
import in.anytimework.atwbackend.payroll.domain.PayrollAnomalyType;
import in.anytimework.atwbackend.payroll.engine.PayText;
import in.anytimework.atwbackend.shared.api.PageResponse;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

import static in.anytimework.atwbackend.payroll.credit.CorrectionPostings.UNPAID_TRIAL_UNDECIDED;
import static in.anytimework.atwbackend.payroll.credit.CorrectionPostings.absentOn;
import static in.anytimework.atwbackend.payroll.credit.CorrectionPostings.correctedTo;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.OCT_1;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.OCT_31;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.SHIFT_END;
import static java.math.BigDecimal.ZERO;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Step 2a-2's month-level anomalies end to end on the local {@code atw_test} Postgres (brief §6.2 items 1 and 2).
 *
 * <ul>
 *   <li>MONTH_NET_NEGATIVE (plan §18 AS-62): one open per worker and payroll month while the worker's payable net for
 *       the month (the exact net of their PENDING and RELEASED credits, at every company) is below zero. A posting
 *       that takes the month below zero raises it, naming that credit, its company and the month; a second one finds
 *       it open and adds nothing; a posting that brings the month back to zero or more resolves it by itself (no
 *       admin, a note); a hand resolve is refused (422); the nightly re-check raises a missing one and resolves a
 *       stale one. HELD credits aren't payable, so they count only once their trial is released.</li>
 *   <li>RELEASE_SHORTFALL (AS-63): a trial's release whose HELD refund can't come off the running totals of the month
 *       it is released into (the 2a-1 scenario {@code aHeldRefundReleasedAloneIntoALaterMonth_...}) leaves a lasting
 *       record on the refund, naming the component and the amount.</li>
 * </ul>
 *
 * <p>The negative month is the 2a-1 deduction scenario: a whole ₹1,000 day took a ₹100 recurring deduction, and the day
 * is corrected to half an hour. A correction takes and refunds no deductions (Q13), so the month's net becomes the half
 * hour's net less ₹100: about −₹50. A released November day at another company keeps the worker's wallet above zero,
 * so the wallet lets the correction through (only October goes below zero). Every expected amount is added up here from the saved credits, never hardcoded;
 * the texts are the exact ones staff read.</p>
 *
 * <p>The data comes from {@link CreditTestFixture} (October 2026, a fully past month), through
 * {@link CorrectionPostings}: days are credited through the real {@code ingestDay} and corrected through the real
 * correction service. Every test uses a company of its own. Not {@code @Transactional}: the services commit, and
 * {@link CreditTestFixture#cleanUp()} deletes the test's rows, its anomalies included. The nightly re-check looks at the
 * whole database (that is its job); the assertions only look at the test's own worker.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class MonthNetNegativeIntegrationTest {

    private static final YearMonth OCTOBER = YearMonth.of(2026, 10);
    private static final LocalDate NOV_1 = LocalDate.of(2026, 11, 1);
    private static final LocalDate NOV_2 = LocalDate.of(2026, 11, 2);
    private static final LocalDate NOV_30 = LocalDate.of(2026, 11, 30);
    /** A Monday (4 Oct 2026 is a Sunday, the test vacancies' week-off). */
    private static final LocalDate OCT_5 = LocalDate.of(2026, 10, 5);
    private static final LocalDate OCT_6 = LocalDate.of(2026, 10, 6);
    private static final LocalTime NINE_FIFTEEN_AM = LocalTime.of(9, 15);
    private static final LocalTime NINE_THIRTY_AM = LocalTime.of(9, 30);
    private static final BigDecimal DAILY_RATE = new BigDecimal("1000.00");
    /** A recurring deduction a whole ₹1,000 day carries easily, and half an hour of it can't. */
    private static final BigDecimal DAILY_DEDUCTION = new BigDecimal("100.00");
    /** The refusal of a hand resolve ({@code PayrollAnomalyService}, plan §18 AS-62). */
    private static final String RESOLVES_BY_ITSELF = "This anomaly resolves by itself once the worker's net for the "
            + "month is back at zero or more, so it can't be resolved by hand.";

    @Autowired
    private ApplicationContext context;
    @Autowired
    private PayrollCreditIngestionService ingestion;
    @Autowired
    private PayrollMonthCloseService monthCloses;
    @Autowired
    private PayrollMonthNetCheckService monthNetCheck;
    @Autowired
    private PayrollAnomalyService anomalyService;
    @Autowired
    private PayrollCreditQueryService creditQueries;
    @Autowired
    private JdbcTemplate jdbc;

    private CreditTestFixture fx;
    private CorrectionPostings postings;

    @BeforeAll
    void createMasterData() {
        fx = new CreditTestFixture(context);
        fx.createMasterData();
        postings = new CorrectionPostings(fx, context);
    }

    @AfterEach
    void deleteTheTestsOwnRows() {
        fx.cleanUp();
    }

    @AfterAll
    void deleteMasterData() {
        if (fx != null) {
            fx.deleteMasterData();
        }
    }

    // =============================================================================================== raising

    /**
     * The correction to half an hour takes October below zero (about −₹50): one MONTH_NET_NEGATIVE is raised on the
     * correction, for the correction's company and October (its {@code period_month}), with the exact details; the
     * worklist shows the month. The correction still gets no per-credit NEGATIVE_NET (AS-28).
     */
    @Test
    void aCorrectionTakingTheMonthBelowZero_raisesOneMonthNetNegativeOnItForThatMonth() {
        Assignment a = dailyWithDeduction();
        Credited day = postings.credit(a, OCT_5, SHIFT_END);
        assertThat(anomalies(a.workerId(), "MONTH_NET_NEGATIVE")).as("a whole day: the month is above zero").isEmpty();

        CorrectionResult result = postings.post(correctedTo(a, day, NINE_THIRTY_AM));

        UUID correctionId = postings.correctionOf(a, result, day.only().id()).credit().id();
        BigDecimal net = payableNet(OCT_1, a);
        assertThat(net).as("the half hour's net less the ₹100 the day kept: about −₹50").isNegative()
                .isGreaterThan(DAILY_DEDUCTION.negate());
        Anomaly raised = onlyMonthNet(a.workerId());
        assertThat(raised.creditId()).as("the credit that took the month below zero").isEqualTo(correctionId);
        assertThat(raised.companyId()).isEqualTo(a.companyId());
        assertThat(raised.periodMonth()).isEqualTo(OCT_1);
        assertThat(raised.details()).isEqualTo(details("October 2026", net));
        assertThat(raised.resolved()).isFalse();
        assertThat(raised.resolvedAtSet()).isFalse();
        assertThat(fx.anomaliesOn(correctionId)).contains("MONTH_NET_NEGATIVE").doesNotContain("NEGATIVE_NET");

        PageResponse<PayrollAnomalyView> worklist = anomalyService.list(new PayrollAnomalySearchCriteria(null,
                a.workerId(), PayrollAnomalyType.MONTH_NET_NEGATIVE, false), PageRequest.of(0, 20));
        assertThat(worklist.content()).singleElement().satisfies(view -> {
            assertThat(view.id()).isEqualTo(raised.id());
            assertThat(view.periodMonth()).isEqualTo(OCTOBER);
            assertThat(view.payrollCreditId()).isEqualTo(correctionId);
            assertThat(view.details()).isEqualTo(raised.details());
        });
    }

    /**
     * A second correction of the same day, to a quarter of an hour, takes October further below zero. The anomaly is
     * already open, so nothing new is raised and the open one is left as it was (it still names the first correction).
     */
    @Test
    void aSecondPostingBelowZeroInTheSameMonth_raisesNoSecondAnomaly() {
        Assignment a = dailyWithDeduction();
        Credited day = postings.credit(a, OCT_5, SHIFT_END);
        postings.post(correctedTo(a, day, NINE_THIRTY_AM));
        Anomaly open = onlyMonthNet(a.workerId());
        BigDecimal netAfterTheFirst = payableNet(OCT_1, a);

        postings.post(correctedTo(a, day, NINE_FIFTEEN_AM));

        assertThat(payableNet(OCT_1, a)).as("further below zero").isLessThan(netAfterTheFirst);
        assertThat(anomalies(a.workerId(), "MONTH_NET_NEGATIVE")).as("still the one, unchanged")
                .containsExactly(open);
    }

    // ============================================================================================== resolving

    /**
     * Correcting the day back to a whole day brings October back above zero: the open anomaly resolves by itself, with
     * no admin and the note naming the month's net. Taken below zero again later, a new one is raised; the resolved
     * one stays as history.
     */
    @Test
    void aPostingBringingTheMonthBackToZeroOrMore_resolvesItByItself_andALaterDropRaisesANewOne() {
        Assignment a = dailyWithDeduction();
        Credited day = postings.credit(a, OCT_5, SHIFT_END);
        CorrectionResult down = postings.post(correctedTo(a, day, NINE_THIRTY_AM));
        UUID firstDrop = postings.correctionOf(a, down, day.only().id()).credit().id();

        postings.post(correctedTo(a, day, SHIFT_END));

        BigDecimal net = payableNet(OCT_1, a);
        assertThat(net).as("the whole day's net again").isPositive();
        Anomaly resolved = onlyMonthNet(a.workerId());
        assertThat(resolved.resolved()).isTrue();
        assertThat(resolved.resolvedAtSet()).isTrue();
        assertThat(resolved.resolvedByAdminId()).as("nobody resolved it: it resolved by itself").isNull();
        assertThat(resolved.resolutionNote()).isEqualTo(resolutionNote(net));
        assertThat(resolved.creditId()).as("it keeps the credit that raised it").isEqualTo(firstDrop);

        CorrectionResult downAgain = postings.post(correctedTo(a, day, NINE_THIRTY_AM));

        UUID secondDrop = postings.correctionOf(a, downAgain, day.only().id()).credit().id();
        List<Anomaly> all = anomalies(a.workerId(), "MONTH_NET_NEGATIVE");
        assertThat(all).hasSize(2);
        assertThat(all.get(0)).as("the resolved one, unchanged").isEqualTo(resolved);
        assertThat(all.get(1).resolved()).as("a new open one").isFalse();
        assertThat(all.get(1).creditId()).isEqualTo(secondDrop);
        assertThat(all.get(1).details()).isEqualTo(details("October 2026", payableNet(OCT_1, a)));
    }

    /** A new day's credit is a posting too: crediting 6 Oct brings October back above zero, which resolves it. */
    @Test
    void aNewDaysCreditBringingTheMonthBackAboveZero_resolvesItToo() {
        Assignment a = dailyWithDeduction();
        Credited day = postings.credit(a, OCT_5, SHIFT_END);
        postings.post(correctedTo(a, day, NINE_THIRTY_AM));
        assertThat(onlyMonthNet(a.workerId()).resolved()).isFalse();

        postings.credit(a, OCT_6, SHIFT_END);

        BigDecimal net = payableNet(OCT_1, a);
        assertThat(net).isPositive();
        Anomaly resolved = onlyMonthNet(a.workerId());
        assertThat(resolved.resolved()).isTrue();
        assertThat(resolved.resolvedByAdminId()).isNull();
        assertThat(resolved.resolutionNote()).isEqualTo(resolutionNote(net));
    }

    /** AS-62: a MONTH_NET_NEGATIVE resolves only by itself; resolving it by hand is refused and changes nothing. */
    @Test
    void aHandResolve_isRefusedWith422_andTheAnomalyStaysOpen() {
        Assignment a = dailyWithDeduction();
        Credited day = postings.credit(a, OCT_5, SHIFT_END);
        postings.post(correctedTo(a, day, NINE_THIRTY_AM));
        Anomaly open = onlyMonthNet(a.workerId());

        assertThatThrownBy(() -> anomalyService.resolve(open.id(), fx.adminId(), "Settled with the worker"))
                .isInstanceOfSatisfying(BusinessRuleException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(e.getMessage()).isEqualTo(RESOLVES_BY_ITSELF);
                });
        assertThat(onlyMonthNet(a.workerId())).isEqualTo(open);
    }

    // ============================================================================================ the nightly step

    /**
     * Two postings at the same moment can leave the anomaly out of date (no lock is taken, AS-62); here the open one
     * is simply missing (deleted with SQL). The nightly re-check of the worker-months with recent credits raises it
     * again, naming the month's newest payable credit (the correction) and its company.
     */
    @Test
    void theNightlyRecheck_raisesAMissingOne_onTheMonthsNewestPayableCredit() {
        Instant testStart = Instant.now().minus(Duration.ofMinutes(1));
        Assignment a = dailyWithDeduction();
        Credited day = postings.credit(a, OCT_5, SHIFT_END);
        CorrectionResult result = postings.post(correctedTo(a, day, NINE_THIRTY_AM));
        UUID correctionId = postings.correctionOf(a, result, day.only().id()).credit().id();
        jdbc.update("DELETE FROM payroll_anomaly WHERE worker_id = ? AND anomaly_type = 'MONTH_NET_NEGATIVE'",
                a.workerId());

        MonthNetRecheck recheck = monthNetCheck.recheck(testStart);

        assertThat(recheck.checked()).isPositive();
        assertThat(recheck.raised()).isPositive();
        Anomaly raised = onlyMonthNet(a.workerId());
        assertThat(raised.creditId()).isEqualTo(correctionId);
        assertThat(raised.companyId()).isEqualTo(a.companyId());
        assertThat(raised.periodMonth()).isEqualTo(OCT_1);
        assertThat(raised.details()).isEqualTo(details("October 2026", payableNet(OCT_1, a)));
        assertThat(raised.resolved()).isFalse();
    }

    /**
     * The other way round: an open one left behind for a month whose net is above zero (inserted with SQL). Open ones
     * are always re-checked, whatever the start time (here a day ahead, so only the open ones are looked at): it is
     * resolved by itself, with the note.
     */
    @Test
    void theNightlyRecheck_resolvesAStaleOne_whoseMonthIsAboveZero() {
        Assignment a = daily(fx.newCompany(), null);
        Credited day = postings.credit(a, OCT_5, SHIFT_END);
        jdbc.update("INSERT INTO payroll_anomaly (id, worker_id, company_id, payroll_credit_id, anomaly_type, "
                        + "detected_at, details, resolved, period_month) "
                        + "VALUES (?, ?, ?, ?, 'MONTH_NET_NEGATIVE', now(), 'Left behind by two postings at once', "
                        + "FALSE, ?)",
                UUID.randomUUID(), a.workerId(), a.companyId(), day.only().id(), OCT_1);

        MonthNetRecheck recheck = monthNetCheck.recheck(Instant.now().plus(Duration.ofDays(1)));

        assertThat(recheck.resolved()).isPositive();
        BigDecimal net = payableNet(OCT_1, a);
        assertThat(net).isPositive();
        Anomaly resolved = onlyMonthNet(a.workerId());
        assertThat(resolved.resolved()).isTrue();
        assertThat(resolved.resolvedAtSet()).isTrue();
        assertThat(resolved.resolvedByAdminId()).isNull();
        assertThat(resolved.resolutionNote()).isEqualTo(resolutionNote(net));
    }

    // ================================================================================================= HELD

    /**
     * HELD credits aren't payable, so they aren't in the month's net: the HELD refund in November (the trial day
     * corrected to an absence after October was released) raises nothing, at its posting or at the nightly re-check.
     * The trial's release makes it payable: November, which holds only the refund, is now below zero and gets the
     * anomaly on the refund; October (the original, released into it) is above zero and gets none.
     */
    @Test
    void heldCreditsDontCount_untilTheTrialsReleaseMakesThemPayable() {
        Instant testStart = Instant.now().minus(Duration.ofMinutes(1));
        HeldRefund held = heldRefundInNovember();
        assertThat(anomalies(held.assignment().workerId(), "MONTH_NET_NEGATIVE")).as("at the posting").isEmpty();

        monthNetCheck.recheck(testStart);

        assertThat(anomalies(held.assignment().workerId(), "MONTH_NET_NEGATIVE")).as("at the nightly re-check")
                .isEmpty();
        assertThat(correctionsListStatus(held)).as("the corrections list says the refund is held")
                .isEqualTo(PayrollCreditStatus.HELD);

        ingestion.releaseHeldCredits(held.assignment().applicationId());

        assertThat(correctionsListStatus(held)).as("a Daily trial's release pays it at once")
                .isEqualTo(PayrollCreditStatus.RELEASED);

        BigDecimal november = payableNet(NOV_1, held.assignment());
        assertThat(november).as("November holds only the released refund").isNegative()
                .isEqualByComparingTo(fx.credit(held.refund().id()).net());
        assertThat(payableNet(OCT_1, held.assignment())).as("October holds the released original").isPositive();
        Anomaly raised = onlyMonthNet(held.assignment().workerId());
        assertThat(raised.periodMonth()).isEqualTo(NOV_1);
        assertThat(raised.creditId()).isEqualTo(held.refund().id());
        assertThat(raised.companyId()).isEqualTo(held.assignment().companyId());
        assertThat(raised.details()).isEqualTo(details("November 2026", november));
        assertThat(raised.resolved()).isFalse();
    }

    /**
     * The 2a-2 review: a trial's release changes a month's net without creating a credit, so the nightly re-check picks
     * months by the credits' update time. Here the credits are older than the re-check's start (moved back with SQL),
     * the release makes November's refund payable, and the anomaly the release raised goes missing (deleted with SQL,
     * as two releases at the same moment could leave it): the re-check still finds November and raises it again.
     */
    @Test
    void theNightlyRecheck_findsAMonthATrialReleaseChanged_evenWhenItsCreditsAreOld() {
        HeldRefund held = heldRefundInNovember();
        UUID workerId = held.assignment().workerId();
        jdbc.update("UPDATE payroll_credit SET created_at = created_at - INTERVAL '10 days', "
                + "updated_at = updated_at - INTERVAL '10 days' WHERE worker_id = ?", workerId);
        Instant since = Instant.now().minus(Duration.ofMinutes(1));
        ingestion.releaseHeldCredits(held.assignment().applicationId());
        assertThat(onlyMonthNet(workerId).periodMonth()).as("raised by the release").isEqualTo(NOV_1);
        jdbc.update("DELETE FROM payroll_anomaly WHERE worker_id = ? AND anomaly_type = 'MONTH_NET_NEGATIVE'",
                workerId);

        MonthNetRecheck recheck = monthNetCheck.recheck(since);

        assertThat(recheck.raised()).isPositive();
        Anomaly raised = onlyMonthNet(workerId);
        assertThat(raised.periodMonth()).isEqualTo(NOV_1);
        assertThat(raised.creditId()).isEqualTo(held.refund().id());
        assertThat(raised.resolved()).isFalse();
    }

    // ======================================================================================= RELEASE_SHORTFALL

    /**
     * AS-63: at the trial's release the original adds its Employee PF to October, and the refund, alone in November
     * where the worker took no Employee PF, can take nothing off November's total (it stays at zero). The release
     * leaves a lasting record: one RELEASE_SHORTFALL on the refund (the first and only credit released into November),
     * at its company, with no month of its own, naming the rate row and the amount it couldn't take off.
     */
    @Test
    void aTrialReleaseWhoseRefundCantComeOffTheTotals_raisesReleaseShortfallOnTheRefund() {
        HeldRefund held = heldRefundInNovember();
        StatutoryLine originalPf = cappedLine(fx.statutoryLines(held.original().id()));
        StatutoryLine refundPf = cappedLine(fx.statutoryLines(held.refund().id()));
        assertThat(refundPf.amount()).as("the refund gives the day's Employee PF back")
                .isEqualByComparingTo(originalPf.amount().negate());
        String rateName = jdbc.queryForObject("SELECT name FROM statutory_component_rate WHERE id = ?", String.class,
                refundPf.rateId());

        ingestion.releaseHeldCredits(held.assignment().applicationId());

        assertThat(fx.runningTotalAmount(held.assignment().workerId(), OCT_1)).as("October took the day's PF in full")
                .isEqualByComparingTo(originalPf.amount());
        assertThat(fx.runningTotalAmount(held.assignment().workerId(), NOV_1)).as("November's total stays at zero")
                .isEqualByComparingTo(ZERO);
        List<Anomaly> shortfalls = anomalies(held.assignment().workerId(), "RELEASE_SHORTFALL");
        assertThat(shortfalls).as("one record, for November only").singleElement().satisfies(shortfall -> {
            assertThat(shortfall.creditId()).isEqualTo(held.refund().id());
            assertThat(shortfall.companyId()).isEqualTo(held.assignment().companyId());
            assertThat(shortfall.periodMonth()).as("only MONTH_NET_NEGATIVE has a month").isNull();
            assertThat(shortfall.resolved()).isFalse();
            assertThat(shortfall.details()).isEqualTo("Releasing 1 trial credit(s) into November 2026 couldn't take "
                    + rateName + ": " + PayText.inr(originalPf.amount()) + " off the month's running totals; they "
                    + "stay at zero. Check that month's PF/ESIC figures.");
        });
    }

    // ============================================================================================ across companies

    /**
     * TR-PAY-30: the month's net is the worker's, across companies. A correction takes one company's chain below zero,
     * but the worker's pay at another company that month covers it, so nothing is raised.
     */
    @Test
    void aNegativeChainAtOneCompany_coveredByTheWorkersPayAtAnother_raisesNothing() {
        UUID worker = fx.newWorker();
        Assignment covering = fx.assign(worker, fx.newCompany(), VacancyType.DAILY, DAILY_RATE, OCT_1, OCT_31, false,
                null, null, false);
        Assignment corrected = fx.assign(worker, fx.newCompany(), VacancyType.DAILY, DAILY_RATE, OCT_1, OCT_31, false,
                null, null, false);
        fx.recurringDeduction(corrected, DAILY_DEDUCTION);
        postings.credit(covering, OCT_5, SHIFT_END);
        Credited day = postings.credit(corrected, OCT_6, SHIFT_END);

        postings.post(correctedTo(corrected, day, NINE_THIRTY_AM));

        assertThat(payableNet(OCT_1, corrected)).as("this company's chain alone is below zero").isNegative();
        assertThat(payableNet(OCT_1, covering, corrected)).as("the worker's October is not").isPositive();
        assertThat(anomalies(worker, "MONTH_NET_NEGATIVE")).isEmpty();
    }

    // ============================================================================================== scenarios

    /** A Daily ₹1,000 assignment for October for a new worker at {@code company}; an unpaid trial if given. */
    private Assignment daily(Company company, Integer unpaidTrialHours) {
        return fx.assign(fx.newWorker(), company, VacancyType.DAILY, DAILY_RATE, OCT_1, OCT_31, false, null,
                unpaidTrialHours, false);
    }

    /**
     * {@link #daily} at a new company, with a ₹100 recurring deduction a worked day. The worker also has a whole ₹1,000
     * day released in November at another company: since the wallet (v1, slice 3) an admin's correction may not take a
     * worker's whole balance below zero, so their other pay covers what October's correction takes back, while October
     * itself still goes below zero. November's net stays above zero, so it raises nothing of its own.
     */
    private Assignment dailyWithDeduction() {
        Assignment a = daily(fx.newCompany(), null);
        fx.recurringDeduction(a, DAILY_DEDUCTION);
        Assignment cover = fx.assign(a.workerId(), fx.newCompany(), VacancyType.DAILY, DAILY_RATE, NOV_1, NOV_30,
                false, null, null, false);
        postings.credit(cover, NOV_2, SHIFT_END);
        return a;
    }

    /** The trial day, its HELD refund in November, and the assignment. */
    private record HeldRefund(Assignment assignment, CreditRow original, CreditRow refund) {
    }

    /**
     * The 2a-1 held-refund scenario: an unpaid trial's whole day on 5 Oct is credited HELD; October is released while
     * the trial waits; the day is then corrected to an absence, so its refund is HELD in November (October is
     * released), worth the day's net back.
     */
    private HeldRefund heldRefundInNovember() {
        Company company = fx.newCompany();
        Assignment a = daily(company, 4);
        Credited day = postings.credit(a, OCT_5, SHIFT_END, null, false, UNPAID_TRIAL_UNDECIDED);
        CreditRow original = day.only();
        assertThat(original.status()).isEqualTo("HELD");
        monthCloses.closeEarnings(company.id(), OCTOBER, fx.adminId());

        CorrectionResult result = postings.post(absentOn(a, day, UNPAID_TRIAL_UNDECIDED));

        CreditRow refund = postings.correctionOf(a, result, original.id()).credit();
        assertThat(refund.status()).isEqualTo("HELD");
        assertThat(refund.payrollMonth()).as("October is released").isEqualTo(NOV_1);
        assertThat(refund.net()).isNegative();
        return new HeldRefund(a, original, refund);
    }

    // ================================================================================================ reading

    /** The status the corrections list shows for the held refund's row (November, the refund's company). */
    private PayrollCreditStatus correctionsListStatus(HeldRefund held) {
        List<PayrollCorrectionRowView> rows = creditQueries.listCorrections(held.assignment().companyId(),
                YearMonth.from(NOV_1), PageRequest.of(0, 20)).content();
        assertThat(rows).singleElement().extracting(PayrollCorrectionRowView::creditCount).isEqualTo(1);
        return rows.get(0).status();
    }

    /** A {@code payroll_anomaly} row, read back with plain SQL. */
    private record Anomaly(UUID id, UUID companyId, UUID creditId, LocalDate periodMonth, String details,
                           boolean resolved, boolean resolvedAtSet, UUID resolvedByAdminId, String resolutionNote) {
    }

    /** The worker's anomalies of one type, oldest first. */
    private List<Anomaly> anomalies(UUID workerId, String anomalyType) {
        return jdbc.query("SELECT id, company_id, payroll_credit_id, period_month, details, resolved, "
                        + "resolved_at IS NOT NULL AS resolved_at_set, resolved_by_admin_id, resolution_note "
                        + "FROM payroll_anomaly WHERE worker_id = ? AND anomaly_type = ? ORDER BY detected_at, id",
                (rs, rowNum) -> new Anomaly(rs.getObject("id", UUID.class), rs.getObject("company_id", UUID.class),
                        rs.getObject("payroll_credit_id", UUID.class), rs.getObject("period_month", LocalDate.class),
                        rs.getString("details"), rs.getBoolean("resolved"), rs.getBoolean("resolved_at_set"),
                        rs.getObject("resolved_by_admin_id", UUID.class), rs.getString("resolution_note")),
                workerId, anomalyType);
    }

    /** The worker's one MONTH_NET_NEGATIVE. */
    private Anomaly onlyMonthNet(UUID workerId) {
        List<Anomaly> found = anomalies(workerId, "MONTH_NET_NEGATIVE");
        assertThat(found).as("one MONTH_NET_NEGATIVE for the worker").hasSize(1);
        return found.get(0);
    }

    /**
     * The worker's payable net for a payroll month as AS-62 defines it, added up here from the assignments' saved
     * credits: the exact net of the PENDING and RELEASED ones; HELD and FORFEITED left out, nothing rounded.
     */
    private BigDecimal payableNet(LocalDate payrollMonth, Assignment... assignments) {
        BigDecimal net = ZERO;
        for (Assignment a : assignments) {
            for (CreditRow c : fx.credits(a.applicationId())) {
                if (c.payrollMonth().equals(payrollMonth)
                        && ("PENDING".equals(c.status()) || "RELEASED".equals(c.status()))) {
                    net = net.add(c.net());
                }
            }
        }
        return net;
    }

    /** The details of a raised MONTH_NET_NEGATIVE (AS-62) for a month below zero by {@code net}. */
    private static String details(String month, BigDecimal net) {
        return "The worker's net pay for " + month + " is " + PayText.inr(net.negate()) + " below zero after this "
                + "credit. It resolves by itself once the month's net is back at zero or more.";
    }

    /** The note of an automatic resolve (AS-62). */
    private static String resolutionNote(BigDecimal net) {
        return "Resolved automatically: the month's net is back at " + PayText.inr(net) + ".";
    }

    /** The one statutory line whose rate row has a monthly wage ceiling (Employee PF). */
    private static StatutoryLine cappedLine(List<StatutoryLine> lines) {
        List<StatutoryLine> capped = lines.stream().filter(StatutoryLine::capped).toList();
        assertThat(capped).as("one capped line (Employee PF)").hasSize(1);
        return capped.get(0);
    }
}
