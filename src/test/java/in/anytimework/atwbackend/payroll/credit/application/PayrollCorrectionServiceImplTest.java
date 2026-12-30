package in.anytimework.atwbackend.payroll.credit.application;

import in.anytimework.atwbackend.payroll.application.lookup.CorrectionMeta;
import in.anytimework.atwbackend.payroll.application.lookup.CorrectionPreview;
import in.anytimework.atwbackend.payroll.application.lookup.CorrectionResult;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest.DayKind;
import in.anytimework.atwbackend.payroll.credit.application.CreditReplayLoader.ReplayRules;
import in.anytimework.atwbackend.payroll.credit.domain.CreditType;
import in.anytimework.atwbackend.payroll.credit.domain.EarningLineKind;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCorrection;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCorrectionRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCredit;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditEarning;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditEarningRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatus;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatutory;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatutoryRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollExitRelease;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollExitReleaseRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollRunningTotal;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollRunningTotalRepository;
import in.anytimework.atwbackend.payroll.credit.domain.ReleaseKind;
import in.anytimework.atwbackend.payroll.credit.domain.StatutoryLineKind;
import in.anytimework.atwbackend.payroll.domain.PayrollAnomaly;
import in.anytimework.atwbackend.payroll.domain.PayrollAnomalyRepository;
import in.anytimework.atwbackend.payroll.domain.PayrollAnomalyType;
import in.anytimework.atwbackend.payroll.domain.PayrollMonthCloseRepository;
import in.anytimework.atwbackend.payroll.engine.BenefitPayout;
import in.anytimework.atwbackend.payroll.engine.EngineFixtures;
import in.anytimework.atwbackend.payroll.engine.PayCalculator;
import in.anytimework.atwbackend.payroll.engine.PayDestination;
import in.anytimework.atwbackend.payroll.engine.PayInput;
import in.anytimework.atwbackend.payroll.engine.PayResult;
import in.anytimework.atwbackend.payroll.engine.StatutoryLaw;
import in.anytimework.atwbackend.payroll.paystructure.application.PayRulesReader.LockedTerms;
import in.anytimework.atwbackend.payroll.paystructure.application.PayRulesReader.PreparedLaw;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.PaySection;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.settings.domain.MonthDays;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryVersionReader;
import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityPeriod;
import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityRule;
import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ConflictException;
import org.junit.jupiter.api.AfterEach;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.MockedStatic;
import org.springframework.beans.BeanUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyIterable;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link PayrollCorrectionServiceImpl}: previews and posts the correction of a credited day (plan §18 AS, step 2a-1).
 *
 * <p>How the test is wired: the repositories, the {@link CreditReplayLoader} and the {@link CreditDeductions} are
 * Mockito mocks; the {@link ReplayRules} are real records built from small real values (one original's snapshot);
 * {@link RunningTotals} and {@link PayrollMonths} are the real classes (Mockito spies) over mocked repositories,
 * where a month with no close row is open; {@link CorrectionDeltas} and the domain factories are real; and the
 * engine ({@link PayCalculator#calculate}) is replaced with hand-made results, a whole Daily day (share 1) and a half
 * day (share 0.5), picked by the share in its input. Every other engine method stays real ({@code monthlyCap}). No
 * Spring, no database: the database paths (locks, constraints, concurrency) are in the integration tests.</p>
 */
class PayrollCorrectionServiceImplTest {

    /** A Tuesday in November 2026 (30 days). */
    private static final LocalDate DATE = LocalDate.of(2026, 11, 10);
    private static final LocalDate FIRST_OF_NOVEMBER = LocalDate.of(2026, 11, 1);
    private static final YearMonth NOVEMBER = YearMonth.of(2026, 11);
    private static final Instant NOW = Instant.parse("2026-11-20T06:30:00Z");
    private static final ZoneOffset IST = ZoneOffset.ofHoursMinutes(5, 30);
    private static final BigDecimal HALF = new BigDecimal("0.5");

    private static final UUID APPLICATION = id("vacancy application");
    private static final UUID VACANCY = id("vacancy");
    private static final UUID WORKER = id("worker");
    private static final UUID COMPANY = id("company");
    private static final UUID DESIGNATION = id("designation");
    private static final UUID ADDRESS = id("company address");
    private static final UUID ATTENDANCE = id("attendance");
    private static final UUID APPROVAL = id("attendance approval");
    private static final UUID ADMIN = id("admin");
    private static final UUID HEADER = id("correction header");
    private static final UUID ORIGINAL = id("original day credit");
    private static final UUID FIRST_CORRECTION = id("first correction of the day");
    private static final UUID VACANCY_PAY_STRUCTURE = id("vacancy pay structure");
    private static final UUID PAY_STRUCTURE_VERSION = id("pay structure version");
    private static final UUID MINIMUM_WAGE_RATE = id("minimum wage rate");
    /** A well-formed fingerprint that no preview here gives. */
    private static final String SOME_OTHER_FINGERPRINT = "ab".repeat(32);
    /** An unpaid trial whose outcome isn't known yet: the day's credits are HELD. */
    private static final PayrollIngestionRequest.Trial UNPAID_TRIAL_UNDECIDED =
            new PayrollIngestionRequest.Trial(true, false, false);

    private static final UUID BASIC = id("Basic Pay");
    private static final UUID EPF = id("category EPF");
    private static final UUID EMPLOYEE_PF = id("Employee PF");
    private static final UUID EMPLOYER_EPF = id("Employer EPF");
    /** EPF for everyone; only Employee PF has a monthly ceiling (12% of ₹15,000 = ₹1,800). */
    private static final StatutoryLaw LAW = new StatutoryLaw(List.of(
            new StatutoryLaw.Category(EPF, "EPF", "EPF", true, true, true, EligibilityRule.EVERYONE,
                    EligibilityPeriod.MONTH, List.of(
                    lawRow(EMPLOYEE_PF, "Employee PF", PaidBy.WORKER, "12", "15000"),
                    lawRow(EMPLOYER_EPF, "Employer EPF", PaidBy.COMPANY, "3.67", null)))));
    private static final Map<UUID, UUID> RATE_IDS = Map.of(
            EMPLOYEE_PF, id("rate Employee PF"),
            EMPLOYER_EPF, id("rate Employer EPF"));
    private static final PayStructureSpec SPEC = new PayStructureSpec(PayStructureType.DAILY, List.of(), Map.of());

    private final PayrollCreditRepository credits = mock(PayrollCreditRepository.class);
    private final PayrollCreditEarningRepository earnings = mock(PayrollCreditEarningRepository.class);
    private final PayrollCreditStatutoryRepository statutoryLines = mock(PayrollCreditStatutoryRepository.class);
    private final PayrollCorrectionRepository corrections = mock(PayrollCorrectionRepository.class);
    private final PayrollExitReleaseRepository exitReleases = mock(PayrollExitReleaseRepository.class);
    private final PayrollAnomalyRepository anomalies = mock(PayrollAnomalyRepository.class);
    private final MonthNetCheck monthNetCheck = mock(MonthNetCheck.class);
    private final CreditReplayLoader replayLoader = mock(CreditReplayLoader.class);
    private final PayrollMonthCloseRepository monthCloses = mock(PayrollMonthCloseRepository.class);
    private final PayrollMonths payrollMonths = spy(new PayrollMonths(monthCloses));
    private final PayrollRunningTotalRepository totalsRepository = mock(PayrollRunningTotalRepository.class);
    private final RunningTotals runningTotals = spy(new RunningTotals(totalsRepository));
    private final CreditDeductions deductions = mock(CreditDeductions.class);
    private final JsonMapper json = new JsonMapper();
    private final EntityManager entityManager = mock(EntityManager.class);
    private final PayrollCorrectionServiceImpl service = new PayrollCorrectionServiceImpl(credits, earnings,
            statutoryLines, corrections, exitReleases, anomalies, monthNetCheck, replayLoader, payrollMonths,
            runningTotals, deductions, json, entityManager, Clock.fixed(NOW, ZoneOffset.UTC),
            mock(StatutoryVersionReader.class), mock(ReleasedPayWatch.class));

    /** What the service saved, in order. */
    private final List<PayrollCredit> savedCredits = new ArrayList<>();
    private final List<PayrollCreditEarning> savedEarnings = new ArrayList<>();
    private final List<PayrollCreditStatutory> savedStatutory = new ArrayList<>();
    private MockedStatic<PayCalculator> engine;

    @BeforeEach
    void recordWhatIsSaved() {
        when(credits.save(any(PayrollCredit.class))).thenAnswer(invocation -> {
            PayrollCredit credit = invocation.getArgument(0);
            ReflectionTestUtils.setField(credit, "id", id("correction " + (savedCredits.size() + 1)));
            savedCredits.add(credit);
            return credit;
        });
        when(corrections.save(any(PayrollCorrection.class))).thenAnswer(invocation -> {
            PayrollCorrection header = invocation.getArgument(0);
            ReflectionTestUtils.setField(header, "id", HEADER);
            return header;
        });
        when(earnings.saveAll(anyIterable())).thenAnswer(invocation -> {
            Iterable<PayrollCreditEarning> rows = invocation.getArgument(0);
            rows.forEach(savedEarnings::add);
            return List.of();
        });
        when(statutoryLines.saveAll(anyIterable())).thenAnswer(invocation -> {
            Iterable<PayrollCreditStatutory> rows = invocation.getArgument(0);
            rows.forEach(savedStatutory::add);
            return List.of();
        });
    }

    @AfterEach
    void putTheRealEngineBack() {
        if (engine != null) {
            engine.close();
        }
        TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(null);
    }

    // =================================================================================================================
    // A Daily day corrected to half a day: the exact difference, and only the posting locks and writes
    // =================================================================================================================

    @Test
    void preview_ofAShorterDay_isTheDifferenceLineByLine_andTakesNoLockAndWritesNothing() {
        givenTheDayWasPaid(wholeDay(), BigDecimal.ONE);
        PayrollRunningTotal pf = pfTotalReadOnly("5000", "600");

        CorrectionPreview preview = service.previewCorrection(daily(halfDay()));

        assertThat(preview.vacancyApplicationId()).isEqualTo(APPLICATION);
        assertThat(preview.date()).isEqualTo(DATE);
        assertThat(preview.newCreditTypes()).isEmpty();
        assertThat(preview.notCorrected()).isEmpty();
        assertThat(preview.grossChange()).isEqualTo(new BigDecimal("-350.000000"));
        assertThat(preview.netChange()).isEqualTo(new BigDecimal("-308.000000"));
        assertThat(preview.corrections()).singleElement().satisfies(change -> {
            assertThat(change.originalCreditId()).isEqualTo(ORIGINAL);
            assertThat(change.creditType()).isEqualTo("DAY");
            assertThat(change.payrollMonth()).isEqualTo(NOVEMBER);
            assertThat(change.status()).isEqualTo("RELEASED");
            assertThat(change.releaseKind()).isEqualTo("AT_ONCE");
            assertThat(change.grossChange()).isEqualTo(new BigDecimal("-350.000000"));
            assertThat(change.workerStatutoryChange()).isEqualTo(new BigDecimal("-42.000000"));
            assertThat(change.companyStatutoryChange()).isEqualTo(new BigDecimal("-12.845000"));
            assertThat(change.fundChange()).isEqualTo(new BigDecimal("0.000000"));
            assertThat(change.minWageTopUpChange()).isEqualTo(new BigDecimal("0.000000"));
            assertThat(change.netChange()).isEqualTo(new BigDecimal("-308.000000"));
            assertThat(change.earnings()).containsExactly(
                    new CorrectionPreview.EarningChange(BASIC, false, new BigDecimal("-350.000000")));
            assertThat(change.statutory()).containsExactlyInAnyOrder(
                    new CorrectionPreview.StatutoryChange(EMPLOYEE_PF, "WORKER", new BigDecimal("-350.000000"),
                            new BigDecimal("-42.000000"), new BigDecimal("0.000000")),
                    new CorrectionPreview.StatutoryChange(EMPLOYER_EPF, "COMPANY", new BigDecimal("-350.000000"),
                            new BigDecimal("-12.845000"), new BigDecimal("0.000000")));
            assertThat(change.warnings()).isEmpty();
        });
        assertThat(preview.fingerprint())
                .isEqualTo(CorrectionDeltas.fingerprint(APPLICATION, DATE, preview.corrections()));

        // No lock, no write: the months are found without their locks and the totals only read.
        verify(credits, never()).lockAssignment(anyLong());
        verify(monthCloses, never()).lockMonthForCredit(any(), any());
        verify(runningTotals).peek(WORKER, NOVEMBER, Set.of(EMPLOYEE_PF));
        verify(runningTotals, never()).lock(any(), any(), any());
        verify(credits, never()).save(any(PayrollCredit.class));
        verifyNoInteractions(corrections, anomalies, exitReleases);
        assertThat(pf.getAmountUsed()).isEqualByComparingTo("600");
    }

    @Test
    void correctDay_postsTheReviewedDifference_inTheLockOrder() {
        givenTheDayWasPaid(wholeDay(), BigDecimal.ONE);
        PayrollRunningTotal pf = pfTotalLocked("5000", "600");
        pfTotalReadOnly(pf);
        CorrectionPreview preview = service.previewCorrection(daily(halfDay()));

        CorrectionResult result = service.correctDay(daily(halfDay()), meta(preview.fingerprint()));

        assertThat(result.alreadyPosted()).isFalse();
        assertThat(result.payrollCorrectionId()).isEqualTo(HEADER);
        assertThat(result.correctionCreditIds()).containsExactly(id("correction 1"));
        assertThat(result.posted()).isEqualTo(preview);

        // The header: the approval, the reason as written (trimmed) and the reviewed fingerprint.
        ArgumentCaptor<PayrollCorrection> header = ArgumentCaptor.forClass(PayrollCorrection.class);
        verify(corrections).save(header.capture());
        assertThat(header.getValue().getAttendanceApprovalId()).isEqualTo(APPROVAL);
        assertThat(header.getValue().getVacancyApplicationId()).isEqualTo(APPLICATION);
        assertThat(header.getValue().getCreditDate()).isEqualTo(DATE);
        assertThat(header.getValue().getReason()).isEqualTo("Left at 13:30, not 18:00");
        assertThat(header.getValue().getFingerprint()).isEqualTo(preview.fingerprint());
        assertThat(header.getValue().getChangeSummary()).as("this meta has no change summary").isNull();

        // One correction credit: signed amounts, no deductions, released at once (Daily), linked both ways.
        assertThat(savedCredits).singleElement().satisfies(credit -> {
            assertThat(credit.getCreditType()).isEqualTo(CreditType.CORRECTION);
            assertThat(credit.getCorrectsCreditId()).isEqualTo(ORIGINAL);
            assertThat(credit.getPayrollCorrectionId()).isEqualTo(HEADER);
            assertThat(credit.getPayrollYearMonth()).isEqualTo(NOVEMBER);
            assertThat(credit.getGrossAmount()).isEqualByComparingTo("-350");
            assertThat(credit.getWorkerStatutoryTotal()).isEqualByComparingTo("-42");
            assertThat(credit.getCompanyStatutoryTotal()).isEqualByComparingTo("-12.845");
            assertThat(credit.getFundTotal()).isEqualByComparingTo("0");
            assertThat(credit.getTotalDeductionsApplied()).isEqualByComparingTo("0");
            assertThat(credit.getNetAmount()).isEqualByComparingTo("-308");
            assertThat(credit.getStatus()).isEqualTo(PayrollCreditStatus.RELEASED);
            assertThat(credit.getReleaseKind()).isEqualTo(ReleaseKind.AT_ONCE);
            assertThat(credit.getReleasedAt()).isEqualTo(NOW);
            assertThat(credit.getOvertimeMinutes()).isNull();
        });
        // Its lines: the arrears on Basic, and a correction line per statutory row.
        assertThat(savedEarnings).singleElement().satisfies(line -> {
            assertThat(line.getPayrollCreditId()).isEqualTo(id("correction 1"));
            assertThat(line.getLineKind()).isEqualTo(EarningLineKind.ARREARS);
            assertThat(line.getPayComponentId()).isEqualTo(BASIC);
            assertThat(line.getAmount()).isEqualByComparingTo("-350");
        });
        assertThat(savedStatutory).hasSize(2).allSatisfy(line -> {
            assertThat(line.getLineKind()).isEqualTo(StatutoryLineKind.CORRECTION);
            assertThat(line.getStatutoryComponentRateId()).isEqualTo(RATE_IDS.get(line.getStatutoryComponentId()));
            assertThat(line.getBaseAmount()).isEqualByComparingTo("-350");
        });
        // The refund lowers the month's Employee PF total; Employer EPF has no ceiling, so it has no total.
        assertThat(pf.getAmountUsed()).isEqualByComparingTo("558");
        assertThat(pf.getBaseUsed()).isEqualByComparingTo("4650");
        // The snapshot keeps the corrected facts and what the target run used, and reads back the way the service
        // reads an earlier correction's snapshot.
        CorrectionSnapshot snapshot = json.readValue(savedCredits.get(0).getSettingsSnapshot(),
                CorrectionSnapshot.class);
        assertThat(snapshot.originalCreditId()).isEqualTo(ORIGINAL);
        assertThat(snapshot.dayKind()).isEqualTo(DayKind.WORKED);
        assertThat(snapshot.minutesInShift()).isEqualTo(270);
        assertThat(snapshot.targetFacts().share()).isEqualByComparingTo("0.5");
        assertThat(snapshot.targetFacts().payRate()).isEqualByComparingTo("700");
        assertThat(snapshot.targetFacts().minutesInShift()).isEqualTo(270);
        assertThat(snapshot.limitedChange()).isEmpty();
        assertThat(snapshot.runningTotalShortfall()).isEmpty();
        // A negative correction is normal: no NEGATIVE_NET (or any) anomaly on the credit. Its month's net is checked
        // instead (plan §18 AS-62), with the credit it posted.
        verifyNoInteractions(anomalies);
        verify(monthNetCheck).checkPosted(savedCredits);

        // The lock order: the assignment, then (under it) the repeat check and the day's chain, then the month's
        // shared lock, then the month's running totals; the writes come last, and the month-net check after them.
        InOrder order = inOrder(credits, corrections, monthCloses, totalsRepository, monthNetCheck);
        order.verify(credits).lockAssignment(PayrollCreditService.lockKey(APPLICATION));
        order.verify(corrections).findByAttendanceApprovalId(APPROVAL);
        order.verify(credits).findDayChain(APPLICATION, DATE);
        order.verify(monthCloses).lockMonthForCredit(COMPANY, NOVEMBER);
        order.verify(totalsRepository).lockAll(WORKER, FIRST_OF_NOVEMBER, List.of(EMPLOYEE_PF));
        order.verify(corrections).save(any(PayrollCorrection.class));
        order.verify(credits).save(any(PayrollCredit.class));
        order.verify(monthNetCheck).checkPosted(savedCredits);
    }

    @Test
    void correctDay_anIncreaseOverTheMonthsCeiling_isCut_noted_andRaisesCorrectionLimited() {
        // The half day was paid; the whole day is right. Employee PF rises by ₹42 but only ₹10 fits this month.
        givenTheDayWasPaid(halfDayResult(), HALF);
        PayrollRunningTotal pf = pfTotalLocked("14900", "1790");
        pfTotalReadOnly(pf);
        CorrectionPreview preview = service.previewCorrection(daily(wholeDayWorked()));

        String note = "₹32.00 not deducted: the worker's Employee PF for November 2026 is at its ceiling (₹1,800.00 a"
                + " month)";
        assertThat(preview.corrections()).singleElement().satisfies(change -> {
            assertThat(change.grossChange()).isEqualTo(new BigDecimal("350.000000"));
            assertThat(change.workerStatutoryChange()).isEqualTo(new BigDecimal("10.000000"));
            // Employer EPF has no ceiling: its whole change is posted, whatever the cut does to Employee PF.
            assertThat(change.companyStatutoryChange()).isEqualTo(new BigDecimal("12.845000"));
            assertThat(change.netChange()).isEqualTo(new BigDecimal("340.000000"));
            assertThat(change.statutory()).containsExactlyInAnyOrder(
                    new CorrectionPreview.StatutoryChange(EMPLOYEE_PF, "WORKER", new BigDecimal("350.000000"),
                            new BigDecimal("10.000000"), new BigDecimal("32.000000")),
                    new CorrectionPreview.StatutoryChange(EMPLOYER_EPF, "COMPANY", new BigDecimal("350.000000"),
                            new BigDecimal("12.845000"), new BigDecimal("0.000000")));
            assertThat(change.warnings()).containsExactly(note);
        });

        service.correctDay(daily(wholeDayWorked()), meta(preview.fingerprint()));

        assertThat(pf.getAmountUsed()).isEqualByComparingTo("1800");
        assertThat(pf.getBaseUsed()).isEqualByComparingTo("15250");
        assertThat(savedCredits).singleElement().satisfies(credit -> {
            assertThat(credit.getWorkerStatutoryTotal()).isEqualByComparingTo("10");
            assertThat(credit.getCompanyStatutoryTotal()).isEqualByComparingTo("12.845");
        });
        assertThat(savedStatutory).extracting(PayrollCreditStatutory::getStatutoryComponentId)
                .containsExactlyInAnyOrder(EMPLOYEE_PF, EMPLOYER_EPF);
        assertThat(savedStatutory).filteredOn(line -> line.getStatutoryComponentId().equals(EMPLOYEE_PF))
                .singleElement().satisfies(line -> {
                    assertThat(line.getAmount()).isEqualByComparingTo("10");
                    assertThat(line.getNote()).isEqualTo(note);
                });
        assertThat(savedStatutory).filteredOn(line -> line.getStatutoryComponentId().equals(EMPLOYER_EPF))
                .singleElement().satisfies(line -> {
                    assertThat(line.getLineKind()).isEqualTo(StatutoryLineKind.CORRECTION);
                    assertThat(line.getStatutoryComponentRateId()).isEqualTo(RATE_IDS.get(EMPLOYER_EPF));
                    assertThat(line.getPaidBy()).isEqualTo(PaidBy.COMPANY);
                    assertThat(line.getBaseAmount()).isEqualByComparingTo("350");
                    assertThat(line.getAmount()).isEqualByComparingTo("12.845");
                    assertThat(line.getNote()).isNull();
                });
        // The cut part goes into the snapshot: a later decrease of the day uses it up first.
        CorrectionSnapshot snapshot = json.readValue(savedCredits.get(0).getSettingsSnapshot(),
                CorrectionSnapshot.class);
        assertThat(snapshot.limitedChange()).containsOnlyKeys(EMPLOYEE_PF);
        assertThat(snapshot.limitedChange().get(EMPLOYEE_PF)).isEqualByComparingTo("32");
        ArgumentCaptor<PayrollAnomaly> anomaly = ArgumentCaptor.forClass(PayrollAnomaly.class);
        verify(anomalies).save(anomaly.capture());
        assertThat(anomaly.getValue().getAnomalyType()).isEqualTo(PayrollAnomalyType.CORRECTION_LIMITED);
        assertThat(anomaly.getValue().getPayrollCreditId()).isEqualTo(id("correction 1"));
        assertThat(anomaly.getValue().getDetails()).isEqualTo("A correction's statutory increase was cut by the"
                + " month's wage ceiling: " + note + ".");
    }

    // =================================================================================================================
    // An unpaid trial's HELD lines under the ceiling, and the day read again under the lock
    // =================================================================================================================

    /**
     * The ceiling counts the trial's HELD lines of the month netted with their sign, the same sum a new credit is
     * worked out with (plan §18 AP-2): a payroll month's HELD credits are released into one month together and netted
     * there, or forfeited together. The worker's November Employee PF is already at the ₹1,800 ceiling from other work,
     * but the trial's HELD lines of November net to a ₹60 refund (HELD corrections of days whose own month was
     * released while the trial was open), so the day's ₹42 increase fits in full. Flooring the HELD part at zero would
     * leave no room: the whole ₹42 would be cut, noted and raised as CORRECTION_LIMITED.
     */
    @Test
    void correctDay_aHeldIncrease_countsTheTrialsHeldLinesWithTheirSign_soANegativeHeldSumLeavesRoom() {
        givenTheDayWasPaid(heldDayCredit(halfDayResult()), halfDayResult(), HALF);
        PayrollRunningTotal pf = pfTotalReadOnly("15000", "1800");
        when(statutoryLines.sumHeldByComponent(APPLICATION, FIRST_OF_NOVEMBER, List.of(EMPLOYEE_PF)))
                .thenReturn(List.<Object[]>of(new Object[] {EMPLOYEE_PF, new BigDecimal("-60")}));
        PayrollIngestionRequest corrected = daily(wholeDayWorked(), UNPAID_TRIAL_UNDECIDED);
        CorrectionPreview preview = service.previewCorrection(corrected);

        assertThat(preview.corrections()).singleElement().satisfies(change -> {
            assertThat(change.status()).isEqualTo("HELD");
            assertThat(change.releaseKind()).isNull();
            assertThat(change.workerStatutoryChange()).isEqualTo(new BigDecimal("42.000000"));
            assertThat(change.statutory()).containsExactlyInAnyOrder(
                    new CorrectionPreview.StatutoryChange(EMPLOYEE_PF, "WORKER", new BigDecimal("350.000000"),
                            new BigDecimal("42.000000"), new BigDecimal("0.000000")),
                    new CorrectionPreview.StatutoryChange(EMPLOYER_EPF, "COMPANY", new BigDecimal("350.000000"),
                            new BigDecimal("12.845000"), new BigDecimal("0.000000")));
            assertThat(change.warnings()).isEmpty();
        });

        service.correctDay(corrected, meta(preview.fingerprint()));

        assertThat(savedCredits).singleElement().satisfies(credit -> {
            assertThat(credit.getStatus()).isEqualTo(PayrollCreditStatus.HELD);
            assertThat(credit.getWorkerStatutoryTotal()).isEqualByComparingTo("42");
        });
        assertThat(savedStatutory).extracting(PayrollCreditStatutory::getStatutoryComponentId)
                .containsExactlyInAnyOrder(EMPLOYEE_PF, EMPLOYER_EPF);
        assertThat(savedStatutory).filteredOn(line -> line.getStatutoryComponentId().equals(EMPLOYEE_PF))
                .singleElement().satisfies(line -> {
                    assertThat(line.getAmount()).isEqualByComparingTo("42");
                    assertThat(line.getNote()).isNull();
                });
        CorrectionSnapshot snapshot = json.readValue(savedCredits.get(0).getSettingsSnapshot(),
                CorrectionSnapshot.class);
        assertThat(snapshot.limitedChange()).isEmpty();
        verifyNoInteractions(anomalies);
        // A HELD change only reads the month's totals: the trial's release adds it to them.
        verify(runningTotals, never()).lock(any(), any(), any());
        assertThat(pf.getAmountUsed()).isEqualByComparingTo("1800");
    }

    /**
     * The calling transaction may already hold the day's credits and the exit marker (a preview a moment before, in
     * the same transaction), and a query hands those instances back as they were loaded: a release, a forfeit or an
     * exit that committed since would be missed, and the fingerprint would match the old state. So the posting reads
     * every credit of the day's chain (here the original and its first correction) and the marker again, right after
     * finding them under the assignment lock and before the month locks; the preview, which writes nothing, never
     * does. A Salary day (the only kind whose money state depends on the marker), corrected back to the whole day after
     * the worker left.
     */
    @Test
    void correctDay_readsEveryCreditOfTheDayAndTheExitMarkerAgainUnderTheLock_andThePreviewNeverDoes() {
        PayrollCredit original = salaryDayCredit(wholeDay());
        PayrollCredit firstCorrection = PayrollCredit.correction(original, id("first correction header"), NOVEMBER,
                new PayrollCredit.CorrectionAmounts(new BigDecimal("-350"), new BigDecimal("-42"),
                        new BigDecimal("-12.845"), BigDecimal.ZERO, BigDecimal.ZERO, false),
                json.writeValueAsString(CorrectionSnapshot.of(ORIGINAL, halfDay(), null, List.of(), Map.of(),
                        Map.of())), false, true, NOW.minusSeconds(86_400));
        ReflectionTestUtils.setField(firstCorrection, "id", FIRST_CORRECTION);
        when(credits.findDayChain(APPLICATION, DATE)).thenReturn(List.of(original, firstCorrection));
        when(earnings.findByPayrollCreditIdIn(List.of(ORIGINAL, FIRST_CORRECTION))).thenReturn(List.of(
                PayrollCreditEarning.component(ORIGINAL, basic("700")),
                PayrollCreditEarning.arrears(FIRST_CORRECTION, BASIC, PaySection.PAY_RATE_BREAKUP, true, false,
                        PayDestination.WALLET, new BigDecimal("-350"))));
        List<PayrollCreditStatutory> lines = new ArrayList<>(statutoryLinesOf(wholeDay()));
        lines.add(PayrollCreditStatutory.correction(FIRST_CORRECTION, EMPLOYEE_PF, RATE_IDS.get(EMPLOYEE_PF),
                PaidBy.WORKER, new BigDecimal("-350"), new BigDecimal("-42"), null));
        lines.add(PayrollCreditStatutory.correction(FIRST_CORRECTION, EMPLOYER_EPF, RATE_IDS.get(EMPLOYER_EPF),
                PaidBy.COMPANY, new BigDecimal("-350"), new BigDecimal("-12.845"), null));
        when(statutoryLines.findByPayrollCreditIdIn(List.of(ORIGINAL, FIRST_CORRECTION))).thenReturn(lines);
        when(replayLoader.load(any(), any(), any())).thenReturn(rules(original, BigDecimal.ONE));
        engineAnswersByShare();
        PayrollExitRelease marker = PayrollExitRelease.of(APPLICATION, null);
        ReflectionTestUtils.setField(marker, "id", id("exit marker"));
        when(exitReleases.findByVacancyApplicationId(APPLICATION)).thenReturn(Optional.of(marker));
        PayrollRunningTotal pf = pfTotalLocked("5000", "600");
        pfTotalReadOnly(pf);

        CorrectionPreview preview = service.previewCorrection(salary(wholeDayWorked()));

        verifyNoInteractions(entityManager);
        // What is posted is the half day (the original and its first correction); the marker covers the day.
        assertThat(preview.corrections()).singleElement().satisfies(change -> {
            assertThat(change.grossChange()).isEqualTo(new BigDecimal("350.000000"));
            assertThat(change.status()).isEqualTo("RELEASED");
            assertThat(change.releaseKind()).isEqualTo("EXIT");
        });

        CorrectionResult result = service.correctDay(salary(wholeDayWorked()), meta(preview.fingerprint()));

        assertThat(result.correctionCreditIds()).containsExactly(id("correction 1"));
        assertThat(result.posted()).isEqualTo(preview);
        assertThat(savedCredits).singleElement().satisfies(credit -> {
            assertThat(credit.getStatus()).isEqualTo(PayrollCreditStatus.RELEASED);
            assertThat(credit.getReleaseKind()).isEqualTo(ReleaseKind.EXIT);
        });
        InOrder order = inOrder(credits, entityManager, exitReleases, monthCloses);
        order.verify(credits).lockAssignment(PayrollCreditService.lockKey(APPLICATION));
        order.verify(credits).findDayChain(APPLICATION, DATE);
        order.verify(entityManager).refresh(original);
        order.verify(entityManager).refresh(firstCorrection);
        order.verify(exitReleases).findByVacancyApplicationId(APPLICATION);
        order.verify(entityManager).refresh(marker);
        order.verify(monthCloses).lockMonthForCredit(COMPANY, NOVEMBER);
        verifyNoMoreInteractions(entityManager);
    }

    // =================================================================================================================
    // Refusals and repeats
    // =================================================================================================================

    @Test
    void correctDay_withAnotherFingerprint_isAConflict_andWritesNothing() {
        givenTheDayWasPaid(wholeDay(), BigDecimal.ONE);
        PayrollRunningTotal pf = pfTotalLocked("5000", "600");

        assertThatThrownBy(() -> service.correctDay(daily(halfDay()), meta(SOME_OTHER_FINGERPRINT)))
                .isInstanceOf(ConflictException.class)
                .hasMessage("The amounts changed since they were reviewed (the month was released, or another change"
                        + " reached this day). Review the correction again.");

        verify(corrections, never()).save(any(PayrollCorrection.class));
        verify(credits, never()).save(any(PayrollCredit.class));
        verifyNoInteractions(anomalies);
        assertThat(pf.getAmountUsed()).isEqualByComparingTo("600");
    }

    @Test
    void correctDay_aRepeatOfAnApproval_returnsTheFirstPosting_andWritesNothing() {
        PayrollCorrection first = PayrollCorrection.forAttendance(APPROVAL, APPLICATION, DATE, "Left early", ADMIN,
                ADMIN, true, SOME_OTHER_FINGERPRINT);
        ReflectionTestUtils.setField(first, "id", HEADER);
        when(corrections.findByAttendanceApprovalId(APPROVAL)).thenReturn(Optional.of(first));
        PayrollCredit original = dayCredit(wholeDay());
        PayrollCredit posted = PayrollCredit.correction(original, HEADER, NOVEMBER, new PayrollCredit.CorrectionAmounts(
                new BigDecimal("-350"), new BigDecimal("-42"), new BigDecimal("-12.845"), BigDecimal.ZERO,
                BigDecimal.ZERO, false), "{}", false, false, NOW.minusSeconds(60));
        ReflectionTestUtils.setField(posted, "id", id("first posting"));
        when(credits.findDayChain(APPLICATION, DATE)).thenReturn(List.of(original, posted));

        CorrectionResult result = service.correctDay(daily(halfDay()), meta(SOME_OTHER_FINGERPRINT));

        assertThat(result).isEqualTo(new CorrectionResult(HEADER, true, List.of(id("first posting")), null));
        InOrder order = inOrder(credits, corrections);
        order.verify(credits).lockAssignment(PayrollCreditService.lockKey(APPLICATION));
        order.verify(corrections).findByAttendanceApprovalId(APPROVAL);
        verify(corrections, never()).save(any(PayrollCorrection.class));
        verify(credits, never()).save(any(PayrollCredit.class));
        verifyNoInteractions(replayLoader, earnings, statutoryLines, monthCloses, totalsRepository, anomalies,
                monthNetCheck);
    }

    @Test
    void correctDay_anApprovalAlreadyPostedForAnotherDay_isRefused() {
        PayrollCorrection first = PayrollCorrection.forAttendance(APPROVAL, APPLICATION, DATE.minusDays(1),
                "Left early", ADMIN, ADMIN, true, SOME_OTHER_FINGERPRINT);
        ReflectionTestUtils.setField(first, "id", HEADER);
        when(corrections.findByAttendanceApprovalId(APPROVAL)).thenReturn(Optional.of(first));

        assertThatThrownBy(() -> service.correctDay(daily(halfDay()), meta(SOME_OTHER_FINGERPRINT)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Attendance approval " + APPROVAL + " was already posted as a correction of another day");
        verify(corrections, never()).save(any(PayrollCorrection.class));
    }

    @Test
    void correctDay_insideRepeatableRead_isRefused_beforeAnyLock() {
        TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(Connection.TRANSACTION_REPEATABLE_READ);

        assertThatThrownBy(() -> service.correctDay(daily(halfDay()), meta(SOME_OTHER_FINGERPRINT)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageStartingWith("A correction must run in a READ COMMITTED transaction");
        verifyNoInteractions(credits, corrections);
    }

    @Test
    void correctDay_withABlankReason_isRefused_beforeAnyLock() {
        CorrectionMeta blank = new CorrectionMeta(APPROVAL, "   ", ADMIN, ADMIN, true, SOME_OTHER_FINGERPRINT);

        assertThatThrownBy(() -> service.correctDay(daily(halfDay()), blank))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("A correction needs its reason");
        verifyNoInteractions(credits, corrections);
    }

    @Test
    void preview_ofADayWithNoCredit_isRefused() {
        assertThatThrownBy(() -> service.previewCorrection(daily(halfDay())))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("10-Nov-2026 has no credit for this assignment, so there is nothing to correct: enter the"
                        + " day normally.");
        verify(credits, never()).lockAssignment(anyLong());
    }

    @Test
    void preview_ofAnotherWorkersCredits_isRefused() {
        PayrollCredit original = new PayrollCredit(draft(CreditType.DAY, id("another worker"), wholeDay(), false));
        ReflectionTestUtils.setField(original, "id", ORIGINAL);
        when(credits.findDayChain(APPLICATION, DATE)).thenReturn(List.of(original));

        assertThatThrownBy(() -> service.previewCorrection(daily(halfDay())))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("another worker, company or vacancy type");
    }

    @Test
    void aForfeitedCredit_isNeverCorrected_theNewTypesAreLeftToCrediting_andTheApprovalIsStillRecorded() {
        PayrollCredit forfeited = new PayrollCredit(draft(CreditType.DAY, WORKER, wholeDay(), true));
        ReflectionTestUtils.setField(forfeited, "id", ORIGINAL);
        forfeited.forfeit();
        when(credits.findDayChain(APPLICATION, DATE)).thenReturn(List.of(forfeited));
        // The corrected day has 90 overtime minutes: an OVERTIME credit the day doesn't have.
        PayrollIngestionRequest corrected = daily(worked(540, 90));

        CorrectionPreview preview = service.previewCorrection(corrected);

        assertThat(preview.corrections()).isEmpty();
        assertThat(preview.notCorrected()).containsExactly("The day credit of 10-Nov-2026 was forfeited (the unpaid"
                + " trial wasn't passed), so it isn't corrected.");
        assertThat(preview.newCreditTypes()).containsExactly("OVERTIME");
        assertThat(preview.grossChange()).isEqualByComparingTo("0");
        assertThat(preview.fingerprint()).isEqualTo(CorrectionDeltas.fingerprint(APPLICATION, DATE, List.of()));
        verifyNoInteractions(replayLoader, earnings, statutoryLines, monthCloses, totalsRepository);

        CorrectionResult result = service.correctDay(corrected, meta(preview.fingerprint()));

        // Nothing to post, but the approved correction still leaves its header (the audit record).
        assertThat(result).isEqualTo(new CorrectionResult(HEADER, false, List.of(), preview));
        verify(corrections).save(any(PayrollCorrection.class));
        verify(credits, never()).save(any(PayrollCredit.class));
    }

    @Test
    void aFestivalWorkCredit_isWorkedOutAgainLikeAnyOtherCredit_now() {
        // Step 2f lifts AS-37: a festival credit is replayed from its pinned multiplier (CreditReplayLoaderTest).
        PayrollCredit festival = new PayrollCredit(draft(CreditType.FESTIVAL_WORK, WORKER, wholeDay(), false));
        ReflectionTestUtils.setField(festival, "id", ORIGINAL);
        when(credits.findDayChain(APPLICATION, DATE)).thenReturn(List.of(festival));
        when(replayLoader.load(any(), any(), any())).thenThrow(new IllegalStateException("reached the replay"));

        assertThatThrownBy(() -> service.previewCorrection(daily(halfDay())))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("reached the replay");
    }

    @Test
    void aSavedCreditThatIsNotWorkedOutAgainExactly_isRefused_andNothingIsLockedOrWritten() {
        // The guard (TR-CC-03): the saved Basic line says ₹699, but the saved inputs give ₹700.
        PayResult saved = wholeDay();
        PayrollCredit original = dayCredit(saved);
        when(credits.findDayChain(APPLICATION, DATE)).thenReturn(List.of(original));
        when(earnings.findByPayrollCreditIdIn(List.of(ORIGINAL))).thenReturn(List.of(PayrollCreditEarning.component(
                ORIGINAL, basic("699"))));
        when(statutoryLines.findByPayrollCreditIdIn(List.of(ORIGINAL))).thenReturn(statutoryLinesOf(saved));
        when(replayLoader.load(any(), any(), any())).thenReturn(rules(original, BigDecimal.ONE));
        engineAnswersByShare();

        assertThatThrownBy(() -> service.correctDay(daily(halfDay()), meta(SOME_OTHER_FINGERPRINT)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("The day credit of 10-Nov-2026 can't be worked out again exactly from what it saved, so it"
                        + " can't be corrected safely. Nothing was changed.");
        verify(monthCloses, never()).lockMonthForCredit(any(), any());
        verify(corrections, never()).save(any(PayrollCorrection.class));
        verify(credits, never()).save(any(PayrollCredit.class));
    }

    // =================================================================================================================
    // Fixtures
    // =================================================================================================================

    private static UUID id(String name) {
        return UUID.nameUUIDFromBytes(("payroll-correction-service-test:" + name).getBytes(StandardCharsets.UTF_8));
    }

    private static StatutoryLaw.Row lawRow(UUID componentId, String name, PaidBy paidBy, String rate, String ceiling) {
        return new StatutoryLaw.Row(componentId, name, paidBy, true, new BigDecimal(rate),
                ceiling == null ? null : new BigDecimal(ceiling), null, null);
    }

    private static CorrectionMeta meta(String fingerprint) {
        return new CorrectionMeta(APPROVAL, "  Left at 13:30, not 18:00 ", ADMIN, ADMIN, true, fingerprint);
    }

    /** A Daily day outside any trial (₹700 a day); shift 09:00-18:00, an unpaid hour of lunch, a 540-minute span. */
    private static PayrollIngestionRequest daily(PayrollIngestionRequest.Day day) {
        return daily(day, PayrollIngestionRequest.Trial.NONE);
    }

    /** A Daily day (₹700 a day) in this trial, on the same shift. */
    private static PayrollIngestionRequest daily(PayrollIngestionRequest.Day day,
                                                 PayrollIngestionRequest.Trial trial) {
        return request(PayStructureType.DAILY, new BigDecimal("700"), trial, day);
    }

    /** A Salary day outside any trial (₹21,000 a month), on the same shift. */
    private static PayrollIngestionRequest salary(PayrollIngestionRequest.Day day) {
        return request(PayStructureType.SALARY, new BigDecimal("21000"), PayrollIngestionRequest.Trial.NONE, day);
    }

    private static PayrollIngestionRequest request(PayStructureType type, BigDecimal payRate,
                                                   PayrollIngestionRequest.Trial trial,
                                                   PayrollIngestionRequest.Day day) {
        return new PayrollIngestionRequest(APPLICATION, VACANCY, WORKER, COMPANY, DESIGNATION, ADDRESS, type, payRate,
                new PayrollIngestionRequest.Shift(LocalTime.of(9, 0), LocalTime.of(18, 0), 60, false), true, trial,
                day);
    }

    /** In at 09:00, out at 13:30: 270 of the shift's 540 minutes, half the day's pay. */
    private static PayrollIngestionRequest.Day halfDay() {
        return worked(270, null);
    }

    /** The whole shift, 09:00 to 18:00. */
    private static PayrollIngestionRequest.Day wholeDayWorked() {
        return worked(540, null);
    }

    private static PayrollIngestionRequest.Day worked(int minutesInShift, Integer overtimeMinutes) {
        Instant in = DATE.atTime(9, 0).toInstant(IST);
        return new PayrollIngestionRequest.Day(DATE, DayKind.WORKED, false, ATTENDANCE, in,
                in.plusSeconds(minutesInShift * 60L + (overtimeMinutes == null ? 0 : overtimeMinutes * 60L)),
                overtimeMinutes, null, minutesInShift, false);
    }

    /** The engine's whole Daily day: Basic ₹700; Employee PF ₹84 and Employer EPF ₹25.69 on it. */
    private static PayResult wholeDay() {
        return result("700", "84", "25.69");
    }

    /** The engine's half day: Basic ₹350; Employee PF ₹42 and Employer EPF ₹12.845 on it. */
    private static PayResult halfDayResult() {
        return result("350", "42", "12.845");
    }

    private static PayResult result(String basic, String employeePf, String employerEpf) {
        BigDecimal total = new BigDecimal(basic);
        BigDecimal worker = new BigDecimal(employeePf);
        BigDecimal company = new BigDecimal(employerEpf);
        BigDecimal zero = BigDecimal.ZERO;
        List<PayResult.StatutoryRow> rows = List.of(
                new PayResult.StatutoryRow(EPF, "EPF", "EPF", EMPLOYEE_PF, "Employee PF", PaidBy.WORKER, total,
                        new BigDecimal("12"), worker, null),
                new PayResult.StatutoryRow(EPF, "EPF", "EPF", EMPLOYER_EPF, "Employer EPF", PaidBy.COMPANY, total,
                        new BigDecimal("3.67"), company, null));
        PayResult.Totals totals = new PayResult.Totals(total, total, zero, worker, company, zero,
                total.subtract(worker), total.add(company), zero, total.add(company), zero, total.add(company));
        return new PayResult(null, total, new BigDecimal("283.000000"), zero, false, false,
                BenefitPayout.WITH_EACH_CREDIT, List.of(basic(basic)), rows, totals, null, List.of(), List.of());
    }

    private static PayResult.Line basic(String amount) {
        return new PayResult.Line(BASIC, "Basic Pay", "Basic Pay", PaySection.PAY_RATE_BREAKUP,
                ComponentKind.BASIC_PAY, new BigDecimal(amount), "Basic Pay formula", true, true,
                PayDestination.WALLET, false);
    }

    /** A Daily credit of {@link #DATE} with the result's totals; HELD for an unpaid trial when {@code held}. */
    private static PayrollCredit.Draft draft(CreditType type, UUID workerId, PayResult saved, boolean held) {
        PayrollCreditService.LineTotals totals = PayrollCreditService.LineTotals.of(saved);
        return new PayrollCredit.Draft(APPLICATION, workerId, COMPANY, ATTENDANCE, DATE, NOVEMBER, type, held,
                VACANCY_PAY_STRUCTURE, PAY_STRUCTURE_VERSION, MINIMUM_WAGE_RATE, "{}", totals.gross(),
                totals.workerStatutory(), totals.companyStatutory(), totals.fund(), BigDecimal.ZERO, BigDecimal.ZERO,
                false, null, PayStructureType.DAILY, held, false, false, NOW.minusSeconds(864_000));
    }

    /** The saved original DAY credit of {@link #DATE} for the result (RELEASED at once: Daily, no trial). */
    private static PayrollCredit dayCredit(PayResult saved) {
        PayrollCredit credit = new PayrollCredit(draft(CreditType.DAY, WORKER, saved, false));
        ReflectionTestUtils.setField(credit, "id", ORIGINAL);
        return credit;
    }

    /** The saved original DAY credit of {@link #DATE} for the result, HELD: an unpaid trial not decided yet. */
    private static PayrollCredit heldDayCredit(PayResult saved) {
        PayrollCredit credit = new PayrollCredit(draft(CreditType.DAY, WORKER, saved, true));
        ReflectionTestUtils.setField(credit, "id", ORIGINAL);
        return credit;
    }

    /**
     * The saved original Salary day credit of {@link #DATE} for the result, released at the worker's exit (the
     * assignment has ended, so its exit marker covers every day).
     */
    private static PayrollCredit salaryDayCredit(PayResult saved) {
        PayrollCreditService.LineTotals totals = PayrollCreditService.LineTotals.of(saved);
        PayrollCredit credit = new PayrollCredit(new PayrollCredit.Draft(APPLICATION, WORKER, COMPANY, ATTENDANCE, DATE,
                NOVEMBER, CreditType.SALARY_DAY, false, VACANCY_PAY_STRUCTURE, PAY_STRUCTURE_VERSION,
                MINIMUM_WAGE_RATE, "{}", totals.gross(), totals.workerStatutory(), totals.companyStatutory(),
                totals.fund(), BigDecimal.ZERO, BigDecimal.ZERO, false, null, PayStructureType.SALARY, false, false,
                true, NOW.minusSeconds(864_000)));
        ReflectionTestUtils.setField(credit, "id", ORIGINAL);
        return credit;
    }

    /** The statutory lines the credit writer saved for the result. */
    private static List<PayrollCreditStatutory> statutoryLinesOf(PayResult saved) {
        return saved.statutoryRows().stream()
                .map(r -> new PayrollCreditStatutory(ORIGINAL, r.componentId(), RATE_IDS.get(r.componentId()),
                        r.paidBy(), r.base(), r.amount(), r.note()))
                .toList();
    }

    /**
     * The day was credited from {@code saved} (worked out at {@code share}): its chain, its saved lines, the rules the
     * loader gives, and the engine.
     */
    private void givenTheDayWasPaid(PayResult saved, BigDecimal share) {
        givenTheDayWasPaid(dayCredit(saved), saved, share);
    }

    /** The same, for this original credit made from {@code saved} (a HELD one, say). */
    private void givenTheDayWasPaid(PayrollCredit original, PayResult saved, BigDecimal share) {
        when(credits.findDayChain(APPLICATION, DATE)).thenReturn(List.of(original));
        when(earnings.findByPayrollCreditIdIn(List.of(ORIGINAL))).thenReturn(saved.lines().stream()
                .map(l -> PayrollCreditEarning.component(ORIGINAL, l))
                .toList());
        when(statutoryLines.findByPayrollCreditIdIn(List.of(ORIGINAL))).thenReturn(statutoryLinesOf(saved));
        when(replayLoader.load(any(), any(), any())).thenReturn(rules(original, share));
        engineAnswersByShare();
    }

    /**
     * What the loader would give for the original: the locked terms and law of the date, and its snapshot (₹700 a
     * day, 8 paid hours, minimum wage ₹283, age 36, everyone eligible, ₹600 of Employee PF already in the month when
     * it was credited).
     */
    private static ReplayRules rules(PayrollCredit original, BigDecimal share) {
        CreditSnapshot.Facts facts = new CreditSnapshot.Facts(new BigDecimal("700"), new BigDecimal("8"), null, 30,
                1, false, new BigDecimal("283"), 36, false, null, Map.of(EMPLOYEE_PF, new BigDecimal("600")), false,
                true, true, share.compareTo(BigDecimal.ONE) == 0 ? 540 : 270, share);
        CreditSnapshot snapshot = new CreditSnapshot(EngineFixtures.settings(), MonthDays.CALENDAR, facts, List.of(),
                List.of(), List.of());
        PreparedLaw law = new PreparedLaw(SPEC, List.of(), LAW, List.of(), RATE_IDS, List.of());
        return new ReplayRules(new LockedTerms(VACANCY_PAY_STRUCTURE, PAY_STRUCTURE_VERSION, 1, SPEC, List.of(),
                Map.of()), Map.of(original.getId(), new ReplayRules.Laws(law, law, List.of())),
                Map.of(original.getId(), snapshot));
    }

    /**
     * Replaces {@link PayCalculator#calculate} for this test: a whole day for share 1, a half day otherwise. Every
     * other engine method runs for real.
     */
    private void engineAnswersByShare() {
        engine = mockStatic(PayCalculator.class, invocation -> {
            if (!invocation.getMethod().getName().equals("calculate")) {
                return invocation.callRealMethod();
            }
            PayInput input = invocation.getArgument(0);
            return input.credit().share().compareTo(BigDecimal.ONE) == 0 ? wholeDay() : halfDayResult();
        });
    }

    /** The worker's November Employee PF total, as the posting locks it. */
    private PayrollRunningTotal pfTotalLocked(String baseUsed, String amountUsed) {
        PayrollRunningTotal total = runningTotal(baseUsed, amountUsed);
        when(totalsRepository.lockAll(WORKER, FIRST_OF_NOVEMBER, List.of(EMPLOYEE_PF))).thenReturn(List.of(total));
        return total;
    }

    /** The worker's November Employee PF total, as the preview reads it. */
    private PayrollRunningTotal pfTotalReadOnly(String baseUsed, String amountUsed) {
        return pfTotalReadOnly(runningTotal(baseUsed, amountUsed));
    }

    private PayrollRunningTotal pfTotalReadOnly(PayrollRunningTotal total) {
        when(totalsRepository.findByWorkerIdAndPeriodMonthAndStatutoryComponentIdIn(WORKER, FIRST_OF_NOVEMBER,
                Set.of(EMPLOYEE_PF))).thenReturn(List.of(total));
        return total;
    }

    /** A worker's running total row (the entity has no public constructor: JPA creates it). */
    private static PayrollRunningTotal runningTotal(String baseUsed, String amountUsed) {
        PayrollRunningTotal total = BeanUtils.instantiateClass(PayrollRunningTotal.class);
        ReflectionTestUtils.setField(total, "id", UUID.randomUUID());
        ReflectionTestUtils.setField(total, "workerId", WORKER);
        ReflectionTestUtils.setField(total, "periodMonth", FIRST_OF_NOVEMBER);
        ReflectionTestUtils.setField(total, "statutoryComponentId", EMPLOYEE_PF);
        ReflectionTestUtils.setField(total, "baseUsed", new BigDecimal(baseUsed));
        ReflectionTestUtils.setField(total, "amountUsed", new BigDecimal(amountUsed));
        return total;
    }
}
