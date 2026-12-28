package in.anytimework.atwbackend.payroll.credit.application;

import in.anytimework.atwbackend.payroll.credit.application.LateNoticeArrearsPoster.ArrearsDayRequest;
import in.anytimework.atwbackend.payroll.credit.application.LateNoticeArrearsPoster.ArrearsDayResult;
import in.anytimework.atwbackend.payroll.credit.application.LateNoticeArrearsServiceImpl.LateNoticeRunResult;
import in.anytimework.atwbackend.payroll.credit.application.LateNoticeCandidateDays.CandidateDay;
import in.anytimework.atwbackend.payroll.credit.domain.LateNoticeArrearsStatus;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollLateNoticeArrears;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollLateNoticeArrearsRepository;
import in.anytimework.atwbackend.payroll.statutory.application.LateNoticeComparison;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryRowView;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryVersionReader;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryVersionView;
import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityPeriod;
import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityRule;
import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryRounding;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryVersionStatus;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.BeanUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link LateNoticeArrearsServiceImpl}: what one pass decides for a late government notice, and the nightly step over
 * every notice still pending (payroll redesign step 2a-3; plan §18 AS-22, AT-5, AT-8, AT-10, AT-13, AT-15). A new
 * category's first version and a notice that changes only names are DONE at once; one that changes more than rates is
 * NOT_AUTOMATIC with its reasons; a rate notice posts each candidate day and is DONE only when no day failed and the
 * pass started at least the settle time after the save. A version that isn't a live late notice gets nothing.
 *
 * <p>How it is wired: the statutory reader, the notice's row repository, the day poster, the candidate days and the
 * entity manager are Mockito mocks; the transaction manager is a mock behind the real {@link
 * org.springframework.transaction.support.TransactionTemplate}; the clock is fixed. The notice's row is the real
 * entity, so its transitions are the real ones. What the poster does with a day, and the real paging query, are
 * covered by the integration tests.</p>
 */
class LateNoticeArrearsServiceImplTest {

    /** The pass's moment: an hour after the notice was saved, beyond the 10-minute settle time. */
    private static final Instant NOW = Instant.parse("2026-05-20T21:30:00Z");
    private static final Duration SETTLE_TIME = Duration.ofMinutes(10);
    private static final LocalDate FROM = LocalDate.of(2026, 4, 1);

    private static final UUID ESIC = id("category ESIC");
    private static final UUID EMPLOYEE_ESIC = id("Employee ESIC");
    private static final UUID EMPLOYER_ESIC = id("Employer ESIC");
    private static final UUID NOTICE_ID = id("ESIC late notice from April 2026");
    private static final UUID PREVIOUS_ID = id("ESIC version of October 2025");
    private static final UUID ASSIGNMENT = id("assignment");

    private static final String SUMMARY_OF_ONE_DAY = "1 day(s) posted (1 credit(s)), 0 line(s) not automatic,"
            + " 0 failed.";

    private final StatutoryVersionReader versionReader = mock(StatutoryVersionReader.class);
    private final PayrollLateNoticeArrearsRepository arrearsRows = mock(PayrollLateNoticeArrearsRepository.class);
    private final LateNoticeArrearsPoster poster = mock(LateNoticeArrearsPoster.class);
    private final LateNoticeCandidateDays candidateDays = mock(LateNoticeCandidateDays.class);
    private final EntityManager entityManager = mock(EntityManager.class);
    private final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
    private final LateNoticeArrearsServiceImpl service = new LateNoticeArrearsServiceImpl(versionReader, arrearsRows,
            poster, candidateDays, entityManager, transactionManager, Clock.fixed(NOW, ZoneOffset.UTC), SETTLE_TIME);

    /** The ESIC version the notice replaces: Employee ESIC 0.75%, Employer ESIC 3.25%. */
    private final StatutoryVersionView previous = esic(PREVIOUS_ID, LocalDate.of(2025, 10, 1), false,
            StatutoryVersionStatus.ACTIVE, Instant.parse("2025-09-20T10:00:00Z"), "0.75", "3.25", "Employer ESIC");
    /** The notice's row, PENDING as {@code insertIfAbsent} adds it. */
    private final PayrollLateNoticeArrears row = arrearsRow(NOTICE_ID, LateNoticeArrearsStatus.PENDING);

