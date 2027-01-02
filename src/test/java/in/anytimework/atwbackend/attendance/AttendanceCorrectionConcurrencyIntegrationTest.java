package in.anytimework.atwbackend.attendance;

import in.anytimework.atwbackend.attendance.AttendanceCorrectionTestFixture.Assignment;
import in.anytimework.atwbackend.attendance.AttendanceCorrectionTestFixture.Decision;
import in.anytimework.atwbackend.attendance.api.admin.AdminAttendanceApprovalQueueController;
import in.anytimework.atwbackend.attendance.correction.api.admin.AdminAttendanceCorrectionController;
import in.anytimework.atwbackend.attendance.api.admin.dto.ApproveAttendanceRequest;
import in.anytimework.atwbackend.attendance.api.admin.dto.AttendanceApprovalQueueItemResponse;
import in.anytimework.atwbackend.attendance.correction.api.admin.dto.AttendanceCorrectionPreviewResponse;
import in.anytimework.atwbackend.attendance.correction.api.admin.dto.PreviewAttendanceCorrectionRequest;
import in.anytimework.atwbackend.attendance.api.admin.dto.RejectAttendanceRequest;
import in.anytimework.atwbackend.attendance.correction.api.admin.dto.SubmitAttendanceCorrectionRequest;
import in.anytimework.atwbackend.shared.exception.ApplicationException;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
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
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.time.LocalTime;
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

