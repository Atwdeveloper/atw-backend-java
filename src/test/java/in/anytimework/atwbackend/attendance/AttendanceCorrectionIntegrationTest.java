package in.anytimework.atwbackend.attendance;

import in.anytimework.atwbackend.attendance.AttendanceCorrectionTestFixture.Adjustment;
import in.anytimework.atwbackend.attendance.AttendanceCorrectionTestFixture.Assignment;
import in.anytimework.atwbackend.attendance.AttendanceCorrectionTestFixture.CorrectionHeader;
import in.anytimework.atwbackend.attendance.AttendanceCorrectionTestFixture.CreditRow;
import in.anytimework.atwbackend.attendance.AttendanceCorrectionTestFixture.DayRow;
import in.anytimework.atwbackend.attendance.AttendanceCorrectionTestFixture.Decision;
import in.anytimework.atwbackend.attendance.api.admin.AdminAttendanceApprovalController;
import in.anytimework.atwbackend.attendance.api.admin.AdminAttendanceApprovalQueueController;
import in.anytimework.atwbackend.attendance.correction.api.admin.AdminAttendanceCorrectionController;
import in.anytimework.atwbackend.attendance.api.admin.dto.ApproveAttendanceRequest;
import in.anytimework.atwbackend.attendance.api.admin.dto.AttendanceApprovalQueueItemResponse;
import in.anytimework.atwbackend.attendance.correction.api.admin.dto.AttendanceCorrectionPreviewResponse;
import in.anytimework.atwbackend.attendance.api.admin.dto.BulkApproveAttendanceRequest;
import in.anytimework.atwbackend.attendance.correction.api.admin.dto.CorrectionRequestResponse.PostedCorrectionCreditResponse;
import in.anytimework.atwbackend.attendance.correction.api.admin.dto.CorrectionRequestResponse.PostedCorrectionResponse;
import in.anytimework.atwbackend.attendance.correction.api.admin.dto.PreviewAttendanceCorrectionRequest;
import in.anytimework.atwbackend.attendance.api.admin.dto.RecordManualAttendanceRequest;
import in.anytimework.atwbackend.attendance.api.admin.dto.RejectAttendanceRequest;
import in.anytimework.atwbackend.attendance.correction.api.admin.dto.SubmitAttendanceCorrectionRequest;
import in.anytimework.atwbackend.attendance.application.AttendanceApprovalService;
import in.anytimework.atwbackend.attendance.application.AttendanceApprovalService.SystemApprovals;
import in.anytimework.atwbackend.attendance.correction.application.AttendanceCorrectionService;
import in.anytimework.atwbackend.attendance.jobs.application.PayrollSweepResult;
import in.anytimework.atwbackend.attendance.jobs.application.PayrollSweepResult.WaitingReason;
import in.anytimework.atwbackend.attendance.jobs.application.SweepOutcome;
import in.anytimework.atwbackend.attendance.domain.ApprovalMode;
import in.anytimework.atwbackend.attendance.domain.ApprovalStatus;
import in.anytimework.atwbackend.attendance.domain.ApprovalSubject;
import in.anytimework.atwbackend.attendance.domain.AttendanceApproval;
import in.anytimework.atwbackend.attendance.domain.AttendanceApprovalRepository;
import in.anytimework.atwbackend.attendance.domain.AttendanceStatus;
import in.anytimework.atwbackend.payroll.application.PayrollMonthCloseService;
import in.anytimework.atwbackend.shared.api.BulkActionFailure;
import in.anytimework.atwbackend.shared.api.BulkActionResult;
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
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import static in.anytimework.atwbackend.attendance.AttendanceCorrectionTestFixture.NOVEMBER;
import static in.anytimework.atwbackend.attendance.AttendanceCorrectionTestFixture.OCTOBER;
import static in.anytimework.atwbackend.attendance.AttendanceCorrectionTestFixture.OCT_3;
import static in.anytimework.atwbackend.attendance.AttendanceCorrectionTestFixture.OCT_31;
import static in.anytimework.atwbackend.attendance.AttendanceCorrectionTestFixture.OCT_4;
import static in.anytimework.atwbackend.attendance.AttendanceCorrectionTestFixture.OCT_5;
import static in.anytimework.atwbackend.attendance.AttendanceCorrectionTestFixture.OCT_6;
import static in.anytimework.atwbackend.attendance.AttendanceCorrectionTestFixture.OCT_7;
import static in.anytimework.atwbackend.attendance.AttendanceCorrectionTestFixture.OCT_8;
import static in.anytimework.atwbackend.attendance.AttendanceCorrectionTestFixture.SHIFT_END;
import static in.anytimework.atwbackend.attendance.AttendanceCorrectionTestFixture.SHIFT_START;
import static in.anytimework.atwbackend.attendance.AttendanceCorrectionTestFixture.instant;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

