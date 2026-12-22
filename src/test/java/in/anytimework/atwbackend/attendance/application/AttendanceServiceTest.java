package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.attendance.domain.ApprovalMode;
import in.anytimework.atwbackend.attendance.domain.ApprovalReason;
import in.anytimework.atwbackend.attendance.domain.ApprovalStatus;
import in.anytimework.atwbackend.attendance.domain.Attendance;
import in.anytimework.atwbackend.attendance.domain.AttendanceRepository;
import in.anytimework.atwbackend.attendance.domain.AttendanceStatus;
import in.anytimework.atwbackend.faceauth.application.FaceAuthService;
import in.anytimework.atwbackend.faceauth.application.dto.FaceVerificationResult;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCreditIngestionService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollSettingLookup;
import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayTermsService;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.vacancy.domain.AssignmentEndedReason;
import in.anytimework.atwbackend.vacancy.domain.PayoutFrequency;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentEndingService;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentLookupService;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentSummary;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Pure unit tests (no Spring context, no DB) for {@link AttendanceService} - mirrors
 * {@code VacancyApplicationServiceTest}'s style exactly. Covers the grace-window worked examples EXACTLY
 * as specified in the governing spec (9:30 vs 9:31 late-arrival boundary; 18:00/18:15/18:30/18:31/19:00
 * checkout outcomes; overtime threshold edge cases), night-shift date resolution, absence derivation
 * (auto-exit, day-1 no-show), and trial-period pass/fail (including the strict "4h00m not yet passed,
 * 4h01m passed" boundary).
 */
class AttendanceServiceTest {

    private static final ZoneId ZONE = ZoneId.of("Asia/Kolkata");

    private final AttendanceRepository attendances = mock(AttendanceRepository.class);
    private final VacancyAssignmentLookupService scheduleLookup = mock(VacancyAssignmentLookupService.class);
    private final VacancyAssignmentEndingService assignmentEnding = mock(VacancyAssignmentEndingService.class);
    private final AttendanceSettingService settingService = mock(AttendanceSettingService.class);
    private final FaceAuthService faceAuthService = mock(FaceAuthService.class);
    private final LeaveLookup leaveLookup = mock(LeaveLookup.class);
    private final PayrollSettingLookup payrollSettingLookup = mock(PayrollSettingLookup.class);
    private final VacancyPayTermsService vacancyPayTerms = mock(VacancyPayTermsService.class);
    private final PayrollCreditIngestionService payroll = mock(PayrollCreditIngestionService.class);
    private final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);

    private final UUID vacancyApplicationId = UUID.randomUUID();
    private final UUID vacancyId = UUID.randomUUID();
    private final UUID workerId = UUID.randomUUID();
    private final UUID companyId = UUID.randomUUID();

    private AttendanceService service(Clock clock) {
        // Needed for closeOutMissedDays's REQUIRES_NEW per-assignment transaction (see its own Javadoc) -
        // harmless for every other test here, which never reaches that code path.
        when(transactionManager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        return new AttendanceService(attendances, scheduleLookup, assignmentEnding, settingService, faceAuthService,
                leaveLookup, payrollSettingLookup, vacancyPayTerms, payroll, clock, transactionManager);
    }

    private static Clock clockAt(LocalDate date, LocalTime time) {
        return Clock.fixed(ZonedDateTime.of(date, time, ZONE).toInstant(), ZONE);
    }

    // ---- fixtures -----------------------------------------------------------------------------------

    /**
     * 9:00-18:00 shift, Sunday off, overtime allowed with a 1-hour minimum - the governing spec's own worked example.
     * The minimum is Overtime Pay's "starts after" hours from the vacancy's locked pay terms (step 1e), stubbed on
     * payroll's {@code VacancyPayTermsService}; {@code null} = no locked value.
     */
    private AssignmentFixture dayShiftAssignment() {
        return new AssignmentFixture();
    }

    private final class AssignmentFixture {
        boolean active = true;
        LocalTime shiftStart = LocalTime.of(9, 0);
        LocalTime shiftEnd = LocalTime.of(18, 0);
        Set<DayOfWeek> weekOffDays = Set.of(DayOfWeek.SUNDAY);
        boolean overtimeAllowed = true;
        Integer overtimeMinimumHours = 1;
        Integer trialPeriodDays;
        Integer trialPeriodHours;
        VacancyType vacancyType = VacancyType.DAILY;
        Instant assignmentStartedAt = Instant.parse("2026-11-01T00:00:00Z");
        LocalDate vacancyStartDate = LocalDate.of(2026, 11, 1);
        LocalDate vacancyEndDate = LocalDate.of(2027, 12, 31);

        VacancyAssignmentSummary build() {
            return new VacancyAssignmentSummary(vacancyApplicationId, vacancyId, workerId, companyId, active,
                    assignmentStartedAt, vacancyType, shiftStart, shiftEnd, weekOffDays, new BigDecimal("100.00"),
                    overtimeAllowed, PayoutFrequency.DAILY,
                    trialPeriodDays, trialPeriodHours, false, false, vacancyEndDate, null, null,
                    vacancyStartDate, null, null, 60, false);
        }

        void stub() {
            when(scheduleLookup.get(vacancyApplicationId)).thenReturn(build());
            when(vacancyPayTerms.overtimeStartsAfterHours(eq(vacancyId), any())).thenReturn(
                    overtimeMinimumHours == null ? OptionalInt.empty() : OptionalInt.of(overtimeMinimumHours));
        }
    }

    private AttendanceSettingView settings(int graceMinutes, ApprovalMode lateMode, ApprovalMode overtimeMode, ApprovalMode weekOffMode) {
        return new AttendanceSettingView(companyId, graceMinutes, lateMode, overtimeMode, weekOffMode, null, false);
    }

    private void stubDefaultSettings(int graceMinutes) {
        when(settingService.getEffective(eq(companyId), any())).thenReturn(
                settings(graceMinutes, ApprovalMode.AUTO, ApprovalMode.AUTO, ApprovalMode.AUTO));
    }

    private void stubMatchedFace() {
        when(faceAuthService.verify(eq(workerId), any(), anyString())).thenReturn(new FaceVerificationResult(true, 0.9));
    }

    private void stubSaveEchoesArgument() {
        when(attendances.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    // =================================================================================================
    // checkIn
    // =================================================================================================

    @Test
    void checkIn_whenAssignmentNotActive_throwsBusinessRuleException() {
        AssignmentFixture fixture = dayShiftAssignment();
        fixture.active = false;
        fixture.stub();

        assertThatThrownBy(() -> service(clockAt(LocalDate.of(2026, 12, 1), LocalTime.of(9, 0)))
                .checkIn(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("not currently active");
        verify(attendances, never()).save(any());
    }

    @Test
    void checkIn_whenAlreadyHasOpenPunch_throwsBusinessRuleException() {
        dayShiftAssignment().stub();
        when(attendances.existsByVacancyApplicationIdAndCheckOutAtIsNull(vacancyApplicationId)).thenReturn(true);

        assertThatThrownBy(() -> service(clockAt(LocalDate.of(2026, 12, 1), LocalTime.of(9, 0)))
                .checkIn(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("already has an open check-in");
        verify(attendances, never()).save(any());
    }

    @Test
    void checkIn_whenFaceNotMatched_throwsBusinessRuleException() {
        dayShiftAssignment().stub();
        when(faceAuthService.verify(eq(workerId), any(), anyString())).thenReturn(new FaceVerificationResult(false, 0.2));

        assertThatThrownBy(() -> service(clockAt(LocalDate.of(2026, 12, 1), LocalTime.of(9, 0)))
                .checkIn(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("Face verification failed");
        verify(attendances, never()).save(any());
    }

    @Test
    void checkIn_whenAttendanceAlreadyExistsForResolvedDate_throwsBusinessRuleException() {
        dayShiftAssignment().stub();
        stubMatchedFace();
        when(attendances.findByVacancyApplicationIdAndAttendanceDate(eq(vacancyApplicationId), any()))
                .thenReturn(Optional.of(mock(Attendance.class)));

        assertThatThrownBy(() -> service(clockAt(LocalDate.of(2026, 12, 1), LocalTime.of(9, 0)))
                .checkIn(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("already exists");
        verify(attendances, never()).save(any());
    }

    @Test
    void checkIn_atExactlyGraceDeadline_930_isNotLate_staysNotRequired() {
        dayShiftAssignment().stub();
        stubMatchedFace();
        stubDefaultSettings(30);
        when(settingService.getEffective(eq(companyId), any())).thenReturn(settings(30, ApprovalMode.MANUAL, ApprovalMode.AUTO, ApprovalMode.AUTO));
        stubSaveEchoesArgument();

        AttendanceFactView view = service(clockAt(LocalDate.of(2026, 12, 1), LocalTime.of(9, 30)))
                .checkIn(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);

        assertThat(view.approvalStatus()).isEqualTo(ApprovalStatus.NOT_REQUIRED);
        assertThat(view.status()).isEqualTo(AttendanceStatus.PRESENT);
    }

    @Test
    void checkIn_oneMinuteAfterGraceDeadline_931_isLate_routesToApprovalWhenManualMode() {
        dayShiftAssignment().stub();
        stubMatchedFace();
        when(settingService.getEffective(eq(companyId), any())).thenReturn(settings(30, ApprovalMode.MANUAL, ApprovalMode.AUTO, ApprovalMode.AUTO));
        stubSaveEchoesArgument();

        AttendanceFactView view = service(clockAt(LocalDate.of(2026, 12, 1), LocalTime.of(9, 31)))
                .checkIn(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);

        assertThat(view.approvalStatus()).isEqualTo(ApprovalStatus.PENDING_APPROVAL);
        assertThat(view.approvalReason()).isEqualTo(ApprovalReason.LATE_ARRIVAL_MANUAL_MODE);
    }

    @Test
    void checkIn_late_butAutoMode_staysNotRequired() {
        dayShiftAssignment().stub();
        stubMatchedFace();
        when(settingService.getEffective(eq(companyId), any())).thenReturn(settings(30, ApprovalMode.AUTO, ApprovalMode.AUTO, ApprovalMode.AUTO));
        stubSaveEchoesArgument();

        AttendanceFactView view = service(clockAt(LocalDate.of(2026, 12, 1), LocalTime.of(9, 31)))
                .checkIn(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);

        assertThat(view.approvalStatus()).isEqualTo(ApprovalStatus.NOT_REQUIRED);
    }

    @Test
    void checkIn_nightShift_beforeShiftEnd_belongsToYesterday() {
        AssignmentFixture fixture = dayShiftAssignment();
        fixture.shiftStart = LocalTime.of(22, 0);
        fixture.shiftEnd = LocalTime.of(6, 0);
        fixture.stub();
        stubMatchedFace();
        stubDefaultSettings(30);
        stubSaveEchoesArgument();

        AttendanceFactView view = service(clockAt(LocalDate.of(2026, 12, 2), LocalTime.of(2, 0)))
                .checkIn(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);

        assertThat(view.attendanceDate()).isEqualTo(LocalDate.of(2026, 12, 1));
    }

    @Test
    void checkIn_nightShift_afterShiftStart_belongsToToday() {
        AssignmentFixture fixture = dayShiftAssignment();
        fixture.shiftStart = LocalTime.of(22, 0);
        fixture.shiftEnd = LocalTime.of(6, 0);
        fixture.stub();
        stubMatchedFace();
        stubDefaultSettings(30);
        stubSaveEchoesArgument();

        AttendanceFactView view = service(clockAt(LocalDate.of(2026, 12, 1), LocalTime.of(22, 15)))
                .checkIn(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);

        assertThat(view.attendanceDate()).isEqualTo(LocalDate.of(2026, 12, 1));
    }

    @Test
    void checkIn_dayShift_alwaysBelongsToToday_neverCrossesMidnight() {
        dayShiftAssignment().stub();
        stubMatchedFace();
        stubDefaultSettings(30);
        stubSaveEchoesArgument();

        AttendanceFactView view = service(clockAt(LocalDate.of(2026, 12, 1), LocalTime.of(8, 0)))
                .checkIn(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);

        assertThat(view.attendanceDate()).isEqualTo(LocalDate.of(2026, 12, 1));
    }

    @Test
    void checkIn_weekOffWork_manualMode_routesToApproval() {
        dayShiftAssignment().stub(); // Sunday is the week-off day
        stubMatchedFace();
        when(settingService.getEffective(eq(companyId), any())).thenReturn(settings(30, ApprovalMode.AUTO, ApprovalMode.AUTO, ApprovalMode.MANUAL));
        stubSaveEchoesArgument();

        // 2026-12-06 is a Sunday
        AttendanceFactView view = service(clockAt(LocalDate.of(2026, 12, 6), LocalTime.of(9, 0)))
                .checkIn(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);

        assertThat(view.approvalStatus()).isEqualTo(ApprovalStatus.PENDING_APPROVAL);
        assertThat(view.approvalReason()).isEqualTo(ApprovalReason.WEEK_OFF_WORK_MANUAL_MODE);
    }

    @Test
    void checkIn_happyPath_storesGpsAndFaceFactsAndMarksOnlinePunchPresent() {
        dayShiftAssignment().stub();
        stubMatchedFace();
        stubDefaultSettings(30);
        stubSaveEchoesArgument();

        AttendanceFactView view = service(clockAt(LocalDate.of(2026, 12, 1), LocalTime.of(9, 0)))
                .checkIn(vacancyApplicationId, new byte[]{1}, "image/jpeg", 12.9, 77.6, true, "device-1");

        assertThat(view.status()).isEqualTo(AttendanceStatus.PRESENT);
        assertThat(view.checkInLatitude()).isEqualTo(12.9);
        assertThat(view.checkInLongitude()).isEqualTo(77.6);
        assertThat(view.checkInMockLocation()).isTrue();
        assertThat(view.checkInDeviceId()).isEqualTo("device-1");
        assertThat(view.checkInFaceVerified()).isTrue();
        assertThat(view.checkInFaceScore()).isEqualTo(0.9);
    }

    // =================================================================================================
    // checkOut - the governing spec's own worked example: shift 9:00-18:00, grace 30 min
    // =================================================================================================

    private Attendance openPunch(LocalDate attendanceDate, Instant checkInAt) {
        return new Attendance(vacancyApplicationId, attendanceDate, checkInAt, null, null, false, null, true, 0.9);
    }

    private void stubOpenPunch(Attendance fact) {
        when(attendances.findOpenPunchForUpdate(vacancyApplicationId)).thenReturn(Optional.of(fact));
    }

    @Test
    void checkOut_whenNoOpenPunch_throwsBusinessRuleException() {
        dayShiftAssignment().stub();
        when(attendances.findOpenPunchForUpdate(vacancyApplicationId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service(clockAt(LocalDate.of(2026, 12, 1), LocalTime.of(18, 0)))
                .checkOut(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("No open check-in");
    }

    @Test
    void checkOut_whenFaceNotMatched_throwsBusinessRuleException() {
        dayShiftAssignment().stub();
        stubOpenPunch(openPunch(LocalDate.of(2026, 12, 1), Instant.parse("2026-12-01T03:30:00Z")));
        when(faceAuthService.verify(eq(workerId), any(), anyString())).thenReturn(new FaceVerificationResult(false, 0.1));

        assertThatThrownBy(() -> service(clockAt(LocalDate.of(2026, 12, 1), LocalTime.of(18, 0)))
                .checkOut(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("Face verification failed");
    }

    @Test
    void checkOut_exactlyAtScheduledEnd_1800_noOvertimeRecorded() {
        dayShiftAssignment().stub();
        stubOpenPunch(openPunch(LocalDate.of(2026, 12, 1), Instant.parse("2026-12-01T03:30:00Z")));
        stubMatchedFace();
        stubDefaultSettings(30);
        stubSaveEchoesArgument();

        AttendanceFactView view = service(clockAt(LocalDate.of(2026, 12, 1), LocalTime.of(18, 0)))
                .checkOut(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);

        assertThat(view.overtimeMinutes()).isNull();
        assertThat(view.approvalStatus()).isEqualTo(ApprovalStatus.NOT_REQUIRED);
    }

    @Test
    void checkOut_leavingBeforeScheduledEnd_1700_noOvertimeNoGrace() {
        dayShiftAssignment().stub();
        stubOpenPunch(openPunch(LocalDate.of(2026, 12, 1), Instant.parse("2026-12-01T03:30:00Z")));
        stubMatchedFace();
        stubDefaultSettings(30);
        stubSaveEchoesArgument();

        AttendanceFactView view = service(clockAt(LocalDate.of(2026, 12, 1), LocalTime.of(17, 0)))
                .checkOut(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);

        assertThat(view.overtimeMinutes()).isNull();
    }

    @Test
    void checkOut_withinGraceAfterEnd_1815_noOvertime() {
        dayShiftAssignment().stub();
        stubOpenPunch(openPunch(LocalDate.of(2026, 12, 1), Instant.parse("2026-12-01T03:30:00Z")));
        stubMatchedFace();
        stubDefaultSettings(30);
        stubSaveEchoesArgument();

        AttendanceFactView view = service(clockAt(LocalDate.of(2026, 12, 1), LocalTime.of(18, 15)))
                .checkOut(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);

        assertThat(view.overtimeMinutes()).isNull();
    }

    @Test
    void checkOut_exactlyAtGraceBoundary_1830_stillNoOvertime() {
        dayShiftAssignment().stub();
        stubOpenPunch(openPunch(LocalDate.of(2026, 12, 1), Instant.parse("2026-12-01T03:30:00Z")));
        stubMatchedFace();
        stubDefaultSettings(30);
        stubSaveEchoesArgument();

        AttendanceFactView view = service(clockAt(LocalDate.of(2026, 12, 1), LocalTime.of(18, 30)))
                .checkOut(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);

        assertThat(view.overtimeMinutes()).isNull();
    }

    @Test
    void checkOut_oneMinutePastGrace_1831_belowOvertimeThreshold_stillPaidToScheduledEnd_noOvertimeRecorded() {
        dayShiftAssignment().stub(); // overtimeMinimumHours = 1 (60 min); only 31 min past end
        stubOpenPunch(openPunch(LocalDate.of(2026, 12, 1), Instant.parse("2026-12-01T03:30:00Z")));
        stubMatchedFace();
        stubDefaultSettings(30);
        stubSaveEchoesArgument();

        AttendanceFactView view = service(clockAt(LocalDate.of(2026, 12, 1), LocalTime.of(18, 31)))
                .checkOut(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);

        assertThat(view.overtimeMinutes()).isNull();
        assertThat(view.approvalStatus()).isEqualTo(ApprovalStatus.NOT_REQUIRED);
    }

    @Test
    void checkOut_overtimeThresholdNotYetMet_59Minutes_noOvertimeRecorded() {
        dayShiftAssignment().stub();
        stubOpenPunch(openPunch(LocalDate.of(2026, 12, 1), Instant.parse("2026-12-01T03:30:00Z")));
        stubMatchedFace();
        stubDefaultSettings(30);
        stubSaveEchoesArgument();

        AttendanceFactView view = service(clockAt(LocalDate.of(2026, 12, 1), LocalTime.of(18, 59)))
                .checkOut(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);

        assertThat(view.overtimeMinutes()).isNull();
    }

    @Test
    void checkOut_overtimeThresholdExactlyMet_60Minutes_recordsFullActualOvertime() {
        dayShiftAssignment().stub();
        stubOpenPunch(openPunch(LocalDate.of(2026, 12, 1), Instant.parse("2026-12-01T03:30:00Z")));
        stubMatchedFace();
        stubDefaultSettings(30);
        stubSaveEchoesArgument();

        AttendanceFactView view = service(clockAt(LocalDate.of(2026, 12, 1), LocalTime.of(19, 0)))
                .checkOut(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);

        assertThat(view.overtimeMinutes()).isEqualTo(60);
    }

    @Test
    void checkOut_threshold_isTheLockedStartsAfterHours_onTheAttendanceDate() {
        AssignmentFixture fixture = dayShiftAssignment();
        fixture.overtimeMinimumHours = 2; // locked "starts after" 2 h: 60 min past end is not overtime
        fixture.stub();
        stubOpenPunch(openPunch(LocalDate.of(2026, 12, 1), Instant.parse("2026-12-01T03:30:00Z")));
        stubMatchedFace();
        stubDefaultSettings(30);
        stubSaveEchoesArgument();

        AttendanceFactView view = service(clockAt(LocalDate.of(2026, 12, 1), LocalTime.of(19, 0)))
                .checkOut(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);

        assertThat(view.overtimeMinutes()).isNull();
        verify(vacancyPayTerms).overtimeStartsAfterHours(vacancyId, LocalDate.of(2026, 12, 1));
    }

    @Test
    void checkOut_noLockedOvertimeTerms_overtimeNeverApplies() {
        AssignmentFixture fixture = dayShiftAssignment();
        fixture.overtimeMinimumHours = null; // no Overtime Pay locked for the vacancy
        fixture.stub();
        stubOpenPunch(openPunch(LocalDate.of(2026, 12, 1), Instant.parse("2026-12-01T03:30:00Z")));
        stubMatchedFace();
        stubDefaultSettings(30);
        stubSaveEchoesArgument();

        AttendanceFactView view = service(clockAt(LocalDate.of(2026, 12, 1), LocalTime.of(21, 0)))
                .checkOut(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);

        assertThat(view.overtimeMinutes()).isNull();
    }

    @Test
    void checkOut_wellPastOvertimeThreshold_recordsFullActualNotJustMinimum() {
        dayShiftAssignment().stub();
        stubOpenPunch(openPunch(LocalDate.of(2026, 12, 1), Instant.parse("2026-12-01T03:30:00Z")));
        stubMatchedFace();
        stubDefaultSettings(30);
        stubSaveEchoesArgument();

        // 2 hours 30 minutes past scheduled end (150 minutes), well past the 60-minute minimum
        AttendanceFactView view = service(clockAt(LocalDate.of(2026, 12, 1), LocalTime.of(20, 30)))
                .checkOut(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);

        assertThat(view.overtimeMinutes()).isEqualTo(150);
    }

    @Test
    void checkOut_afterACheckInLaterThanTheShiftEnd_countsOvertimeFromTheCheckIn() {
        dayShiftAssignment().stub();
        // In at 19:00 IST (13:30 UTC), an hour after the 18:00 shift end.
        stubOpenPunch(openPunch(LocalDate.of(2026, 12, 1), Instant.parse("2026-12-01T13:30:00Z")));
        stubMatchedFace();
        stubDefaultSettings(30);
        stubSaveEchoesArgument();

        // Out at 21:00: 180 minutes after the shift end, but only the 120 after the check-in were worked.
        AttendanceFactView view = service(clockAt(LocalDate.of(2026, 12, 1), LocalTime.of(21, 0)))
                .checkOut(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);

        assertThat(view.overtimeMinutes()).isEqualTo(120);
    }

    @Test
    void checkOut_overtimeApplies_manualMode_routesToApproval() {
        dayShiftAssignment().stub();
        stubOpenPunch(openPunch(LocalDate.of(2026, 12, 1), Instant.parse("2026-12-01T03:30:00Z")));
        stubMatchedFace();
        when(settingService.getEffective(eq(companyId), any())).thenReturn(settings(30, ApprovalMode.AUTO, ApprovalMode.MANUAL, ApprovalMode.AUTO));
        stubSaveEchoesArgument();

        AttendanceFactView view = service(clockAt(LocalDate.of(2026, 12, 1), LocalTime.of(19, 0)))
                .checkOut(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);

        assertThat(view.approvalStatus()).isEqualTo(ApprovalStatus.PENDING_APPROVAL);
        assertThat(view.approvalReason()).isEqualTo(ApprovalReason.OVERTIME_MANUAL_MODE);
    }

    @Test
    void checkOut_overtimeApplies_autoMode_doesNotRouteToApproval() {
        dayShiftAssignment().stub();
        stubOpenPunch(openPunch(LocalDate.of(2026, 12, 1), Instant.parse("2026-12-01T03:30:00Z")));
        stubMatchedFace();
        stubDefaultSettings(30);
        stubSaveEchoesArgument();

        AttendanceFactView view = service(clockAt(LocalDate.of(2026, 12, 1), LocalTime.of(19, 0)))
                .checkOut(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);

        assertThat(view.approvalStatus()).isEqualTo(ApprovalStatus.NOT_REQUIRED);
    }

    @Test
    void checkOut_overtimeNotAllowedByVacancy_neverAppliesRegardlessOfTimePast() {
        AssignmentFixture fixture = dayShiftAssignment();
        fixture.overtimeAllowed = false;
        fixture.stub();
        stubOpenPunch(openPunch(LocalDate.of(2026, 12, 1), Instant.parse("2026-12-01T03:30:00Z")));
        stubMatchedFace();
        stubDefaultSettings(30);
        stubSaveEchoesArgument();

        AttendanceFactView view = service(clockAt(LocalDate.of(2026, 12, 1), LocalTime.of(21, 0)))
                .checkOut(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);

        assertThat(view.overtimeMinutes()).isNull();
    }

    @Test
    void checkOut_alreadyPendingFromCheckIn_overtimeDoesNotOverwriteApprovalReason() {
        dayShiftAssignment().stub();
        Attendance fact = openPunch(LocalDate.of(2026, 12, 1), Instant.parse("2026-12-01T04:05:00Z")); // 9:35 IST - late
        fact.routeToApproval(ApprovalReason.LATE_ARRIVAL_MANUAL_MODE);
        stubOpenPunch(fact);
        stubMatchedFace();
        when(settingService.getEffective(eq(companyId), any())).thenReturn(settings(30, ApprovalMode.MANUAL, ApprovalMode.MANUAL, ApprovalMode.AUTO));
        stubSaveEchoesArgument();

        AttendanceFactView view = service(clockAt(LocalDate.of(2026, 12, 1), LocalTime.of(19, 0)))
                .checkOut(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);

        assertThat(view.approvalReason()).isEqualTo(ApprovalReason.LATE_ARRIVAL_MANUAL_MODE);
        assertThat(view.overtimeMinutes()).isEqualTo(60); // overtime is still recorded, just doesn't re-route
    }

    // =================================================================================================
    // closeOutMissedDays
    // =================================================================================================

    private void stubNoRowsYet() {
        when(attendances.findLatestAttendanceDate(vacancyApplicationId)).thenReturn(Optional.empty());
    }

    /** Payroll has credited the assignment through {@code date}: the close-out scan starts the day after. */
    private void stubCreditedThrough(LocalDate date) {
        when(payroll.latestCreditDate(vacancyApplicationId)).thenReturn(Optional.of(date));
    }

    @Test
    void closeOutMissedDays_skipsAssignmentNoLongerActive() {
        AssignmentFixture fixture = dayShiftAssignment();
        fixture.active = false;
        when(scheduleLookup.findActiveAssignmentIds()).thenReturn(List.of(vacancyApplicationId));
        when(scheduleLookup.get(vacancyApplicationId)).thenReturn(fixture.build());

        int created = service(clockAt(LocalDate.of(2026, 12, 3), LocalTime.of(0, 0))).closeOutMissedDays();

        assertThat(created).isEqualTo(0);
        verify(attendances, never()).save(any());
    }

    @Test
    void closeOutMissedDays_createsAbsentUnexcused_whenNoLeaveAndNoPunch() {
        AssignmentFixture fixture = dayShiftAssignment();
        fixture.assignmentStartedAt = Instant.parse("2026-11-01T00:00:00Z");
        when(scheduleLookup.findActiveAssignmentIds()).thenReturn(List.of(vacancyApplicationId));
        when(scheduleLookup.get(vacancyApplicationId)).thenReturn(fixture.build());
        // Already has a row for 2026-12-01 (day 1) - only 2026-12-02 is missing, and it is not a Sunday.
        when(attendances.findLatestAttendanceDate(vacancyApplicationId)).thenReturn(Optional.of(LocalDate.of(2026, 12, 1)));
        stubCreditedThrough(LocalDate.of(2026, 12, 1));
        when(attendances.findByVacancyApplicationIdAndAttendanceDate(vacancyApplicationId, LocalDate.of(2026, 12, 2)))
                .thenReturn(Optional.empty());
        when(leaveLookup.hasApprovedOrPendingLeave(vacancyApplicationId, LocalDate.of(2026, 12, 2))).thenReturn(false);
        when(payrollSettingLookup.getNumber(eq(PayrollSettingKey.AUTO_EXIT_ABSENCE_DAYS), any())).thenReturn(new BigDecimal("3"));
        when(attendances.findByVacancyApplicationIdOrderByAttendanceDateDesc(eq(vacancyApplicationId), any()))
                .thenReturn(List.of(mock(Attendance.class))); // only 1 row on file, not 3 -> no auto-exit
        stubSaveEchoesArgument();

        int created = service(clockAt(LocalDate.of(2026, 12, 3), LocalTime.of(0, 0))).closeOutMissedDays();

        assertThat(created).isEqualTo(1);
        verify(attendances).save(org.mockito.ArgumentMatchers.argThat(f ->
                f.getAttendanceDate().equals(LocalDate.of(2026, 12, 2)) && f.getStatus() == AttendanceStatus.ABSENT_UNEXCUSED));
        verify(assignmentEnding, never()).endAssignment(any(), any(), any());
    }

    /**
     * Regression test for a real bug: a stale assignment id (ended between the active-id snapshot and
     * this per-id lookup, throwing {@code ResourceNotFoundException}) earlier in the same run used to be
     * able to poison the run's one shared transaction and silently discard every OTHER assignment's
     * already-created rows too - not just skip the stale one, despite this test only being able to observe
     * the loop-continuation half of that fix (the per-assignment {@code REQUIRES_NEW} isolation itself
     * needs a real transaction manager, not this pure-Mockito setup, to actually exercise - see
     * {@link #closeOutMissedDays} own Javadoc for the full mechanism).
     */
    @Test
    void closeOutMissedDays_oneAssignmentStale_stillProcessesTheOthersInTheSameRun() {
        UUID staleAssignmentId = UUID.randomUUID();
        when(scheduleLookup.findActiveAssignmentIds()).thenReturn(List.of(staleAssignmentId, vacancyApplicationId));
        when(scheduleLookup.get(staleAssignmentId)).thenThrow(new ResourceNotFoundException("Vacancy assignment not found"));

        AssignmentFixture fixture = dayShiftAssignment();
        fixture.assignmentStartedAt = Instant.parse("2026-11-01T00:00:00Z");
        when(scheduleLookup.get(vacancyApplicationId)).thenReturn(fixture.build());
        when(attendances.findLatestAttendanceDate(vacancyApplicationId)).thenReturn(Optional.of(LocalDate.of(2026, 12, 1)));
        stubCreditedThrough(LocalDate.of(2026, 12, 1));
        when(attendances.findByVacancyApplicationIdAndAttendanceDate(vacancyApplicationId, LocalDate.of(2026, 12, 2)))
                .thenReturn(Optional.empty());
        when(leaveLookup.hasApprovedOrPendingLeave(vacancyApplicationId, LocalDate.of(2026, 12, 2))).thenReturn(false);
        when(payrollSettingLookup.getNumber(eq(PayrollSettingKey.AUTO_EXIT_ABSENCE_DAYS), any())).thenReturn(new BigDecimal("3"));
        when(attendances.findByVacancyApplicationIdOrderByAttendanceDateDesc(eq(vacancyApplicationId), any()))
                .thenReturn(List.of(mock(Attendance.class)));
        stubSaveEchoesArgument();

        int created = service(clockAt(LocalDate.of(2026, 12, 3), LocalTime.of(0, 0))).closeOutMissedDays();

        assertThat(created).isEqualTo(1);
        verify(attendances).save(org.mockito.ArgumentMatchers.argThat(f ->
                f.getAttendanceDate().equals(LocalDate.of(2026, 12, 2)) && f.getStatus() == AttendanceStatus.ABSENT_UNEXCUSED));
    }

    /** Since step 1f the close-out is a sweep's first step: any error in one assignment is logged, the rest go on. */
    @Test
    void closeOutMissedDays_oneAssignmentFailsWithAnyError_stillProcessesTheOthers() {
        UUID failingAssignmentId = UUID.randomUUID();
        when(scheduleLookup.findActiveAssignmentIds()).thenReturn(List.of(failingAssignmentId, vacancyApplicationId));
        when(scheduleLookup.get(failingAssignmentId)).thenThrow(new IllegalStateException("setting missing"));
        when(scheduleLookup.get(vacancyApplicationId)).thenReturn(dayShiftAssignment().build());
        when(attendances.findLatestAttendanceDate(vacancyApplicationId)).thenReturn(Optional.of(LocalDate.of(2026, 12, 1)));
        stubCreditedThrough(LocalDate.of(2026, 12, 1));
        when(attendances.findByVacancyApplicationIdAndAttendanceDate(vacancyApplicationId, LocalDate.of(2026, 12, 2)))
                .thenReturn(Optional.empty());
        when(leaveLookup.hasApprovedOrPendingLeave(vacancyApplicationId, LocalDate.of(2026, 12, 2))).thenReturn(false);
        when(payrollSettingLookup.getNumber(eq(PayrollSettingKey.AUTO_EXIT_ABSENCE_DAYS), any())).thenReturn(new BigDecimal("3"));
        when(attendances.findByVacancyApplicationIdOrderByAttendanceDateDesc(eq(vacancyApplicationId), any()))
                .thenReturn(List.of(mock(Attendance.class)));
        stubSaveEchoesArgument();

        int created = service(clockAt(LocalDate.of(2026, 12, 3), LocalTime.of(0, 0))).closeOutMissedDays();

        assertThat(created).isEqualTo(1);
        verify(attendances).save(org.mockito.ArgumentMatchers.argThat(f ->
                f.getAttendanceDate().equals(LocalDate.of(2026, 12, 2)) && f.getStatus() == AttendanceStatus.ABSENT_UNEXCUSED));
    }

    /**
     * Step 1f review: a working day missed BEFORE a later check-in still gets its absence. The scan starts after
     * payroll's latest credit (Mon 30 Nov), not after the newest row (Wed 2 Dec), so Tue 1 Dec is closed out - before
     * the fix it was skipped for ever and the payroll walk waited at it. The later PRESENT row means no auto-exit.
     */
    @Test
    void closeOutMissedDays_aMissedDayBehindALaterCheckIn_isStillClosedOut() {
        AssignmentFixture fixture = dayShiftAssignment();
        when(scheduleLookup.findActiveAssignmentIds()).thenReturn(List.of(vacancyApplicationId));
        when(scheduleLookup.get(vacancyApplicationId)).thenReturn(fixture.build());
        stubCreditedThrough(LocalDate.of(2026, 11, 30));
        when(attendances.findLatestAttendanceDate(vacancyApplicationId)).thenReturn(Optional.of(LocalDate.of(2026, 12, 2)));
        when(attendances.findAttendanceDatesBetween(vacancyApplicationId, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 2)))
                .thenReturn(List.of(LocalDate.of(2026, 12, 2)));
        when(attendances.findByVacancyApplicationIdAndAttendanceDate(vacancyApplicationId, LocalDate.of(2026, 12, 1)))
                .thenReturn(Optional.empty());
        when(leaveLookup.hasApprovedOrPendingLeave(vacancyApplicationId, LocalDate.of(2026, 12, 1))).thenReturn(false);
        when(payrollSettingLookup.getNumber(eq(PayrollSettingKey.AUTO_EXIT_ABSENCE_DAYS), any())).thenReturn(new BigDecimal("3"));
        Attendance wednesday = new Attendance(vacancyApplicationId, LocalDate.of(2026, 12, 2), AttendanceStatus.PRESENT);
        Attendance tuesday = new Attendance(vacancyApplicationId, LocalDate.of(2026, 12, 1), AttendanceStatus.ABSENT_UNEXCUSED);
        Attendance monday = new Attendance(vacancyApplicationId, LocalDate.of(2026, 11, 30), AttendanceStatus.PRESENT);
        when(attendances.findByVacancyApplicationIdOrderByAttendanceDateDesc(eq(vacancyApplicationId), any()))
                .thenReturn(List.of(wednesday, tuesday, monday));
        stubSaveEchoesArgument();

        int created = service(clockAt(LocalDate.of(2026, 12, 3), LocalTime.of(0, 0))).closeOutMissedDays();

        assertThat(created).isEqualTo(1);
        verify(attendances, times(1)).save(any());
        verify(attendances).save(org.mockito.ArgumentMatchers.argThat(f ->
                f.getAttendanceDate().equals(LocalDate.of(2026, 12, 1)) && f.getStatus() == AttendanceStatus.ABSENT_UNEXCUSED));
        verify(assignmentEnding, never()).endAssignment(any(), any(), any());
    }

    /**
     * Step 1f review: a missed first day is a day-1 no-show only while the worker has no row at all. Here the worker
     * first came on day 2, so day 1 is an ordinary absence and the assignment goes on.
     */
    @Test
    void closeOutMissedDays_aMissedFirstDayWithALaterRow_isAnOrdinaryAbsence_notADay1NoShow() {
        AssignmentFixture fixture = dayShiftAssignment();
        fixture.assignmentStartedAt = Instant.parse("2026-12-01T00:00:00Z"); // Tue 1 Dec
        fixture.vacancyStartDate = LocalDate.of(2026, 12, 1);
        when(scheduleLookup.findActiveAssignmentIds()).thenReturn(List.of(vacancyApplicationId));
        when(scheduleLookup.get(vacancyApplicationId)).thenReturn(fixture.build());
        // Nothing credited yet; the worker's only row is Wed 2 Dec.
        when(attendances.findLatestAttendanceDate(vacancyApplicationId)).thenReturn(Optional.of(LocalDate.of(2026, 12, 2)));
        when(attendances.findAttendanceDatesBetween(vacancyApplicationId, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 2)))
                .thenReturn(List.of(LocalDate.of(2026, 12, 2)));
        when(attendances.findByVacancyApplicationIdAndAttendanceDate(vacancyApplicationId, LocalDate.of(2026, 12, 1)))
                .thenReturn(Optional.empty());
        when(leaveLookup.hasApprovedOrPendingLeave(vacancyApplicationId, LocalDate.of(2026, 12, 1))).thenReturn(false);
        when(payrollSettingLookup.getNumber(eq(PayrollSettingKey.AUTO_EXIT_ABSENCE_DAYS), any())).thenReturn(new BigDecimal("3"));
        when(attendances.findByVacancyApplicationIdOrderByAttendanceDateDesc(eq(vacancyApplicationId), any()))
                .thenReturn(List.of(new Attendance(vacancyApplicationId, LocalDate.of(2026, 12, 2), AttendanceStatus.PRESENT),
                        new Attendance(vacancyApplicationId, LocalDate.of(2026, 12, 1), AttendanceStatus.ABSENT_UNEXCUSED)));
        stubSaveEchoesArgument();

        int created = service(clockAt(LocalDate.of(2026, 12, 3), LocalTime.of(0, 0))).closeOutMissedDays();

        assertThat(created).isEqualTo(1);
        verify(attendances).save(org.mockito.ArgumentMatchers.argThat(f ->
                f.getAttendanceDate().equals(LocalDate.of(2026, 12, 1)) && f.getStatus() == AttendanceStatus.ABSENT_UNEXCUSED));
        verify(assignmentEnding, never()).endAssignment(any(), any(), any());
    }

    @Test
    void closeOutMissedDays_createsAbsentExcused_whenLeaveCovers() {
        AssignmentFixture fixture = dayShiftAssignment();
        when(scheduleLookup.findActiveAssignmentIds()).thenReturn(List.of(vacancyApplicationId));
        when(scheduleLookup.get(vacancyApplicationId)).thenReturn(fixture.build());
        when(attendances.findLatestAttendanceDate(vacancyApplicationId)).thenReturn(Optional.of(LocalDate.of(2026, 12, 1)));
        stubCreditedThrough(LocalDate.of(2026, 12, 1));
        when(attendances.findByVacancyApplicationIdAndAttendanceDate(vacancyApplicationId, LocalDate.of(2026, 12, 2)))
                .thenReturn(Optional.empty());
        when(leaveLookup.hasApprovedOrPendingLeave(vacancyApplicationId, LocalDate.of(2026, 12, 2))).thenReturn(true);
        stubSaveEchoesArgument();

        service(clockAt(LocalDate.of(2026, 12, 3), LocalTime.of(0, 0))).closeOutMissedDays();

        verify(attendances).save(org.mockito.ArgumentMatchers.argThat(f -> f.getStatus() == AttendanceStatus.ABSENT_EXCUSED));
        verify(assignmentEnding, never()).endAssignment(any(), any(), any());
    }

    @Test
    void closeOutMissedDays_skipsConfiguredWeekOffDays() {
        AssignmentFixture fixture = dayShiftAssignment(); // Sunday is week-off
        when(scheduleLookup.findActiveAssignmentIds()).thenReturn(List.of(vacancyApplicationId));
        when(scheduleLookup.get(vacancyApplicationId)).thenReturn(fixture.build());
        // Last row 2026-12-05 (Saturday); 2026-12-06 is a Sunday (week-off, skip); boundary = 2026-12-06.
        when(attendances.findLatestAttendanceDate(vacancyApplicationId)).thenReturn(Optional.of(LocalDate.of(2026, 12, 5)));
        stubCreditedThrough(LocalDate.of(2026, 12, 5));
        stubSaveEchoesArgument();

        int created = service(clockAt(LocalDate.of(2026, 12, 7), LocalTime.of(0, 0))).closeOutMissedDays();

        assertThat(created).isEqualTo(0);
        verify(attendances, never()).save(any());
    }

    @Test
    void closeOutMissedDays_day1NoShow_endsAssignmentImmediately_notWaitingForThreeDays() {
        AssignmentFixture fixture = dayShiftAssignment();
        fixture.assignmentStartedAt = Instant.parse("2026-12-01T00:00:00Z"); // 2026-12-01, a Tuesday - not a week-off day
        when(scheduleLookup.findActiveAssignmentIds()).thenReturn(List.of(vacancyApplicationId));
        when(scheduleLookup.get(vacancyApplicationId)).thenReturn(fixture.build());
        stubNoRowsYet();
        when(attendances.findByVacancyApplicationIdAndAttendanceDate(vacancyApplicationId, LocalDate.of(2026, 12, 1)))
                .thenReturn(Optional.empty());
        when(leaveLookup.hasApprovedOrPendingLeave(vacancyApplicationId, LocalDate.of(2026, 12, 1))).thenReturn(false);
        stubSaveEchoesArgument();

        service(clockAt(LocalDate.of(2026, 12, 2), LocalTime.of(0, 0))).closeOutMissedDays();

        verify(assignmentEnding).endAssignment(vacancyId, workerId, AssignmentEndedReason.DAY1_NO_SHOW);
        verify(assignmentEnding, never()).endAssignment(any(), any(), eq(AssignmentEndedReason.AUTO_EXIT_ABSENCE));
    }

    /**
     * Payroll redesign step 1f: a worker assigned before the vacancy starts is not absent before it starts. The walk
     * begins on the vacancy's start date, and day 1 (the day-1 no-show check) is the vacancy's first working day.
     */
    @Test
    void closeOutMissedDays_workerAssignedBeforeTheVacancyStarts_beginsOnTheVacancyStartDate() {
        AssignmentFixture fixture = dayShiftAssignment();
        fixture.assignmentStartedAt = Instant.parse("2026-11-25T00:00:00Z"); // assigned Wed 25 Nov
        fixture.vacancyStartDate = LocalDate.of(2026, 12, 1);                // the vacancy starts Tue 1 Dec
        when(scheduleLookup.findActiveAssignmentIds()).thenReturn(List.of(vacancyApplicationId));
        when(scheduleLookup.get(vacancyApplicationId)).thenReturn(fixture.build());
        stubNoRowsYet();
        when(attendances.findByVacancyApplicationIdAndAttendanceDate(eq(vacancyApplicationId), any()))
                .thenReturn(Optional.empty());
        when(leaveLookup.hasApprovedOrPendingLeave(eq(vacancyApplicationId), any())).thenReturn(false);
        stubSaveEchoesArgument();

        int created = service(clockAt(LocalDate.of(2026, 12, 2), LocalTime.of(0, 0))).closeOutMissedDays();

        assertThat(created).isEqualTo(1);
        verify(attendances, times(1)).save(any());
        verify(attendances).save(org.mockito.ArgumentMatchers.argThat(f ->
                f.getAttendanceDate().equals(LocalDate.of(2026, 12, 1)) && f.getStatus() == AttendanceStatus.ABSENT_UNEXCUSED));
        verify(assignmentEnding).endAssignment(vacancyId, workerId, AssignmentEndedReason.DAY1_NO_SHOW);
    }

    /** Rows recorded before the vacancy starts (an early check-in) never pull the walk back before its start date. */
    @Test
    void closeOutMissedDays_rowBeforeTheVacancyStarts_stillResumesNoEarlierThanTheVacancyStartDate() {
        AssignmentFixture fixture = dayShiftAssignment();
        fixture.assignmentStartedAt = Instant.parse("2026-11-25T00:00:00Z");
        fixture.vacancyStartDate = LocalDate.of(2026, 12, 1);
        when(scheduleLookup.findActiveAssignmentIds()).thenReturn(List.of(vacancyApplicationId));
        when(scheduleLookup.get(vacancyApplicationId)).thenReturn(fixture.build());
        // The worker checked in on Fri 27 Nov; Sat 28th and Mon 30th are before the vacancy starts.
        when(attendances.findLatestAttendanceDate(vacancyApplicationId)).thenReturn(Optional.of(LocalDate.of(2026, 11, 27)));
        when(attendances.findByVacancyApplicationIdAndAttendanceDate(eq(vacancyApplicationId), any()))
                .thenReturn(Optional.empty());
        when(leaveLookup.hasApprovedOrPendingLeave(eq(vacancyApplicationId), any())).thenReturn(false);
        when(payrollSettingLookup.getNumber(eq(PayrollSettingKey.AUTO_EXIT_ABSENCE_DAYS), any())).thenReturn(new BigDecimal("3"));
        when(attendances.findByVacancyApplicationIdOrderByAttendanceDateDesc(eq(vacancyApplicationId), any()))
                .thenReturn(List.of(mock(Attendance.class))); // not 3 rows -> no auto-exit
        stubSaveEchoesArgument();

        int created = service(clockAt(LocalDate.of(2026, 12, 2), LocalTime.of(0, 0))).closeOutMissedDays();

        assertThat(created).isEqualTo(1);
        verify(attendances, times(1)).save(any());
        verify(attendances).save(org.mockito.ArgumentMatchers.argThat(f ->
                f.getAttendanceDate().equals(LocalDate.of(2026, 12, 1)) && f.getStatus() == AttendanceStatus.ABSENT_UNEXCUSED));
        verify(assignmentEnding, never()).endAssignment(any(), any(), any());
    }

    @Test
    void closeOutMissedDays_thirdConsecutiveAbsentUnexcused_triggersAutoExit() {
        AssignmentFixture fixture = dayShiftAssignment();
        fixture.assignmentStartedAt = Instant.parse("2026-11-01T00:00:00Z");
        when(scheduleLookup.findActiveAssignmentIds()).thenReturn(List.of(vacancyApplicationId));
        when(scheduleLookup.get(vacancyApplicationId)).thenReturn(fixture.build());
        // Day 1 (2026-12-01) was already recorded present/absent previously - resume from 2026-12-02 only.
        when(attendances.findLatestAttendanceDate(vacancyApplicationId)).thenReturn(Optional.of(LocalDate.of(2026, 12, 1)));
        stubCreditedThrough(LocalDate.of(2026, 12, 1));
        when(attendances.findByVacancyApplicationIdAndAttendanceDate(vacancyApplicationId, LocalDate.of(2026, 12, 2)))
                .thenReturn(Optional.empty());
        when(leaveLookup.hasApprovedOrPendingLeave(vacancyApplicationId, LocalDate.of(2026, 12, 2))).thenReturn(false);
        when(payrollSettingLookup.getNumber(eq(PayrollSettingKey.AUTO_EXIT_ABSENCE_DAYS), any())).thenReturn(new BigDecimal("3"));
        // The 3 most recent rows INCLUDING the one just derived for 2026-12-02 (the mocked repository's
        // save() does not actually persist anything, so this list must be stubbed explicitly - it is not
        // automatically updated by the save() call closeOutOneDay makes).
        Attendance today = new Attendance(vacancyApplicationId, LocalDate.of(2026, 12, 2), AttendanceStatus.ABSENT_UNEXCUSED);
        Attendance day1 = new Attendance(vacancyApplicationId, LocalDate.of(2026, 11, 30), AttendanceStatus.ABSENT_UNEXCUSED);
        Attendance day2 = new Attendance(vacancyApplicationId, LocalDate.of(2026, 12, 1), AttendanceStatus.ABSENT_UNEXCUSED);
        when(attendances.findByVacancyApplicationIdOrderByAttendanceDateDesc(eq(vacancyApplicationId), any()))
                .thenReturn(List.of(today, day2, day1)); // newest-first; all 3 unexcused
        stubSaveEchoesArgument();

        service(clockAt(LocalDate.of(2026, 12, 3), LocalTime.of(0, 0))).closeOutMissedDays();

        verify(assignmentEnding).endAssignment(vacancyId, workerId, AssignmentEndedReason.AUTO_EXIT_ABSENCE);
    }

    @Test
    void closeOutMissedDays_onlyTwoConsecutiveAbsentUnexcused_doesNotTriggerAutoExit() {
        AssignmentFixture fixture = dayShiftAssignment();
        when(scheduleLookup.findActiveAssignmentIds()).thenReturn(List.of(vacancyApplicationId));
        when(scheduleLookup.get(vacancyApplicationId)).thenReturn(fixture.build());
        when(attendances.findLatestAttendanceDate(vacancyApplicationId)).thenReturn(Optional.of(LocalDate.of(2026, 12, 1)));
        stubCreditedThrough(LocalDate.of(2026, 12, 1));
        when(attendances.findByVacancyApplicationIdAndAttendanceDate(vacancyApplicationId, LocalDate.of(2026, 12, 2)))
                .thenReturn(Optional.empty());
        when(leaveLookup.hasApprovedOrPendingLeave(vacancyApplicationId, LocalDate.of(2026, 12, 2))).thenReturn(false);
        when(payrollSettingLookup.getNumber(eq(PayrollSettingKey.AUTO_EXIT_ABSENCE_DAYS), any())).thenReturn(new BigDecimal("3"));
        Attendance present = new Attendance(vacancyApplicationId, LocalDate.of(2026, 11, 30), AttendanceStatus.PRESENT);
        Attendance day1 = new Attendance(vacancyApplicationId, LocalDate.of(2026, 12, 1), AttendanceStatus.ABSENT_UNEXCUSED);
        // The newest row (2026-12-02, being derived right now) is ALSO unexcused - 2 consecutive
        // (12-02 + 12-01) - but 11-30 (present) breaks the streak before a 3rd is reached.
        Attendance today = new Attendance(vacancyApplicationId, LocalDate.of(2026, 12, 2), AttendanceStatus.ABSENT_UNEXCUSED);
        when(attendances.findByVacancyApplicationIdOrderByAttendanceDateDesc(eq(vacancyApplicationId), any()))
                .thenReturn(List.of(today, day1, present)); // only 2 consecutive unexcused
        stubSaveEchoesArgument();

        service(clockAt(LocalDate.of(2026, 12, 3), LocalTime.of(0, 0))).closeOutMissedDays();

        verify(assignmentEnding, never()).endAssignment(any(), any(), any());
    }

    // =================================================================================================
    // isTrialPassed
    // =================================================================================================

    @Test
    void isTrialPassed_noTrialConfigured_returnsTrue() {
        dayShiftAssignment().stub(); // trialPeriodDays/Hours both null by default

        assertThat(service(clockAt(LocalDate.of(2026, 12, 1), LocalTime.NOON)).isTrialPassed(vacancyApplicationId)).isTrue();
    }

    /** A finished day punched online between these IST times: final unless the test routes it to approval. */
    private Attendance finalDay(LocalDate date, LocalTime in, LocalTime out) {
        Attendance row = openPunch(date, date.atTime(in).atZone(ZONE).toInstant());
        row.recordCheckOut(date.atTime(out).atZone(ZONE).toInstant(), null, null, false, null, true, 0.9, null);
        return row;
    }

    /** The assignment's PRESENT rows as the trial clock reads them: one page, oldest first. */
    private void stubPresentDays(Attendance... rows) {
        when(attendances.findByVacancyApplicationIdAndStatusOrderByAttendanceDateAsc(eq(vacancyApplicationId),
                eq(AttendanceStatus.PRESENT), eq(PageRequest.of(0, 31)))).thenReturn(List.of(rows));
    }

    /** An Hourly vacancy on the fixture's 9:00-18:00 shift with a 60-minute unpaid lunch: 540 minutes, 480 paid. */
    private void hourTrial(int hours, int graceMinutes) {
        AssignmentFixture fixture = dayShiftAssignment();
        fixture.vacancyType = VacancyType.HOURLY;
        fixture.trialPeriodHours = hours;
        fixture.stub();
        stubDefaultSettings(graceMinutes);
    }

    private boolean trialPassed() {
        return service(clockAt(LocalDate.of(2026, 12, 10), LocalTime.NOON)).isTrialPassed(vacancyApplicationId);
    }

    @Test
    void isTrialPassed_hourlyTrial_exactlyAtThreshold_240PaidMinutes_isNotYetPassed() {
        hourTrial(4, 15);
        // 9:00-13:30 = 270 of the 540 shift minutes -> 270/540 x 480 paid minutes = exactly 240.
        stubPresentDays(finalDay(LocalDate.of(2026, 12, 1), LocalTime.of(9, 0), LocalTime.of(13, 30)));

        assertThat(trialPassed()).isFalse();
    }

    @Test
    void isTrialPassed_anExactTieOnARepeatingShare_isNeverRoundedIntoAPass() {
        // 9:00-17:30 with the 60-minute unpaid lunch: 510 minutes, 450 paid. 9:00-14:40 is 340 minutes, and
        // 340/510 x 450 = exactly 300, the 5-hour trial; 340/510 = 2/3, which a rounded share pushed just over 300.
        AssignmentFixture fixture = dayShiftAssignment();
        fixture.vacancyType = VacancyType.HOURLY;
        fixture.trialPeriodHours = 5;
        fixture.shiftEnd = LocalTime.of(17, 30);
        fixture.stub();
        stubDefaultSettings(15);

        stubPresentDays(finalDay(LocalDate.of(2026, 12, 1), LocalTime.of(9, 0), LocalTime.of(14, 40)));
        assertThat(trialPassed()).isFalse();

        stubPresentDays(finalDay(LocalDate.of(2026, 12, 1), LocalTime.of(9, 0), LocalTime.of(14, 41)));
        assertThat(trialPassed()).isTrue();
    }

    @Test
    void isTrialPassed_hourlyTrial_overThreshold_isPassed() {
        hourTrial(4, 15);
        // 9:00-13:32 = 272 minutes -> 241.8 paid minutes, past the 240 (spec: 4h00m not passed, 4h01m passed).
        stubPresentDays(finalDay(LocalDate.of(2026, 12, 1), LocalTime.of(9, 0), LocalTime.of(13, 32)));

        assertThat(trialPassed()).isTrue();
    }

    @Test
    void isTrialPassed_aFullDayCountsThePaidMinutesOnly_soTheLunchIsNotCounted() {
        hourTrial(8, 15);
        // 22 Dec bug: 9:00-18:00 used to count 540 minutes (lunch included) and pass an 8-hour trial in one day. It is 480
        // paid minutes: not more than 8 hours yet.
        stubPresentDays(finalDay(LocalDate.of(2026, 12, 1), LocalTime.of(9, 0), LocalTime.of(18, 0)));

        assertThat(trialPassed()).isFalse();
    }

    @Test
    void isTrialPassed_timeBeforeTheShiftAndAfterItIsNotCounted() {
        hourTrial(2, 15);
        // 7:00-11:00 is 4 clock hours, but only 9:00-11:00 is inside the shift: 120/540 x 480 = 106.7 paid minutes.
        // 18:00-21:00 on the next day is all after the shift end (overtime): 0.
        stubPresentDays(finalDay(LocalDate.of(2026, 12, 1), LocalTime.of(7, 0), LocalTime.of(11, 0)),
                finalDay(LocalDate.of(2026, 12, 2), LocalTime.of(18, 0), LocalTime.of(21, 0)));

        assertThat(trialPassed()).isFalse();
    }

    @Test
    void isTrialPassed_aCheckInWithinTheGraceCountsFromTheShiftStart_andALaterOneFromItsOwnTime() {
        hourTrial(4, 15);
        // In at 9:10, out at 13:32. Within the 15-minute grace it counts from 9:00: 272/540 x 480 = 241.8, passed.
        stubPresentDays(finalDay(LocalDate.of(2026, 12, 1), LocalTime.of(9, 10), LocalTime.of(13, 32)));
        assertThat(trialPassed()).isTrue();

        // With a 5-minute grace the same 9:10 is late, so it counts from 9:10: 262/540 x 480 = 232.9, not passed.
        stubDefaultSettings(5);
        assertThat(trialPassed()).isFalse();
    }

    @Test
    void isTrialPassed_aDayStillWaitingForApprovalCountsNothing() {
        hourTrial(4, 15);
        Attendance waiting = finalDay(LocalDate.of(2026, 12, 1), LocalTime.of(9, 0), LocalTime.of(18, 0));
        waiting.routeToApproval(ApprovalReason.OVERTIME_MANUAL_MODE);
        stubPresentDays(waiting);

        assertThat(trialPassed()).isFalse();
    }

    @Test
    void isTrialPassed_aPieceRateDayCountsOnlyOnceItsUnitsAreApproved() {
        AssignmentFixture fixture = dayShiftAssignment();
        fixture.vacancyType = VacancyType.PIECE_RATE;
        fixture.trialPeriodHours = 4;
        fixture.stub();
        stubDefaultSettings(15);
        Attendance day = finalDay(LocalDate.of(2026, 12, 1), LocalTime.of(9, 0), LocalTime.of(18, 0));
        stubPresentDays(day);
        assertThat(trialPassed()).isFalse(); // no units recorded yet

        day.recordUnitsCompleted(new BigDecimal("40"), UUID.randomUUID());
        day.markUnitsSelfApproved(UUID.randomUUID(), Instant.parse("2026-12-01T13:00:00Z"));
        assertThat(trialPassed()).isTrue();
    }

    @Test
    void isTrialPassed_salaryTrial_isItsDaysOfPaidMinutes_passedOnlyPastThem() {
        AssignmentFixture fixture = dayShiftAssignment(); // 480 paid minutes a day (9:00-18:00 less the unpaid lunch)
        fixture.vacancyType = VacancyType.SALARY;
        fixture.trialPeriodDays = 2; // threshold = 960 paid minutes
        fixture.stub();
        stubDefaultSettings(15);
        Attendance day1 = finalDay(LocalDate.of(2026, 12, 1), LocalTime.of(9, 0), LocalTime.of(18, 0));
        Attendance day2 = finalDay(LocalDate.of(2026, 12, 2), LocalTime.of(9, 0), LocalTime.of(18, 0));

        stubPresentDays(day1, day2);
        assertThat(trialPassed()).isFalse();

        stubPresentDays(day1, day2, finalDay(LocalDate.of(2026, 12, 3), LocalTime.of(9, 0), LocalTime.of(9, 2)));
        assertThat(trialPassed()).isTrue();
    }

    @Test
    void isTrialPassed_creditsOnLeavePaidDaysAsOneShiftsPaidMinutes() {
        hourTrial(8, 15);
        stubPresentDays();
        // 1 ON_LEAVE_PAID day = 480 paid minutes: not more than an 8-hour trial (it used to count 540).
        when(attendances.countByVacancyApplicationIdAndStatus(vacancyApplicationId, AttendanceStatus.ON_LEAVE_PAID)).thenReturn(1L);
        assertThat(trialPassed()).isFalse();

        // 2 such days clear it on their own: the present days are never read.
        when(attendances.countByVacancyApplicationIdAndStatus(vacancyApplicationId, AttendanceStatus.ON_LEAVE_PAID)).thenReturn(2L);
        assertThat(trialPassed()).isTrue();
        verify(attendances, times(1)).findByVacancyApplicationIdAndStatusOrderByAttendanceDateAsc(any(), any(), any());
    }

    @Test
    void isTrialPassed_readsTheNextPageOnlyWhileTheTrialIsNotPassed() {
        hourTrial(4, 15);
        // A full page of 31 short final days (9:00-9:05, 4.4 paid minutes each = 137.8) doesn't pass it ...
        Attendance[] shortDays = new Attendance[31];
        for (int i = 0; i < 31; i++) {
            shortDays[i] = finalDay(LocalDate.of(2026, 10, 1).plusDays(i), LocalTime.of(9, 0), LocalTime.of(9, 5));
        }
        stubPresentDays(shortDays);
        // ... so page 1 is read, and its full day passes it; page 2 is never asked for.
        when(attendances.findByVacancyApplicationIdAndStatusOrderByAttendanceDateAsc(eq(vacancyApplicationId),
                eq(AttendanceStatus.PRESENT), eq(PageRequest.of(1, 31))))
                .thenReturn(List.of(finalDay(LocalDate.of(2026, 11, 1), LocalTime.of(9, 0), LocalTime.of(18, 0))));

        assertThat(trialPassed()).isTrue();
        verify(attendances, never()).findByVacancyApplicationIdAndStatusOrderByAttendanceDateAsc(any(), any(),
                eq(PageRequest.of(2, 31)));
    }

    // =================================================================================================
    // get
    // =================================================================================================

    @Test
    void get_whenNotFound_throwsResourceNotFoundException() {
        UUID id = UUID.randomUUID();
        when(attendances.findById(id)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service(clockAt(LocalDate.of(2026, 12, 1), LocalTime.NOON)).get(id))
                .isInstanceOf(ResourceNotFoundException.class);
    }
}
