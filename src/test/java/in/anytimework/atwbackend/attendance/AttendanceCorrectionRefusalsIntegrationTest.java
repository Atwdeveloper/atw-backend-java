package in.anytimework.atwbackend.attendance;

import in.anytimework.atwbackend.attendance.AttendanceCorrectionTestFixture.Assignment;
import in.anytimework.atwbackend.attendance.AttendanceCorrectionTestFixture.Company;
import in.anytimework.atwbackend.attendance.api.admin.AdminAttendanceApprovalQueueController;
import in.anytimework.atwbackend.attendance.correction.api.admin.AdminAttendanceCorrectionController;
import in.anytimework.atwbackend.attendance.api.admin.dto.ApproveAttendanceRequest;
import in.anytimework.atwbackend.attendance.api.admin.dto.AttendanceApprovalQueueItemResponse;
import in.anytimework.atwbackend.attendance.correction.api.admin.dto.AttendanceCorrectionPreviewResponse;
import in.anytimework.atwbackend.attendance.correction.api.admin.dto.PreviewAttendanceCorrectionRequest;
import in.anytimework.atwbackend.attendance.api.admin.dto.RejectAttendanceRequest;
import in.anytimework.atwbackend.attendance.correction.api.admin.dto.SubmitAttendanceCorrectionRequest;
import in.anytimework.atwbackend.attendance.correction.application.AttendanceCorrectionService;
import in.anytimework.atwbackend.attendance.correction.application.CorrectionCommand;
import in.anytimework.atwbackend.attendance.domain.ApprovalMode;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ConflictException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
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
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.UUID;