import static in.anytimework.atwbackend.attendance.AttendanceCorrectionTestFixture.OCT_31;
import static in.anytimework.atwbackend.attendance.AttendanceCorrectionTestFixture.OCT_5;
import static in.anytimework.atwbackend.attendance.AttendanceCorrectionTestFixture.SHIFT_END;
import static in.anytimework.atwbackend.attendance.AttendanceCorrectionTestFixture.SHIFT_START;
import static in.anytimework.atwbackend.attendance.AttendanceCorrectionTestFixture.instant;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Correction requests decided at the same moment (payroll redesign step 2a-2, plan §18 AS-56, AS-58; brief §6.1 item
 * 15), against the shared local {@code atw_test} database: two threads start together on a latch and each runs its
 * call in a transaction of its own, as two admins' requests would. An approval or a rejection locks the day's row and
 * then the request; a submit takes the assignment's day lock and then the row (the global lock order, plan §18 AP-6).
 * Either way the second call waits on the row until the first commits, and then sees what it did.
 *
 * <p>Whatever the order the threads get the locks in, a correction is posted at most once: one CORRECTION header and
 * one set of CORRECTION credits, and the loser either gets the first posting back (a second approval, AS-58) or a
 * refusal that says what happened.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AttendanceCorrectionConcurrencyIntegrationTest {

    private static final BigDecimal DAILY_RATE = new BigDecimal("800.00");
    private static final LocalTime FIVE_PM = LocalTime.of(17, 0);
    private static final LocalTime HALF_PAST_FIVE = LocalTime.of(17, 30);
    private static final String AMOUNTS_CHANGED = "The amounts changed since they were reviewed (the month was "
            + "released, or another change reached this day). Review the correction again.";

    @Autowired
    private ApplicationContext context;
    @Autowired
    private AdminAttendanceCorrectionController corrections;
    @Autowired
    private AdminAttendanceApprovalQueueController queue;

    private AttendanceCorrectionTestFixture fx;

    @BeforeAll
    void createMasterData() {
        fx = new AttendanceCorrectionTestFixture(context);
        fx.createMasterData();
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
     * Two checkers approve the same correction at once with the fingerprint they reviewed: it is posted once, and both
     * answers show that one posting (the second is AS-58's repeat, which writes nothing). A failure, should the
     * database end one of the transactions, is an application error, never a second posting.
     */
    @Test
    void twoCheckersApprovingTheSameCorrectionAtOnce_postItOnce_andBothAnswersShowThatPosting() throws Exception {
        Assignment a = creditedDay();
        UUID dayId = fx.day(a, OCT_5).orElseThrow().id();
        PreviewAttendanceCorrectionRequest body = worked(SHIFT_END, "The worker stayed until 18:00.");
        UUID requestId = submit(a, body, preview(a, body).fingerprint()).approval().id();
        String fingerprint = checkerPreview(requestId).fingerprint();

        List<Attempt<AttendanceApprovalQueueItemResponse>> attempts = race(
                () -> approveAs(fx.checkerId(), requestId, fingerprint),
                () -> approveAs(fx.secondCheckerId(), requestId, fingerprint));

        List<UUID> postings = new ArrayList<>();
        for (Attempt<AttendanceApprovalQueueItemResponse> attempt : attempts) {
            if (attempt.failure() != null) {
                assertThat(attempt.failure()).as("a refusal, never an unexpected error")
                        .isInstanceOf(ApplicationException.class);
            } else {
                assertThat(attempt.result().approval().status().name()).isEqualTo("APPROVED");
                postings.add(attempt.result().correction().posted().payrollCorrectionId());
            }
        }
        assertThat(postings).as("at least one approval succeeds").isNotEmpty();
        assertThat(postings).as("every answer shows the same posting").containsOnly(postings.getFirst());
        assertThat(fx.headerCount(a)).isEqualTo(1);
        assertThat(fx.corrections(a)).hasSize(1);
        assertThat(fx.adjustments(dayId)).as("the facts are written once").hasSize(1);
        assertThat(fx.decision(requestId).status()).isEqualTo("APPROVED");
    }

    /**
     * A checker approves while a second checker rejects: one of them decides it, and the other is told what the request
     * became. Approved, it is posted once; rejected, nothing is posted and the day keeps its facts.
     */
    @Test
    void anApprovalAndARejectionAtOnce_oneDecides_andTheOtherIsToldWhatTheRequestBecame() throws Exception {
        Assignment a = creditedDay();
        UUID dayId = fx.day(a, OCT_5).orElseThrow().id();
        PreviewAttendanceCorrectionRequest body = worked(SHIFT_END, "The worker stayed until 18:00.");
        UUID requestId = submit(a, body, preview(a, body).fingerprint()).approval().id();
        String fingerprint = checkerPreview(requestId).fingerprint();

        List<Attempt<AttendanceApprovalQueueItemResponse>> attempts = race(
                () -> approveAs(fx.checkerId(), requestId, fingerprint),
                () -> fx.actingAs(fx.secondCheckerId(), () -> queue.reject(requestId,
                        new RejectAttendanceRequest("The punch log shows 17:00.")).data()));

        Attempt<AttendanceApprovalQueueItemResponse> approval = attempts.get(0);
        Attempt<AttendanceApprovalQueueItemResponse> rejection = attempts.get(1);
        assertThat(attempts).filteredOn(attempt -> attempt.failure() == null).as("exactly one decides").hasSize(1);
        if (approval.failure() == null) {
            assertThat(fx.decision(requestId).status()).isEqualTo("APPROVED");
            assertThat(rejection.failure()).isInstanceOf(BusinessRuleException.class)
                    .hasMessage("This request is no longer waiting for a decision (it is APPROVED).");
            assertThat(fx.headerCount(a)).isEqualTo(1);
            assertThat(fx.corrections(a)).hasSize(1);
            assertThat(fx.day(dayId).checkOutAt()).isEqualTo(instant(OCT_5, SHIFT_END));
        } else {
            assertThat(fx.decision(requestId).status()).isEqualTo("REJECTED");
            assertThat(approval.failure()).isInstanceOf(BusinessRuleException.class)
                    .hasMessage("This request is no longer waiting for a decision (it is REJECTED).");
            assertThat(fx.headerCount(a)).isZero();
            assertThat(fx.corrections(a)).isEmpty();
            assertThat(fx.day(dayId).checkOutAt()).isEqualTo(instant(OCT_5, FIVE_PM));
        }
    }

    /**
     * The maker submits a second correction of the day while a checker approves the first. Either the approval goes
     * first - the day changed, so the second submit's amounts no longer match its preview (409) - or the submit goes
     * first and replaces the pending request, which the approval then finds cancelled. Never both.
     */
    @Test
    void aSecondSubmitRacingTheApprovalOfTheFirst_neverLetsBothThrough() throws Exception {
        Assignment a = creditedDay();
        UUID dayId = fx.day(a, OCT_5).orElseThrow().id();
        PreviewAttendanceCorrectionRequest first = worked(SHIFT_END, "The worker stayed until 18:00.");
        UUID firstId = submit(a, first, preview(a, first).fingerprint()).approval().id();
        String approvalFingerprint = checkerPreview(firstId).fingerprint();
        PreviewAttendanceCorrectionRequest second = worked(HALF_PAST_FIVE, "The worker left at 17:30, not 18:00.");
        String secondFingerprint = preview(a, second).fingerprint();

        List<Attempt<AttendanceApprovalQueueItemResponse>> attempts = race(
                () -> approveAs(fx.checkerId(), firstId, approvalFingerprint),
                () -> submit(a, second, secondFingerprint));

        Attempt<AttendanceApprovalQueueItemResponse> approval = attempts.get(0);
        Attempt<AttendanceApprovalQueueItemResponse> resubmit = attempts.get(1);
        assertThat(attempts).filteredOn(attempt -> attempt.failure() == null).as("exactly one goes through")
                .hasSize(1);
        if (approval.failure() == null) {
            assertThat(resubmit.failure()).isInstanceOf(ConflictException.class).hasMessage(AMOUNTS_CHANGED);
            assertThat(fx.decision(firstId).status()).isEqualTo("APPROVED");
            assertThat(fx.currentDecision(dayId, "CORRECTION").id()).as("no replacement was saved").isEqualTo(firstId);
            assertThat(fx.headerCount(a)).isEqualTo(1);
            assertThat(fx.day(dayId).checkOutAt()).isEqualTo(instant(OCT_5, SHIFT_END));
        } else {
            assertThat(approval.failure()).isInstanceOf(BusinessRuleException.class)
                    .hasMessage("This request is no longer waiting for a decision (it is CANCELLED).");
            assertThat(fx.decision(firstId).status()).isEqualTo("CANCELLED");
            Decision replacement = fx.currentDecision(dayId, "CORRECTION");
            assertThat(replacement.id()).isEqualTo(resubmit.result().approval().id());
            assertThat(replacement.status()).isEqualTo("PENDING");
            assertThat(fx.headerCount(a)).isZero();
            assertThat(fx.day(dayId).checkOutAt()).isEqualTo(instant(OCT_5, FIVE_PM));
        }
    }

    // ================================================================================================= helpers

    /** A Daily day worked 09:00-17:00 on Mon 5 Oct 2026, credited by the walk. */
    private Assignment creditedDay() {
        Assignment a = fx.assign(fx.newCompany(), VacancyType.DAILY, DAILY_RATE, OCT_5, OCT_31, false);
        fx.present(a, OCT_5, SHIFT_START, FIVE_PM, null);
        fx.sweep(a);
        return a;
    }

    private AttendanceCorrectionPreviewResponse preview(Assignment a, PreviewAttendanceCorrectionRequest body) {
        return fx.actingAs(fx.makerId(), () -> corrections.preview(a.applicationId(), OCT_5, body).data());
    }

    private AttendanceApprovalQueueItemResponse submit(Assignment a, PreviewAttendanceCorrectionRequest body,
                                                       String fingerprint) {
        return fx.actingAs(fx.makerId(), () -> corrections.submit(a.applicationId(), OCT_5,
                new SubmitAttendanceCorrectionRequest(body.checkInAt(), body.checkOutAt(), body.unitsCompleted(),
                        body.overtimeMinutes(), body.absent(), body.reason(), fingerprint)).data());
    }

    private AttendanceCorrectionPreviewResponse checkerPreview(UUID approvalId) {
        return fx.actingAs(fx.checkerId(), () -> corrections.previewForChecker(approvalId).data());
    }

    private AttendanceApprovalQueueItemResponse approveAs(UUID adminId, UUID approvalId, String fingerprint) {
        return fx.actingAs(adminId, () -> queue.approve(approvalId,
                new ApproveAttendanceRequest(null, null, null, fingerprint)).data());
    }

    /** Mon 5 Oct 2026 worked from 09:00 to {@code checkOut} (IST). */
    private static PreviewAttendanceCorrectionRequest worked(LocalTime checkOut, String reason) {
        return new PreviewAttendanceCorrectionRequest(instant(OCT_5, SHIFT_START), instant(OCT_5, checkOut), null,
                null, false, reason);
    }

    private record Attempt<T>(T result, Throwable failure) {
    }

    /** Runs both actions at once on two threads (as PayrollCorrectionConcurrencyIntegrationTest does). */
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
}