    @BeforeEach
    void eachTransactionGetsAStatus() {
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
    }

    // =================================================================================================================
    // Not a live late notice: nothing written
    // =================================================================================================================

    /**
     * A version that doesn't exist, was cancelled, or wasn't saved as a late notice gets no pass: the result has no
     * status, and no row, transaction, day or post is touched.
     */
    @Test
    void aVersionThatIsntALiveLateNotice_getsNoPass_andNothingIsWritten() {
        List<Optional<StatutoryVersionReader.LateNotice>> versions = List.of(
                Optional.empty(),
                Optional.of(lateNotice(rateNotice(StatutoryVersionStatus.CANCELLED, true, NOW.minusSeconds(3600)))),
                Optional.of(lateNotice(rateNotice(StatutoryVersionStatus.ACTIVE, false, NOW.minusSeconds(3600)))));

        for (Optional<StatutoryVersionReader.LateNotice> version : versions) {
            when(versionReader.version(NOTICE_ID)).thenReturn(version);

            assertThat(service.runPass(NOTICE_ID)).isEqualTo(new LateNoticeRunResult(null, 0, 0, 0, 0));
        }
        verifyNoInteractions(arrearsRows, poster, candidateDays, entityManager, transactionManager);
    }

    /** A notice payroll already finished with (DONE or NOT_AUTOMATIC) is never run again (plan §18 AT-10). */
    @Test
    void aNoticePayrollAlreadyFinished_isNotRunAgain() {
        for (LateNoticeArrearsStatus finished : List.of(LateNoticeArrearsStatus.DONE,
                LateNoticeArrearsStatus.NOT_AUTOMATIC)) {
            givenTheNotice(rateNotice(StatutoryVersionStatus.ACTIVE, true, NOW.minusSeconds(3600)));
            when(arrearsRows.findById(NOTICE_ID)).thenReturn(Optional.of(arrearsRow(NOTICE_ID, finished)));

            assertThat(service.runPass(NOTICE_ID)).isEqualTo(new LateNoticeRunResult(finished, 0, 0, 0, 0));
        }
        verify(arrearsRows, times(2)).insertIfAbsent(NOTICE_ID);
        verify(versionReader, never()).previousLive(any());
        verifyNoInteractions(poster, candidateDays, entityManager);
    }

    // =================================================================================================================
    // The decisions that read no credit: finished at once
    // =================================================================================================================

    /** A new category's back-dated first version changes no credit: DONE at once (plan §18 AT-13). */
    @Test
    void aNewCategorysFirstVersion_isDone_withNoCreditChanged() {
        givenTheNotice(rateNotice(StatutoryVersionStatus.ACTIVE, true, NOW.minusSeconds(60)));
        when(versionReader.previousLive(NOTICE_ID)).thenReturn(Optional.empty());

        LateNoticeRunResult result = service.runPass(NOTICE_ID);

        assertThat(result).isEqualTo(new LateNoticeRunResult(LateNoticeArrearsStatus.DONE, 0, 0, 0, 0));
        assertThat(row.getStatus()).isEqualTo(LateNoticeArrearsStatus.DONE);
        assertThat(row.getLastSummary()).isEqualTo("New category: no credit already made changes.");
        assertThat(row.getCompletedAt()).isEqualTo(NOW);
        verifyNoInteractions(poster, candidateDays);
    }