/**
 * Correction requests of a day already credited to payroll, end to end against the shared local {@code atw_test}
 * database (payroll redesign step 2a-2, plan §18 AS-43 to AS-61; brief §6.1 items 1 to 9 and 11 to 14, with item 16's
 * read-back of the request and what was posted): the maker previews and submits through the correction endpoints, a
 * checker previews and approves or rejects through the approvals queue, and payroll's real correction engine posts the
 * CORRECTION credits. Each day starts from credits the real walk made ({@link AttendanceCorrectionTestFixture#sweep}).
 *
 * <p>The controllers are called directly, signed in as the fixture's super-admins (the maker, the checker and a second
 * checker), so their {@code @PreAuthorize} checks and {@code CurrentAdmin} see a real sign-in; Bean Validation's 400s
 * are covered by {@code AdminAttendanceCorrectionControllerTest}. The refusals are in
 * {@code AttendanceCorrectionRefusalsIntegrationTest} and the races in
 * {@code AttendanceCorrectionConcurrencyIntegrationTest}.</p>
 *
 * <p>The shared database always holds other active super-admins, so the maker never self-approves here unless a test
 * makes them the only approver inside a transaction that is rolled back ({@link
 * AttendanceCorrectionTestFixture#withOnlyTheseAdminsActive}); those tests assert inside it. Exact amounts are asserted
 * on the earning lines inside the pay rate ({@link AttendanceCorrectionTestFixture#insidePayRateOf}), because a credit's
 * gross also counts the Benefits paid on top of the pay rate; a correction's gross is compared with the preview's.</p>
 *
 * <p>Every vacancy runs 09:00-18:00 with an unpaid one-hour lunch and Sunday off; October 2026 begins on a Thursday, so
 * 3 Oct is a Saturday, 4 Oct a Sunday (the week-off) and 5 Oct a Monday.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AttendanceCorrectionIntegrationTest {

    private static final BigDecimal DAILY_RATE = new BigDecimal("800.00");
    private static final BigDecimal MONTHLY_SALARY = new BigDecimal("30000.00");
    private static final LocalTime ELEVEN_AM = LocalTime.of(11, 0);
    private static final LocalTime NOON = LocalTime.of(12, 0);
    private static final LocalTime FIVE_PM = LocalTime.of(17, 0);
    private static final LocalTime HALF_PAST_FIVE = LocalTime.of(17, 30);
    private static final LocalTime SEVEN_PM = LocalTime.of(19, 0);
    private static final LocalTime HALF_PAST_SEVEN = LocalTime.of(19, 30);
    private static final LocalTime EIGHT_PM = LocalTime.of(20, 0);
    /** Well-formed, but never the fingerprint of a real preview. */
    private static final String STALE_FINGERPRINT = "0".repeat(64);
    private static final String LEFT_AT_SIX = "The worker stayed until 18:00; the punch machine was down.";
    private static final String DIDNT_COME = "The worker didn't come; a colleague punched in for them.";

    private static final String ANOTHER_APPROVER = "Another admin with the approve permission will review it.";
    private static final BigDecimal LIMIT = AttendanceCorrectionService.SELF_APPROVAL_LIMIT;
    private static final String AMOUNTS_CHANGED = "The amounts changed since they were reviewed (the month was "
            + "released, or another change reached this day). Review the correction again.";
    private static final String NO_LONGER_WAITING = "This correction is no longer waiting for a decision.";
    private static final String NOT_IN_BULK = "A correction request is approved on its own, after reviewing its "
            + "amounts: open it and approve it.";
    private static final String SETTLED = "This assignment's pay is settled, so attendance can't be entered or "
            + "changed here any more. A day already credited to payroll can still be corrected with a correction "
            + "request.";

    @Autowired
    private ApplicationContext context;
    @Autowired
    private AdminAttendanceCorrectionController corrections;
    @Autowired
    private AdminAttendanceApprovalQueueController queue;
    @Autowired
    private AdminAttendanceApprovalController manualEntries;
    @Autowired
    private AttendanceApprovalService approvalService;
    @Autowired
    private AttendanceApprovalRepository approvalRepository;
    @Autowired
    private PayrollMonthCloseService monthCloses;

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

    // ================================================================ the maker-checker flow (items 1 to 4 and 16)

    /**
     * Brief §6.1 items 1 and 16 (AS-44, AS-56, AS-59 to AS-61): a Daily day credited with a 17:00 check-out is corrected
     * to 18:00. The maker's preview shows the one DAY credit it corrects, paid in October, and that a second admin will
     * review it; the submit leaves the request pending and the day untouched; the checker's preview has the same
     * fingerprint (it covers the amounts, not who asks). An approval with another fingerprint is a 409 that writes
     * nothing; with the reviewed one, payroll posts one CORRECTION credit released at once (800 x 60/540 inside the pay
     * rate), the header records maker, checker, reason, fingerprint and change summary, the day gets the new check-out
     * entered by hand by the maker, and one adjustment row records the change, by the checker.
     */
    @Test
    void aCheckerApprovesTheMakersCorrection_payrollPostsTheReviewedAmounts_andTheDayAndItsAuditMatch() {
        Assignment a = daily(false);
        UUID dayId = fx.present(a, OCT_5, SHIFT_START, FIVE_PM, null);
        fx.sweep(a);
        CreditRow day = fx.original(a, OCT_5, "DAY");
        PreviewAttendanceCorrectionRequest body = worked(OCT_5, SHIFT_START, SHIFT_END, null, LEFT_AT_SIX);

        AttendanceCorrectionPreviewResponse preview = preview(a, OCT_5, body);

        assertThat(preview.assignmentId()).isEqualTo(a.applicationId());
        assertThat(preview.date()).isEqualTo(OCT_5);
        assertThat(preview.prior().status()).isEqualTo(AttendanceStatus.PRESENT);
        assertThat(preview.prior().checkOutAt()).isEqualTo(instant(OCT_5, FIVE_PM));
        assertThat(preview.corrected().status()).isEqualTo(AttendanceStatus.PRESENT);
        assertThat(preview.corrected().checkInAt()).isEqualTo(instant(OCT_5, SHIFT_START));
        assertThat(preview.corrected().checkOutAt()).isEqualTo(instant(OCT_5, SHIFT_END));
        assertThat(preview.corrections()).singleElement().satisfies(c -> {
            assertThat(c.originalCreditId()).isEqualTo(day.id());
            assertThat(c.creditType()).isEqualTo("DAY");
            assertThat(c.payrollMonth()).isEqualTo(OCTOBER);
            assertThat(c.grossChange()).isEqualByComparingTo(preview.grossChange());
        });
        assertThat(preview.grossChange().signum()).isPositive();
        assertThat(preview.paidInMonths()).containsExactly(OCTOBER);
        assertThat(preview.newCreditTypes()).isEmpty();
        assertThat(preview.notCorrected()).isEmpty();
        assertThat(preview.fingerprint()).matches("[0-9a-f]{64}");
        assertThat(preview.selfApproval().willSelfApprove()).isFalse();
        assertThat(preview.selfApproval().waitsBecause()).isEqualTo(ANOTHER_APPROVER);

        AttendanceApprovalQueueItemResponse submitted = submit(a, OCT_5, body, preview.fingerprint());
        UUID requestId = submitted.approval().id();

        assertThat(submitted.approval().subject()).isEqualTo(ApprovalSubject.CORRECTION);
        assertThat(submitted.approval().status()).isEqualTo(ApprovalStatus.PENDING);
        assertThat(submitted.approval().attendanceId()).isEqualTo(dayId);
        assertThat(submitted.approval().requestedBy().id()).isEqualTo(fx.makerId());
        assertThat(submitted.approval().decidedBy()).isNull();
        assertThat(submitted.correction().reason()).isEqualTo(LEFT_AT_SIX);
        assertThat(submitted.correction().prior().status()).isEqualTo(AttendanceStatus.PRESENT);
        assertThat(submitted.correction().prior().checkOutAt()).isEqualTo(instant(OCT_5, FIVE_PM));
        assertThat(submitted.correction().corrected().checkOutAt()).isEqualTo(instant(OCT_5, SHIFT_END));
        assertThat(submitted.correction().corrected().absent()).isFalse();
        assertThat(submitted.correction().previewFingerprint()).isEqualTo(preview.fingerprint());
        assertThat(submitted.correction().previewGrossChange()).isEqualByComparingTo(preview.grossChange());
        assertThat(submitted.correction().previewNetChange()).isEqualByComparingTo(preview.netChange());
        assertThat(submitted.correction().posted()).as("nothing is posted while it waits").isNull();
        assertThat(fx.header(requestId)).isEmpty();
        assertThat(fx.corrections(a)).isEmpty();
        assertThat(fx.day(dayId).checkOutAt()).as("the day changes only when the correction is approved")
                .isEqualTo(instant(OCT_5, FIVE_PM));

        AttendanceCorrectionPreviewResponse checkerView = checkerPreview(requestId);

        assertThat(checkerView.fingerprint()).as("the same amounts, so the same fingerprint, whoever previews")
                .isEqualTo(preview.fingerprint());
        assertThat(checkerView.grossChange()).isEqualByComparingTo(preview.grossChange());
        assertThat(checkerView.selfApproval().willSelfApprove()).isFalse();
        assertThat(checkerView.selfApproval().waitsBecause()).as("the checker approves it").isNull();

        assertThatThrownBy(() -> approve(requestId, STALE_FINGERPRINT))
                .isInstanceOf(ConflictException.class)
                .hasMessage(AMOUNTS_CHANGED);
        assertThat(fx.decision(requestId).status()).as("a refused approval writes nothing").isEqualTo("PENDING");
        assertThat(fx.header(requestId)).isEmpty();
        assertThat(fx.corrections(a)).isEmpty();
        assertThat(fx.day(dayId).checkOutAt()).isEqualTo(instant(OCT_5, FIVE_PM));
        assertThat(fx.adjustments(dayId)).isEmpty();

        AttendanceApprovalQueueItemResponse approved = approve(requestId, checkerView.fingerprint());

        assertThat(approved.approval().status()).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(approved.approval().decidedBy().id()).isEqualTo(fx.checkerId());
        assertThat(approved.checkOutAt()).isEqualTo(instant(OCT_5, SHIFT_END));
        PostedCorrectionResponse posted = approved.correction().posted();
        assertThat(posted).isNotNull();
        assertThat(posted.attendanceApprovalId()).isEqualTo(requestId);
        assertThat(posted.selfApproved()).isFalse();
        assertThat(posted.changeSummary()).isEqualTo("Check-out 17:00 → 18:00");
        assertThat(posted.grossChange()).isEqualByComparingTo(preview.grossChange());
        assertThat(posted.credits()).singleElement().satisfies(c -> {
            assertThat(c.correctsCreditId()).isEqualTo(day.id());
            assertThat(c.correctedCreditType()).isEqualTo("DAY");
            assertThat(c.payrollMonth()).isEqualTo(OCTOBER);
            assertThat(c.status()).as("a Daily correction is released at once").isEqualTo("RELEASED");
            assertThat(c.releaseKind()).isEqualTo("AT_ONCE");
            assertThat(c.grossChange()).isEqualByComparingTo(preview.grossChange());
            assertThat(c.toRecover()).as("it pays more, so nothing is to recover").isFalse();
        });

        CreditRow correction = single(fx.corrections(a));
        assertThat(correction.id()).isEqualTo(posted.credits().getFirst().creditId());
        assertThat(correction.correctsCreditId()).isEqualTo(day.id());
        assertThat(correction.payrollCorrectionId()).isEqualTo(posted.payrollCorrectionId());
        assertThat(correction.payrollMonth()).isEqualTo(OCTOBER.atDay(1));
        assertThat(correction.gross()).isEqualByComparingTo(preview.grossChange());
        assertThat(money(fx.insidePayRateOf(correction.id())))
                .as("800 x 60/540: the hour from 17:00 to 18:00 is now inside the shift")
                .isEqualByComparingTo("88.89");

        CorrectionHeader header = fx.header(requestId).orElseThrow();
        assertThat(header.id()).isEqualTo(posted.payrollCorrectionId());
        assertThat(header.creditDate()).isEqualTo(OCT_5);
        assertThat(header.reason()).isEqualTo(LEFT_AT_SIX);
        assertThat(header.requestedBy()).isEqualTo(fx.makerId());
        assertThat(header.approvedBy()).isEqualTo(fx.checkerId());
        assertThat(header.selfApproved()).isFalse();
        assertThat(header.fingerprint()).isEqualTo(preview.fingerprint());
        assertThat(header.changeSummary()).isEqualTo("Check-out 17:00 → 18:00");

        DayRow row = fx.day(dayId);
        assertThat(row.status()).isEqualTo("PRESENT");
        assertThat(row.checkInAt()).isEqualTo(instant(OCT_5, SHIFT_START));
        assertThat(row.checkOutAt()).isEqualTo(instant(OCT_5, SHIFT_END));
        assertThat(row.entryMethod()).as("a changed time is entered by hand (AS-60)").isEqualTo("MANUAL");
        assertThat(row.recordedByAdminId()).as("by the maker").isEqualTo(fx.makerId());
        assertThat(fx.adjustments(dayId)).containsExactly(new Adjustment("check_out_at", "2026-10-05T11:30:00Z",
                "2026-10-05T12:30:00Z", fx.checkerId(), LEFT_AT_SIX));
        assertThat(fx.decision(requestId).status()).isEqualTo("APPROVED");
        assertThat(fx.decision(requestId).decidedBy()).isEqualTo(fx.checkerId());
    }

    /**
     * Brief §6.1 item 2 (AS-8, AS-56): October is released after the checker previewed the correction, so the change
     * would now be paid in November. Approving with the fingerprint reviewed before is a 409 that writes nothing; a
     * fresh preview has another fingerprint and November as the month, and approving with it posts there.
     */
    @Test
    void theMonthReleasedAfterTheCheckersPreview_refusesTheApprovalWith409_andAFreshPreviewPaysItInTheNextMonth() {
        Assignment a = daily(false);
        UUID dayId = fx.present(a, OCT_5, SHIFT_START, FIVE_PM, null);
        fx.sweep(a);
        PreviewAttendanceCorrectionRequest body = worked(OCT_5, SHIFT_START, SHIFT_END, null, LEFT_AT_SIX);
        UUID requestId = submit(a, OCT_5, body, preview(a, OCT_5, body).fingerprint()).approval().id();
        AttendanceCorrectionPreviewResponse reviewed = checkerPreview(requestId);
        assertThat(reviewed.paidInMonths()).containsExactly(OCTOBER);

        monthCloses.closeEarnings(a.companyId(), OCTOBER, fx.makerId());

        assertThatThrownBy(() -> approve(requestId, reviewed.fingerprint()))
                .isInstanceOf(ConflictException.class)
                .hasMessage(AMOUNTS_CHANGED);
        assertThat(fx.decision(requestId).status()).isEqualTo("PENDING");
        assertThat(fx.header(requestId)).isEmpty();
        assertThat(fx.corrections(a)).isEmpty();
        assertThat(fx.day(dayId).checkOutAt()).isEqualTo(instant(OCT_5, FIVE_PM));
        assertThat(fx.adjustments(dayId)).isEmpty();

        AttendanceCorrectionPreviewResponse fresh = checkerPreview(requestId);
        assertThat(fresh.fingerprint()).isNotEqualTo(reviewed.fingerprint());
        assertThat(fresh.paidInMonths()).containsExactly(NOVEMBER);
        assertThat(fresh.corrections()).singleElement()
                .satisfies(c -> assertThat(c.payrollMonth()).isEqualTo(NOVEMBER));

        AttendanceApprovalQueueItemResponse approved = approve(requestId, fresh.fingerprint());

        assertThat(approved.approval().status()).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(approved.correction().posted().credits()).singleElement()
                .satisfies(c -> assertThat(c.payrollMonth()).isEqualTo(NOVEMBER));
        assertThat(single(fx.corrections(a)).payrollMonth()).isEqualTo(NOVEMBER.atDay(1));
        assertThat(fx.header(requestId)).hasValueSatisfying(h -> assertThat(h.fingerprint())
                .isEqualTo(fresh.fingerprint()));
    }

    /**
     * Brief §6.1 item 3 (AS-58): approving a correction that is already approved - a retry by the same checker, or
     * another checker who had it open - answers with the first posting and writes nothing more.
     */
    @Test
    void approvingAnApprovedCorrectionAgain_answersWithWhatWasPosted_andPostsNothingMore() {
        Assignment a = daily(false);
        UUID dayId = fx.present(a, OCT_5, SHIFT_START, FIVE_PM, null);
        fx.sweep(a);
        PreviewAttendanceCorrectionRequest body = worked(OCT_5, SHIFT_START, SHIFT_END, null, LEFT_AT_SIX);
        UUID requestId = submit(a, OCT_5, body, preview(a, OCT_5, body).fingerprint()).approval().id();
        String fingerprint = checkerPreview(requestId).fingerprint();
        AttendanceApprovalQueueItemResponse first = approve(requestId, fingerprint);

        AttendanceApprovalQueueItemResponse retried = approve(requestId, fingerprint);
        AttendanceApprovalQueueItemResponse byAnother = fx.actingAs(fx.secondCheckerId(), () -> queue.approve(requestId,
                new ApproveAttendanceRequest(null, null, null, fingerprint)).data());

        UUID payrollCorrectionId = first.correction().posted().payrollCorrectionId();
        for (AttendanceApprovalQueueItemResponse again : List.of(retried, byAnother)) {
            assertThat(again.approval().status()).isEqualTo(ApprovalStatus.APPROVED);
            assertThat(again.approval().decidedBy().id()).as("still the first checker's decision")
                    .isEqualTo(fx.checkerId());
            assertThat(again.correction().posted().payrollCorrectionId()).isEqualTo(payrollCorrectionId);
            assertThat(again.correction().posted().credits()).extracting(PostedCorrectionCreditResponse::creditId)
                    .containsExactlyElementsOf(first.correction().posted().credits().stream()
                            .map(PostedCorrectionCreditResponse::creditId).toList());
        }
        assertThat(fx.headerCount(a)).isEqualTo(1);
        assertThat(fx.corrections(a)).hasSize(1);
        assertThat(fx.adjustments(dayId)).hasSize(1);
    }

    /**
     * Brief §6.1 item 4 (AS-13): a rejected correction changes nothing - the day keeps its credited facts and pay, the
     * request keeps the reason - and it can no longer be approved or previewed for approval.
     */
    @Test
    void aRejectedCorrection_changesNothing_andCanNoLongerBeApprovedOrPreviewed() {
        Assignment a = daily(false);
        UUID dayId = fx.present(a, OCT_5, SHIFT_START, FIVE_PM, null);
        fx.sweep(a);
        PreviewAttendanceCorrectionRequest body = worked(OCT_5, SHIFT_START, SHIFT_END, null, LEFT_AT_SIX);
        UUID requestId = submit(a, OCT_5, body, preview(a, OCT_5, body).fingerprint()).approval().id();
        String fingerprint = checkerPreview(requestId).fingerprint();

        AttendanceApprovalQueueItemResponse rejected = fx.actingAs(fx.checkerId(), () -> queue.reject(requestId,
                new RejectAttendanceRequest("  The punch log shows 17:00.  ")).data());

        assertThat(rejected.approval().status()).isEqualTo(ApprovalStatus.REJECTED);
        assertThat(rejected.approval().rejectReason()).isEqualTo("The punch log shows 17:00.");
        assertThat(rejected.approval().decidedBy().id()).isEqualTo(fx.checkerId());
        assertThat(fx.day(dayId).checkOutAt()).isEqualTo(instant(OCT_5, FIVE_PM));
        assertThat(fx.header(requestId)).isEmpty();
        assertThat(fx.corrections(a)).isEmpty();
        assertThat(fx.adjustments(dayId)).isEmpty();
        assertThatThrownBy(() -> approve(requestId, fingerprint))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("This request is no longer waiting for a decision (it is REJECTED).");
        assertThatThrownBy(() -> checkerPreview(requestId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage(NO_LONGER_WAITING);
    }

    /**
     * AS-44: a second correction of a day replaces the one still pending, which is cancelled (and stays on record), so
     * only the newest can be approved.
     */
    @Test
    void aSecondCorrectionOfTheDay_replacesThePendingOne_whichCanNoLongerBeApproved() {
        Assignment a = daily(false);
        UUID dayId = fx.present(a, OCT_5, SHIFT_START, FIVE_PM, null);
        fx.sweep(a);
        PreviewAttendanceCorrectionRequest first = worked(OCT_5, SHIFT_START, SHIFT_END, null, LEFT_AT_SIX);
        String firstFingerprint = preview(a, OCT_5, first).fingerprint();
        UUID firstId = submit(a, OCT_5, first, firstFingerprint).approval().id();
        PreviewAttendanceCorrectionRequest second = worked(OCT_5, SHIFT_START, HALF_PAST_FIVE, null,
                "The worker left at 17:30, not 18:00.");

        UUID secondId = submit(a, OCT_5, second, preview(a, OCT_5, second).fingerprint()).approval().id();

        Decision replaced = fx.decision(firstId);
        assertThat(replaced.status()).isEqualTo("CANCELLED");
        assertThat(replaced.current()).isFalse();
        assertThat(fx.decision(secondId).status()).isEqualTo("PENDING");
        assertThat(fx.currentDecisions(dayId)).extracting(Decision::id).containsExactly(secondId);
        assertThatThrownBy(() -> approve(firstId, firstFingerprint))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("This request is no longer waiting for a decision (it is CANCELLED).");
        assertThatThrownBy(() -> checkerPreview(firstId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage(NO_LONGER_WAITING);
        assertThat(fx.day(dayId).checkOutAt()).isEqualTo(instant(OCT_5, FIVE_PM));
    }

    // ====================================================================================== self-approval (item 5)

    /**
     * Brief §6.1 item 5 (AS-55): with no other admin holding the approve permission, a correction whose gross change is
     * at most ₹5,000 and that makes nothing new payable is approved at the submit, by the maker, and payroll posts it
     * at once, marked self-approved. Asserted inside the rolled-back transaction that makes the maker the only
     * approver.
     */
    @Test
    void withNoOtherApprover_aSmallCorrectionSelfApprovesAtTheSubmit_andPostsAtOnce() {
        Assignment a = daily(false);
        UUID dayId = fx.present(a, OCT_5, SHIFT_START, FIVE_PM, null);
        fx.sweep(a);
        PreviewAttendanceCorrectionRequest body = worked(OCT_5, SHIFT_START, SHIFT_END, null, LEFT_AT_SIX);

        fx.withOnlyTheseAdminsActive(List.of(fx.makerId()), () -> {
            AttendanceCorrectionPreviewResponse preview = preview(a, OCT_5, body);
            assertThat(preview.selfApproval().willSelfApprove()).isTrue();
            assertThat(preview.selfApproval().waitsBecause()).isNull();

            AttendanceApprovalQueueItemResponse item = submit(a, OCT_5, body, preview.fingerprint());

            assertThat(item.approval().status()).isEqualTo(ApprovalStatus.SELF_APPROVED);
            assertThat(item.approval().requestedBy().id()).isEqualTo(fx.makerId());
            assertThat(item.approval().decidedBy().id()).isEqualTo(fx.makerId());
            assertThat(item.checkOutAt()).isEqualTo(instant(OCT_5, SHIFT_END));
            PostedCorrectionResponse posted = item.correction().posted();
            assertThat(posted).isNotNull();
            assertThat(posted.selfApproved()).isTrue();
            assertThat(posted.changeSummary()).isEqualTo("Check-out 17:00 → 18:00");
            assertThat(posted.credits()).singleElement().satisfies(c -> {
                assertThat(c.correctedCreditType()).isEqualTo("DAY");
                assertThat(c.grossChange()).isEqualByComparingTo(preview.grossChange());
            });
            return null;
        });

        assertThat(fx.day(dayId).checkOutAt()).as("the rolled-back transaction leaves the day as it was")
                .isEqualTo(instant(OCT_5, FIVE_PM));
        assertThat(fx.headerCount(a)).isZero();
    }

    /**
     * Brief §6.1 item 5 (AS-55): with no other approver, a correction whose gross change is above ₹5,000 (a ₹5,900 day
     * taken back) is not self-approved: the preview says why, with the amount as payroll prints it, and the submitted
     * request waits.
     */
    @Test
    void withNoOtherApprover_aCorrectionAbove5000_waitsForAnotherApprover_andThePreviewSaysWhy() {
        Assignment a = fx.assign(fx.newCompany(), VacancyType.DAILY, new BigDecimal("5900.00"), OCT_5, OCT_31, false);
        fx.present(a, OCT_5, SHIFT_START, SHIFT_END, null);
        fx.sweep(a);
        PreviewAttendanceCorrectionRequest body = absentDay(DIDNT_COME);

        fx.withOnlyTheseAdminsActive(List.of(fx.makerId()), () -> {
            AttendanceCorrectionPreviewResponse preview = preview(a, OCT_5, body);
            BigDecimal gross = preview.grossChange();
            assertThat(gross.signum()).isNegative();
            assertThat(gross.abs()).isGreaterThan(new BigDecimal("5000"))
                    .as("below a lakh, where Indian and Western grouping are the same")
                    .isLessThan(new BigDecimal("100000"));
            assertThat(preview.selfApproval().willSelfApprove()).isFalse();
            assertThat(preview.selfApproval().waitsBecause()).isEqualTo("The change in gross pay is −₹"
                    + String.format(Locale.ENGLISH, "%,.2f", gross.abs().setScale(2, RoundingMode.HALF_UP))
                    + ", above ₹5,000, so another admin with the approve permission must approve it, and there is "
                    + "none yet: add one.");

            AttendanceApprovalQueueItemResponse item = submit(a, OCT_5, body, preview.fingerprint());

            assertThat(item.approval().status()).isEqualTo(ApprovalStatus.PENDING);
            assertThat(item.correction().posted()).isNull();
            return null;
        });
    }

    /**
     * AS-55 (the 2a-2 review): the limit counts the day's earlier self-approved corrections, so a change can't be split
     * into several self-approved ones. On a ₹5,900 day (paid over its 9 hours), a first cut (check-out 18:00 → noon,
     * about −₹3,933) self-approves; a further cut (noon → 10:00, about −₹1,311), under ₹5,000 on its own, would take
     * the day's self-approved change to about −₹5,244, above ₹5,000, so it would wait (the
     * preview says why, with the three amounts); undoing the first cut (back to 18:00) brings the day's total to zero,
     * so the maker can still self-approve taking back their own mistake.
     */
    @Test
    void withNoOtherApprover_theLimitCountsTheDaysEarlierSelfApprovedCorrections_withTheirSigns() {
        Assignment a = fx.assign(fx.newCompany(), VacancyType.DAILY, new BigDecimal("5900.00"), OCT_5, OCT_31, false);
        fx.present(a, OCT_5, SHIFT_START, SHIFT_END, null);
        fx.sweep(a);
        PreviewAttendanceCorrectionRequest firstCut = worked(OCT_5, SHIFT_START, NOON, null, LEFT_AT_SIX);
        PreviewAttendanceCorrectionRequest furtherCut = worked(OCT_5, SHIFT_START, LocalTime.of(10, 0), null,
                LEFT_AT_SIX);
        PreviewAttendanceCorrectionRequest undone = worked(OCT_5, SHIFT_START, SHIFT_END, null, LEFT_AT_SIX);

        fx.withOnlyTheseAdminsActive(List.of(fx.makerId()), () -> {
            AttendanceCorrectionPreviewResponse first = preview(a, OCT_5, firstCut);
            assertThat(first.grossChange().abs()).as("within the limit alone").isLessThanOrEqualTo(LIMIT);
            assertThat(first.selfApproval().willSelfApprove()).isTrue();
            assertThat(submit(a, OCT_5, firstCut, first.fingerprint()).approval().status())
                    .isEqualTo(ApprovalStatus.SELF_APPROVED);

            AttendanceCorrectionPreviewResponse further = preview(a, OCT_5, furtherCut);
            BigDecimal total = first.grossChange().add(further.grossChange());
            assertThat(further.grossChange().abs()).as("within the limit alone").isLessThanOrEqualTo(LIMIT);
            assertThat(total.abs()).as("but not with the first cut").isGreaterThan(LIMIT)
                    .as("below a lakh, where Indian and Western grouping are the same")
                    .isLessThan(new BigDecimal("100000"));
            assertThat(further.selfApproval().willSelfApprove()).isFalse();
            assertThat(further.selfApproval().waitsBecause()).isEqualTo("The change in gross pay is "
                    + rupees(further.grossChange()) + ", and with the " + rupees(first.grossChange())
                    + " already self-approved on this day the day's self-approved change comes to " + rupees(total)
                    + ", above ₹5,000, so another admin with the approve permission must approve it, and there is "
                    + "none yet: add one.");

            AttendanceCorrectionPreviewResponse back = preview(a, OCT_5, undone);
            assertThat(back.grossChange()).as("it undoes the first cut").isEqualByComparingTo(
                    first.grossChange().negate());
            assertThat(back.selfApproval().willSelfApprove()).isTrue();
            assertThat(submit(a, OCT_5, undone, back.fingerprint()).approval().status())
                    .isEqualTo(ApprovalStatus.SELF_APPROVED);
            return null;
        });
    }

    /**
     * Brief §6.1 item 5 (AS-55, AS-33): with no other approver, a correction that makes new pay payable (overtime the
     * day has no credit of) is not self-approved, whatever its amount: that pay is worked out only after approval.
     */
    @Test
    void withNoOtherApprover_aCorrectionMakingNewPayPayable_waitsForAnotherApprover_andThePreviewNamesIt() {
        Assignment a = daily(true);
        fx.present(a, OCT_5, SHIFT_START, SHIFT_END, null);
        fx.sweep(a);
        PreviewAttendanceCorrectionRequest body = worked(OCT_5, SHIFT_START, EIGHT_PM, 90,
                "The worker stayed for the stock count.");

        fx.withOnlyTheseAdminsActive(List.of(fx.makerId()), () -> {
            AttendanceCorrectionPreviewResponse preview = preview(a, OCT_5, body);
            assertThat(preview.newCreditTypes()).containsExactly("OVERTIME");
            assertThat(preview.corrections()).as("the day's own credit doesn't change").isEmpty();
            assertThat(preview.selfApproval().willSelfApprove()).isFalse();
            assertThat(preview.selfApproval().waitsBecause()).isEqualTo("The correction makes new pay payable "
                    + "(overtime), which is worked out only after approval, so another admin with the approve "
                    + "permission must approve it, and there is none yet: add one.");

            AttendanceApprovalQueueItemResponse item = submit(a, OCT_5, body, preview.fingerprint());

            assertThat(item.approval().status()).isEqualTo(ApprovalStatus.PENDING);
            assertThat(item.correction().posted()).isNull();
            return null;
        });
    }

    /**
     * Brief §6.1 item 5 (AS-50, AS-55): in Manual overtime mode, a day paid 120 approved overtime minutes is corrected
     * to 60 with no other approver. The submit self-approves it, and the write-back replaces the day's OVERTIME
     * decision with one SELF_APPROVED by the maker for 60 of the 120 recorded minutes; payroll posts the OVERTIME
     * correction marked self-approved.
     */
    @Test
    void withNoOtherApprover_aManualOvertimeCorrectionForFewerMinutes_writesItsOvertimeSelfApprovedByTheMaker() {
        Assignment a = daily(true);
        UUID dayId = fx.present(a, OCT_5, SHIFT_START, EIGHT_PM, 120);
        fx.approvedOvertime(dayId, 120, 120);
        fx.sweep(a);
        CreditRow overtime = fx.original(a, OCT_5, "OVERTIME");
        assertThat(overtime.overtimeMinutes()).isEqualTo(120);
        PreviewAttendanceCorrectionRequest body = worked(OCT_5, SHIFT_START, EIGHT_PM, 60,
                "Only one hour of overtime was authorised.");

        fx.withOnlyTheseAdminsActive(List.of(fx.makerId()), () -> {
            AttendanceCorrectionPreviewResponse preview = preview(a, OCT_5, body);
            assertThat(preview.selfApproval().willSelfApprove()).isTrue();
            assertThat(preview.prior().overtimeMinutes()).isEqualTo(120);
            assertThat(preview.corrected().overtimeMinutes()).isEqualTo(60);
            assertThat(preview.corrections()).singleElement().satisfies(c -> {
                assertThat(c.originalCreditId()).isEqualTo(overtime.id());
                assertThat(c.grossChange().signum()).isNegative();
            });

            AttendanceApprovalQueueItemResponse item = submit(a, OCT_5, body, preview.fingerprint());

            assertThat(item.approval().status()).isEqualTo(ApprovalStatus.SELF_APPROVED);
            assertThat(item.approval().decidedBy().id()).isEqualTo(fx.makerId());
            PostedCorrectionResponse posted = item.correction().posted();
            assertThat(posted.selfApproved()).isTrue();
            assertThat(posted.changeSummary()).isEqualTo("Overtime 120 → 60 min");
            assertThat(posted.credits()).singleElement().satisfies(c -> {
                assertThat(c.correctsCreditId()).isEqualTo(overtime.id());
                assertThat(c.correctedCreditType()).isEqualTo("OVERTIME");
            });
            // A JPA query flushes the write-back first, in this same transaction.
            AttendanceApproval decided = approvalRepository
                    .findByAttendanceIdAndSubjectAndSupersededAtIsNull(dayId, ApprovalSubject.OVERTIME).orElseThrow();
            assertThat(decided.getStatus()).isEqualTo(ApprovalStatus.SELF_APPROVED);
            assertThat(decided.getRequestedMinutes()).as("the minutes the times record").isEqualTo(120);
            assertThat(decided.getApprovedMinutes()).as("the minutes the correction sent").isEqualTo(60);
            assertThat(decided.getRequestedByAdminId()).isEqualTo(fx.makerId());
            assertThat(decided.getDecidedByAdminId()).isEqualTo(fx.makerId());
            return null;
        });

        assertThat(fx.currentDecision(dayId, "OVERTIME").approvedMinutes()).as("rolled back").isEqualTo(120);
    }

    // ===================================================================================== overtime modes (item 6)

    /**
     * Brief §6.1 item 6 (AS-50), Auto overtime mode: a later check-out corrects the day's OVERTIME credit by the minutes
     * the corrected times record; the row keeps those minutes, and the DAY credit is left as it is.
     */
    @Test
    void autoOvertime_aLaterCheckOutCorrectsTheOvertimeCredit_byTheMinutesTheTimesRecord() {
        Assignment a = fx.assign(fx.newCompany(ApprovalMode.AUTO, ApprovalMode.AUTO), VacancyType.DAILY, DAILY_RATE,
                OCT_5, OCT_31, true);
        UUID dayId = fx.present(a, OCT_5, SHIFT_START, SEVEN_PM, 60);
        fx.sweep(a);
        CreditRow overtime = fx.original(a, OCT_5, "OVERTIME");
        assertThat(overtime.overtimeMinutes()).isEqualTo(60);
        String reason = "The worker stayed until 20:00 to finish the order.";
        PreviewAttendanceCorrectionRequest body = worked(OCT_5, SHIFT_START, EIGHT_PM, null, reason);

        AttendanceCorrectionPreviewResponse preview = preview(a, OCT_5, body);

        assertThat(preview.prior().overtimeMinutes()).isEqualTo(60);
        assertThat(preview.corrected().overtimeMinutes()).isEqualTo(120);
        assertThat(preview.corrections()).singleElement().satisfies(c -> {
            assertThat(c.originalCreditId()).isEqualTo(overtime.id());
            assertThat(c.creditType()).isEqualTo("OVERTIME");
        });

        UUID requestId = submit(a, OCT_5, body, preview.fingerprint()).approval().id();
        AttendanceApprovalQueueItemResponse approved = approve(requestId, checkerPreview(requestId).fingerprint());

        PostedCorrectionResponse posted = approved.correction().posted();
        assertThat(posted.changeSummary()).isEqualTo("Check-out 19:00 → 20:00; overtime 60 → 120 min");
        assertThat(posted.credits()).singleElement().satisfies(c -> {
            assertThat(c.correctsCreditId()).isEqualTo(overtime.id());
            assertThat(c.correctedCreditType()).isEqualTo("OVERTIME");
        });
        DayRow row = fx.day(dayId);
        assertThat(row.checkOutAt()).isEqualTo(instant(OCT_5, EIGHT_PM));
        assertThat(row.overtimeMinutes()).isEqualTo(120);
        assertThat(fx.currentDecisions(dayId)).as("Auto mode decides no overtime").extracting(Decision::subject)
                .containsExactly("CORRECTION");
        assertThat(fx.adjustments(dayId)).containsExactly(
                new Adjustment("check_out_at", "2026-10-05T13:30:00Z", "2026-10-05T14:30:00Z", fx.checkerId(), reason),
                new Adjustment("overtime_minutes", "60", "120", fx.checkerId(), reason));
    }

    /**
     * Brief §6.1 item 6 (AS-33, AS-54), Auto overtime mode: a correction that first earns the day overtime corrects no
     * credit (the preview names OVERTIME as new pay); once approved, normal crediting pays the new OVERTIME credit,
     * for the 90 minutes the times record, as an original credit of its own.
     */
    @Test
    void autoOvertime_aCorrectionThatFirstEarnsOvertime_leavesItToNormalCreditingAfterTheApproval() {
        Assignment a = fx.assign(fx.newCompany(ApprovalMode.AUTO, ApprovalMode.AUTO), VacancyType.DAILY, DAILY_RATE,
                OCT_5, OCT_31, true);
        fx.present(a, OCT_5, SHIFT_START, SHIFT_END, null);
        fx.sweep(a);
        PreviewAttendanceCorrectionRequest body = worked(OCT_5, SHIFT_START, HALF_PAST_SEVEN, null,
                "The worker stayed until 19:30 for the delivery.");

        AttendanceCorrectionPreviewResponse preview = preview(a, OCT_5, body);

        assertThat(preview.newCreditTypes()).containsExactly("OVERTIME");
        assertThat(preview.corrections()).isEmpty();
        assertThat(preview.grossChange()).isEqualByComparingTo("0");

        UUID requestId = submit(a, OCT_5, body, preview.fingerprint()).approval().id();
        AttendanceApprovalQueueItemResponse approved = approve(requestId, checkerPreview(requestId).fingerprint());

        assertThat(approved.correction().posted().credits()).isEmpty();
        assertThat(approved.correction().posted().changeSummary())
                .isEqualTo("Check-out 18:00 → 19:30; overtime 0 → 90 min");
        fx.awaitPublicationsAttempted(a);
        CreditRow overtime = fx.original(a, OCT_5, "OVERTIME");
        assertThat(overtime.overtimeMinutes()).isEqualTo(90);
        assertThat(overtime.correctsCreditId()).isNull();
        assertThat(overtime.payrollCorrectionId()).isNull();
        assertThat(fx.corrections(a)).isEmpty();
    }

    /**
     * Brief §6.1 item 6 (AS-50), Manual overtime mode: the correction sends the overtime minutes to pay. The approval
     * writes a decided OVERTIME row for the 120 minutes the corrected times record, approved for the 90 sent, made by
     * the maker and approved by the checker; normal crediting then pays 90 minutes.
     */
    @Test
    void manualOvertime_theCorrectionsMinutesAreDecidedByTheChecker_andNormalCreditingPaysExactlyThem() {
        Assignment a = daily(true);
        UUID dayId = fx.present(a, OCT_5, SHIFT_START, SHIFT_END, null);
        fx.sweep(a);
        PreviewAttendanceCorrectionRequest body = worked(OCT_5, SHIFT_START, EIGHT_PM, 90,
                "The worker stayed for the stock count; 90 minutes were authorised.");

        AttendanceCorrectionPreviewResponse preview = preview(a, OCT_5, body);

        assertThat(preview.newCreditTypes()).containsExactly("OVERTIME");
        assertThat(preview.prior().overtimeMinutes()).isEqualTo(0);
        assertThat(preview.corrected().overtimeMinutes()).isEqualTo(90);

        UUID requestId = submit(a, OCT_5, body, preview.fingerprint()).approval().id();
        AttendanceApprovalQueueItemResponse approved = approve(requestId, checkerPreview(requestId).fingerprint());

        assertThat(approved.correction().posted().changeSummary())
                .isEqualTo("Check-out 18:00 → 20:00; overtime 0 → 90 min");
        Decision overtime = fx.currentDecision(dayId, "OVERTIME");
        assertThat(overtime.status()).isEqualTo("APPROVED");
        assertThat(overtime.requestedMinutes()).isEqualTo(120);
        assertThat(overtime.approvedMinutes()).isEqualTo(90);
        assertThat(overtime.requestedBy()).isEqualTo(fx.makerId());
        assertThat(overtime.decidedBy()).isEqualTo(fx.checkerId());
        assertThat(fx.day(dayId).overtimeMinutes()).as("the row keeps the minutes the times record").isEqualTo(120);
        fx.awaitPublicationsAttempted(a);
        assertThat(fx.original(a, OCT_5, "OVERTIME").overtimeMinutes())
                .as("paidOvertimeMinutes == the minutes sent (AS-50)").isEqualTo(90);
    }

    // ======================================================================================= Piece Rate (item 7)

    /**
     * Brief §6.1 item 7 (AS-45, AS-59): a Piece Rate day's units corrected from 40 to 44 replace the day's UNITS
     * decision with one for 44, made by the maker and approved by the checker, and the DAY correction pays the 4 units
     * more at the piece rate (4 x 25 inside the pay rate).
     */
    @Test
    void pieceRateUnitsCorrected_replaceTheDaysUnitsDecision_andPayTheExtraUnitsAtThePieceRate() {
        Assignment a = fx.assign(fx.newCompany(), VacancyType.PIECE_RATE, new BigDecimal("25.00"), OCT_5, OCT_31,
                false);
        UUID dayId = fx.presentWithApprovedUnits(a, OCT_5, new BigDecimal("40"));
        fx.sweep(a);
        CreditRow day = fx.original(a, OCT_5, "DAY");
        String reason = "Four more pieces were found in the second bin.";
        PreviewAttendanceCorrectionRequest body = new PreviewAttendanceCorrectionRequest(instant(OCT_5, SHIFT_START),
                instant(OCT_5, SHIFT_END), new BigDecimal("44"), null, false, reason);

        AttendanceCorrectionPreviewResponse preview = preview(a, OCT_5, body);

        assertThat(preview.prior().units()).isEqualByComparingTo("40");
        assertThat(preview.corrected().units()).isEqualByComparingTo("44");
        assertThat(preview.corrections()).singleElement()
                .satisfies(c -> assertThat(c.originalCreditId()).isEqualTo(day.id()));

        UUID requestId = submit(a, OCT_5, body, preview.fingerprint()).approval().id();
        AttendanceApprovalQueueItemResponse approved = approve(requestId, checkerPreview(requestId).fingerprint());

        assertThat(approved.correction().posted().changeSummary()).isEqualTo("Units 40 → 44");
        CreditRow correction = single(fx.corrections(a));
        assertThat(correction.correctsCreditId()).isEqualTo(day.id());
        assertThat(money(fx.insidePayRateOf(correction.id()))).as("4 more units at 25").isEqualByComparingTo("100.00");
        Decision units = fx.currentDecision(dayId, "UNITS");
        assertThat(units.status()).isEqualTo("APPROVED");
        assertThat(units.requestedUnits()).isEqualByComparingTo("44");
        assertThat(units.approvedUnits()).isEqualByComparingTo("44");
        assertThat(units.requestedBy()).isEqualTo(fx.makerId());
        assertThat(units.decidedBy()).isEqualTo(fx.checkerId());
        assertThat(fx.day(dayId).unitsCompleted()).isEqualByComparingTo("44");
        assertThat(fx.adjustments(dayId))
                .containsExactly(new Adjustment("units_completed", "40", "44", fx.checkerId(), reason));
    }

    // ================================================================================== a day not worked (item 8)

    /**
     * Brief §6.1 item 8 (AS-52): a worked day corrected to absent becomes an unexcused absence with no times; the DAY
     * credit is taken back in full, and one absence doesn't end the assignment.
     */
    @Test
    void aWorkedDayCorrectedToAbsent_becomesAnUnexcusedAbsence_andItsDayCreditIsTakenBackInFull() {
        Assignment a = daily(false);
        UUID dayId = fx.present(a, OCT_5, SHIFT_START, SHIFT_END, null);
        fx.sweep(a);
        CreditRow day = fx.original(a, OCT_5, "DAY");
        PreviewAttendanceCorrectionRequest body = absentDay(DIDNT_COME);

        AttendanceCorrectionPreviewResponse preview = preview(a, OCT_5, body);

        assertThat(preview.corrected().status()).isEqualTo(AttendanceStatus.ABSENT_UNEXCUSED);
        assertThat(preview.corrected().absent()).isTrue();
        assertThat(preview.corrected().checkInAt()).isNull();

        UUID requestId = submit(a, OCT_5, body, preview.fingerprint()).approval().id();
        AttendanceApprovalQueueItemResponse approved = approve(requestId, checkerPreview(requestId).fingerprint());

        assertThat(approved.attendanceStatus()).isEqualTo(AttendanceStatus.ABSENT_UNEXCUSED);
        assertThat(approved.correction().posted().changeSummary()).isEqualTo("Marked absent (was 09:00–18:00)");
        DayRow row = fx.day(dayId);
        assertThat(row.status()).isEqualTo("ABSENT_UNEXCUSED");
        assertThat(row.checkInAt()).isNull();
        assertThat(row.checkOutAt()).isNull();
        assertThat(fx.chainGross(a, day)).as("the day's pay is taken back in full").isEqualByComparingTo("0");
        assertThat(fx.adjustments(dayId))
                .extracting(Adjustment::fieldName, Adjustment::oldValue, Adjustment::newValue, Adjustment::changedBy)
                .containsExactly(
                        tuple("check_in_at", "2026-10-05T03:30:00Z", "none", fx.checkerId()),
                        tuple("check_out_at", "2026-10-05T12:30:00Z", "none", fx.checkerId()),
                        tuple("status", "PRESENT", "ABSENT_UNEXCUSED", fx.checkerId()));
        assertThat(fx.endedReason(a)).as("one absence doesn't end the assignment").isNull();
    }

    /** Brief §6.1 item 8 (AS-52): a day covered by leave, corrected to absent, becomes an excused absence. */
    @Test
    void aWorkedDayCoveredByLeave_correctedToAbsent_becomesAnExcusedAbsence() {
        Assignment a = daily(false);
        UUID dayId = fx.present(a, OCT_5, SHIFT_START, SHIFT_END, null);
        fx.sweep(a);
        fx.silentlyApprovedLeave(a, OCT_5);
        PreviewAttendanceCorrectionRequest body = absentDay("The worker was on leave; the punch was a mistake.");

        AttendanceCorrectionPreviewResponse preview = preview(a, OCT_5, body);

        assertThat(preview.corrected().status()).isEqualTo(AttendanceStatus.ABSENT_EXCUSED);
        UUID requestId = submit(a, OCT_5, body, preview.fingerprint()).approval().id();
        AttendanceApprovalQueueItemResponse approved = approve(requestId, checkerPreview(requestId).fingerprint());
        assertThat(approved.correction().posted().changeSummary()).isEqualTo("Marked absent (was 09:00–18:00)");
        assertThat(fx.day(dayId).status()).isEqualTo("ABSENT_EXCUSED");
    }

    /**
     * Brief §6.1 item 8 (AS-52): the day before two unexcused absences, corrected to absent, makes the run of three that
     * ends the assignment (the AUTO_EXIT_ABSENCE_DAYS setting).
     */
    @Test
    void correctingTheDayBeforeTwoAbsencesToAbsent_completesTheRunOfThree_andEndsTheAssignment() {
        Assignment a = daily(false);
        fx.present(a, OCT_5, SHIFT_START, SHIFT_END, null);
        fx.absent(a, OCT_6);
        fx.absent(a, OCT_7);
        fx.sweep(a);
        assertThat(fx.endedReason(a)).isNull();
        PreviewAttendanceCorrectionRequest body = absentDay(DIDNT_COME);
        UUID requestId = submit(a, OCT_5, body, preview(a, OCT_5, body).fingerprint()).approval().id();

        approve(requestId, checkerPreview(requestId).fingerprint());

        assertThat(fx.endedReason(a)).isEqualTo("AUTO_EXIT_ABSENCE");
        fx.awaitPublicationsAttempted(a);
    }

    /**
     * Brief §6.1 item 8 (AS-52, AP-3): a Salary week-off that was worked, corrected to absent, becomes an unworked
     * week-off: its Week-off Work credit is taken back in full and its Salary day still pays as a paid day off.
     */
    @Test
    void aWorkedSalaryWeekOffCorrectedToAbsent_becomesAnUnworkedWeekOff_keepingItsSalaryDay_losingItsWeekOffWork() {
        Assignment a = fx.assign(fx.newCompany(), VacancyType.SALARY, MONTHLY_SALARY, OCT_3, OCT_31, false);
        fx.present(a, OCT_3, SHIFT_START, SHIFT_END, null);
        UUID sunday = fx.present(a, OCT_4, SHIFT_START, SHIFT_END, null);
        fx.sweep(a);
        CreditRow salaryDay = fx.original(a, OCT_4, "SALARY_DAY");
        CreditRow weekOffWork = fx.original(a, OCT_4, "WEEK_OFF_WORK");
        PreviewAttendanceCorrectionRequest body = absentDay("The worker didn't come on Sunday.");

        AttendanceCorrectionPreviewResponse preview = preview(a, OCT_4, body);

        assertThat(preview.corrected().status()).isEqualTo(AttendanceStatus.WEEK_OFF);
        UUID requestId = submit(a, OCT_4, body, preview.fingerprint()).approval().id();
        AttendanceApprovalQueueItemResponse approved = approve(requestId, checkerPreview(requestId).fingerprint());

        assertThat(approved.correction().posted().changeSummary())
                .isEqualTo("Marked as an unworked week-off (was 09:00–18:00)");
        assertThat(fx.day(sunday).status()).isEqualTo("WEEK_OFF");
        assertThat(fx.chainGross(a, weekOffWork)).as("the week-off work is taken back").isEqualByComparingTo("0");
        assertThat(fx.chainGross(a, salaryDay)).as("still a paid day off")
                .isEqualByComparingTo(salaryDay.gross());
        assertThat(fx.endedReason(a)).isNull();
    }

    // ===================================================================== a Salary week-off with no row (item 9)

    /**
     * Brief §6.1 item 9 (AS-51, AS-53): a Salary week-off paid as a day off has no attendance row. Corrected to worked
     * (Manual week-off work mode), the preview changes no pay and writes nothing; the submit gives the day its WEEK_OFF
     * row for the request to belong to; the approval makes it a worked day entered by hand and opens a WEEK_OFF_WORK
     * request by the maker, whose pay is credited only once that is approved.
     */
    @Test
    void aSalaryWeekOffWithNoRow_correctedToWorked_getsItsRowAtTheSubmit_andAWeekOffWorkRequestAtTheApproval() {
        Assignment a = fx.assign(fx.newCompany(ApprovalMode.MANUAL, ApprovalMode.MANUAL), VacancyType.SALARY,
                MONTHLY_SALARY, OCT_3, OCT_31, false);
        fx.present(a, OCT_3, SHIFT_START, SHIFT_END, null);
        fx.sweep(a);
        CreditRow salaryDay = fx.original(a, OCT_4, "SALARY_DAY");
        assertThat(fx.day(a, OCT_4)).as("a week-off with no row is paid as a day off").isEmpty();
        PreviewAttendanceCorrectionRequest body = worked(OCT_4, SHIFT_START, SHIFT_END, null,
                "The worker came in on Sunday for the inventory.");

        AttendanceCorrectionPreviewResponse preview = preview(a, OCT_4, body);

        assertThat(preview.prior().status()).isEqualTo(AttendanceStatus.WEEK_OFF);
        assertThat(preview.corrected().status()).isEqualTo(AttendanceStatus.PRESENT);
        assertThat(preview.corrections()).isEmpty();
        assertThat(preview.newCreditTypes()).as("the week-off work waits for its own decision").isEmpty();
        assertThat(preview.grossChange()).isEqualByComparingTo("0");
        assertThat(fx.day(a, OCT_4)).as("a preview writes nothing").isEmpty();

        AttendanceApprovalQueueItemResponse submitted = submit(a, OCT_4, body, preview.fingerprint());

        DayRow row = fx.day(a, OCT_4).orElseThrow();
        assertThat(row.status()).isEqualTo("WEEK_OFF");
        assertThat(submitted.approval().attendanceId()).isEqualTo(row.id());
        assertThat(submitted.approval().status()).isEqualTo(ApprovalStatus.PENDING);

        UUID requestId = submitted.approval().id();
        AttendanceApprovalQueueItemResponse approved = approve(requestId, checkerPreview(requestId).fingerprint());

        assertThat(approved.correction().posted().changeSummary())
                .isEqualTo("Worked 09:00–18:00 (was an unworked week-off)");
        assertThat(approved.correction().posted().credits()).isEmpty();
        DayRow worked = fx.day(row.id());
        assertThat(worked.status()).isEqualTo("PRESENT");
        assertThat(worked.entryMethod()).isEqualTo("MANUAL");
        assertThat(worked.recordedByAdminId()).isEqualTo(fx.makerId());
        assertThat(worked.checkInAt()).isEqualTo(instant(OCT_4, SHIFT_START));
        Decision weekOffWork = fx.currentDecision(row.id(), "WEEK_OFF_WORK");
        assertThat(weekOffWork.status()).isEqualTo("PENDING");
        assertThat(weekOffWork.requestedBy()).isEqualTo(fx.makerId());
        fx.awaitPublicationsAttempted(a);
        assertThat(fx.originals(a)).filteredOn(c -> c.date().equals(OCT_4)).extracting(CreditRow::id)
                .as("no week-off work pay before its decision").containsExactly(salaryDay.id());
    }

    // ========================================================================== billing day and bulk (item 11)

    /**
     * Brief §6.1 item 11 (AS-17, AS-57): billing day approves every request still pending on a day before its date,
     * except a correction, which waits for a person who reviews its amounts. Guarded: billing day runs over the whole
     * shared database, so the test first checks that only its own requests are pending before 7 Oct 2026.
     */
    @Test
    void billingDayApprovesTheOtherPendingRequests_butNeverACorrection() {
        Assignment a = daily(true);
        fx.present(a, OCT_5, SHIFT_START, FIVE_PM, null);
        UUID tuesday = fx.present(a, OCT_6, SHIFT_START, EIGHT_PM, 120);
        UUID overtimeId = fx.pendingOvertime(tuesday, 120);
        fx.sweep(a);
        PreviewAttendanceCorrectionRequest body = worked(OCT_5, SHIFT_START, SHIFT_END, null, LEFT_AT_SIX);
        UUID correctionId = submit(a, OCT_5, body, preview(a, OCT_5, body).fingerprint()).approval().id();

        List<UUID> pending = approvalRepository.findPendingIdsOnDaysBefore(OCT_7);
        assertThat(pending).as("never a correction").doesNotContain(correctionId);
        assertThat(pending).as("only this test's requests wait before 7 Oct 2026, so billing day decides nothing else")
                .containsExactlyInAnyOrderElementsOf(fx.pendingRequestsOtherThanCorrections(a));
        assertThat(pending).containsExactly(overtimeId);

        SystemApprovals result = approvalService.systemApprovePending(OCT_7);

        assertThat(result.approved()).isEqualTo(1);
        assertThat(result.failed()).isZero();
        assertThat(fx.decision(overtimeId).status()).isEqualTo("SYSTEM_APPROVED");
        assertThat(fx.decision(correctionId).status()).isEqualTo("PENDING");
        assertThat(fx.header(correctionId)).isEmpty();
    }

    /**
     * Brief §6.1 item 11 (AS-57): bulk approval refuses a correction, each being approved on its own with the
     * fingerprint of the amounts reviewed, and still approves the other requests sent with it.
     */
    @Test
    void bulkApprovalRefusesACorrection_andStillApprovesTheOtherRequests() {
        Assignment a = daily(true);
        fx.present(a, OCT_5, SHIFT_START, FIVE_PM, null);
        UUID tuesday = fx.present(a, OCT_6, SHIFT_START, EIGHT_PM, 120);
        UUID overtimeId = fx.pendingOvertime(tuesday, 120);
        fx.sweep(a);
        PreviewAttendanceCorrectionRequest body = worked(OCT_5, SHIFT_START, SHIFT_END, null, LEFT_AT_SIX);
        UUID correctionId = submit(a, OCT_5, body, preview(a, OCT_5, body).fingerprint()).approval().id();

        BulkActionResult result = fx.actingAs(fx.checkerId(), () -> queue.bulkApprove(
                new BulkApproveAttendanceRequest(List.of(correctionId, overtimeId))).data());

        assertThat(result.successCount()).isEqualTo(1);
        assertThat(result.failures()).containsExactly(new BulkActionFailure(correctionId, NOT_IN_BULK));
        assertThat(fx.decision(overtimeId).status()).isEqualTo("APPROVED");
        assertThat(fx.decision(correctionId).status()).isEqualTo("PENDING");
        assertThat(fx.header(correctionId)).isEmpty();
    }

    // ================================================================================ the settled mark (item 12)

    /**
     * Brief §6.1 item 12 (AS-57, P8): a pending correction doesn't hold its day back, so the walk settles past it; its
     * approval moves the settled mark back before the corrected day.
     */
    @Test
    void aPendingCorrectionDoesntHoldTheSettledMark_andItsApprovalMovesTheMarkBackBeforeTheDay() {
        Assignment a = daily(false);
        fx.present(a, OCT_5, SHIFT_START, SHIFT_END, null);
        fx.present(a, OCT_6, SHIFT_START, FIVE_PM, null);
        fx.present(a, OCT_7, SHIFT_START, SHIFT_END, null);
        fx.sweep(a);
        assertThat(fx.settledThrough(a)).contains(OCT_7);
        PreviewAttendanceCorrectionRequest body = worked(OCT_6, SHIFT_START, SHIFT_END, null, LEFT_AT_SIX);
        UUID requestId = submit(a, OCT_6, body, preview(a, OCT_6, body).fingerprint()).approval().id();

        fx.moveSettledMark(a, OCT_4);
        SweepOutcome outcome = fx.sweep(a);

        assertThat(fx.settledThrough(a)).as("the pending correction doesn't hold 6 Oct back").contains(OCT_7);
        assertThat(outcome.waiting())
                .isEqualTo(new PayrollSweepResult.Waiting(a.applicationId(), OCT_8, WaitingReason.ATTENDANCE_MISSING));

        approve(requestId, checkerPreview(requestId).fingerprint());

        assertThat(fx.settledThrough(a)).as("moved back to the day before the corrected one").contains(OCT_5);
    }

    // ========================================================================= a settled assignment (item 13)

    /**
     * Brief §6.1 item 13 (AP-1, AS-43): once payroll has settled an assignment, a credited day can still be corrected
     * with a correction request, while a manual entry is refused with the settled text that says so.
     */
    @Test
    void aSettledAssignmentsCreditedDay_canStillBeCorrected_whileAManualEntryIsRefused() {
        Assignment a = fx.assign(fx.newCompany(), VacancyType.DAILY, DAILY_RATE, OCT_5, OCT_7, false);
        UUID monday = fx.present(a, OCT_5, SHIFT_START, FIVE_PM, null);
        fx.present(a, OCT_6, SHIFT_START, SHIFT_END, null);
        fx.absent(a, OCT_7);
        SweepOutcome outcome = fx.sweep(a);
        assertThat(outcome.settled()).isTrue();
        assertThat(fx.payrollSettledAt(a)).isNotNull();
        PreviewAttendanceCorrectionRequest body = worked(OCT_5, SHIFT_START, SHIFT_END, null, LEFT_AT_SIX);

        UUID requestId = submit(a, OCT_5, body, preview(a, OCT_5, body).fingerprint()).approval().id();
        AttendanceApprovalQueueItemResponse approved = approve(requestId, checkerPreview(requestId).fingerprint());

        assertThat(approved.approval().status()).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(approved.correction().posted().credits()).hasSize(1);
        assertThat(fx.day(monday).checkOutAt()).isEqualTo(instant(OCT_5, SHIFT_END));
        assertThatThrownBy(() -> fx.actingAs(fx.makerId(), () -> manualEntries.recordManualAttendance(
                new RecordManualAttendanceRequest(a.applicationId(), OCT_7, instant(OCT_7, SHIFT_START),
                        instant(OCT_7, SHIFT_END)))))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage(SETTLED);
    }

    // ===================================================================== a forfeited trial day (item 14)

    /**
     * Brief §6.1 item 14 (AS-54): a day whose credit was forfeited because the unpaid trial wasn't passed is left as it
     * is; the preview says so in words and changes no pay, and the approval still records the correction (the header
     * and the corrected facts) without making or changing any credit, and sends no day event.
     */
    @Test
    void aDayForfeitedByAFailedUnpaidTrial_isLeftAsItIs_andTheApprovalStillRecordsTheCorrection() {
        Assignment a = fx.assignWithUnpaidTrial(fx.newCompany(), VacancyType.DAILY, DAILY_RATE, OCT_5, OCT_6, 4);
        UUID monday = fx.present(a, OCT_5, SHIFT_START, ELEVEN_AM, null);
        fx.absent(a, OCT_6);
        fx.sweep(a);
        assertThat(fx.original(a, OCT_5, "DAY").status()).as("the unpaid trial wasn't passed").isEqualTo("FORFEITED");
        List<CreditRow> before = fx.credits(a);
        PreviewAttendanceCorrectionRequest body = worked(OCT_5, SHIFT_START, NOON, null,
                "The worker stayed until noon.");

        AttendanceCorrectionPreviewResponse preview = preview(a, OCT_5, body);

        assertThat(preview.notCorrected()).containsExactly("The day credit of 05-Oct-2026 was forfeited (the unpaid "
                + "trial wasn't passed), so it isn't corrected.");
        assertThat(preview.corrections()).isEmpty();
        assertThat(preview.grossChange()).isEqualByComparingTo("0");

        UUID requestId = submit(a, OCT_5, body, preview.fingerprint()).approval().id();
        AttendanceApprovalQueueItemResponse approved = approve(requestId, checkerPreview(requestId).fingerprint());

        assertThat(approved.correction().posted().credits()).isEmpty();
        assertThat(fx.header(requestId)).hasValueSatisfying(h -> assertThat(h.changeSummary())
                .isEqualTo("Check-out 11:00 → 12:00"));
        assertThat(fx.day(monday).checkOutAt()).isEqualTo(instant(OCT_5, NOON));
        fx.awaitPublicationsAttempted(a);
        assertThat(fx.credits(a)).as("no credit is made or changed").isEqualTo(before);
    }

    // ================================================================================================= helpers

    /** A Daily vacancy at ₹800 running 5-31 Oct 2026 for a new company with the platform's settings. */
    private Assignment daily(boolean overtimeAllowed) {
        return fx.assign(fx.newCompany(), VacancyType.DAILY, DAILY_RATE, OCT_5, OCT_31, overtimeAllowed);
    }

    private AttendanceCorrectionPreviewResponse preview(Assignment a, LocalDate date,
                                                        PreviewAttendanceCorrectionRequest body) {
        return fx.actingAs(fx.makerId(), () -> corrections.preview(a.applicationId(), date, body).data());
    }

    private AttendanceApprovalQueueItemResponse submit(Assignment a, LocalDate date,
                                                       PreviewAttendanceCorrectionRequest body, String fingerprint) {
        return fx.actingAs(fx.makerId(), () -> corrections.submit(a.applicationId(), date,
                withFingerprint(body, fingerprint)).data());
    }

    private AttendanceCorrectionPreviewResponse checkerPreview(UUID approvalId) {
        return fx.actingAs(fx.checkerId(), () -> corrections.previewForChecker(approvalId).data());
    }

    private AttendanceApprovalQueueItemResponse approve(UUID approvalId, String fingerprint) {
        return fx.actingAs(fx.checkerId(), () -> queue.approve(approvalId,
                new ApproveAttendanceRequest(null, null, null, fingerprint)).data());
    }

    /** A worked day from {@code checkIn} to {@code checkOut} (IST), with Manual mode's overtime minutes if any. */
    private static PreviewAttendanceCorrectionRequest worked(LocalDate date, LocalTime checkIn, LocalTime checkOut,
                                                             Integer overtimeMinutes, String reason) {
        return new PreviewAttendanceCorrectionRequest(instant(date, checkIn), instant(date, checkOut), null,
                overtimeMinutes, false, reason);
    }

    /** An amount as the texts print it below a lakh: "₹4,000.00", "−₹3,277.78". */
    private static String rupees(BigDecimal amount) {
        return (amount.signum() < 0 ? "−₹" : "₹")
                + String.format(Locale.ENGLISH, "%,.2f", amount.abs().setScale(2, RoundingMode.HALF_UP));
    }

    private static PreviewAttendanceCorrectionRequest absentDay(String reason) {
        return new PreviewAttendanceCorrectionRequest(null, null, null, null, true, reason);
    }

    private static SubmitAttendanceCorrectionRequest withFingerprint(PreviewAttendanceCorrectionRequest body,
                                                                     String fingerprint) {
        return new SubmitAttendanceCorrectionRequest(body.checkInAt(), body.checkOutAt(), body.unitsCompleted(),
                body.overtimeMinutes(), body.absent(), body.reason(), fingerprint);
    }

    private static <T> T single(List<T> items) {
        assertThat(items).hasSize(1);
        return items.getFirst();
    }

    private static BigDecimal money(BigDecimal amount) {
        return amount.setScale(2, RoundingMode.HALF_UP);
    }
}
