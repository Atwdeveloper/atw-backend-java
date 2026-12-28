package in.anytimework.atwbackend.payroll.credit;

import in.anytimework.atwbackend.payroll.application.PayrollMonthCloseService;
import in.anytimework.atwbackend.payroll.application.PayrollMonthCloseView;
import in.anytimework.atwbackend.payroll.application.lookup.CorrectionMeta;
import in.anytimework.atwbackend.payroll.application.lookup.CorrectionPreview;
import in.anytimework.atwbackend.payroll.application.lookup.CorrectionPreview.CreditCorrection;
import in.anytimework.atwbackend.payroll.application.lookup.CorrectionResult;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCorrectionService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCreditIngestionService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest.Trial;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.Assignment;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.Company;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.CorrectionHeader;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.CorrectionRow;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.CreditRow;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.WrittenRows;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatus;
import in.anytimework.atwbackend.shared.exception.ConflictException;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.OCT_1;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.OCT_31;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.SHIFT_END;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.SHIFT_START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

/**
 * Step 2a-1's locking on the real database (the local {@code atw_test} Postgres; plan §18 AS, AJ-17, AR-3): a
 * correction is posted under its assignment's lock (one writer of a day at a time) and holds the month it is paid in
 * shared, like any credit, while a month's release holds it exclusively; the preview takes no lock at all.
 *
 * <ul>
 *   <li>The preview answers while another transaction holds the assignment's lock, and writes nothing; a posting waits
 *       for that lock.</li>
 *   <li>A correction against the month's release, step by step and at random: either the correction commits first and
 *       the release releases it with the day, or the release commits first and the correction finds the amounts
 *       changed (409, nothing written) and, reviewed again, goes into the next month. Never is a correction left
 *       PENDING in a released month.</li>
 *   <li>Two postings of the same approval at once: one posts, the other finds the first posting (one header, one set
 *       of credits).</li>
 *   <li>A posting reads the day again under its lock, even when its own transaction loaded the day before (a preview
 *       in the same transaction): a trial's release committed meanwhile is seen, so what it would post isn't what was
 *       reviewed (409, nothing written).</li>
 * </ul>
 *
 * <p>The data comes from {@link CreditTestFixture} (October 2026, fully past, so nothing depends on the day the suite
 * runs; a test that releases the month uses a company of its own). Corrections are posted under approved attendance
 * decisions the fixture inserts. The tests commit (several threads can't share a test transaction) and
 * {@link CreditTestFixture#cleanUp()} deletes their rows. Every wait has a timeout, and a holder is always let go, so a
 * broken lock fails the test instead of hanging it. {@code PayrollCorrectionIntegrationTest} has the amounts.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PayrollCorrectionConcurrencyIntegrationTest {

    private static final YearMonth OCTOBER = YearMonth.of(2026, 10);
    private static final YearMonth NOVEMBER = YearMonth.of(2026, 11);
    /** A Monday (4 Oct 2026 is a Sunday, the test vacancies' week-off). */
    private static final LocalDate OCT_5 = LocalDate.of(2026, 10, 5);
    private static final LocalDate NOV_1 = LocalDate.of(2026, 11, 1);
    private static final LocalTime ONE_PM = LocalTime.of(13, 0);
    private static final BigDecimal DAILY_RATE = new BigDecimal("1000.00");
    private static final BigDecimal MONTHLY_SALARY = new BigDecimal("20000.00");
    private static final String REASON = "The check-out was entered late";
    /** An unpaid trial whose outcome isn't known yet: the day's credits are saved HELD. */
    private static final Trial UNPAID_TRIAL_UNDECIDED = new Trial(true, false, false);
    private static final long TIMEOUT_SECONDS = 60;

    @Autowired
    private ApplicationContext context;
    @Autowired
    private PayrollCreditIngestionService ingestion;
    @Autowired
    private PayrollCorrectionService corrections;
    @Autowired
    private PayrollMonthCloseService monthCloses;
    @Autowired
    private PayrollCreditRepository credits;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private JdbcTemplate jdbc;

    private CreditTestFixture fx;
    private TransactionTemplate tx;

    @BeforeAll
    void createMasterData() {
        fx = new CreditTestFixture(context);
        fx.createMasterData();
        tx = new TransactionTemplate(transactionManager);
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

    /**
     * Another transaction holds the assignment's lock (as a sweep or a correction of the same assignment would): the
     * preview still answers, and writes nothing, because it takes no lock (an admin reviewing a change never waits for
     * payroll's writers). Posting the correction does wait for the lock, and posts once it is let go.
     */
    @Test
    void aPreviewAnswersWhileTheAssignmentIsLocked_andThePostingWaitsForTheLock() throws Exception {
        Assignment a = daily(fx.company());
        UUID attendanceId = creditMorning(a);
        PayrollIngestionRequest corrected = wholeDay(a, attendanceId);
        UUID approval = fx.correctionApproval(attendanceId);
        WrittenRows before = fx.writtenRows(a);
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

            CorrectionPreview preview = pool.submit(() -> corrections.previewCorrection(corrected))
                    .get(TIMEOUT_SECONDS, TimeUnit.SECONDS);

            assertThat(holder.isDone()).as("the lock is still held: the preview didn't wait for it").isFalse();
            assertThat(preview.corrections()).hasSize(1);
            assertThat(fx.writtenRows(a)).as("a preview writes nothing").isEqualTo(before);

            Future<CorrectionResult> posting = pool.submit(
                    () -> corrections.correctDay(corrected, meta(approval, preview.fingerprint())));
            awaitAnAdvisoryLockWait();
            assertThat(posting.isDone()).as("the posting waits for the assignment's lock").isFalse();

            letGo.countDown();
            assertThat(holder.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();
            CorrectionResult result = posting.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            assertThat(result.alreadyPosted()).isFalse();
            assertThat(result.posted().fingerprint()).isEqualTo(preview.fingerprint());
        } finally {
            letGo.countDown();
            pool.shutdownNow();
        }
        assertThat(fx.corrections(a.applicationId())).hasSize(1);
    }

    /**
     * October's release is done and not committed yet (its transaction holds October's lock exclusively) when the
     * reviewed Salary correction is posted: the posting waits for it, then finds October released, so what it would
     * post (a correction in November) isn't what was reviewed (a correction in October). It is refused with 409 and
     * writes nothing. Reviewed again, the correction goes into November.
     */
    @Test
    void aCorrectionWaitsForItsMonthsReleaseBeingMade_isRefused_andReviewedAgainGoesIntoTheNextMonth()
            throws Exception {
        Company company = fx.newCompany();
        Assignment a = salary(company);
        UUID attendanceId = creditMorning(a);
        PayrollIngestionRequest corrected = wholeDay(a, attendanceId);
        CorrectionPreview reviewed = corrections.previewCorrection(corrected);
        assertThat(onlyChange(reviewed).payrollMonth()).as("October isn't released yet").isEqualTo(OCTOBER);
        UUID approval = fx.correctionApproval(attendanceId);
        CountDownLatch releasedLatch = new CountDownLatch(1);
        CountDownLatch commit = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<PayrollMonthCloseView> release = pool.submit(() -> tx.execute(status -> {
                PayrollMonthCloseView view = monthCloses.closeEarnings(company.id(), OCTOBER, fx.adminId());
                releasedLatch.countDown();
                awaitLatch(commit);
                return view;
            }));
            assertThat(releasedLatch.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)).as("the release is done").isTrue();

            Future<CorrectionResult> posting = pool.submit(
                    () -> corrections.correctDay(corrected, meta(approval, reviewed.fingerprint())));
            awaitAnAdvisoryLockWait();
            assertThat(posting.isDone()).as("the posting waits for the release's transaction").isFalse();

            commit.countDown();
            assertThat(release.get(TIMEOUT_SECONDS, TimeUnit.SECONDS).creditsReleased()).as("the day").isEqualTo(1);
            assertThatThrownBy(() -> posting.get(TIMEOUT_SECONDS, TimeUnit.SECONDS))
                    .as("October was released while the posting waited")
                    .isInstanceOf(ExecutionException.class)
                    .cause()
                    .isInstanceOf(ConflictException.class)
                    .hasMessageContaining("The amounts changed since they were reviewed");
        } finally {
            commit.countDown();
            pool.shutdownNow();
        }
        assertThat(fx.corrections(a.applicationId())).as("nothing written").isEmpty();
        assertThat(fx.correctionHeader(approval)).isEmpty();

        CorrectionPreview again = corrections.previewCorrection(corrected);
        CreditCorrection change = onlyChange(again);
        assertThat(change.payrollMonth()).as("October is released").isEqualTo(NOVEMBER);
        assertThat(change.status()).isEqualTo("PENDING");
        CorrectionResult result = corrections.correctDay(corrected, meta(approval, again.fingerprint()));
        assertThat(result.alreadyPosted()).isFalse();
        CorrectionRow correction = onlyCorrection(a);
        assertThat(correction.credit().payrollMonth()).isEqualTo(NOV_1);
        assertThat(correction.credit().status()).isEqualTo("PENDING");
        assertThat(pendingIn(company.id(), OCT_1)).as("nothing Pending in the released month").isZero();
    }

    /**
     * The reviewed Salary correction is posted and not committed yet (its transaction holds October's lock shared)
     * when October's release starts: the release waits for it, and once it commits releases the correction with the
     * day it corrects.
     */
    @Test
    void aMonthsReleaseWaitsForACorrectionBeingPostedIntoIt_andThenReleasesItWithTheDay() throws Exception {
        Company company = fx.newCompany();
        Assignment a = salary(company);
        UUID attendanceId = creditMorning(a);
        PayrollIngestionRequest corrected = wholeDay(a, attendanceId);
        CorrectionPreview reviewed = corrections.previewCorrection(corrected);
        UUID approval = fx.correctionApproval(attendanceId);
        CountDownLatch postedLatch = new CountDownLatch(1);
        CountDownLatch commit = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<CorrectionResult> posting = pool.submit(() -> tx.execute(status -> {
                CorrectionResult result = corrections.correctDay(corrected, meta(approval, reviewed.fingerprint()));
                postedLatch.countDown();
                awaitLatch(commit);
                return result;
            }));
            assertThat(postedLatch.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)).as("the correction is posted").isTrue();

            Future<PayrollMonthCloseView> release = pool.submit(
                    () -> monthCloses.closeEarnings(company.id(), OCTOBER, fx.adminId()));
            awaitAnAdvisoryLockWait();
            assertThat(release.isDone()).as("the release waits for the correction's transaction").isFalse();

            commit.countDown();
            CorrectionResult result = posting.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            assertThat(result.alreadyPosted()).isFalse();
            CreditCorrection change = onlyChange(result.posted());
            assertThat(change.payrollMonth()).isEqualTo(OCTOBER);
            assertThat(change.status()).isEqualTo("PENDING");
            assertThat(release.get(TIMEOUT_SECONDS, TimeUnit.SECONDS).creditsReleased())
                    .as("the day and its correction").isEqualTo(2);
        } finally {
            commit.countDown();
            pool.shutdownNow();
        }
        CorrectionRow correction = onlyCorrection(a);
        assertThat(correction.credit().status()).isEqualTo("RELEASED");
        assertThat(correction.credit().releaseKind()).isEqualTo("MONTH_RELEASE");
        assertThat(correction.credit().payrollMonth()).isEqualTo(OCT_1);
        assertThat(pendingIn(company.id(), OCT_1)).isZero();
    }

    /**
     * The same two at the same moment, three rounds (a company each, so each month is released once): whichever wins,
     * the outcome is one of the two above. Never a correction PENDING in the released month.
     */
    @Test
    void aCorrectionAndItsMonthsReleaseAtTheSameMoment_neverLeaveTheCorrectionPendingInTheReleasedMonth()
            throws Exception {
        for (int round = 1; round <= 3; round++) {
            String at = "round " + round;
            Company company = fx.newCompany();
            Assignment a = salary(company);
            UUID attendanceId = creditMorning(a);
            PayrollIngestionRequest corrected = wholeDay(a, attendanceId);
            CorrectionPreview reviewed = corrections.previewCorrection(corrected);
            UUID approval = fx.correctionApproval(attendanceId);

            List<Attempt<Object>> attempts = race(
                    () -> corrections.correctDay(corrected, meta(approval, reviewed.fingerprint())),
                    () -> monthCloses.closeEarnings(company.id(), OCTOBER, fx.adminId()));

            Attempt<Object> posting = attempts.get(0);
            Attempt<Object> release = attempts.get(1);
            assertThat(release.failure()).as("%s: the release never fails", at).isNull();
            int released = ((PayrollMonthCloseView) release.result()).creditsReleased();
            List<CorrectionRow> saved = fx.corrections(a.applicationId());
            if (posting.failure() == null) {
                // The correction committed first: the release waited for it and released it with the day.
                assertThat(((CorrectionResult) posting.result()).alreadyPosted()).as(at).isFalse();
                assertThat(released).as("%s: the day and its correction", at).isEqualTo(2);
                assertThat(saved).as(at).hasSize(1);
                assertThat(saved.get(0).credit().status()).as(at).isEqualTo("RELEASED");
                assertThat(saved.get(0).credit().releaseKind()).as(at).isEqualTo("MONTH_RELEASE");
                assertThat(saved.get(0).credit().payrollMonth()).as(at).isEqualTo(OCT_1);
            } else {
                // The release committed first: the correction then found October released, not what was reviewed.
                assertThat(posting.failure()).as(at).isInstanceOf(ConflictException.class);
                assertThat(released).as("%s: the day", at).isEqualTo(1);
                assertThat(saved).as("%s: nothing written", at).isEmpty();
                assertThat(fx.correctionHeader(approval)).as(at).isEmpty();
            }
            assertThat(pendingIn(company.id(), OCT_1)).as("%s: nothing Pending in the released month", at).isZero();
        }
    }

    /**
     * The same approval posted twice at the same moment (a double click, a retry racing the first request), three
     * rounds: the assignment's lock makes them run one after the other, so one posts and the other finds its header and
     * answers with the first posting (writing nothing). One header, one correction credit.
     */
    @Test
    void twoPostingsOfTheSameApprovalAtOnce_postItOnce() throws Exception {
        for (int round = 1; round <= 3; round++) {
            String at = "round " + round;
            Assignment a = daily(fx.company());
            UUID attendanceId = creditMorning(a);
            PayrollIngestionRequest corrected = wholeDay(a, attendanceId);
            CorrectionPreview reviewed = corrections.previewCorrection(corrected);
            CorrectionMeta meta = meta(fx.correctionApproval(attendanceId), reviewed.fingerprint());

            List<Attempt<CorrectionResult>> attempts = race(() -> corrections.correctDay(corrected, meta),
                    () -> corrections.correctDay(corrected, meta));

            assertThat(attempts).as(at).allSatisfy(attempt -> assertThat(attempt.failure())
                    .as("no thread failed").isNull());
            CorrectionResult first = attempts.get(0).result();
            CorrectionResult second = attempts.get(1).result();
            assertThat(first.alreadyPosted() ^ second.alreadyPosted()).as("%s: exactly one posted it", at).isTrue();
            CorrectionResult posted = first.alreadyPosted() ? second : first;
            CorrectionResult repeat = first.alreadyPosted() ? first : second;
            assertThat(posted.posted().fingerprint()).as(at).isEqualTo(reviewed.fingerprint());
            assertThat(repeat.payrollCorrectionId()).as("%s: the first posting's header", at)
                    .isEqualTo(posted.payrollCorrectionId());
            assertThat(repeat.correctionCreditIds()).as("%s: and its credits", at)
                    .containsExactlyInAnyOrderElementsOf(posted.correctionCreditIds());
            assertThat(repeat.posted()).as("%s: nothing posted by the repeat", at).isNull();
            assertThat(fx.correctionHeader(meta.attendanceApprovalId())).as(at).map(CorrectionHeader::id)
                    .contains(posted.payrollCorrectionId());
            assertThat(fx.writtenRows(a).correctionHeaders()).as("%s: one header", at).isEqualTo(1);
            List<CorrectionRow> saved = fx.corrections(a.applicationId());
            assertThat(saved).as("%s: one correction", at).hasSize(1);
            assertThat(posted.correctionCreditIds()).as(at).containsExactly(saved.get(0).credit().id());
        }
    }

    /**
     * A posting reads the day again under its lock even when its own transaction loaded the day before. One
     * transaction previews the correction of an unpaid trial's HELD day, which leaves the HELD credit in that
     * transaction's persistence context; the trial's release then commits in a transaction of its own; back in the
     * first transaction the reviewed correction is posted. It must work from the released day, not from the HELD copy
     * the transaction still holds (a query hands back the copy as it was): what it would post, a correction RELEASED at
     * once, isn't what was reviewed, a HELD one, so it is refused with 409 and nothing is written. Working from the
     * copy, it would post a HELD correction of a released day. Reviewed again, the correction is RELEASED at once.
     *
     * <p>One thread, so nothing waits for anything: the preview takes no lock, and the release takes the assignment's
     * lock and lets go of it inside its own transaction, before the posting asks for it.</p>
     */
    @Test
    void aPostingReadsTheDayAgainUnderItsLock_evenWhenItsOwnTransactionLoadedTheDayBefore() {
        Assignment a = dailyWithUnpaidTrial(fx.newCompany());
        UUID attendanceId = creditMorning(a, UNPAID_TRIAL_UNDECIDED);
        List<CreditRow> credited = fx.credits(a.applicationId());
        assertThat(credited).as("the day's one credit").hasSize(1);
        CreditRow original = credited.get(0);
        assertThat(original.status()).isEqualTo("HELD");
        PayrollIngestionRequest corrected = wholeDay(a, attendanceId, UNPAID_TRIAL_UNDECIDED);
        UUID approval = fx.correctionApproval(attendanceId);
        // The checker the postings name is made on first use: make it now, committed, and not inside the transaction
        // below, which is rolled back (the fixture would keep the id of an admin that was never saved).
        fx.approverId();
        TransactionTemplate ownTransaction = new TransactionTemplate(transactionManager);
        ownTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        WrittenRows afterRelease = tx.execute(status -> {
            CorrectionPreview reviewed = corrections.previewCorrection(corrected);
            assertThat(onlyChange(reviewed).status()).as("reviewed while the day is HELD").isEqualTo("HELD");

            ownTransaction.executeWithoutResult(own -> ingestion.releaseHeldCredits(a.applicationId()));

            assertThat(fx.credit(original.id()).status()).as("the release committed").isEqualTo("RELEASED");
            assertThat(credits.findById(original.id()).orElseThrow().getStatus())
                    .as("this transaction still holds the HELD copy the preview read")
                    .isEqualTo(PayrollCreditStatus.HELD);
            WrittenRows rows = fx.writtenRows(a);
            assertThatThrownBy(() -> corrections.correctDay(corrected, meta(approval, reviewed.fingerprint())))
                    .as("the posting works from the released day")
                    .isInstanceOf(ConflictException.class)
                    .hasMessageContaining("The amounts changed since they were reviewed");
            // The refused posting has marked the transaction for rollback: roll it back quietly, as its caller would.
            status.setRollbackOnly();
            return rows;
        });

        assertThat(fx.correctionHeader(approval)).as("no header").isEmpty();
        assertThat(fx.corrections(a.applicationId())).as("no correction credit").isEmpty();
        assertThat(fx.writtenRows(a)).as("nothing written since the release").isEqualTo(afterRelease);
        CreditRow released = fx.credit(original.id());
        assertThat(released.status()).isEqualTo("RELEASED");
        assertThat(released.releaseKind()).as("Daily pay").isEqualTo("AT_ONCE");
        assertThat(released.payrollMonth()).isEqualTo(OCT_1);

        CorrectionPreview again = corrections.previewCorrection(corrected);
        CreditCorrection change = onlyChange(again);
        assertThat(change.status()).as("reviewed again: released at once, like the day").isEqualTo("RELEASED");
        assertThat(change.releaseKind()).isEqualTo("AT_ONCE");
        assertThat(corrections.correctDay(corrected, meta(approval, again.fingerprint())).alreadyPosted()).isFalse();
        CorrectionRow correction = onlyCorrection(a);
        assertThat(correction.credit().status()).isEqualTo("RELEASED");
        assertThat(correction.credit().releaseKind()).isEqualTo("AT_ONCE");
    }

    // ============================================================================================ the scenarios

    /** A Daily ₹1,000 assignment for October for a new worker at {@code company}. */
    private Assignment daily(Company company) {
        return fx.assign(fx.newWorker(), company, VacancyType.DAILY, DAILY_RATE, OCT_1, OCT_31, false, null, null,
                false);
    }

    /** A Salary ₹20,000-a-month assignment for October for a new worker at {@code company}. */
    private Assignment salary(Company company) {
        return fx.assign(fx.newWorker(), company, VacancyType.SALARY, MONTHLY_SALARY, OCT_1, OCT_31, false, null, null,
                false);
    }

    /** A Daily ₹1,000 assignment for October for a new worker at {@code company}, with a 4-hour unpaid trial. */
    private Assignment dailyWithUnpaidTrial(Company company) {
        return fx.assign(fx.newWorker(), company, VacancyType.DAILY, DAILY_RATE, OCT_1, OCT_31, false, null, 4,
                false);
    }

    /** 5 Oct worked 09:00-13:00 and credited (one credit); returns the attendance row it was credited from. */
    private UUID creditMorning(Assignment a) {
        return creditMorning(a, Trial.NONE);
    }

    /** The same for a day of this trial (an unpaid trial's undecided day is credited HELD). */
    private UUID creditMorning(Assignment a, Trial trial) {
        UUID attendanceId = fx.present(a, OCT_5, SHIFT_START, ONE_PM, null);
        assertThat(ingestion.ingestDay(CreditTestFixture.request(a, false, trial,
                CreditTestFixture.worked(OCT_5, attendanceId, SHIFT_START, ONE_PM)))).as("credits made").isEqualTo(1);
        return attendanceId;
    }

    /** 5 Oct's corrected facts: the check-out was really 18:00. */
    private static PayrollIngestionRequest wholeDay(Assignment a, UUID attendanceId) {
        return wholeDay(a, attendanceId, Trial.NONE);
    }

    /** The same for a day of this trial (attendance sends the day's trial with its facts). */
    private static PayrollIngestionRequest wholeDay(Assignment a, UUID attendanceId, Trial trial) {
        return CreditTestFixture.request(a, false, trial,
                CreditTestFixture.worked(OCT_5, attendanceId, SHIFT_START, SHIFT_END));
    }

    /** A posting asked for by the test admin and approved by the second admin. */
    private CorrectionMeta meta(UUID approvalId, String fingerprint) {
        return new CorrectionMeta(approvalId, REASON, fx.adminId(), fx.approverId(), false, fingerprint);
    }

    /** The preview's one change. */
    private static CreditCorrection onlyChange(CorrectionPreview preview) {
        assertThat(preview.corrections()).as("one change").hasSize(1);
        return preview.corrections().get(0);
    }

    /** The assignment's one correction credit. */
    private CorrectionRow onlyCorrection(Assignment a) {
        List<CorrectionRow> saved = fx.corrections(a.applicationId());
        assertThat(saved).as("one correction").hasSize(1);
        return saved.get(0);
    }

    /**
     * The key of the assignment's advisory lock, as {@code PayrollCreditService.lockKey} makes it (the id's two halves
     * XORed); package-private there, so worked out again here. If the two ever differed, the holder would lock another
     * key and the posting would not wait: the first test would fail.
     */
    private static long assignmentLockKey(Assignment a) {
        return a.applicationId().getMostSignificantBits() ^ a.applicationId().getLeastSignificantBits();
    }

    /** How many of the company's credits paid in {@code payrollMonth} are still PENDING. */
    private int pendingIn(UUID companyId, LocalDate payrollMonth) {
        Integer count = jdbc.queryForObject("SELECT count(*) FROM payroll_credit WHERE company_id = ? "
                + "AND payroll_month = ? AND status = 'PENDING'", Integer.class, companyId, payrollMonth);
        return count == null ? 0 : count;
    }

    // ============================================================================================ the race

    /** What one thread got: its answer, or the exception it ended with. */
    private record Attempt<T>(T result, Throwable failure) {
    }

    /**
     * Runs both actions at the same moment, each in its own thread (both wait on one latch, then start together), and
     * returns what each got, in the order given.
     */
    private static <T> List<Attempt<T>> race(Supplier<T> first, Supplier<T> second) throws Exception {
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<T>> futures = new ArrayList<>();
            for (Supplier<T> action : List.of(first, second)) {
                Callable<T> task = () -> {
                    ready.countDown();
                    go.await();
                    return action.get();
                };
                futures.add(pool.submit(task));
            }
            assertThat(ready.await(30, TimeUnit.SECONDS)).as("both threads ready").isTrue();
            go.countDown();
            List<Attempt<T>> attempts = new ArrayList<>();
            for (Future<T> future : futures) {
                try {
                    attempts.add(new Attempt<>(future.get(180, TimeUnit.SECONDS), null));
                } catch (ExecutionException e) {
                    attempts.add(new Attempt<>(null, e.getCause()));
                }
            }
            return attempts;
        } finally {
            pool.shutdownNow();
        }
    }

    /**
     * Waits until some transaction of this database waits for an advisory lock (the assignment and month locks are
     * advisory locks). The suite runs one test at a time, so the waiting one is this test's.
     */
    private void awaitAnAdvisoryLockWait() {
        await().atMost(Duration.ofSeconds(TIMEOUT_SECONDS)).pollInterval(Duration.ofMillis(50)).until(() -> {
            Integer waiting = jdbc.queryForObject("SELECT count(*) FROM pg_locks WHERE locktype = 'advisory' "
                    + "AND NOT granted AND database = (SELECT oid FROM pg_database WHERE datname = current_database())",
                    Integer.class);
            return waiting != null && waiting > 0;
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
}