    /**
     * A notice that changes more than rates gets no automatic arrears at all: NOT_AUTOMATIC with the reasons (plan §18
     * AS-22), though it also changes a rate, and no day is read.
     */
    @Test
    void aNoticeThatChangesMoreThanRates_isNotAutomatic_withItsReasons() {
        StatutoryVersionView notice = new StatutoryVersionView(NOTICE_ID, FROM, StatutoryVersionStatus.ACTIVE, true,
                EligibilityRule.WAGE_LIMIT, new BigDecimal("25000"), EligibilityPeriod.HALF_YEAR, false, true,
                "ESIC notice of 18 May", NOW.minusSeconds(3600), null, rows("notice", "1.00", "3.25", "Employer ESIC"));
        givenTheNotice(notice);
        when(versionReader.previousLive(NOTICE_ID)).thenReturn(Optional.of(previous));

        LateNoticeRunResult result = service.runPass(NOTICE_ID);

        assertThat(result.status()).isEqualTo(LateNoticeArrearsStatus.NOT_AUTOMATIC);
        assertThat(row.getNotAutomaticReason()).isEqualTo("Not only a rate change: the wage limit changed");
        assertThat(row.getCompletedAt()).isEqualTo(NOW);
        verifyNoInteractions(poster, candidateDays);
    }

    /**
     * A notice that changes only names or report fields moves no money (plan §18 AT-8): DONE at once, even right after
     * the save (the settle time is only for a pass that reads credits).
     */
    @Test
    void aNoticeThatChangesOnlyNames_isDoneAtOnce_withNoCreditChanged() {
        givenTheNotice(esic(NOTICE_ID, FROM, true, StatutoryVersionStatus.ACTIVE, NOW.minusSeconds(60), "0.75",
                "3.25", "Employer's ESIC"));
        when(versionReader.previousLive(NOTICE_ID)).thenReturn(Optional.of(previous));

        LateNoticeRunResult result = service.runPass(NOTICE_ID);

        assertThat(result).isEqualTo(new LateNoticeRunResult(LateNoticeArrearsStatus.DONE, 0, 0, 0, 0));
        assertThat(row.getLastSummary())
                .isEqualTo("Only names or report fields changed: no credit already made changes.");
        verifyNoInteractions(poster, candidateDays);
    }

    // =================================================================================================================
    // A rate notice: every candidate day posted
    // =================================================================================================================

    /**
     * Every candidate day of the notice's range is handed to the poster with the notice, its rows, the header texts and
     * both versions; a day posted counts with its credits and flagged lines, one already posted counts nothing. No day
     * failed and the save has settled, so the notice is DONE with the pass's summary.
     */
    @Test
    void aRateNotice_postsEveryCandidateDay_andIsDoneWhenNoneFailed() {
        StatutoryVersionView notice = rateNotice(StatutoryVersionStatus.ACTIVE, true, NOW.minusSeconds(3600));
        givenARateNotice(notice, Optional.empty());
        CandidateDay posted = new CandidateDay(LocalDate.of(2026, 4, 2), ASSIGNMENT);
        CandidateDay alreadyPosted = new CandidateDay(LocalDate.of(2026, 4, 3), ASSIGNMENT);
        when(candidateDays.page(NOTICE_ID, FROM, LateNoticeCandidateDays.OPEN_END,
                Set.of(EMPLOYEE_ESIC, EMPLOYER_ESIC), rateIds(notice), null))
                .thenReturn(List.of(posted, alreadyPosted));
        when(poster.postArrearsDay(any())).thenAnswer(invocation -> {
            ArrearsDayRequest request = invocation.getArgument(0);
            return request.date().equals(posted.date()) ? new ArrearsDayResult(false, id("arrears header"), 2, 1)
                    : ArrearsDayResult.ALREADY_POSTED;
        });

        LateNoticeRunResult result = service.runPass(NOTICE_ID);

        assertThat(result).isEqualTo(new LateNoticeRunResult(LateNoticeArrearsStatus.DONE, 1, 2, 1, 0));
        assertThat(row.getStatus()).isEqualTo(LateNoticeArrearsStatus.DONE);
        assertThat(row.getLastSummary()).isEqualTo("1 day(s) posted (2 credit(s)), 1 line(s) not automatic, 0 failed.");
        ArgumentCaptor<ArrearsDayRequest> requests = ArgumentCaptor.forClass(ArrearsDayRequest.class);
        verify(poster, times(2)).postArrearsDay(requests.capture());
        assertThat(requests.getAllValues()).containsExactly(request(notice, posted), request(notice, alreadyPosted));
    }