import static in.anytimework.atwbackend.attendance.AttendanceCorrectionTestFixture.OCT_3;
import static in.anytimework.atwbackend.attendance.AttendanceCorrectionTestFixture.OCT_31;
import static in.anytimework.atwbackend.attendance.AttendanceCorrectionTestFixture.OCT_4;
import static in.anytimework.atwbackend.attendance.AttendanceCorrectionTestFixture.OCT_5;
import static in.anytimework.atwbackend.attendance.AttendanceCorrectionTestFixture.SHIFT_END;
import static in.anytimework.atwbackend.attendance.AttendanceCorrectionTestFixture.SHIFT_START;
import static in.anytimework.atwbackend.attendance.AttendanceCorrectionTestFixture.instant;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Every refusal of a correction request, with its exact text (payroll redesign step 2a-2, plan §18 AS-45 to AS-50,
 * AS-53, AS-56, AS-57; brief §6.1 item 10, and item 6's overtime limits), against the shared local {@code atw_test}
 * database: the maker's preview and submit, the checker's preview, and the approval. The submit runs every check of
 * the preview again under the day's locks, so most refusals are shown on the preview, and a few on the submit too, with
 * no request saved. Bean Validation's own 400s are covered by {@code AdminAttendanceCorrectionControllerTest}; the
 * controllers are called directly here, so the service's own copies of those checks answer instead.
 *
 * <p>The days are credited by the real walk first, as in {@code AttendanceCorrectionIntegrationTest}, and each test
 * deletes its own rows. Two companies are shared by the class: one with the platform's attendance settings (overtime
 * Manual, the rest Auto) and one with overtime Auto. Every vacancy runs 09:00-18:00 with an unpaid one-hour lunch and
 * Sunday off; 5 Oct 2026 is a Monday.</p>
 *
 * <p>Not covered here: a paid leave day (it can't be set up credited without the Earned Leave flow, so the refusal is
 * only reachable through a day payroll credited as paid leave).</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AttendanceCorrectionRefusalsIntegrationTest {

    private static final BigDecimal DAILY_RATE = new BigDecimal("800.00");
    private static final LocalTime HALF_PAST_NINE = LocalTime.of(9, 30);
    private static final LocalTime FIVE_PM = LocalTime.of(17, 0);
    private static final LocalTime HALF_PAST_FIVE = LocalTime.of(17, 30);
    private static final LocalTime SEVEN_PM = LocalTime.of(19, 0);
    private static final LocalTime EIGHT_PM = LocalTime.of(20, 0);
    private static final String REASON = "The punch machine was down that day.";
    /** Well-formed, but never the fingerprint of a real preview. */
    private static final String STALE_FINGERPRINT = "0".repeat(64);

    private static final String AMOUNTS_CHANGED = "The amounts changed since they were reviewed (the month was "
            + "released, or another change reached this day). Review the correction again.";
    private static final String NOTHING_CHANGES = "These are the day's current facts, so there is nothing to correct.";
    private static final String INVALID_FINGERPRINT = "fingerprint must be the 64 lower-case hexadecimal characters of "
            + "the preview you reviewed.";

    @Autowired
    private ApplicationContext context;
    @Autowired
    private AdminAttendanceCorrectionController corrections;
    @Autowired
    private AdminAttendanceApprovalQueueController queue;
    @Autowired
    private AttendanceCorrectionService correctionService;

    private AttendanceCorrectionTestFixture fx;
    /** The platform's attendance settings: overtime Manual, late arrival, week-off work and normal day Auto. */
    private Company company;
    /** Overtime Auto. */
    private Company autoOvertimeCompany;

    @BeforeAll
    void createMasterData() {
        fx = new AttendanceCorrectionTestFixture(context);
        fx.createMasterData();
        company = fx.newCompany();
        autoOvertimeCompany = fx.newCompany(ApprovalMode.AUTO, ApprovalMode.AUTO);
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

    // ============================================================================================ the day itself

    /** AS-43: a day payroll hasn't credited is entered normally, never corrected. */
    @Test
    void aDayPayrollHasntCredited_isRefused_andEnteredNormallyInstead() {
        Assignment a = daily(company, false);
        fx.present(a, OCT_5, SHIFT_START, FIVE_PM, null);

        assertPreviewRefused(a, OCT_5, worked(SHIFT_START, SHIFT_END, null), BusinessRuleException.class,
                "5 Oct 2026 has no credit for this assignment, so there is nothing to correct: enter the day "
                        + "normally.");
    }

    /** A date outside the assignment's working days, and an assignment that doesn't exist. */
    @Test
    void aDateOutsideTheWorkingDays_andAnUnknownAssignment_areRefused() {
        Assignment a = daily(company, false);

        assertThatThrownBy(() -> preview(a, OCT_3, new PreviewAttendanceCorrectionRequest(
                instant(OCT_3, SHIFT_START), instant(OCT_3, SHIFT_END), null, null, false, REASON)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("The shift of 3 Oct 2026 is outside this assignment's working days (5 Oct 2026 to 31 Oct "
                        + "2026).");
        assertThatThrownBy(() -> fx.actingAs(fx.makerId(), () -> corrections.preview(UUID.randomUUID(), OCT_5,
                worked(SHIFT_START, SHIFT_END, null)).data()))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Vacancy application not found");
    }

    // ======================================================================================= the facts' shape

    /** AS-45: absent carries nothing; a worked day has both times, the check-out after the check-in. */
    @Test
    void theFactsShape_absentCarriesNothing_andAWorkedDayNeedsBothTimesWithTheCheckOutAfterTheCheckIn() {
        Assignment a = creditedDailyDay(false, FIVE_PM);

        assertPreviewRefused(a, OCT_5, new PreviewAttendanceCorrectionRequest(instant(OCT_5, SHIFT_START), null, null,
                        null, true, REASON), BusinessRuleException.class,
                "A day marked absent carries no times, units or overtime minutes.");
        assertPreviewRefused(a, OCT_5, new PreviewAttendanceCorrectionRequest(null, null, null, 0, true, REASON),
                BusinessRuleException.class, "A day marked absent carries no times, units or overtime minutes.");
        assertPreviewRefused(a, OCT_5, new PreviewAttendanceCorrectionRequest(instant(OCT_5, SHIFT_START), null, null,
                null, false, REASON), BusinessRuleException.class,
                "A worked day needs both the check-in and the check-out.");
        assertPreviewRefused(a, OCT_5, worked(SHIFT_END, SHIFT_START, null), BusinessRuleException.class,
                "The check-out must be after the check-in.");
        assertPreviewRefused(a, OCT_5, worked(SHIFT_START, SHIFT_START, null), BusinessRuleException.class,
                "The check-out must be after the check-in.");
    }

    /** AS-45: units belong to a Piece Rate day only. */
    @Test
    void unitsOnADayThatIsntPieceRate_areRefused() {
        Assignment a = creditedDailyDay(false, FIVE_PM);

        assertPreviewRefused(a, OCT_5, new PreviewAttendanceCorrectionRequest(instant(OCT_5, SHIFT_START),
                        instant(OCT_5, SHIFT_END), new BigDecimal("10"), null, false, REASON),
                BusinessRuleException.class, "Units apply only to Piece rate vacancies.");
    }

    /**
     * AS-45: a Piece Rate day pays its decided units. Once a correction made the day absent it has none, so a
     * correction back to worked must send them.
     */
    @Test
    void aPieceRateDayWithNoUnitsLeftToKeep_mustBeSentItsUnits() {
        Assignment a = fx.assign(company, VacancyType.PIECE_RATE, new BigDecimal("25.00"), OCT_5, OCT_31, false);
        fx.presentWithApprovedUnits(a, OCT_5, new BigDecimal("40"));
        fx.sweep(a);
        PreviewAttendanceCorrectionRequest absent = new PreviewAttendanceCorrectionRequest(null, null, null, null,
                true, "The worker didn't come.");
        UUID requestId = submit(a, OCT_5, absent, preview(a, OCT_5, absent).fingerprint()).approval().id();
        approve(requestId, checkerPreview(requestId).fingerprint());

        assertPreviewRefused(a, OCT_5, worked(SHIFT_START, SHIFT_END, null), BusinessRuleException.class,
                "A Piece Rate day needs its units: 5 Oct 2026 has none approved to keep, so send them.");
    }

    // ================================================================================= a first entry's checks

    /** AS-47: a time still to come is refused as a manual entry refuses it (400). */
    @Test
    void aTimeStillToCome_isRefusedAsInAManualEntry() {
        Assignment a = creditedDailyDay(false, FIVE_PM);

        assertPreviewRefused(a, OCT_5, new PreviewAttendanceCorrectionRequest(instant(OCT_5, SHIFT_START),
                        Instant.now().plus(Duration.ofDays(1)), null, null, false, REASON), ValidationException.class,
                "Attendance can't be recorded for a time still to come.");
    }

    /** AS-47: a forgotten check-out day's check-out can't be moved past the shift end, as in a manual entry. */
    @Test
    void aForgottenCheckOutDay_cantGetACheckOutAfterTheShiftEnd() {
        Assignment a = daily(company, false);
        fx.approvedForgottenCheckout(a, OCT_5);
        fx.sweep(a);

        assertPreviewRefused(a, OCT_5, worked(SHIFT_START, SEVEN_PM, null), BusinessRuleException.class,
                "This day was a forgotten check-out, so its check-out can't be later than the shift end (18:00 on 5 "
                        + "Oct 2026).");
    }

    /**
     * AS-47 (found by the 2a-2 review): an approved correction keeps the forgotten check-out mark, so a second
     * correction of the day still can't move the check-out past the shift end. Before the fix the first approval
     * cleared the mark and the second correction to 19:00 went through.
     */
    @Test
    void aForgottenCheckOutDay_staysCappedAtTheShiftEnd_afterAnApprovedCorrection() {
        Assignment a = daily(company, false);
        fx.approvedForgottenCheckout(a, OCT_5);
        fx.sweep(a);
        PreviewAttendanceCorrectionRequest earlier = worked(SHIFT_START, HALF_PAST_FIVE, null);
        UUID requestId = submit(a, OCT_5, earlier, preview(a, OCT_5, earlier).fingerprint()).approval().id();
        approve(requestId, checkerPreview(requestId).fingerprint());

        assertPreviewRefused(a, OCT_5, worked(SHIFT_START, SEVEN_PM, null), BusinessRuleException.class,
                "This day was a forgotten check-out, so its check-out can't be later than the shift end (18:00 on 5 "
                        + "Oct 2026).");
    }

    // ================================================================================== face-verified punches

    /**
     * AS-46: a face-verified check-in or check-out can't change, refused on the preview and again on the submit, which
     * saves no request.
     */
    @Test
    void aFaceVerifiedPunch_cantBeChanged_onThePreviewOrTheSubmit() {
        Assignment a = daily(company, false);
        UUID dayId = fx.presentFaceVerified(a, OCT_5, SHIFT_START, SHIFT_END);
        fx.sweep(a);
        String checkInText = "The check-in at 09:00 on 5 Oct 2026 was verified by face, so a correction can't change "
                + "it.";

        assertPreviewRefused(a, OCT_5, worked(HALF_PAST_NINE, SHIFT_END, null), BusinessRuleException.class,
                checkInText);
        assertPreviewRefused(a, OCT_5, worked(SHIFT_START, HALF_PAST_FIVE, null), BusinessRuleException.class,
                "The check-out at 18:00 on 5 Oct 2026 was verified by face, so a correction can't change it.");
        assertThatThrownBy(() -> submit(a, OCT_5, worked(HALF_PAST_NINE, SHIFT_END, null), STALE_FINGERPRINT))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage(checkInText);
        assertThat(fx.currentDecisions(dayId)).as("no request is saved").isEmpty();
    }

    /** AS-46: a day with a face-verified punch can't become absent: the punch proves the worker was there. */
    @Test
    void aDayWithAFaceVerifiedPunch_cantBeCorrectedToAbsent() {
        Assignment a = daily(company, false);
        fx.presentFaceVerified(a, OCT_5, SHIFT_START, SHIFT_END);
        fx.sweep(a);

        assertPreviewRefused(a, OCT_5, new PreviewAttendanceCorrectionRequest(null, null, null, null, true, REASON),
                BusinessRuleException.class,
                "5 Oct 2026 has a face-verified punch, which proves the worker was there, so it can't be corrected to "
                        + "absent.");
    }

    // ============================================================================================= overtime

    /** AS-50: in Auto overtime mode the minutes come from the times, so sending them is refused. */
    @Test
    void overtimeMinutesInAutoMode_areRefused() {
        Assignment a = fx.assign(autoOvertimeCompany, VacancyType.DAILY, DAILY_RATE, OCT_5, OCT_31, true);
        fx.present(a, OCT_5, SHIFT_START, SHIFT_END, null);
        fx.sweep(a);

        assertPreviewRefused(a, OCT_5, worked(SHIFT_START, EIGHT_PM, 120), BusinessRuleException.class,
                "The overtime mode is Auto, so the overtime minutes are worked out from the times: leave them out.");
    }

    /** AS-50: overtime minutes need a vacancy that pays overtime. */
    @Test
    void overtimeMinutesOnAVacancyWithoutOvertime_areRefused() {
        Assignment a = creditedDailyDay(false, SHIFT_END);

        assertPreviewRefused(a, OCT_5, worked(SHIFT_START, EIGHT_PM, 90), BusinessRuleException.class,
                "This vacancy doesn't pay overtime; send 0 or leave the minutes out.");
    }

    /**
     * Brief §6.1 item 6 (AS-50), Manual mode: the minutes are at most the time from the shift end to the check-out
     * (120 for 20:00) and at least the "starts after" minimum (60: Overtime Pay's default hour, more than the 30-minute
     * grace).
     */
    @Test
    void manualOvertimeMinutesOutsideTheirLimits_areRefused() {
        Assignment a = creditedDailyDay(true, SHIFT_END);

        assertPreviewRefused(a, OCT_5, worked(SHIFT_START, EIGHT_PM, 150), BusinessRuleException.class,
                "The overtime can be at most 120 minutes: the time from the shift end to the check-out.");
        assertPreviewRefused(a, OCT_5, worked(SHIFT_START, EIGHT_PM, 30), BusinessRuleException.class,
                "Overtime counts only from 60 minutes after the shift end; send 0 for none.");
    }

    // ===================================================================================== waiting and no change

    /** AS-49: a day with another request waiting is decided first: a correction posted meanwhile could pay twice. */
    @Test
    void aDayWithAnotherRequestWaiting_isRefusedUntilThatIsDecided() {
        Assignment a = daily(company, true);
        UUID dayId = fx.present(a, OCT_5, SHIFT_START, EIGHT_PM, 120);
        fx.pendingOvertime(dayId, 120);
        fx.sweep(a);

        assertPreviewRefused(a, OCT_5, worked(SHIFT_START, SEVEN_PM, null), BusinessRuleException.class,
                "5 Oct 2026 has an overtime request waiting for a decision. Decide it first, then correct the day.");
    }

    /**
     * AS-46, AS-48: a correction to the day's current facts is refused, including times sent to the minute as the app
     * shows them (the seconds of the punch are kept).
     */
    @Test
    void aCorrectionThatChangesNothing_isRefused_evenWithTheTimesSentToTheMinute() {
        Assignment a = creditedDailyDay(false, SHIFT_END);

        assertPreviewRefused(a, OCT_5, worked(SHIFT_START, SHIFT_END, null), BusinessRuleException.class,
                NOTHING_CHANGES);
        assertPreviewRefused(a, OCT_5, new PreviewAttendanceCorrectionRequest(
                        instant(OCT_5, SHIFT_START).plusSeconds(30), instant(OCT_5, SHIFT_END).plusSeconds(59), null,
                        0, false, REASON), BusinessRuleException.class, NOTHING_CHANGES);
    }

    // ================================================================================================ the input

    /**
     * The service's own copies of the request's checks (400), reached when a caller skips Bean Validation, and the
     * signed-in check.
     */
    @Test
    void invalidInput_isRefusedWith400_beforeAnyLookUp() {
        UUID unknownAssignment = UUID.randomUUID();
        CorrectionCommand valid = new CorrectionCommand(instant(OCT_5, SHIFT_START), instant(OCT_5, SHIFT_END), null,
                null, false, REASON);

        assertThatThrownBy(() -> correctionService.preview(unknownAssignment, OCT_5, valid, null))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("Only a signed-in admin can correct attendance.");
        assertThatThrownBy(() -> preview(unknownAssignment, worked(SHIFT_START, SHIFT_END, null, "   ")))
                .isInstanceOf(ValidationException.class)
                .hasMessage("reason is required: 1 to 500 characters once spaces at either end are removed.");
        assertThatThrownBy(() -> preview(unknownAssignment, worked(SHIFT_START, SHIFT_END, null, "x".repeat(501))))
                .isInstanceOf(ValidationException.class)
                .hasMessage("reason is required: 1 to 500 characters once spaces at either end are removed.");
        assertThatThrownBy(() -> preview(unknownAssignment, worked(SHIFT_START, SHIFT_END, -30)))
                .isInstanceOf(ValidationException.class)
                .hasMessage("overtimeMinutes cannot be negative.");
        assertThatThrownBy(() -> preview(unknownAssignment, new PreviewAttendanceCorrectionRequest(
                instant(OCT_5, SHIFT_START), instant(OCT_5, SHIFT_END), new BigDecimal("-1"), null, false, REASON)))
                .isInstanceOf(ValidationException.class)
                .hasMessage("unitsCompleted cannot be negative.");
        for (String fingerprint : new String[]{null, "ABC", STALE_FINGERPRINT.toUpperCase().replace('0', 'A')}) {
            assertThatThrownBy(() -> fx.actingAs(fx.makerId(), () -> corrections.submit(unknownAssignment, OCT_5,
                    withFingerprint(worked(SHIFT_START, SHIFT_END, null), fingerprint)).data()))
                    .as("fingerprint %s", fingerprint)
                    .isInstanceOf(ValidationException.class)
                    .hasMessage(INVALID_FINGERPRINT);
        }
    }

    // ================================================================================================ the submit

    /** AS-8, AS-56: a submit whose preview no longer has the fingerprint reviewed is a 409, and no request is saved. */
    @Test
    void aSubmitWithAnotherPreviewsFingerprint_isA409_andSavesNoRequest() {
        Assignment a = daily(company, false);
        UUID dayId = fx.present(a, OCT_5, SHIFT_START, FIVE_PM, null);
        fx.sweep(a);

        assertThatThrownBy(() -> submit(a, OCT_5, worked(SHIFT_START, SHIFT_END, null), STALE_FINGERPRINT))
                .isInstanceOf(ConflictException.class)
                .hasMessage(AMOUNTS_CHANGED);
        assertThat(fx.currentDecisions(dayId)).isEmpty();
    }

    /**
     * AS-53: the WEEK_OFF row a Salary week-off gets at the submit is rolled back with everything else when the submit
     * is refused.
     */
    @Test
    void aRefusedSubmitOnASalaryWeekOffWithNoRow_leavesItWithoutARow() {
        Assignment a = fx.assign(fx.newCompany(ApprovalMode.MANUAL, ApprovalMode.MANUAL), VacancyType.SALARY,
                new BigDecimal("30000.00"), OCT_3, OCT_31, false);
        fx.present(a, OCT_3, SHIFT_START, SHIFT_END, null);
        fx.sweep(a);
        assertThat(fx.day(a, OCT_4)).isEmpty();
        PreviewAttendanceCorrectionRequest sunday = new PreviewAttendanceCorrectionRequest(instant(OCT_4, SHIFT_START),
                instant(OCT_4, SHIFT_END), null, null, false, "The worker came in on Sunday.");

        assertThatThrownBy(() -> submit(a, OCT_4, sunday, STALE_FINGERPRINT))
                .isInstanceOf(ConflictException.class)
                .hasMessage(AMOUNTS_CHANGED);
        assertThat(fx.day(a, OCT_4)).isEmpty();
    }

    // ==================================================================================== the checker's turn

    /** AS-44: the checker's preview is for a correction request that still waits, and only for one. */
    @Test
    void theCheckersPreview_isOnlyForACorrectionRequest_thatExists() {
        Assignment a = daily(company, true);
        UUID dayId = fx.present(a, OCT_5, SHIFT_START, EIGHT_PM, 120);
        UUID overtimeId = fx.pendingOvertime(dayId, 120);

        assertThatThrownBy(() -> checkerPreview(UUID.randomUUID()))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Attendance request not found");
        assertThatThrownBy(() -> checkerPreview(overtimeId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("Only a correction request has a correction preview.");
    }

    /**
     * AS-56, AS-57: a correction is decided by someone other than its maker, approved as it was submitted (no figures)
     * and with the fingerprint of the preview reviewed, well-formed. Each refusal leaves the request pending and posts
     * nothing.
     */
    @Test
    void anApprovalByTheMaker_withoutTheFingerprint_withAMalformedOne_orWithFigures_isRefused() {
        Assignment a = daily(company, false);
        fx.present(a, OCT_5, SHIFT_START, FIVE_PM, null);
        fx.sweep(a);
        PreviewAttendanceCorrectionRequest body = worked(SHIFT_START, SHIFT_END, null);
        UUID requestId = submit(a, OCT_5, body, preview(a, OCT_5, body).fingerprint()).approval().id();
        String fingerprint = checkerPreview(requestId).fingerprint();

        assertThatThrownBy(() -> fx.actingAs(fx.makerId(), () -> queue.approve(requestId,
                new ApproveAttendanceRequest(null, null, null, fingerprint)).data()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("You made this request, so a different admin must decide it.");
        assertThatThrownBy(() -> fx.actingAs(fx.makerId(), () -> queue.reject(requestId,
                new RejectAttendanceRequest("Changed my mind.")).data()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("You made this request, so a different admin must decide it.");
        assertThatThrownBy(() -> fx.actingAs(fx.checkerId(), () -> queue.approve(requestId,
                new ApproveAttendanceRequest(null, null, null)).data()))
                .isInstanceOf(ValidationException.class)
                .hasMessage("A correction is approved with the fingerprint of the preview you reviewed (fingerprint).");
        assertThatThrownBy(() -> approve(requestId, "ABC"))
                .isInstanceOf(ValidationException.class)
                .hasMessage(INVALID_FINGERPRINT);
        assertThatThrownBy(() -> fx.actingAs(fx.checkerId(), () -> queue.approve(requestId,
                new ApproveAttendanceRequest(60, null, null, fingerprint)).data()))
                .isInstanceOf(ValidationException.class)
                .hasMessage("A CORRECTION request is approved as it is: approvedMinutes, approvedUnits and checkOutAt "
                        + "don't apply.");

        assertThat(fx.decision(requestId).status()).isEqualTo("PENDING");
        assertThat(fx.header(requestId)).isEmpty();
        assertThat(fx.corrections(a)).isEmpty();
    }

    // ================================================================================================= helpers

    /** A Daily vacancy at ₹800 running 5-31 Oct 2026. */
    private Assignment daily(Company owner, boolean overtimeAllowed) {
        return fx.assign(owner, VacancyType.DAILY, DAILY_RATE, OCT_5, OCT_31, overtimeAllowed);
    }

    /** A Daily day worked 09:00 to {@code checkOut} on Mon 5 Oct 2026, no overtime recorded, credited by the walk. */
    private Assignment creditedDailyDay(boolean overtimeAllowed, LocalTime checkOut) {
        Assignment a = daily(company, overtimeAllowed);
        fx.present(a, OCT_5, SHIFT_START, checkOut, null);
        fx.sweep(a);
        return a;
    }

    private void assertPreviewRefused(Assignment a, LocalDate date, PreviewAttendanceCorrectionRequest body,
                                      Class<? extends RuntimeException> type, String message) {
        ThrowingCallable call = () -> preview(a, date, body);
        assertThatThrownBy(call).isInstanceOf(type).hasMessage(message);
    }

    private AttendanceCorrectionPreviewResponse preview(Assignment a, LocalDate date,
                                                        PreviewAttendanceCorrectionRequest body) {
        return fx.actingAs(fx.makerId(), () -> corrections.preview(a.applicationId(), date, body).data());
    }

    private AttendanceCorrectionPreviewResponse preview(UUID assignmentId, PreviewAttendanceCorrectionRequest body) {
        return fx.actingAs(fx.makerId(), () -> corrections.preview(assignmentId, OCT_5, body).data());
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

    /** Mon 5 Oct 2026 worked from {@code checkIn} to {@code checkOut} (IST), with Manual mode's minutes if any. */
    private static PreviewAttendanceCorrectionRequest worked(LocalTime checkIn, LocalTime checkOut,
                                                             Integer overtimeMinutes) {
        return worked(checkIn, checkOut, overtimeMinutes, REASON);
    }

    private static PreviewAttendanceCorrectionRequest worked(LocalTime checkIn, LocalTime checkOut,
                                                             Integer overtimeMinutes, String reason) {
        return new PreviewAttendanceCorrectionRequest(instant(OCT_5, checkIn), instant(OCT_5, checkOut), null,
                overtimeMinutes, false, reason);
    }

    private static SubmitAttendanceCorrectionRequest withFingerprint(PreviewAttendanceCorrectionRequest body,
                                                                     String fingerprint) {
        return new SubmitAttendanceCorrectionRequest(body.checkInAt(), body.checkOutAt(), body.unitsCompleted(),
                body.overtimeMinutes(), body.absent(), body.reason(), fingerprint);
    }
}
