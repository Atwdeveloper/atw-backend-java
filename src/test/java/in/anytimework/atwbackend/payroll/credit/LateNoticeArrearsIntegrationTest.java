package in.anytimework.atwbackend.payroll.credit;

import in.anytimework.atwbackend.attendance.application.AttendanceApprovalService;
import in.anytimework.atwbackend.attendance.jobs.application.AttendanceJobs;
import in.anytimework.atwbackend.attendance.application.AttendanceService;
import in.anytimework.atwbackend.attendance.leave.application.LeaveApplicationService;
import in.anytimework.atwbackend.attendance.jobs.application.PayrollCreditSweepService;
import in.anytimework.atwbackend.attendance.jobs.application.PayrollSweepResult;
import in.anytimework.atwbackend.attendance.domain.AttendanceRepository;
import in.anytimework.atwbackend.payroll.application.PayrollMonthCloseService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCreditIngestionService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollMonthNetCheckService.MonthNetRecheck;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollMonthNetCheckService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollSalaryReleaseService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollSettingLookup;
import in.anytimework.atwbackend.payroll.application.lookup.SalaryReleaseRun;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.Assignment;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.Company;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.CorrectionRow;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.CreditRow;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.StatutoryLine;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.WrittenRows;
import in.anytimework.atwbackend.payroll.credit.LateNoticeWindow.ArrearsHeader;
import in.anytimework.atwbackend.payroll.credit.application.LateNoticeArrearsServiceImpl.LateNoticeRunResult;
import in.anytimework.atwbackend.payroll.credit.application.LateNoticeArrearsServiceImpl;
import in.anytimework.atwbackend.payroll.credit.domain.LateNoticeArrearsStatus;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditRepository;
import in.anytimework.atwbackend.payroll.engine.PayText;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryChangeResult;
import in.anytimework.atwbackend.payroll.statutory.application.StatutorySnapshot;
import in.anytimework.atwbackend.shared.scheduling.ScheduledJobRunner;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyExpiryService;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.SHIFT_END;
import static in.anytimework.atwbackend.payroll.credit.LateNoticeWindow.EMPLOYEE_ESIC;
import static in.anytimework.atwbackend.payroll.credit.LateNoticeWindow.EMPLOYER_ESIC;
import static java.math.BigDecimal.ZERO;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Step 2a-3 end to end on the local {@code atw_test} Postgres (plan §18 AS-22, AT; Example 9): a statutory change saved
 * as a late government notice for dates already credited never works a saved credit out again. For each credit of the
 * notice's dates it posts one {@code CORRECTION} credit pointing at it, under one {@code LATE_NOTICE} header per day,
 * with one {@code ARREARS} statutory line per changed rate: base 0, on the notice's rate row, worth the base the credit
 * already used × (new rate − old rate) ÷ 100 at 6 decimals.
 *
 * <ul>
 *   <li>The path: the real save ({@code StatutoryService.changeFromDate}) publishes the notice, the after-commit
 *       listener runs its pass ({@link LateNoticeArrearsServiceImpl#runPass}) and the publication ends COMPLETED.</li>
 *   <li>Month and money state, by the 2a-1 rules: Daily arrears are RELEASED at once; Salary ones wait PENDING in the
 *       original's month, or in the next month once that one is released, or are RELEASED at the worker's exit; a
 *       HELD trial day gets HELD arrears; a FORFEITED day gets none.</li>
 *   <li>Safety: a re-run posts nothing new; two passes at the same moment as the listener's post each day once; a
 *       notice that changes more than rates is NOT_AUTOMATIC and posts nothing; a day that fails leaves the notice
 *       PENDING, and the nightly job's last step ({@code Arrears}, {@link LateNoticeArrearsServiceImpl#runPending})
 *       posts it.</li>
 * </ul>
 *
 * <p><b>Isolation.</b> The statutory law is one global law every test in {@code atw_test} shares, and a saved version
 * is permanent, so each test that saves one goes through {@link LateNoticeWindow}: a week no credit uses yet, the
 * notice bounded to it by an unchanged version from the week after, the listener's passes awaited, and afterwards
 * every version deleted again with all that points at it, the law in force on the window checked to be the one
 * before. Not {@code @Transactional}: each day's arrears commit in a transaction of their own (and so do the
 * passes).</p>
 *
 * <p>The ESIC category in Example 9's shape: Employee ESIC 0.75% → 1.00%, Employer ESIC unchanged. Days are credited
 * through the real {@code ingestDay} ({@link CorrectionPostings}); the expected arrears come from the saved original
 * lines, never hardcoded. Not covered here: {@code LateNoticeCandidateDays} paging past one page (its page size of 200
 * is a constant of a package-private class, and 200 credited days would make this the slowest class of the suite).</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class LateNoticeArrearsIntegrationTest {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final BigDecimal DAILY_RATE = new BigDecimal("1000.00");
    private static final BigDecimal MONTHLY_SALARY = new BigDecimal("20000.00");
    private static final Integer UNPAID_TRIAL_HOURS = 4;
    /** Example 9's new Employee ESIC rate (0.75% → 1%). */
    private static final String NEW_EMPLOYEE_ESIC_RATE = "1.00";
    /** What the arrears are worked out with: the new rate less the old, 1.00% − 0.75%. */
    private static final BigDecimal RATE_DIFFERENCE = new BigDecimal("0.25");
    private static final String NOTICE_REASON = "ESIC notice received late";
    private static final Pattern SHA_256_HEX = Pattern.compile("^[0-9a-f]{64}$");
    private static final long TIMEOUT_SECONDS = 60;
    /** The characters the arrears texts use: the arrow, the multiplication sign and the minus sign. */
    private static final String ARROW = "\u2192";
    private static final String TIMES = "\u00d7";
    private static final String MINUS = "\u2212";

    @Autowired
    private ApplicationContext context;
    @Autowired
    private PayrollCreditIngestionService ingestion;
    @Autowired
    private PayrollMonthCloseService monthCloses;
    @Autowired
    private LateNoticeArrearsServiceImpl arrears;
    @Autowired
    private PayrollCreditRepository credits;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private JdbcTemplate jdbc;

    private CreditTestFixture fx;
    private CorrectionPostings postings;
    private TransactionTemplate tx;
    private LateNoticeWindow window;

    @BeforeAll
    void createMasterData() {
        fx = new CreditTestFixture(context);
        fx.createMasterData();
        postings = new CorrectionPostings(fx, context);
        tx = new TransactionTemplate(transactionManager);
    }

    @BeforeEach
    void newWindow() {
        window = new LateNoticeWindow(context);
    }

    /**
     * The listener's passes first (they may still be posting), then the test's credits and headers, then the versions
     * it saved with whatever still points at them; each step runs even when an earlier one failed.
     */
    @AfterEach
    void deleteTheTestsOwnRows() {
        try {
            window.awaitPasses();
        } finally {
            try {
                fx.cleanUp();
            } finally {
                window.close();
            }
        }
    }

    @AfterAll
    void deleteMasterData() {
        if (fx != null) {
            fx.deleteMasterData();
        }
    }

    // ============================================================================================== Example 9

    /**
     * Example 9 end to end: Employee ESIC 0.75% → 1% from a week already credited (two Daily days). The save warns what
     * payroll does; right after it commits, the listener's pass posts one LATE_NOTICE header per day (the notice, its
     * texts and a fingerprint; no attendance decision, maker or checker) and one CORRECTION credit per credit, pointing
     * at it, with one ARREARS line: base 0, on the notice's rate row, the base already used × 0.25% at 6 decimals.
     * Daily arrears are RELEASED at once in the original's month; the originals are untouched; the notice is DONE and
     * the publication COMPLETED. The bounding version, which changes nothing, was finished at once as "only names".
     */
    @Test
    void exampleNine_theSavePostsOneArrearsCorrectionPerCredit_releasedAtOnceForDailyPay() {
        LocalDate x = window.open();
        Assignment a = daily(fx.company(), x, null);
        CreditRow monday = postings.credit(a, x, SHIFT_END).only();
        CreditRow tuesday = postings.credit(a, x.plusDays(1), SHIFT_END).only();
        List<StatutoryLine> mondayLines = fx.statutoryLines(monday.id());
        List<StatutoryLine> tuesdayLines = fx.statutoryLines(tuesday.id());

        UUID bound = window.bound().version().id();
        StatutoryChangeResult saved = window.saveNotice(raisedEmployeeEsic(), NOTICE_REASON);
        UUID notice = saved.version().id();

        assertThat(saved.version().lateNotice()).isTrue();
        assertThat(saved.warnings()).as("the save says what payroll does with the week already credited").contains(
                "Back-dated change (late government notice): credits already made from " + PayText.date(x) + " to "
                        + PayText.date(x.plusDays(6)) + " get arrears for the rate change (Employee ESIC 0.75% "
                        + ARROW + " 1.00%), one correction credit per credit, paid in the first month that isn't "
                        + "released. Payroll posts them right after you save and checks again every night.");
        assertThat(window.awaitPass(notice)).as("the listener's pass right after the save").isEqualTo("COMPLETED");

        List<ArrearsHeader> headers = window.headers(notice);
        assertThat(headers).extracting(ArrearsHeader::date).as("one header per day").containsExactly(x, x.plusDays(1));
        assertThat(headers).allSatisfy(h -> {
            assertThat(h.source()).isEqualTo("LATE_NOTICE");
            assertThat(h.versionId()).isEqualTo(notice);
            assertThat(h.assignmentId()).isEqualTo(a.applicationId());
            assertThat(h.attendanceApprovalId()).as("no attendance decision").isNull();
            assertThat(h.requestedByAdminId()).as("no maker: payroll posts it").isNull();
            assertThat(h.approvedByAdminId()).as("no checker").isNull();
            assertThat(h.selfApproved()).isFalse();
            assertThat(h.reason()).isEqualTo("Late government notice (" + window.categoryName() + " from "
                    + PayText.date(x) + "): " + NOTICE_REASON);
            assertThat(h.changeSummary()).isEqualTo("Arrears: Employee ESIC 0.75% " + ARROW + " 1.00% from "
                    + PayText.date(x));
            assertThat(h.fingerprint()).matches(SHA_256_HEX);
        });
        assertThat(fx.corrections(a.applicationId())).as("one arrears correction per credit").hasSize(2);
        for (CreditRow original : List.of(monday, tuesday)) {
            CreditRow c = arrearsOf(a, original, headerOf(headers, a, original.date()), notice);
            assertThat(c.status()).as("Daily pay is released at once").isEqualTo("RELEASED");
            assertThat(c.releaseKind()).isEqualTo("AT_ONCE");
            assertThat(c.releasedAt()).isNotNull();
            assertThat(c.payrollMonth()).as("the original's month isn't released").isEqualTo(original.payrollMonth());
        }
        assertThat(fx.credit(monday.id())).as("a saved credit never changes").isEqualTo(monday);
        assertThat(fx.credit(tuesday.id())).isEqualTo(tuesday);
        assertThat(fx.statutoryLines(monday.id())).isEqualTo(mondayLines);
        assertThat(fx.statutoryLines(tuesday.id())).isEqualTo(tuesdayLines);
        assertThat(fx.anomaliesOn(monday.id())).as("plain lines: nothing to settle by hand").isEmpty();
        assertThat(fx.anomaliesOn(tuesday.id())).isEmpty();

        assertThat(window.arrearsRow(notice)).hasValueSatisfying(row -> {
            assertThat(row.status()).isEqualTo("DONE");
            assertThat(row.lastSummary())
                    .isEqualTo("2 day(s) posted (2 credit(s)), 0 line(s) not automatic, 0 failed.");
            assertThat(row.notAutomaticReason()).isNull();
            assertThat(row.lastRunAt()).isNotNull();
            assertThat(row.completedAt()).isNotNull();
        });
        assertThat(window.arrearsRow(bound)).as("the bounding version changes nothing").hasValueSatisfying(row -> {
            assertThat(row.status()).isEqualTo("DONE");
            assertThat(row.lastSummary())
                    .isEqualTo("Only names or report fields changed: no credit already made changes.");
        });
    }

    // ========================================================================================= the 2a-1 rules

    /**
     * Salary arrears follow the 2a-1 month and money rules: a day of a month that isn't released gets PENDING arrears
     * in that month; a day of a released month gets them PENDING in the next month (it keeps its day worked); a day the
     * worker's exit released gets them RELEASED at the exit, in the original's month.
     */
    @Test
    void salaryArrears_waitInTheOriginalsMonth_orTheNextOneOnceItIsReleased_orAreReleasedAtTheExit() {
        LocalDate x = window.open();
        YearMonth month = YearMonth.from(x);
        Company releasedCompany = fx.newCompany();
        Assignment waiting = salary(fx.company(), x);
        Assignment inAReleasedMonth = salary(releasedCompany, x);
        Assignment left = salary(fx.company(), x);
        CreditRow waitingDay = postings.credit(waiting, x, SHIFT_END).only();
        CreditRow releasedDay = postings.credit(inAReleasedMonth, x, SHIFT_END).only();
        CreditRow leftDay = postings.credit(left, x, SHIFT_END).only();
        assertThat(waitingDay.status()).isEqualTo("PENDING");
        monthCloses.closeEarnings(releasedCompany.id(), month, fx.adminId());
        assertThat(fx.credit(releasedDay.id()).releaseKind()).isEqualTo("MONTH_RELEASE");
        assertThat(ingestion.releaseAtExit(left.applicationId(), null)).isEqualTo(1);
        assertThat(fx.credit(leftDay.id()).releaseKind()).isEqualTo("EXIT");

        window.bound();
        UUID notice = window.saveNotice(raisedEmployeeEsic(), NOTICE_REASON).version().id();
        assertThat(window.awaitPass(notice)).isEqualTo("COMPLETED");

        List<ArrearsHeader> headers = window.headers(notice);
        assertThat(headers).as("one header per assignment and day").hasSize(3);
        CreditRow pending = arrearsOf(waiting, waitingDay, headerOf(headers, waiting, x), notice);
        assertThat(pending.status()).as("Salary arrears wait for their month's release").isEqualTo("PENDING");
        assertThat(pending.releaseKind()).isNull();
        assertThat(pending.payrollMonth()).isEqualTo(month.atDay(1));
        CreditRow nextMonth = arrearsOf(inAReleasedMonth, fx.credit(releasedDay.id()),
                headerOf(headers, inAReleasedMonth, x), notice);
        assertThat(nextMonth.status()).isEqualTo("PENDING");
        assertThat(nextMonth.payrollMonth()).as("the original's month is released: the first month that isn't")
                .isEqualTo(month.plusMonths(1).atDay(1));
        CreditRow atExit = arrearsOf(left, fx.credit(leftDay.id()), headerOf(headers, left, x), notice);
        assertThat(atExit.status()).as("the worker's exit released the day").isEqualTo("RELEASED");
        assertThat(atExit.releaseKind()).isEqualTo("EXIT");
        assertThat(atExit.payrollMonth()).isEqualTo(month.atDay(1));
        assertThat(window.arrearsRow(notice)).hasValueSatisfying(row -> {
            assertThat(row.status()).isEqualTo("DONE");
            assertThat(row.lastSummary())
                    .isEqualTo("3 day(s) posted (3 credit(s)), 0 line(s) not automatic, 0 failed.");
        });
    }

    /**
     * An unpaid trial's HELD day gets HELD arrears, with the trial label, in its own month (they follow the trial's
     * outcome like any HELD correction); a FORFEITED day gets none: no header, no correction.
     */
    @Test
    void aHeldTrialDayGetsHeldArrears_andAForfeitedDayGetsNone() {
        LocalDate x = window.open();
        Assignment held = daily(fx.company(), x, UNPAID_TRIAL_HOURS);
        Assignment forfeited = daily(fx.company(), x, UNPAID_TRIAL_HOURS);
        CreditRow heldDay = postings.credit(held, x, SHIFT_END, null, false,
                CorrectionPostings.UNPAID_TRIAL_UNDECIDED).only();
        CreditRow forfeitedDay = postings.credit(forfeited, x, SHIFT_END, null, false,
                CorrectionPostings.UNPAID_TRIAL_UNDECIDED).only();
        assertThat(heldDay.status()).isEqualTo("HELD");
        ingestion.forfeitHeldCredits(forfeited.applicationId());
        assertThat(fx.credit(forfeitedDay.id()).status()).isEqualTo("FORFEITED");

        window.bound();
        UUID notice = window.saveNotice(raisedEmployeeEsic(), NOTICE_REASON).version().id();
        assertThat(window.awaitPass(notice)).isEqualTo("COMPLETED");

        List<ArrearsHeader> headers = window.headers(notice);
        assertThat(headers).extracting(ArrearsHeader::assignmentId).as("only the HELD day owes arrears")
                .containsExactly(held.applicationId());
        CreditRow c = arrearsOf(held, heldDay, headers.get(0).id(), notice);
        assertThat(c.status()).as("a HELD day's arrears are HELD too").isEqualTo("HELD");
        assertThat(c.trial()).isTrue();
        assertThat(c.releaseKind()).isNull();
        assertThat(c.releasedAt()).isNull();
        assertThat(c.payrollMonth()).isEqualTo(heldDay.payrollMonth());
        assertThat(fx.corrections(forfeited.applicationId())).as("a forfeited day is never corrected").isEmpty();
        assertThat(fx.credit(forfeitedDay.id()).status()).isEqualTo("FORFEITED");
        assertThat(window.arrearsRow(notice)).hasValueSatisfying(row -> {
            assertThat(row.status()).isEqualTo("DONE");
            assertThat(row.lastSummary())
                    .isEqualTo("1 day(s) posted (1 credit(s)), 0 line(s) not automatic, 0 failed.");
        });
    }

    // ================================================================================================= safety

    /**
     * A re-run posts nothing new: a DONE notice is never run again, and one put back to PENDING (as a pass with a
     * failed day leaves it) finds the day's header already there, writes nothing and is DONE again with "0 day(s)
     * posted".
     */
    @Test
    void aRerunPostsNothingNew_evenWithTheNoticePendingAgain() {
        LocalDate x = window.open();
        Assignment a = daily(fx.company(), x, null);
        postings.credit(a, x, SHIFT_END);
        window.bound();
        UUID notice = window.saveNotice(raisedEmployeeEsic(), NOTICE_REASON).version().id();
        assertThat(window.awaitPass(notice)).isEqualTo("COMPLETED");
        assertThat(window.headers(notice)).hasSize(1);
        WrittenRows posted = fx.writtenRows(a);

        assertThat(arrears.runPass(notice)).as("a DONE notice is never run again")
                .isEqualTo(new LateNoticeRunResult(LateNoticeArrearsStatus.DONE, 0, 0, 0, 0));
        assertThat(fx.writtenRows(a)).isEqualTo(posted);

        window.reopen(notice);
        assertThat(arrears.runPass(notice)).as("run again, the day already has the notice's header")
                .isEqualTo(new LateNoticeRunResult(LateNoticeArrearsStatus.DONE, 0, 0, 0, 0));

        assertThat(fx.writtenRows(a)).as("nothing new").isEqualTo(posted);
        assertThat(window.headers(notice)).hasSize(1);
        assertThat(window.arrearsRow(notice)).hasValueSatisfying(row -> {
            assertThat(row.status()).isEqualTo("DONE");
            assertThat(row.lastSummary())
                    .isEqualTo("0 day(s) posted (0 credit(s)), 0 line(s) not automatic, 0 failed.");
        });
    }

    /**
     * Two passes of one notice started at the same moment as the listener's (the save's and two others, all held at
     * the assignment's lock, which another transaction holds) still post each day once: whoever gets the lock first
     * posts the day, the others find its header and post nothing; no pass counts that as a failure, and the notice ends
     * DONE.
     */
    @Test
    void twoPassesAtTheSameMomentAsTheListenersPass_postEachDayOnce() throws Exception {
        LocalDate x = window.open();
        Assignment a = daily(fx.company(), x, null);
        CreditRow monday = postings.credit(a, x, SHIFT_END).only();
        CreditRow tuesday = postings.credit(a, x.plusDays(1), SHIFT_END).only();
        window.bound();
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch letGo = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(3);
        try {
            Future<Boolean> holder = pool.submit(() -> tx.execute(status -> {
                credits.lockAssignment(assignmentLockKey(a));
                locked.countDown();
                awaitLatch(letGo);
                return Boolean.TRUE;
            }));
            assertThat(locked.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)).as("another transaction holds the lock")
                    .isTrue();
            UUID notice = window.saveNotice(raisedEmployeeEsic(), NOTICE_REASON).version().id();
            Future<LateNoticeRunResult> first = pool.submit(() -> arrears.runPass(notice));
            Future<LateNoticeRunResult> second = pool.submit(() -> arrears.runPass(notice));
            awaitAdvisoryLockWaits(3);
            assertThat(window.headers(notice)).as("nothing is posted while the assignment is locked").isEmpty();

            letGo.countDown();
            assertThat(holder.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();
            List<LateNoticeRunResult> results = List.of(first.get(TIMEOUT_SECONDS, TimeUnit.SECONDS),
                    second.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
            assertThat(window.awaitPass(notice)).as("the listener's pass").isEqualTo("COMPLETED");

            assertThat(window.headers(notice)).extracting(ArrearsHeader::date).as("one header per day")
                    .containsExactly(x, x.plusDays(1));
            assertThat(fx.corrections(a.applicationId())).extracting(CorrectionRow::correctsCreditId)
                    .as("one arrears correction per credit").containsExactlyInAnyOrder(monday.id(), tuesday.id());
            assertThat(results).allSatisfy(result -> {
                assertThat(result.status()).isEqualTo(LateNoticeArrearsStatus.DONE);
                assertThat(result.daysFailed()).as("a day another pass posted is no failure").isZero();
                assertThat(result.creditsPosted()).as("one credit a day").isEqualTo(result.daysPosted());
            });
            assertThat(results.get(0).daysPosted() + results.get(1).daysPosted())
                    .as("the days these two passes posted (the listener's pass posted the others)").isBetween(0, 2);
            assertThat(window.arrearsRow(notice)).hasValueSatisfying(row -> assertThat(row.status()).isEqualTo("DONE"));
        } finally {
            letGo.countDown();
            pool.shutdownNow();
        }
    }

    /**
     * A notice that changes more than rates (here Employee ESIC's rate and Employer ESIC's wage ceiling) gets no
     * automatic arrears at all: the save warns it is settled by hand, the pass makes it NOT_AUTOMATIC with the reason,
     * and nothing is posted or flagged. A finished notice is never run again.
     */
    @Test
    void aNoticeThatChangesMoreThanRates_isNotAutomatic_andPostsNothing() {
        LocalDate x = window.open();
        Assignment a = daily(fx.company(), x, null);
        CreditRow day = postings.credit(a, x, SHIFT_END).only();
        window.bound();
        List<StatutorySnapshot.Row> rows = LateNoticeWindow.change(raisedEmployeeEsic(), EMPLOYER_ESIC,
                r -> LateNoticeWindow.ceiling(r, "21000.00"));

        StatutoryChangeResult saved = window.saveNotice(rows, NOTICE_REASON);
        UUID notice = saved.version().id();

        String reasons = "the wage ceiling of Employer ESIC changed";
        assertThat(saved.warnings()).contains("Back-dated change (late government notice) that isn't only a rate "
                + "change (" + reasons + "): payroll works out no arrears for credits already made from "
                + PayText.date(x) + " to " + PayText.date(x.plusDays(6)) + ". Settle what they owe by hand (CA list "
                + "item 16).");
        assertThat(window.awaitPass(notice)).isEqualTo("COMPLETED");
        assertThat(window.arrearsRow(notice)).hasValueSatisfying(row -> {
            assertThat(row.status()).isEqualTo("NOT_AUTOMATIC");
            assertThat(row.notAutomaticReason()).isEqualTo("Not only a rate change: " + reasons);
            assertThat(row.lastSummary()).isEqualTo(row.notAutomaticReason());
            assertThat(row.completedAt()).isNotNull();
        });
        assertThat(window.headers(notice)).isEmpty();
        assertThat(fx.corrections(a.applicationId())).isEmpty();
        assertThat(fx.anomaliesOn(day.id())).as("the whole notice is settled by hand, no credit is flagged").isEmpty();
        assertThat(arrears.runPass(notice)).as("a finished notice is never run again")
                .isEqualTo(new LateNoticeRunResult(LateNoticeArrearsStatus.NOT_AUTOMATIC, 0, 0, 0, 0));
        assertThat(window.headers(notice)).isEmpty();
    }

    /**
     * A day that fails (here its arrears header can't be written: a constraint the test adds for a moment refuses it,
     * standing in for a database failure) undoes only itself: the pass completes, the notice stays PENDING with "1
     * failed" and nothing is posted. Once the header can be written again, the nightly job's last step,
     * {@code Arrears}, runs the notice and posts the day; the night's summary ends with what it did, and nothing waits
     * afterwards.
     */
    @Test
    void aDayThatFails_leavesTheNoticePending_andTheNightlyArrearsStepPostsIt() {
        LocalDate x = window.open();
        Assignment a = daily(fx.company(), x, null);
        CreditRow day = postings.credit(a, x, SHIFT_END).only();
        window.bound();
        String blocker = "tmp_block_arrears_" + a.applicationId().toString().replace("-", "");
        jdbc.execute("ALTER TABLE payroll_correction ADD CONSTRAINT " + blocker + " CHECK (vacancy_application_id <> '"
                + a.applicationId() + "') NOT VALID");
        UUID notice;
        try {
            notice = window.saveNotice(raisedEmployeeEsic(), NOTICE_REASON).version().id();
            assertThat(window.awaitPass(notice)).as("a failed day doesn't fail the pass").isEqualTo("COMPLETED");
        } finally {
            jdbc.execute("ALTER TABLE payroll_correction DROP CONSTRAINT IF EXISTS " + blocker);
        }
        assertThat(window.arrearsRow(notice)).hasValueSatisfying(row -> {
            assertThat(row.status()).as("waits for the next night").isEqualTo("PENDING");
            assertThat(row.lastSummary())
                    .isEqualTo("0 day(s) posted (0 credit(s)), 0 line(s) not automatic, 1 failed.");
            assertThat(row.lastRunAt()).isNotNull();
            assertThat(row.completedAt()).isNull();
        });
        assertThat(window.headers(notice)).isEmpty();
        assertThat(fx.corrections(a.applicationId())).isEmpty();
        assertThat(fx.anomaliesOn(day.id())).as("a failure isn't a flag for staff").isEmpty();

        assertThat(window.waitingLateNotices())
                .as("only this test's notice waits (a late notice another test left behind would run tonight too)")
                .containsExactly(notice);
        String night = nightlyJobs().runNightly();

        assertThat(night)
                .endsWith(" Arrears: 1 notice(s): 1 day(s) posted, 0 line(s) not automatic, 0 day(s) failed");
        assertThat(window.arrearsRow(notice)).hasValueSatisfying(row -> {
            assertThat(row.status()).isEqualTo("DONE");
            assertThat(row.lastSummary())
                    .isEqualTo("1 day(s) posted (1 credit(s)), 0 line(s) not automatic, 0 failed.");
            assertThat(row.completedAt()).isNotNull();
        });
        List<ArrearsHeader> headers = window.headers(notice);
        assertThat(headers).hasSize(1);
        CreditRow c = arrearsOf(a, day, headers.get(0).id(), notice);
        assertThat(c.status()).isEqualTo("RELEASED");
        assertThat(c.releaseKind()).isEqualTo("AT_ONCE");
        assertThat(arrears.runPending()).as("nothing waits once the notice is done")
                .isEqualTo("no late notice waiting");
    }

    /**
     * A credit whose saved calculation can't be explained (its snapshot lost the statutory versions it was priced
     * under) would fail every pass, so it is flagged for staff instead: one {@code ARREARS_NOT_AUTOMATIC} naming the
     * notice, and the notice finishes DONE with nothing posted. Staff settle it by hand and resolve the flag; a later
     * pass of the notice (here after the row is put back to PENDING) raises nothing new (plan §18 AT-2: once per notice
     * and credit, resolved or not).
     */
    @Test
    void aCreditThatCantBeExplained_isFlaggedOnceForTheNotice_evenAfterItIsResolved_andTheNoticeFinishes() {
        LocalDate x = window.open();
        Assignment a = daily(fx.company(), x, null);
        CreditRow day = postings.credit(a, x, SHIFT_END).only();
        jdbc.update("UPDATE payroll_credit SET settings_snapshot = settings_snapshot - 'statutoryVersions' "
                + "WHERE id = ?", day.id());
        window.bound();
        UUID notice = window.saveNotice(raisedEmployeeEsic(), NOTICE_REASON).version().id();

        assertThat(window.awaitPass(notice)).isEqualTo("COMPLETED");
        assertThat(window.arrearsRow(notice)).hasValueSatisfying(row -> {
            assertThat(row.status()).as("a flag isn't a failure").isEqualTo("DONE");
            assertThat(row.lastSummary())
                    .isEqualTo("0 day(s) posted (0 credit(s)), 1 line(s) not automatic, 0 failed.");
        });
        assertThat(window.headers(notice)).isEmpty();
        assertThat(fx.corrections(a.applicationId())).isEmpty();
        List<Map<String, Object>> flags = jdbc.queryForList("SELECT id, statutory_category_version_id, details, "
                + "resolved FROM payroll_anomaly WHERE payroll_credit_id = ? AND anomaly_type = "
                + "'ARREARS_NOT_AUTOMATIC'", day.id());
        assertThat(flags).hasSize(1);
        assertThat(flags.get(0).get("statutory_category_version_id")).isEqualTo(notice);
        assertThat((String) flags.get(0).get("details")).endsWith(" can't be applied to this credit automatically:"
                + " its saved calculation can't be read or doesn't match its statutory lines, so its arrears weren't"
                + " worked out: settle them by hand.");

        assertThat(jdbc.update("UPDATE payroll_anomaly SET resolved = TRUE, resolved_at = now(), "
                + "resolved_by_admin_id = ?, resolution_note = 'Settled by hand' WHERE id = ?", fx.adminId(),
                flags.get(0).get("id"))).isEqualTo(1);
        window.reopen(notice);
        assertThat(arrears.runPass(notice)).as("looked at again, flagged again, raised no more")
                .isEqualTo(new LateNoticeRunResult(LateNoticeArrearsStatus.DONE, 0, 0, 1, 0));

        assertThat(jdbc.queryForObject("SELECT count(*) FROM payroll_anomaly WHERE payroll_credit_id = ? AND "
                + "anomaly_type = 'ARREARS_NOT_AUTOMATIC'", Integer.class, day.id()))
                .as("still the one staff resolved").isEqualTo(1);
        assertThat(window.headers(notice)).isEmpty();
    }

    /** A version that isn't a live late notice (saved without the option, or no version at all): no pass, no row. */
    @Test
    void aVersionThatIsntALiveLateNotice_getsNoPass_andNothingIsWritten() {
        UUID notALateNotice = jdbc.queryForObject("SELECT id FROM statutory_category_version WHERE NOT late_notice "
                + "AND status = 'ACTIVE' ORDER BY effective_from, created_at LIMIT 1", UUID.class);
        UUID unknown = UUID.randomUUID();

        assertThat(arrears.runPass(notALateNotice)).as("a version saved without the late-notice option")
                .isEqualTo(new LateNoticeRunResult(null, 0, 0, 0, 0));
        assertThat(arrears.runPass(unknown)).as("no such version")
                .isEqualTo(new LateNoticeRunResult(null, 0, 0, 0, 0));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM payroll_late_notice_arrears "
                + "WHERE statutory_category_version_id IN (?, ?)", Integer.class, notALateNotice, unknown)).isZero();
    }

    // ================================================================================================ helpers

    /** A Daily ₹1,000-a-day assignment for a new worker, Monday to Saturday of the window; an unpaid trial if given. */
    private Assignment daily(Company company, LocalDate monday, Integer unpaidTrialHours) {
        return fx.assign(fx.newWorker(), company, VacancyType.DAILY, DAILY_RATE, monday, monday.plusDays(5), false,
                null, unpaidTrialHours, false);
    }

    /** A Salary ₹20,000-a-month assignment for a new worker, Monday to Saturday of the window. */
    private Assignment salary(Company company, LocalDate monday) {
        return fx.assign(fx.newWorker(), company, VacancyType.SALARY, MONTHLY_SALARY, monday, monday.plusDays(5),
                false, null, null, false);
    }

    /** The rows of the law in force with Employee ESIC raised to 1% (Example 9): a change of one rate only. */
    private List<StatutorySnapshot.Row> raisedEmployeeEsic() {
        return LateNoticeWindow.change(window.rows(), EMPLOYEE_ESIC,
                r -> LateNoticeWindow.rate(r, NEW_EMPLOYEE_ESIC_RATE));
    }

    /** The id of the one header of the assignment's day. */
    private static UUID headerOf(List<ArrearsHeader> headers, Assignment a, LocalDate date) {
        List<ArrearsHeader> found = headers.stream()
                .filter(h -> h.assignmentId().equals(a.applicationId()) && h.date().equals(date))
                .toList();
        assertThat(found).as("the header of %s", date).hasSize(1);
        return found.get(0).id();
    }

    /**
     * Checks the one arrears correction of {@code original} and returns it: posted under the day's header, pointing at
     * the original, with one ARREARS line on the notice's Employee ESIC rate row (base 0, Paid by the worker, worth the
     * original's Employee ESIC base × 0.25% at 6 decimals, its working as the note) and no earning line; its amounts
     * only that worker statutory change (gross, company side, fund and deductions 0, net its negative); the day, the
     * attendance row, the trial label and the vacancy type the original's; its snapshot naming the notice as the
     * version the day is priced under now (AT-1). The month and the money state are the caller's to check.
     */
    private CreditRow arrearsOf(Assignment a, CreditRow original, UUID headerId, UUID notice) {
        List<CorrectionRow> found = fx.corrections(a.applicationId()).stream()
                .filter(r -> r.correctsCreditId().equals(original.id()))
                .toList();
        assertThat(found).as("one arrears correction of the credit of %s", original.date()).hasSize(1);
        CorrectionRow correction = found.get(0);
        assertThat(correction.payrollCorrectionId()).as("posted under the day's header").isEqualTo(headerId);
        UUID employeeEsic = window.componentId(EMPLOYEE_ESIC);
        BigDecimal base = lineOf(fx.statutoryLines(original.id()), employeeEsic).base();
        BigDecimal expected = base.multiply(RATE_DIFFERENCE).movePointLeft(2).setScale(6, RoundingMode.HALF_UP);
        assertThat(expected).as("Employee ESIC applied to the day").isPositive();

        CreditRow c = correction.credit();
        List<StatutoryLine> lines = fx.statutoryLines(c.id());
        assertThat(lines).as("one ARREARS line: only Employee ESIC's rate changed").hasSize(1);
        StatutoryLine line = lines.get(0);
        assertThat(line.componentId()).isEqualTo(employeeEsic);
        assertThat(line.lineKind()).isEqualTo("ARREARS");
        assertThat(line.rateId()).as("on the notice's rate row").isEqualTo(window.rateId(notice, EMPLOYEE_ESIC));
        assertThat(line.paidBy()).isEqualTo("WORKER");
        assertThat(line.base()).as("arrears pay no new wages").isEqualByComparingTo(ZERO);
        assertThat(line.amount()).as("the base already used × 0.25%").isEqualByComparingTo(expected);
        assertThat(line.note()).isEqualTo("Arrears: " + PayText.inr(base) + " " + TIMES + " (1.00% " + MINUS
                + " 0.75%), late government notice of " + PayText.date(window.savedOn(notice)));
        assertThat(fx.earningLines(c.id())).as("arrears change no pay").isEmpty();

        assertThat(c.type()).isEqualTo("CORRECTION");
        assertThat(c.date()).as("still the day worked").isEqualTo(original.date());
        assertThat(c.attendanceId()).isEqualTo(original.attendanceId());
        assertThat(c.trial()).isEqualTo(original.trial());
        assertThat(c.vacancyType()).isEqualTo(original.vacancyType());
        assertThat(c.gross()).isEqualByComparingTo(ZERO);
        assertThat(c.workerStatutory()).isEqualByComparingTo(expected);
        assertThat(c.companyStatutory()).isEqualByComparingTo(ZERO);
        assertThat(c.fund()).isEqualByComparingTo(ZERO);
        assertThat(c.deductions()).isEqualByComparingTo(ZERO);
        assertThat(c.net()).isEqualByComparingTo(expected.negate());
        assertThat(window.versionInSnapshot(c.id())).as("the day is priced under the notice now").isEqualTo(notice);
        return c;
    }

    private static StatutoryLine lineOf(List<StatutoryLine> lines, UUID componentId) {
        List<StatutoryLine> found = lines.stream().filter(l -> l.componentId().equals(componentId)).toList();
        assertThat(found).as("one line of statutory component %s", componentId).hasSize(1);
        return found.get(0);
    }

    /**
     * The nightly job as the scheduler runs it, with this context's late-notice arrears service as its last step and
     * every other step answering "nothing to do": before the Billing day (day 5), no leave, an empty walk, nothing to
     * release, no month to re-check.
     */
    private AttendanceJobs nightlyJobs() {
        PayrollCreditSweepService walk = mock(PayrollCreditSweepService.class);
        when(walk.runSweep()).thenReturn(new PayrollSweepResult(0, 0, 0, 0, 0, 0, List.of(), 0, List.of()));
        PayrollSalaryReleaseService salaryRelease = mock(PayrollSalaryReleaseService.class);
        when(salaryRelease.releaseDue(any())).thenReturn(new SalaryReleaseRun(false, YearMonth.of(2026, 11), 0, 0, 0));
        PayrollMonthNetCheckService monthNet = mock(PayrollMonthNetCheckService.class);
        when(monthNet.recheck(any())).thenReturn(new MonthNetRecheck(0, 0, 0));
        PayrollSettingLookup settings = mock(PayrollSettingLookup.class);
        when(settings.getNumber(eq(PayrollSettingKey.BILLING_DAY), any(LocalDate.class)))
                .thenReturn(BigDecimal.valueOf(5));
        Clock night = Clock.fixed(LocalDateTime.of(2026, 12, 1, 1, 0).atZone(IST).toInstant(), IST);
        return new AttendanceJobs(mock(AttendanceRepository.class), mock(AttendanceService.class),
                mock(LeaveApplicationService.class), mock(AttendanceApprovalService.class), walk, salaryRelease,
                monthNet, arrears, nothingToExpire(), settings, mock(ScheduledJobRunner.class), night);
    }

    /** The assignment's advisory lock key, as {@code PayrollCreditService.lockKey} folds the id. */
    private static long assignmentLockKey(Assignment a) {
        return a.applicationId().getMostSignificantBits() ^ a.applicationId().getLeastSignificantBits();
    }

    /** Waits until at least {@code waiters} sessions wait for an advisory lock in this database. */
    private void awaitAdvisoryLockWaits(int waiters) {
        await().atMost(Duration.ofSeconds(TIMEOUT_SECONDS)).pollInterval(Duration.ofMillis(50)).until(() -> {
            Integer waiting = jdbc.queryForObject("SELECT count(*) FROM pg_locks WHERE locktype = 'advisory' "
                    + "AND NOT granted AND database = (SELECT oid FROM pg_database WHERE datname = current_database())",
                    Integer.class);
            return waiting != null && waiting >= waiters;
        });
    }

    /** Holds the calling transaction open until {@code latch} opens; gives up (rolling it back) after the timeout. */
    private static void awaitLatch(CountDownLatch latch) {
        try {
            if (!latch.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                throw new IllegalStateException("The test never let this transaction commit.");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while holding the transaction open.", e);
        }
    }

    /** The nightly expiry with nothing due (these tests are about other steps). */
    private static VacancyExpiryService nothingToExpire() {
        VacancyExpiryService expiry = mock(VacancyExpiryService.class);
        when(expiry.expireDue()).thenReturn(new VacancyExpiryService.ExpiryRun(0, 0, 0));
        return expiry;
    }
}