    /**
     * A day that fails (a business refusal or anything else) undoes only itself: it is counted, the pass goes on to
     * the next day, and the notice stays PENDING for the next night with the pass's summary (plan §18 AT-10, AT-15).
     */
    @Test
    void aDayThatFails_isCounted_thePassGoesOn_andTheNoticeStaysPending() {
        StatutoryVersionView notice = rateNotice(StatutoryVersionStatus.ACTIVE, true, NOW.minusSeconds(3600));
        givenARateNotice(notice, Optional.empty());
        List<CandidateDay> days = List.of(new CandidateDay(LocalDate.of(2026, 4, 2), ASSIGNMENT),
                new CandidateDay(LocalDate.of(2026, 4, 3), ASSIGNMENT),
                new CandidateDay(LocalDate.of(2026, 4, 4), ASSIGNMENT));
        when(candidateDays.page(any(), any(), any(), any(), any(), any())).thenReturn(days);
        when(poster.postArrearsDay(any())).thenAnswer(invocation -> {
            ArrearsDayRequest request = invocation.getArgument(0);
            if (request.date().getDayOfMonth() == 2) {
                throw new BusinessRuleException("The day's assignment is locked by another correction.");
            }
            if (request.date().getDayOfMonth() == 3) {
                throw new IllegalStateException("connection reset");
            }
            return new ArrearsDayResult(false, id("arrears header"), 1, 0);
        });

        LateNoticeRunResult result = service.runPass(NOTICE_ID);

        assertThat(result).isEqualTo(new LateNoticeRunResult(LateNoticeArrearsStatus.PENDING, 1, 1, 0, 2));
        assertThat(row.getStatus()).isEqualTo(LateNoticeArrearsStatus.PENDING);
        assertThat(row.getLastSummary()).isEqualTo("1 day(s) posted (1 credit(s)), 0 line(s) not automatic, 2 failed.");
        assertThat(row.getLastRunAt()).isEqualTo(NOW);
        assertThat(row.getCompletedAt()).isNull();
        verify(poster, times(3)).postArrearsDay(any());
    }

    /**
     * Within the settle time after the save, a pass posts the days but leaves the notice PENDING, saying the night
     * checks once more; from the settle time on (and for a version without its save time) it may finish it.
     */
    @Test
    void aPassWithinTheSettleTime_leavesTheNoticePending_andFromItOnFinishesIt() {
        StatutoryVersionView tooSoon = rateNotice(StatutoryVersionStatus.ACTIVE, true,
                NOW.minus(Duration.ofMinutes(5)));
        givenARateNotice(tooSoon, Optional.empty());
        when(candidateDays.page(any(), any(), any(), any(), any(), any()))
                .thenReturn(List.of(new CandidateDay(LocalDate.of(2026, 4, 2), ASSIGNMENT)));
        when(poster.postArrearsDay(any())).thenReturn(new ArrearsDayResult(false, id("arrears header"), 1, 0));

        assertThat(service.runPass(NOTICE_ID).status()).isEqualTo(LateNoticeArrearsStatus.PENDING);
        assertThat(row.getLastSummary()).isEqualTo(SUMMARY_OF_ONE_DAY + " The next nightly run checks once more for"
                + " days credited while the notice was being saved.");
        assertThat(row.getCompletedAt()).isNull();

        for (Instant savedAt : new Instant[] {NOW.minus(SETTLE_TIME), null}) {
            PayrollLateNoticeArrears fresh = arrearsRow(NOTICE_ID, LateNoticeArrearsStatus.PENDING);
            givenARateNotice(rateNotice(StatutoryVersionStatus.ACTIVE, true, savedAt), Optional.empty());
            when(arrearsRows.findById(NOTICE_ID)).thenReturn(Optional.of(fresh));
            when(entityManager.find(PayrollLateNoticeArrears.class, NOTICE_ID, LockModeType.PESSIMISTIC_WRITE))
                    .thenReturn(fresh);

            assertThat(service.runPass(NOTICE_ID).status()).as("saved at %s", savedAt)
                    .isEqualTo(LateNoticeArrearsStatus.DONE);
            assertThat(fresh.getLastSummary()).as("saved at %s", savedAt).isEqualTo(SUMMARY_OF_ONE_DAY);
        }
    }

    /**
     * The days are read a page at a time: a full page ({@link LateNoticeCandidateDays#PAGE_SIZE}) asks for the next,
     * after its last day; a shorter one is the last. The range ends at the next live version's date when there is one.
     */
    @Test
    void theCandidateDays_areReadAPageAtATime_upToTheNextLiveVersion() {
        StatutoryVersionView notice = rateNotice(StatutoryVersionStatus.ACTIVE, true, NOW.minusSeconds(3600));
        LocalDate october = LocalDate.of(2026, 10, 1);
        givenARateNotice(notice, Optional.of(october));
        List<CandidateDay> fullPage = new ArrayList<>();
        for (int i = 0; i < LateNoticeCandidateDays.PAGE_SIZE; i++) {
            fullPage.add(new CandidateDay(FROM, id("assignment " + i)));
        }
        CandidateDay lastDay = new CandidateDay(LocalDate.of(2026, 4, 2), ASSIGNMENT);
        when(candidateDays.page(NOTICE_ID, FROM, october, Set.of(EMPLOYEE_ESIC, EMPLOYER_ESIC), rateIds(notice), null))
                .thenReturn(fullPage);
        when(candidateDays.page(NOTICE_ID, FROM, october, Set.of(EMPLOYEE_ESIC, EMPLOYER_ESIC), rateIds(notice),
                fullPage.getLast())).thenReturn(List.of(lastDay));
        when(poster.postArrearsDay(any())).thenReturn(new ArrearsDayResult(false, id("arrears header"), 1, 0));

        LateNoticeRunResult result = service.runPass(NOTICE_ID);

        assertThat(result.daysPosted()).isEqualTo(LateNoticeCandidateDays.PAGE_SIZE + 1);
        assertThat(result.status()).isEqualTo(LateNoticeArrearsStatus.DONE);
        verify(candidateDays, times(2)).page(any(), any(), any(), any(), any(), any());
        verify(poster, times(LateNoticeCandidateDays.PAGE_SIZE + 1)).postArrearsDay(any());
    }

    /**
     * Another pass of the notice (the save's and the night's at once) finished it meanwhile: its state is kept under
     * the row's lock, and this pass's counts are still returned.
     */
    @Test
    void anotherPassThatFinishedTheNoticeMeanwhile_keepsItsState() {
        StatutoryVersionView notice = rateNotice(StatutoryVersionStatus.ACTIVE, true, NOW.minusSeconds(3600));
        givenARateNotice(notice, Optional.empty());
        PayrollLateNoticeArrears finishedByTheOther = arrearsRow(NOTICE_ID, LateNoticeArrearsStatus.PENDING);
        finishedByTheOther.markDone(NOW.minusSeconds(30), "The other pass's summary.");
        when(entityManager.find(PayrollLateNoticeArrears.class, NOTICE_ID, LockModeType.PESSIMISTIC_WRITE))
                .thenReturn(finishedByTheOther);
        when(candidateDays.page(any(), any(), any(), any(), any(), any()))
                .thenReturn(List.of(new CandidateDay(LocalDate.of(2026, 4, 2), ASSIGNMENT)));
        when(poster.postArrearsDay(any())).thenReturn(ArrearsDayResult.ALREADY_POSTED);

        LateNoticeRunResult result = service.runPass(NOTICE_ID);

        assertThat(result).isEqualTo(new LateNoticeRunResult(LateNoticeArrearsStatus.DONE, 0, 0, 0, 0));
        assertThat(finishedByTheOther.getLastSummary()).isEqualTo("The other pass's summary.");
        assertThat(finishedByTheOther.getCompletedAt()).isEqualTo(NOW.minusSeconds(30));
    }

    // =================================================================================================================
    // Nightly: every notice still pending
    // =================================================================================================================

    @Test
    void runPending_withNoLiveLateNotice_saysSo() {
        when(versionReader.liveLateNotices()).thenReturn(List.of());

        assertThat(service.runPending()).isEqualTo("no late notice waiting");
        verifyNoInteractions(arrearsRows, poster);
    }

    /**
     * Only the notices payroll hasn't finished with run: one with no row yet and one PENDING; a DONE one is skipped. A
     * notice whose pass fails is counted apart from failed days, and the others still run.
     */
    @Test
    void runPending_runsEveryNoticeNotFinished_andCountsOneThatFails() {
        StatutoryVersionView pending = rateNotice(StatutoryVersionStatus.ACTIVE, true, NOW.minusSeconds(3600));
        givenARateNotice(pending, Optional.empty());
        when(candidateDays.page(any(), any(), any(), any(), any(), any()))
                .thenReturn(List.of(new CandidateDay(LocalDate.of(2026, 4, 2), ASSIGNMENT)));
        when(poster.postArrearsDay(any())).thenReturn(new ArrearsDayResult(false, id("arrears header"), 1, 0));
        UUID neverLookedAt = id("EPF late notice without a row yet");
        UUID done = id("EPF late notice already done");
        when(versionReader.liveLateNotices()).thenReturn(List.of(lateNotice(pending),
                lateNotice(esic(neverLookedAt, FROM, true, StatutoryVersionStatus.ACTIVE, NOW, "1", "3.25",
                        "Employer ESIC")),
                lateNotice(esic(done, FROM, true, StatutoryVersionStatus.ACTIVE, NOW, "1", "3.25", "Employer ESIC"))));
        when(arrearsRows.findAllById(List.of(NOTICE_ID, neverLookedAt, done)))
                .thenReturn(List.of(row, arrearsRow(done, LateNoticeArrearsStatus.DONE)));
        when(versionReader.version(neverLookedAt))
                .thenThrow(new IllegalStateException("statutory versions unreadable"));

        assertThat(service.runPending())
                .isEqualTo("2 notice(s): 1 day(s) posted, 0 line(s) not automatic, 0 day(s) failed, 1 notice(s) failed");
        verify(versionReader, never()).version(done);
        assertThat(row.getStatus()).isEqualTo(LateNoticeArrearsStatus.DONE);
    }

    @Test
    void runPending_withEveryNoticeFinished_saysNoneIsWaiting() {
        UUID done = id("EPF late notice already done");
        when(versionReader.liveLateNotices()).thenReturn(List.of(
                lateNotice(esic(done, FROM, true, StatutoryVersionStatus.ACTIVE, NOW, "1", "3.25", "Employer ESIC"))));
        when(arrearsRows.findAllById(List.of(done)))
                .thenReturn(List.of(arrearsRow(done, LateNoticeArrearsStatus.NOT_AUTOMATIC)));

        assertThat(service.runPending()).isEqualTo("no late notice waiting");
        verify(versionReader, never()).version(any());
        verifyNoInteractions(poster);
    }

    // =================================================================================================================
    // The arrears header's texts and the settings
    // =================================================================================================================

    /** The header's reason names the notice and its own reason; its change summary every rate it changes (AT-6). */
    @Test
    void theHeaderTexts_nameTheNotice_andEveryRateItChanges() {
        StatutoryVersionView notice = rateNotice(StatutoryVersionStatus.ACTIVE, true, NOW);
        StatutoryVersionView withoutReason = new StatutoryVersionView(NOTICE_ID, FROM, StatutoryVersionStatus.ACTIVE,
                true, EligibilityRule.WAGE_LIMIT, new BigDecimal("21000"), EligibilityPeriod.HALF_YEAR, false, true,
                "  ", NOW, null, notice.rows());
        LateNoticeComparison.Result twoRates = new LateNoticeComparison.Result(true, List.of(), List.of(
                new LateNoticeComparison.RateChange(EMPLOYEE_ESIC, "Employee ESIC", PaidBy.WORKER, id("a"), id("b"),
                        new BigDecimal("0.7500"), new BigDecimal("1.0000")),
                new LateNoticeComparison.RateChange(EMPLOYER_ESIC, "Employer ESIC", PaidBy.COMPANY, id("c"), id("d"),
                        new BigDecimal("3.2500"), new BigDecimal("3"))));

        assertThat(LateNoticeArrearsServiceImpl.headerReason(lateNotice(notice)))
                .isEqualTo("Late government notice (ESIC from 01-Apr-2026): ESIC notice of 18 May");
        assertThat(LateNoticeArrearsServiceImpl.headerReason(lateNotice(withoutReason)))
                .isEqualTo("Late government notice (ESIC from 01-Apr-2026)");
        assertThat(LateNoticeArrearsServiceImpl.changeSummary(twoRates, FROM))
                .isEqualTo("Arrears: Employee ESIC 0.75% → 1.00%; Employer ESIC 3.25% → 3.00% from 01-Apr-2026");
    }

    /**
     * A day whose credits were last priced under different versions (a chain of notices) names the rates its arrears
     * were worked out from, each text once, in order (plan §18 AT-6).
     */
    @Test
    void aDaysChangeSummary_namesTheRatesOfEveryComparisonItsArrearsUsed_eachOnce() {
        LateNoticeComparison.Result fromTheSeed = new LateNoticeComparison.Result(true, List.of(), List.of(
                new LateNoticeComparison.RateChange(EMPLOYEE_ESIC, "Employee ESIC", PaidBy.WORKER, id("a"), id("b"),
                        new BigDecimal("0.7500"), new BigDecimal("1.1000")),
                new LateNoticeComparison.RateChange(EMPLOYER_ESIC, "Employer ESIC", PaidBy.COMPANY, id("c"), id("d"),
                        new BigDecimal("3.2500"), new BigDecimal("3"))));
        LateNoticeComparison.Result fromTheFirstNotice = new LateNoticeComparison.Result(true, List.of(), List.of(
                new LateNoticeComparison.RateChange(EMPLOYEE_ESIC, "Employee ESIC", PaidBy.WORKER, id("e"), id("b"),
                        new BigDecimal("1.0000"), new BigDecimal("1.1000")),
                new LateNoticeComparison.RateChange(EMPLOYER_ESIC, "Employer ESIC", PaidBy.COMPANY, id("c"), id("d"),
                        new BigDecimal("3.2500"), new BigDecimal("3"))));

        assertThat(LateNoticeArrearsServiceImpl.changeSummary(List.of(fromTheSeed, fromTheFirstNotice), FROM))
                .isEqualTo("Arrears: Employee ESIC 0.75% → 1.10%; Employer ESIC 3.25% → 3.00%; Employee ESIC 1.00%"
                        + " → 1.10% from 01-Apr-2026");
    }

    /** A header text longer than its column (500 characters) is cut, the last character "…". */
    @Test
    void theHeaderReason_isCutToItsColumn() {
        StatutoryVersionView longReason = new StatutoryVersionView(NOTICE_ID, FROM, StatutoryVersionStatus.ACTIVE,
                true, EligibilityRule.WAGE_LIMIT, new BigDecimal("21000"), EligibilityPeriod.HALF_YEAR, false, true,
                "r".repeat(600), NOW, null, List.of());

        String reason = LateNoticeArrearsServiceImpl.headerReason(lateNotice(longReason));

        assertThat(reason).hasSize(500)
                .startsWith("Late government notice (ESIC from 01-Apr-2026): rrr")
                .endsWith("r…");
    }

    /** A negative settle time is refused at start-up. */
    @Test
    void aNegativeSettleTime_isRefused() {
        assertThatThrownBy(() -> new LateNoticeArrearsServiceImpl(versionReader, arrearsRows, poster, candidateDays,
                entityManager, transactionManager, Clock.fixed(NOW, ZoneOffset.UTC), Duration.ofMinutes(-1)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("atw.payroll.late-notice-arrears.settle-time can't be negative");
    }

    // =================================================================================================================
    // Fixtures
    // =================================================================================================================

    private static UUID id(String name) {
        return UUID.nameUUIDFromBytes(("late-notice-arrears-service-test:" + name).getBytes(StandardCharsets.UTF_8));
    }

    /** A notice's row as the repository reads it; the entity has no public constructor, JPA creates it. */
    private static PayrollLateNoticeArrears arrearsRow(UUID noticeId, LateNoticeArrearsStatus status) {
        PayrollLateNoticeArrears arrears = BeanUtils.instantiateClass(PayrollLateNoticeArrears.class);
        ReflectionTestUtils.setField(arrears, "statutoryCategoryVersionId", noticeId);
        ReflectionTestUtils.setField(arrears, "status", status);
        return arrears;
    }

    /** ESIC's two rows of one version (its rate rows named after {@code label}), in display order. */
    private static List<StatutoryRowView> rows(String label, String employeeRate, String employerRate,
                                               String employerName) {
        return List.of(
                new StatutoryRowView(EMPLOYEE_ESIC, id(label + " rate row of Employee ESIC"), 1, "Employee ESIC",
                        PaidBy.WORKER, "ESIC: employee share", true, new BigDecimal(employeeRate), null, null, null,
                        null, StatutoryRounding.UP),
                new StatutoryRowView(EMPLOYER_ESIC, id(label + " rate row of Employer ESIC"), 2, employerName,
                        PaidBy.COMPANY, "ESIC: employer share", true, new BigDecimal(employerRate), null, null, null,
                        null, StatutoryRounding.UP));
    }

    /** An ESIC version (wages up to ₹21,000, half-yearly) with these rates. */
    private static StatutoryVersionView esic(UUID versionId, LocalDate from, boolean lateNotice,
                                             StatutoryVersionStatus status, Instant savedAt, String employeeRate,
                                             String employerRate, String employerName) {
        return new StatutoryVersionView(versionId, from, status, true, EligibilityRule.WAGE_LIMIT,
                new BigDecimal("21000"), EligibilityPeriod.HALF_YEAR, false, lateNotice,
                lateNotice ? "ESIC notice of 18 May" : "ESIC from October 2025", savedAt, null,
                rows(versionId.toString(), employeeRate, employerRate, employerName));
    }

    /** The notice: Employee ESIC 0.75% → 1.00% from 1 April 2026, saved at {@code savedAt}. */
    private static StatutoryVersionView rateNotice(StatutoryVersionStatus status, boolean lateNotice,
                                                   Instant savedAt) {
        return esic(NOTICE_ID, FROM, lateNotice, status, savedAt, "1.00", "3.25", "Employer ESIC");
    }

    private static StatutoryVersionReader.LateNotice lateNotice(StatutoryVersionView version) {
        return new StatutoryVersionReader.LateNotice(ESIC, "ESIC", "ESIC", version);
    }

    private static Set<UUID> rateIds(StatutoryVersionView version) {
        return Set.of(version.rows().get(0).rateId(), version.rows().get(1).rateId());
    }

    /** The notice as the reader gives it, and its row as the repository and the entity manager give it. */
    private void givenTheNotice(StatutoryVersionView notice) {
        when(versionReader.version(NOTICE_ID)).thenReturn(Optional.of(lateNotice(notice)));
        when(arrearsRows.findById(NOTICE_ID)).thenReturn(Optional.of(row));
        when(entityManager.find(PayrollLateNoticeArrears.class, NOTICE_ID, LockModeType.PESSIMISTIC_WRITE))
                .thenReturn(row);
    }

    /** A rate notice replacing {@link #previous}, with ESIC's rows and the next live version's date (if any). */
    private void givenARateNotice(StatutoryVersionView notice, Optional<LocalDate> nextLiveDate) {
        givenTheNotice(notice);
        when(versionReader.previousLive(NOTICE_ID)).thenReturn(Optional.of(previous));
        when(versionReader.nextLiveDate(NOTICE_ID)).thenReturn(nextLiveDate);
        when(versionReader.componentIds(ESIC)).thenReturn(Set.of(EMPLOYEE_ESIC, EMPLOYER_ESIC));
    }

    /** What the pass hands the poster for one day of the notice. */
    private ArrearsDayRequest request(StatutoryVersionView notice, CandidateDay day) {
        return new ArrearsDayRequest(NOTICE_ID, lateNotice(notice),
                Map.of(EMPLOYEE_ESIC, notice.rows().get(0), EMPLOYER_ESIC, notice.rows().get(1)),
                "Late government notice (ESIC from 01-Apr-2026): ESIC notice of 18 May", day.assignmentId(), day.date(),
                Map.of(NOTICE_ID, notice, PREVIOUS_ID, previous));
    }
}
