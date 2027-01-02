package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.payroll.application.lookup.FestivalLookup;
import in.anytimework.atwbackend.attendance.domain.ApprovalMode;
import in.anytimework.atwbackend.attendance.domain.ApprovalStatus;
import in.anytimework.atwbackend.attendance.domain.ApprovalSubject;
import in.anytimework.atwbackend.attendance.domain.Attendance;
import in.anytimework.atwbackend.attendance.domain.AttendanceApproval;
import in.anytimework.atwbackend.attendance.domain.AttendanceApprovalRepository;
import in.anytimework.atwbackend.attendance.domain.AttendancePayProgressRepository;
import in.anytimework.atwbackend.attendance.domain.AttendanceRepository;
import in.anytimework.atwbackend.attendance.domain.AttendanceStatus;
import in.anytimework.atwbackend.faceauth.application.FaceAuthService;
import in.anytimework.atwbackend.faceauth.application.dto.FaceVerificationResult;
import in.anytimework.atwbackend.identity.application.lookup.AdminActorLookupService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCreditIngestionService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollSettingLookup;
import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayTermsService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollRateNotConfiguredException;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.vacancy.domain.AssignmentEndedReason;
import in.anytimework.atwbackend.vacancy.domain.PayoutFrequency;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentEndingService;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentLookupService;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentSummary;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import in.anytimework.atwbackend.attendance.leave.application.LeaveLookup;

/**
 * Pure unit tests (no Spring context, no DB) for {@link AttendanceService} - mirrors
 * {@code VacancyApplicationServiceTest}'s style exactly. Covers the grace-window worked examples EXACTLY
 * as specified in the governing spec (9:30 vs 9:31 late-arrival boundary; 18:00/18:15/18:30/18:31/19:00
 * checkout outcomes; overtime threshold edge cases), night-shift date resolution, absence derivation
 * (auto-exit, day-1 no-show), and trial-period pass/fail (including the strict "4h00m not yet passed,
 * 4h01m passed" boundary).
 *
 * <p>Payroll redesign step 1h-2 (plan §18 AL-2, AL-10, AM-12, AN-1): the punch windows (a check-in is taken from the
 * earliest check-in before the shift start up to the shift end; a check-out until the day's check-out closes - the
 * forgotten check-out cut-off, or the next date's check-in opening when that is sooner, AO-Q1 - after which the day is
 * flagged as a forgotten check-out instead) and the decisions a day needs. Its review added the days that can be
 * recorded at all ({@code requireEmployedOn}, AO-18) and the one "last ended shift" boundary the close-out and the
 * payroll sweep share ({@code lastEndedShiftDate}, AO-9, AO-19). Step 1h-3 (plan §18 AO-Q4): day 1 is the first shift
 * whose check-in window was still open when the worker was accepted, never dated before the acceptance date - the
 * check-in, {@code requireEmployedOn} and the close-out all start there. Plan §18 AO-Q3: an assignment that ends flags
 * its open day at its limit ({@code forgottenCheckoutLimit}: the shift end, or the moment of the ending when that came
 * earlier - always the shift end after an extension clash) and takes no more check-outs; a check-in asks once more
 * whether the assignment is active after the face check. Plan §18 AP-3 (step 1h-3): the auto-exit run skips
 * {@code WEEK_OFF} rows (a manual entry rejected on a week-off) like a week-off with no row, and the trial clock's
 * "final day" is {@link DayPayStatus#creditable()}. Plan §18 AP-4, AP-5, AP-6 (step 1h-3): a check-out that makes the day
 * final for pay publishes {@link AttendanceDayFinalizedEvent} inside its own transaction ({@code publishIfFinal}; the
 * publisher is a mock), and the close-out takes the assignment's day lock first (the real {@link CreditedDayLock} over
 * the mocked repository) and resumes from the settled mark (a mocked {@code AttendancePayProgressRepository}).
 * {@link AttendanceApprovals} is the real class over a mocked repository, so the tests check the decision rows actually
 * saved (a captor on {@code save}); a view's {@code approvals} list shows only what a test stubs the repository to
 * return. The two Payroll Settings the windows read are stubbed at their seeded values: 2 hours and 4 hours.</p>
 *
 * <p>1 December 2026 is a Tuesday; the fixture's shift is 9:00-18:00 with Sunday off.</p>
 */
class AttendanceServiceTest {

    private static final ZoneId ZONE = ZoneId.of("Asia/Kolkata");

    private final AttendanceRepository attendances = mock(AttendanceRepository.class);
    private final AttendanceApprovalRepository approvalRepository = mock(AttendanceApprovalRepository.class);
    private final AdminActorLookupService adminActorLookup = mock(AdminActorLookupService.class);
    /** The real decisions building blocks over the mocked repository: the tests check the decision rows saved. */
    private final AttendanceApprovals approvals = new AttendanceApprovals(approvalRepository, adminActorLookup);
    private final VacancyAssignmentLookupService scheduleLookup = mock(VacancyAssignmentLookupService.class);
    private final VacancyAssignmentEndingService assignmentEnding = mock(VacancyAssignmentEndingService.class);
    private final AttendanceSettingService settingService = mock(AttendanceSettingService.class);
    private final FaceAuthService faceAuthService = mock(FaceAuthService.class);
    private final LeaveLookup leaveLookup = mock(LeaveLookup.class);
    private final PayrollSettingLookup payrollSettingLookup = mock(PayrollSettingLookup.class);
    private final VacancyPayTermsService vacancyPayTerms = mock(VacancyPayTermsService.class);
    /** Only behind {@link #creditedDayLock}: the attendance service itself no longer asks payroll anything. */
    private final PayrollCreditIngestionService payroll = mock(PayrollCreditIngestionService.class);
    /** The real credited-day lock (plan §18 AP-6): its day lock is the mocked repository's advisory-lock call. */
    private final CreditedDayLock creditedDayLock = new CreditedDayLock(payroll, attendances);
    private final AttendancePayProgressRepository payProgress = mock(AttendancePayProgressRepository.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
    private final TransactionStatus transactionStatus = mock(TransactionStatus.class);

    private final UUID vacancyApplicationId = UUID.randomUUID();
    private final UUID vacancyId = UUID.randomUUID();
    private final UUID workerId = UUID.randomUUID();
    private final UUID companyId = UUID.randomUUID();

    @BeforeEach
    void punchLimitsAndTransactions() {
        // The two Payroll Settings the punch windows read, at the values V78 seeds: a shift's check-in opens 2 hours
        // before it starts, and its check-out is taken until 4 hours after it ends, or until the next date's check-in
        // opens when that is sooner (plan §18 AM-12, AL-10, AO-Q1).
        when(payrollSettingLookup.getNumber(eq(PayrollSettingKey.EARLIEST_CHECK_IN_HOURS), any()))
                .thenReturn(new BigDecimal("2"));
        when(payrollSettingLookup.getNumber(eq(PayrollSettingKey.FORGOTTEN_CHECKOUT_CUTOFF_HOURS), any()))
                .thenReturn(new BigDecimal("4"));
        // The REQUIRES_NEW transactions: check-out's, and closeOutMissedDays's one per assignment (see their Javadoc).
        // With a mocked manager the work simply runs; commit and rollback do nothing.
        when(transactionManager.getTransaction(any())).thenReturn(transactionStatus);
    }

    private AttendanceService service(Clock clock) {
        return new AttendanceService(attendances, approvals, scheduleLookup, assignmentEnding, settingService,
                faceAuthService, leaveLookup, payrollSettingLookup, vacancyPayTerms, payProgress, creditedDayLock,
                new FestivalCalendar(festivalLookup, mock(PayrollCreditIngestionService.class), clock), events, clock,
                transactionManager);
    }

    /** The company festival calendar's lookup: no festival unless a test gives one (step 2f). */
    private final FestivalLookup festivalLookup = mock(FestivalLookup.class);

    private void festivalsOn(LocalDate... dates) {
        Map<LocalDate, FestivalLookup.FestivalDay> days = new java.util.HashMap<>();
        for (LocalDate date : dates) {
            days.put(date, new FestivalLookup.FestivalDay(UUID.randomUUID(), UUID.randomUUID(), date, "Diwali",
                    new BigDecimal("2")));
        }
        when(festivalLookup.festivals(any(), any(), any(), any(), any())).thenAnswer(invocation -> {
            LocalDate from = invocation.getArgument(3);
            LocalDate to = invocation.getArgument(4);
            Map<LocalDate, FestivalLookup.FestivalDay> inRange = new java.util.HashMap<>();
            days.forEach((date, day) -> {
                if (!date.isBefore(from) && !date.isAfter(to)) {
                    inRange.put(date, day);
                }
            });
            return inRange;
        });
    }

    private static Clock clockAt(LocalDate date, LocalTime time) {
        return clockAt(ist(date, time));
    }

    private static Clock clockAt(Instant instant) {
        return Clock.fixed(instant, ZONE);
    }

    private static Instant ist(LocalDate date, LocalTime time) {
        return ZonedDateTime.of(date, time, ZONE).toInstant();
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
        /** When and why the assignment ended: both null while it runs, both set once it ended (set them together). */
        Instant assignmentEndedAt;
        AssignmentEndedReason assignmentEndedReason;

        VacancyAssignmentSummary build() {
            return new VacancyAssignmentSummary(vacancyApplicationId, vacancyId, workerId, companyId, active,
                    assignmentStartedAt, vacancyType, shiftStart, shiftEnd, weekOffDays, new BigDecimal("100.00"),
                    overtimeAllowed, PayoutFrequency.DAILY,
                    trialPeriodDays, trialPeriodHours, false, false, vacancyEndDate, null, null,
                    vacancyStartDate, assignmentEndedAt, assignmentEndedReason, 60, false, null);
        }

        void stub() {
            when(scheduleLookup.get(vacancyApplicationId)).thenReturn(build());
            // The fresh re-check a check-in makes after the face (plan §18 AO-Q3): still active unless a test says not.
            when(scheduleLookup.isActive(any())).thenReturn(true);
            when(vacancyPayTerms.overtimeStartsAfterHours(eq(vacancyId), any())).thenReturn(
                    overtimeMinimumHours == null ? OptionalInt.empty() : OptionalInt.of(overtimeMinimumHours));
        }
    }

    /**
     * The company's attendance setting on every date: its grace and its four approval modes (step 1h-2 added the
     * normal-day mode).
     */
    private void stubSettings(int graceMinutes, ApprovalMode lateMode, ApprovalMode overtimeMode,
                              ApprovalMode weekOffMode, ApprovalMode normalDayMode) {
        when(settingService.getEffective(eq(companyId), any())).thenReturn(new AttendanceSettingView(companyId,
                graceMinutes, lateMode, overtimeMode, weekOffMode, normalDayMode, null, false));
    }

    /** Every approval mode Auto: nothing the punches record waits for a decision. */
    private void stubAutoSettings(int graceMinutes) {
        stubSettings(graceMinutes, ApprovalMode.AUTO, ApprovalMode.AUTO, ApprovalMode.AUTO, ApprovalMode.AUTO);
    }

    private void stubMatchedFace() {
        when(faceAuthService.verify(eq(workerId), any(), anyString())).thenReturn(new FaceVerificationResult(true, 0.9));
    }

    /** Saving returns the row, with an id as the database would give it (the decisions opened next point at it). */
    private void stubSaveEchoesArgument() {
        when(attendances.save(any())).thenAnswer(inv -> {
            Attendance row = inv.getArgument(0);
            if (row.getId() == null) {
                ReflectionTestUtils.setField(row, "id", UUID.randomUUID());
            }
            return row;
        });
    }

    private static Attendance withId(Attendance row) {
        ReflectionTestUtils.setField(row, "id", UUID.randomUUID());
        return row;
    }

    /** An open day as saved: checked in online at {@code checkInAt}, never checked out. */
    private Attendance openPunch(LocalDate attendanceDate, Instant checkInAt) {
        return withId(new Attendance(vacancyApplicationId, attendanceDate, checkInAt, null, null, false, null, true,
                0.9));
    }

    /** The assignment's open days (checked in, not checked out) as the locked read returns them, oldest first. */
    private void stubOpenDays(Attendance... rows) {
        when(attendances.findOpenCheckInsForUpdate(vacancyApplicationId)).thenReturn(List.of(rows));
    }

    /** The decision rows saved through {@link AttendanceApprovals#open}, in the order opened: exactly {@code count}. */
    private List<AttendanceApproval> savedDecisions(int count) {
        ArgumentCaptor<AttendanceApproval> saved = ArgumentCaptor.forClass(AttendanceApproval.class);
        verify(approvalRepository, times(count)).save(saved.capture());
        return saved.getAllValues();
    }

    private AttendanceApproval singleSavedDecision() {
        return savedDecisions(1).get(0);
    }

    /** Pending requests a punch or the system opened (no maker) on day {@code attendanceId} at {@code at}, in order. */
    private static void assertPendingRequests(List<AttendanceApproval> decisions, UUID attendanceId, Instant at,
                                              ApprovalSubject... subjects) {
        assertThat(decisions).extracting(AttendanceApproval::getSubject).containsExactly(subjects);
        assertThat(decisions).allSatisfy(decision -> {
            assertThat(decision.getAttendanceId()).isEqualTo(attendanceId);
            assertThat(decision.getStatus()).isEqualTo(ApprovalStatus.PENDING);
            assertThat(decision.getRequestedByAdminId()).isNull();
            assertThat(decision.getRequestedAt()).isEqualTo(at);
            assertThat(decision.isCurrent()).isTrue();
        });
    }

    private static void assertPendingRequest(AttendanceApproval decision, UUID attendanceId, ApprovalSubject subject,
                                             Instant at) {
        assertPendingRequests(List.of(decision), attendanceId, at, subject);
    }

    // =================================================================================================
    // checkIn - the checks, in order: active assignment, open days, the check-in window, the employed days,
    // the existing row, the face (last)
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
        verify(faceAuthService, never()).verify(any(), any(), any());
    }

    @Test
    void checkIn_whileTheOpenDayIsBeforeItsCutOff_isRefused_checkOutFirst() {
        dayShiftAssignment().stub();
        LocalDate tuesday = LocalDate.of(2026, 12, 1);
        Attendance open = openPunch(tuesday, ist(tuesday, LocalTime.of(9, 0)));
        stubOpenDays(open);

        // 21:59: the day's check-out is taken until 22:00 (the 18:00 shift end plus the 4-hour cut-off).
        assertThatThrownBy(() -> service(clockAt(tuesday, LocalTime.of(21, 59)))
                .checkIn(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("Still checked in for the shift of 1 Dec 2026")
                .hasMessageContaining("check out first")
                .hasMessageContaining("22:00 on 1 Dec 2026");
        assertThat(open.getCheckOutAt()).isNull();
        assertThat(open.isCheckOutPrefilled()).isFalse();
        verify(attendances, never()).save(any());
        verify(approvalRepository, never()).save(any());
        verify(faceAuthService, never()).verify(any(), any(), any());
    }

    @Test
    void checkIn_whenTheOpenDayIsPastItsCutOff_flagsItAsAForgottenCheckOut_andTheCheckInGoesAhead() {
        dayShiftAssignment().stub();
        LocalDate tuesday = LocalDate.of(2026, 12, 1);
        Attendance open = openPunch(tuesday, ist(tuesday, LocalTime.of(9, 0))); // never checked out
        stubOpenDays(open);
        stubMatchedFace();
        stubAutoSettings(30);
        stubSaveEchoesArgument();
        Instant now = ist(LocalDate.of(2026, 12, 2), LocalTime.of(8, 55)); // Tuesday's cut-off (22:00) has passed

        AttendanceFactView view = service(clockAt(now))
                .checkIn(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);

        assertThat(view.attendanceDate()).isEqualTo(LocalDate.of(2026, 12, 2));
        assertThat(view.id()).isNotEqualTo(open.getId());
        assertThat(open.getCheckOutAt()).isEqualTo(ist(tuesday, LocalTime.of(18, 0))); // pre-filled at the shift end
        assertThat(open.isCheckOutPrefilled()).isTrue();
        assertThat(open.getOvertimeMinutes()).isNull();
        verify(attendances).save(open);
        // Waits for a person: no maker (the system flagged it), never self-approved.
        assertPendingRequest(singleSavedDecision(), open.getId(), ApprovalSubject.FORGOTTEN_CHECKOUT, now);
    }

    @Test
    void checkIn_aForgottenCheckOutAfterACheckInLaterThanTheShiftEnd_isPreFilledAtTheCheckIn_neverBeforeIt() {
        dayShiftAssignment().stub();
        LocalDate tuesday = LocalDate.of(2026, 12, 1);
        // In at 19:00, after the 18:00 shift end (possible before step 1h-2 added the check-in window).
        Attendance open = openPunch(tuesday, ist(tuesday, LocalTime.of(19, 0)));
        stubOpenDays(open);
        stubMatchedFace();
        stubAutoSettings(30);
        stubSaveEchoesArgument();

        service(clockAt(LocalDate.of(2026, 12, 2), LocalTime.of(8, 55)))
                .checkIn(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);

        assertThat(open.getCheckOutAt()).isEqualTo(ist(tuesday, LocalTime.of(19, 0)));
        assertThat(open.isCheckOutPrefilled()).isTrue();
    }

    @Test
    void checkIn_beforeTheEarliestCheckIn_isRefusedAsCheckInClosed_andSaysWhenItOpens() {
        dayShiftAssignment().stub();

        // The 9:00 shift's check-in opens at 7:00 (the 2-hour earliest check-in).
        assertThatThrownBy(() -> service(clockAt(LocalDate.of(2026, 12, 1), LocalTime.of(6, 59)))
                .checkIn(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null))
                .isInstanceOfSatisfying(AttendanceTimeLimitException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(AttendanceTimeLimitException.CHECK_IN_CLOSED);
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                })
                .hasMessageContaining("opens 2 hours before it starts")
                .hasMessageContaining("The next check-in opens at 07:00 on 1 Dec 2026");
        verify(attendances, never()).save(any());
        verify(faceAuthService, never()).verify(any(), any(), any());
    }

    /** AN-1: a check-in at or after the shift end would earn no day pay, so it is refused. */
    @Test
    void checkIn_atOrAfterTheShiftEnd_isRefusedAsCheckInClosed() {
        dayShiftAssignment().stub();

        assertThatThrownBy(() -> service(clockAt(LocalDate.of(2026, 12, 1), LocalTime.of(18, 0)))
                .checkIn(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null))
                .isInstanceOfSatisfying(AttendanceTimeLimitException.class,
                        e -> assertThat(e.getCode()).isEqualTo(AttendanceTimeLimitException.CHECK_IN_CLOSED))
                .hasMessageContaining("The next check-in opens at 07:00 on 2 Dec 2026");
        assertThatThrownBy(() -> service(clockAt(LocalDate.of(2026, 12, 1), LocalTime.of(20, 0)))
                .checkIn(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null))
                .isInstanceOfSatisfying(AttendanceTimeLimitException.class,
                        e -> assertThat(e.getCode()).isEqualTo(AttendanceTimeLimitException.CHECK_IN_CLOSED));
        verify(attendances, never()).save(any());
        verify(faceAuthService, never()).verify(any(), any(), any());
    }

    @Test
    void checkIn_atTheEarliestCheckIn_isAccepted_forThatDaysShift() {
        dayShiftAssignment().stub();
        stubMatchedFace();
        stubAutoSettings(30);
        stubSaveEchoesArgument();

        AttendanceFactView view = service(clockAt(LocalDate.of(2026, 12, 1), LocalTime.of(7, 0)))
                .checkIn(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);

        assertThat(view.attendanceDate()).isEqualTo(LocalDate.of(2026, 12, 1));
        verify(payrollSettingLookup, atLeastOnce())
                .getNumber(PayrollSettingKey.EARLIEST_CHECK_IN_HOURS, LocalDate.of(2026, 12, 1));
    }

    @Test
    void checkIn_oneMinuteBeforeTheShiftEnd_isStillAccepted() {
        dayShiftAssignment().stub();
        stubMatchedFace();
        stubAutoSettings(30);
        stubSaveEchoesArgument();

        AttendanceFactView view = service(clockAt(LocalDate.of(2026, 12, 1), LocalTime.of(17, 59)))
                .checkIn(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);

        assertThat(view.attendanceDate()).isEqualTo(LocalDate.of(2026, 12, 1));
        assertThat(view.checkInAt()).isEqualTo(ist(LocalDate.of(2026, 12, 1), LocalTime.of(17, 59)));
    }

    @Test
    void checkIn_withAnEarliestCheckInOf0Hours_opensOnlyAtTheShiftStart() {
        dayShiftAssignment().stub();
        stubMatchedFace();
        stubAutoSettings(30);
        stubSaveEchoesArgument();
        when(payrollSettingLookup.getNumber(eq(PayrollSettingKey.EARLIEST_CHECK_IN_HOURS), any()))
                .thenReturn(BigDecimal.ZERO);

        assertThatThrownBy(() -> service(clockAt(LocalDate.of(2026, 12, 1), LocalTime.of(8, 59)))
                .checkIn(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null))
                .isInstanceOfSatisfying(AttendanceTimeLimitException.class,
                        e -> assertThat(e.getCode()).isEqualTo(AttendanceTimeLimitException.CHECK_IN_CLOSED))
                .hasMessageContaining("The next check-in opens at 09:00 on 1 Dec 2026");

        AttendanceFactView view = service(clockAt(LocalDate.of(2026, 12, 1), LocalTime.of(9, 0)))
                .checkIn(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);
        assertThat(view.attendanceDate()).isEqualTo(LocalDate.of(2026, 12, 1));
    }

    /**
     * A 24-hour 8:00 shift: 7:00 on 2 Dec is inside 1 Dec's window (6:00 on 1 Dec to 8:00 on 2 Dec) and inside 2 Dec's
     * (from 6:00 on 2 Dec). The next shift wins (AN-1).
     */
    @Test
    void checkIn_a24HourShift_whereTwoWindowsOverlap_theNextShiftWins() {
        AssignmentFixture fixture = dayShiftAssignment();
        fixture.shiftStart = LocalTime.of(8, 0);
        fixture.shiftEnd = LocalTime.of(8, 0); // end == start: a 24-hour shift
        fixture.stub();
        stubMatchedFace();
        stubAutoSettings(30);
        stubSaveEchoesArgument();

        AttendanceFactView view = service(clockAt(LocalDate.of(2026, 12, 2), LocalTime.of(7, 0)))
                .checkIn(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);

        assertThat(view.attendanceDate()).isEqualTo(LocalDate.of(2026, 12, 2));
    }

    /** AM-12: a 23:50 check-in for a 00:30-08:30 shift counts for the next day's shift, not the day it was made on. */
    @Test
    void checkIn_aShiftStartingJustAfterMidnight_aLateEveningCheckInCountsForTheNextDaysShift() {
        AssignmentFixture fixture = dayShiftAssignment();
        fixture.shiftStart = LocalTime.of(0, 30);
        fixture.shiftEnd = LocalTime.of(8, 30);
        fixture.stub();
        stubMatchedFace();
        stubAutoSettings(30);
        stubSaveEchoesArgument();

        AttendanceFactView view = service(clockAt(LocalDate.of(2026, 12, 1), LocalTime.of(23, 50)))
                .checkIn(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);

        assertThat(view.attendanceDate()).isEqualTo(LocalDate.of(2026, 12, 2));
    }

    @Test
    void checkIn_onAShiftOutsideTheEmployedDays_isRefused() {
        AssignmentFixture fixture = dayShiftAssignment();
        fixture.vacancyStartDate = LocalDate.of(2026, 12, 2); // the vacancy starts the day after
        fixture.stub();

        assertThatThrownBy(() -> service(clockAt(LocalDate.of(2026, 12, 1), LocalTime.of(9, 0)))
                .checkIn(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("outside this assignment's working days (2 Dec 2026 to 31 Dec 2027)");

        fixture.vacancyStartDate = LocalDate.of(2026, 11, 1);
        fixture.vacancyEndDate = LocalDate.of(2026, 11, 30); // the vacancy ended the day before
        fixture.stub();

        assertThatThrownBy(() -> service(clockAt(LocalDate.of(2026, 12, 1), LocalTime.of(9, 0)))
                .checkIn(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("outside this assignment's working days (1 Nov 2026 to 30 Nov 2026)");
        verify(attendances, never()).save(any());
        verify(faceAuthService, never()).verify(any(), any(), any());
    }

    /**
     * Plan §18 AO-Q4: day 1 is the first shift whose check-in window was still open when the worker was accepted. A
     * worker accepted at 17:30, before the 18:00 end, can still check in to that shift.
     */
    @Test
    void checkIn_toTheShiftStillRunningWhenTheWorkerWasAccepted_isRecordedForThatDay() {
        AssignmentFixture fixture = dayShiftAssignment();
        fixture.assignmentStartedAt = ist(LocalDate.of(2026, 12, 1), LocalTime.of(17, 30));
        fixture.stub();
        stubMatchedFace();
        stubAutoSettings(30);
        stubSaveEchoesArgument();

        AttendanceFactView view = service(clockAt(LocalDate.of(2026, 12, 1), LocalTime.of(17, 40)))
                .checkIn(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);

        assertThat(view.attendanceDate()).isEqualTo(LocalDate.of(2026, 12, 1));
    }

    /**
     * Never goes back (plan §18 AO-Q4): accepted at 01:00 on Wed 2 Dec onto a 22:00-06:00 shift, the worker's day 1 is
     * the shift of 2 Dec. The shift of 1 Dec, still running at 01:30, takes no check-in from the worker; that evening's does.
     */
    @Test
    void checkIn_toTheNightShiftStillRunningWhenTheWorkerWasAcceptedAfterMidnight_isRefused_thatEveningsShiftIsDayOne() {
        AssignmentFixture fixture = dayShiftAssignment();
        fixture.shiftStart = LocalTime.of(22, 0);
        fixture.shiftEnd = LocalTime.of(6, 0);
        fixture.assignmentStartedAt = ist(LocalDate.of(2026, 12, 2), LocalTime.of(1, 0));
        fixture.stub();
        stubMatchedFace();
        stubAutoSettings(30);
        stubSaveEchoesArgument();

        assertThatThrownBy(() -> service(clockAt(LocalDate.of(2026, 12, 2), LocalTime.of(1, 30)))
                .checkIn(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("The shift of 1 Dec 2026 is outside this assignment's working days (2 Dec 2026 to "
                        + "31 Dec 2027): the worker was accepted at 01:00 on 2 Dec 2026, too late for that shift.");
        verify(attendances, never()).save(any());
        verify(faceAuthService, never()).verify(any(), any(), any());

        AttendanceFactView view = service(clockAt(LocalDate.of(2026, 12, 2), LocalTime.of(21, 50)))
                .checkIn(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);

        assertThat(view.attendanceDate()).isEqualTo(LocalDate.of(2026, 12, 2));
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
        verify(faceAuthService, never()).verify(any(), any(), any()); // the face check is the last one
    }

    @Test
    void checkIn_nightShift_beforeShiftEnd_belongsToYesterday() {
        AssignmentFixture fixture = dayShiftAssignment();
        fixture.shiftStart = LocalTime.of(22, 0);
        fixture.shiftEnd = LocalTime.of(6, 0);
        fixture.stub();
        stubMatchedFace();
        stubAutoSettings(30);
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
        stubAutoSettings(30);
        stubSaveEchoesArgument();

        AttendanceFactView view = service(clockAt(LocalDate.of(2026, 12, 1), LocalTime.of(22, 15)))
                .checkIn(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);

        assertThat(view.attendanceDate()).isEqualTo(LocalDate.of(2026, 12, 1));
    }

    @Test
    void checkIn_dayShift_alwaysBelongsToToday_neverCrossesMidnight() {
        dayShiftAssignment().stub();
        stubMatchedFace();
        stubAutoSettings(30);
        stubSaveEchoesArgument();

        AttendanceFactView view = service(clockAt(LocalDate.of(2026, 12, 1), LocalTime.of(8, 0)))
                .checkIn(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);

        assertThat(view.attendanceDate()).isEqualTo(LocalDate.of(2026, 12, 1));
    }

    @Test
    void checkIn_happyPath_storesGpsAndFaceFactsAndMarksOnlinePunchPresent() {
        dayShiftAssignment().stub();
        stubMatchedFace();
        stubAutoSettings(30);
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
        assertThat(view.checkOutPrefilled()).isFalse();
        assertThat(view.approvals()).isEmpty();
        verify(approvalRepository, never()).save(any());
    }

    // =================================================================================================
    // checkIn - the decisions the day needs (step 1h-2, plan §18 AL-2, AJ-12)
    // =================================================================================================

    @Test
    void checkIn_atExactlyGraceDeadline_930_isNotLate_opensNoLateArrivalDecision() {
        dayShiftAssignment().stub();
        stubMatchedFace();
        stubSettings(30, ApprovalMode.MANUAL, ApprovalMode.AUTO, ApprovalMode.AUTO, ApprovalMode.AUTO);
        stubSaveEchoesArgument();

        AttendanceFactView view = service(clockAt(LocalDate.of(2026, 12, 1), LocalTime.of(9, 30)))
                .checkIn(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);

        assertThat(view.status()).isEqualTo(AttendanceStatus.PRESENT);
        verify(approvalRepository, never()).save(any());
    }

    @Test
    void checkIn_oneMinuteAfterGraceDeadline_931_isLate_opensOnlyALateArrivalDecisionWhenManualMode() {
        dayShiftAssignment().stub();
        stubMatchedFace();
        // The normal-day mode is Manual too: a late day waits on its late arrival instead, never on both.
        stubSettings(30, ApprovalMode.MANUAL, ApprovalMode.AUTO, ApprovalMode.AUTO, ApprovalMode.MANUAL);
        stubSaveEchoesArgument();
        Instant now = ist(LocalDate.of(2026, 12, 1), LocalTime.of(9, 31));

        AttendanceFactView view = service(clockAt(now))
                .checkIn(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);

        assertPendingRequests(savedDecisions(1), view.id(), now, ApprovalSubject.LATE_ARRIVAL);
    }

    @Test
    void checkIn_notLate_normalDayModeManual_opensANormalDayDecision() {
        dayShiftAssignment().stub();
        stubMatchedFace();
        stubSettings(30, ApprovalMode.MANUAL, ApprovalMode.AUTO, ApprovalMode.AUTO, ApprovalMode.MANUAL);
        stubSaveEchoesArgument();
        Instant now = ist(LocalDate.of(2026, 12, 1), LocalTime.of(9, 0));

        AttendanceFactView view = service(clockAt(now))
                .checkIn(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);

        assertPendingRequests(savedDecisions(1), view.id(), now, ApprovalSubject.NORMAL_DAY);
    }

    @Test
    void checkIn_late_butLateModeAuto_andNormalDayModeManual_opensANormalDayDecision() {
        dayShiftAssignment().stub();
        stubMatchedFace();
        stubSettings(30, ApprovalMode.AUTO, ApprovalMode.AUTO, ApprovalMode.AUTO, ApprovalMode.MANUAL);
        stubSaveEchoesArgument();
        Instant now = ist(LocalDate.of(2026, 12, 1), LocalTime.of(9, 31));

        AttendanceFactView view = service(clockAt(now))
                .checkIn(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);

        assertPendingRequests(savedDecisions(1), view.id(), now, ApprovalSubject.NORMAL_DAY);
    }

    @Test
    void checkIn_weekOffWork_manualMode_opensAWeekOffWorkDecision() {
        dayShiftAssignment().stub(); // Sunday is the week-off day
        stubMatchedFace();
        stubSettings(30, ApprovalMode.AUTO, ApprovalMode.AUTO, ApprovalMode.MANUAL, ApprovalMode.AUTO);
        stubSaveEchoesArgument();
        // 2026-12-06 is a Sunday
        Instant now = ist(LocalDate.of(2026, 12, 6), LocalTime.of(9, 0));

        AttendanceFactView view = service(clockAt(now))
                .checkIn(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);

        assertPendingRequests(savedDecisions(1), view.id(), now, ApprovalSubject.WEEK_OFF_WORK);
    }

    /** Before step 1h-2 the day's one approval reason kept only the late arrival; now each gets its own decision. */
    @Test
    void checkIn_lateOnAWeekOffDay_bothModesManual_opensALateArrivalAndAWeekOffWorkDecision() {
        dayShiftAssignment().stub();
        stubMatchedFace();
        stubSettings(30, ApprovalMode.MANUAL, ApprovalMode.AUTO, ApprovalMode.MANUAL, ApprovalMode.AUTO);
        stubSaveEchoesArgument();
        Instant now = ist(LocalDate.of(2026, 12, 6), LocalTime.of(9, 31)); // Sunday, late

        AttendanceFactView view = service(clockAt(now))
                .checkIn(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);

        assertPendingRequests(savedDecisions(2), view.id(), now,
                ApprovalSubject.LATE_ARRIVAL, ApprovalSubject.WEEK_OFF_WORK);
    }

    @Test
    void checkIn_lateOnAWeekOffDay_everyModeAuto_opensNoDecision() {
        dayShiftAssignment().stub();
        stubMatchedFace();
        stubAutoSettings(30);
        stubSaveEchoesArgument();

        AttendanceFactView view = service(clockAt(LocalDate.of(2026, 12, 6), LocalTime.of(9, 31)))
                .checkIn(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);

        assertThat(view.status()).isEqualTo(AttendanceStatus.PRESENT);
        verify(approvalRepository, never()).save(any());
    }

    // =================================================================================================
    // flagForgottenCheckout / inCheckInWindow - shared with manual entry
    // =================================================================================================

    @Test
    void flagForgottenCheckout_byAnAdmin_recordsTheAdminAsTheMaker_andWaitsForAnApprover() {
        LocalDate tuesday = LocalDate.of(2026, 12, 1);
        Attendance open = openPunch(tuesday, ist(tuesday, LocalTime.of(9, 0)));
        UUID adminId = UUID.randomUUID();
        Instant now = ist(tuesday, LocalTime.of(20, 0));

        service(clockAt(now)).flagForgottenCheckout(open, dayShiftAssignment().build(), adminId, now);

        assertThat(open.getCheckOutAt()).isEqualTo(ist(tuesday, LocalTime.of(18, 0)));
        assertThat(open.isCheckOutPrefilled()).isTrue();
        verify(attendances).save(open);
        AttendanceApproval flag = singleSavedDecision();
        assertThat(flag.getAttendanceId()).isEqualTo(open.getId());
        assertThat(flag.getSubject()).isEqualTo(ApprovalSubject.FORGOTTEN_CHECKOUT);
        assertThat(flag.getRequestedByAdminId()).isEqualTo(adminId);
        assertThat(flag.getRequestedAt()).isEqualTo(now);
        assertThat(flag.getStatus()).isEqualTo(ApprovalStatus.PENDING); // never self-approved (MS §0.4)
    }

    @Test
    void inCheckInWindow_runsFromTheEarliestCheckInUpToJustBeforeTheShiftEnd() {
        VacancyAssignmentSummary assignment = dayShiftAssignment().build();
        LocalDate tuesday = LocalDate.of(2026, 12, 1);
        AttendanceService service = service(clockAt(tuesday, LocalTime.NOON));

        assertThat(service.inCheckInWindow(assignment, tuesday, ist(tuesday, LocalTime.of(6, 59)))).isFalse();
        assertThat(service.inCheckInWindow(assignment, tuesday, ist(tuesday, LocalTime.of(7, 0)))).isTrue();
        assertThat(service.inCheckInWindow(assignment, tuesday, ist(tuesday, LocalTime.of(17, 59)))).isTrue();
        assertThat(service.inCheckInWindow(assignment, tuesday, ist(tuesday, LocalTime.of(18, 0)))).isFalse();
        assertThat(service.checkInWindowText(assignment, tuesday))
                .isEqualTo("07:00 on 1 Dec 2026 to 18:00 on 1 Dec 2026");
    }

    // =================================================================================================
    // requireEmployedOn - only a day payroll walks can be recorded (step 1h-2, plan §18 AO-18). checkIn calls it after
    // its active-assignment check; manual entry calls it too. It reads the clock's zone only, never the time.
    // =================================================================================================

    @Test
    void requireEmployedOn_anApplicationNeverAccepted_isRefused_evenForADateInsideTheVacancysDates() {
        AssignmentFixture fixture = dayShiftAssignment();
        fixture.active = false; // not active, and never ended: the application was never accepted
        VacancyAssignmentSummary neverAccepted = fixture.build();
        AttendanceService service = service(clockAt(LocalDate.of(2026, 12, 10), LocalTime.NOON));

        // 1 Dec lies inside the vacancy's dates (1 Nov 2026 to 31 Dec 2027): refused all the same.
        assertThatThrownBy(() -> service.requireEmployedOn(neverAccepted, LocalDate.of(2026, 12, 1)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("This application was never accepted, so it has no working days to record.");
    }

    /** AI-4: a day-1 no-show earns nothing, so none of its days can be recorded - not even the missed day 1 itself. */
    @Test
    void requireEmployedOn_anAssignmentEndedAsADay1NoShow_isRefusedForEveryDay_namingTheEndingDate() {
        AssignmentFixture fixture = dayShiftAssignment();
        fixture.assignmentStartedAt = Instant.parse("2026-12-01T00:00:00Z"); // day 1: Tue 1 Dec
        fixture.vacancyStartDate = LocalDate.of(2026, 12, 1);
        fixture.active = false;
        // Ended by the close-out at 00:30 IST on Wed 2 Dec (19:00 UTC on 1 Dec): the ending date is read in IST.
        fixture.assignmentEndedAt = Instant.parse("2026-12-01T19:00:00Z");
        fixture.assignmentEndedReason = AssignmentEndedReason.DAY1_NO_SHOW;
        VacancyAssignmentSummary noShow = fixture.build();
        AttendanceService service = service(clockAt(LocalDate.of(2026, 12, 10), LocalTime.NOON));
        String refusal = "This assignment ended as a day-1 no-show on 2 Dec 2026, so payroll pays none of its days; "
                + "no day can be recorded for it.";

        // Day 1 (before the ending: any other ending would take it) and the ending date itself are both refused.
        assertThatThrownBy(() -> service.requireEmployedOn(noShow, LocalDate.of(2026, 12, 1)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage(refusal);
        assertThatThrownBy(() -> service.requireEmployedOn(noShow, LocalDate.of(2026, 12, 2)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage(refusal);
    }

    /**
     * Any other ending: payroll walks up to the ending date (the ending date itself once it has a row), so a day up to
     * and on the ending date is taken and a day after it refused.
     */
    @Test
    void requireEmployedOn_anAssignmentEndedForAnotherReason_takesTheEndingDate_butRefusesTheDayAfter() {
        AssignmentFixture fixture = dayShiftAssignment();
        fixture.active = false;
        // Removed by the company at 01:00 IST on Sat 5 Dec (19:30 UTC on 4 Dec): the ending date is 5 Dec in the
        // clock's zone, not 4 Dec.
        fixture.assignmentEndedAt = Instant.parse("2026-12-04T19:30:00Z");
        fixture.assignmentEndedReason = AssignmentEndedReason.COMPANY_REMOVAL;
        VacancyAssignmentSummary removed = fixture.build();
        AttendanceService service = service(clockAt(LocalDate.of(2026, 12, 10), LocalTime.NOON));

        assertThatCode(() -> service.requireEmployedOn(removed, LocalDate.of(2026, 12, 4))).doesNotThrowAnyException();
        assertThatCode(() -> service.requireEmployedOn(removed, LocalDate.of(2026, 12, 5))).doesNotThrowAnyException();
        assertThatThrownBy(() -> service.requireEmployedOn(removed, LocalDate.of(2026, 12, 6)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("The assignment ended on 5 Dec 2026, so the shift of 6 Dec 2026 can't be recorded: "
                        + "payroll pays no day after the ending.");
    }

    /** The employed days: the first employed day to the vacancy's end date (the message as it was before AO-18). */
    @Test
    void requireEmployedOn_aDateOutsideTheEmployedDays_isRefusedNamingTheWorkingDays() {
        AssignmentFixture fixture = dayShiftAssignment(); // assigned on 1 Nov 2026, the vacancy runs to 31 Dec 2027
        VacancyAssignmentSummary assignment = fixture.build();
        AttendanceService service = service(clockAt(LocalDate.of(2026, 12, 10), LocalTime.NOON));

        assertThatThrownBy(() -> service.requireEmployedOn(assignment, LocalDate.of(2026, 10, 31)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("The shift of 31 Oct 2026 is outside this assignment's working days "
                        + "(1 Nov 2026 to 31 Dec 2027).");
        assertThatThrownBy(() -> service.requireEmployedOn(assignment, LocalDate.of(2028, 1, 1)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("The shift of 1 Jan 2028 is outside this assignment's working days "
                        + "(1 Nov 2026 to 31 Dec 2027).");

        fixture.vacancyEndDate = null; // a vacancy without an end date
        VacancyAssignmentSummary openEnded = fixture.build();
        assertThatThrownBy(() -> service.requireEmployedOn(openEnded, LocalDate.of(2026, 10, 31)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("The shift of 31 Oct 2026 is outside this assignment's working days (1 Nov 2026 onwards).");
    }

    @Test
    void requireEmployedOn_anActiveAssignment_takesAnyDayInsideTheEmployedDays_bothEndsIncluded() {
        VacancyAssignmentSummary assignment = dayShiftAssignment().build(); // employed 1 Nov 2026 to 31 Dec 2027
        AttendanceService service = service(clockAt(LocalDate.of(2026, 12, 10), LocalTime.NOON));

        // (A day still to come is manual entry's own check, not this one's.)
        assertThatCode(() -> service.requireEmployedOn(assignment, LocalDate.of(2026, 11, 1)))
                .doesNotThrowAnyException();
        assertThatCode(() -> service.requireEmployedOn(assignment, LocalDate.of(2026, 12, 1)))
                .doesNotThrowAnyException();
        assertThatCode(() -> service.requireEmployedOn(assignment, LocalDate.of(2027, 12, 31)))
                .doesNotThrowAnyException();
    }

    /**
     * Plan §18 AO-Q4: accepted at 20:00 on 1 Dec, after that day's 09:00-18:00 shift ended, the worker's day 1 is 2 Dec.
     * A date before day 1 but not before the vacancy's start says the acceptance came too late for it; a date before
     * the vacancy's start keeps the plain refusal.
     */
    @Test
    void requireEmployedOn_aShiftThatEndedBeforeTheWorkerWasAccepted_isRefused_sayingHeWasAcceptedTooLate() {
        AssignmentFixture fixture = dayShiftAssignment(); // the vacancy started on 1 Nov 2026
        fixture.assignmentStartedAt = ist(LocalDate.of(2026, 12, 1), LocalTime.of(20, 0));
        VacancyAssignmentSummary assignment = fixture.build();
        AttendanceService service = service(clockAt(LocalDate.of(2026, 12, 10), LocalTime.NOON));

        assertThatThrownBy(() -> service.requireEmployedOn(assignment, LocalDate.of(2026, 12, 1)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("The shift of 1 Dec 2026 is outside this assignment's working days (2 Dec 2026 to "
                        + "31 Dec 2027): the worker was accepted at 20:00 on 1 Dec 2026, too late for that shift.");
        assertThatThrownBy(() -> service.requireEmployedOn(assignment, LocalDate.of(2026, 11, 15)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("The shift of 15 Nov 2026 is outside this assignment's working days (2 Dec 2026 to "
                        + "31 Dec 2027): the worker was accepted at 20:00 on 1 Dec 2026, too late for that shift.");
        assertThatThrownBy(() -> service.requireEmployedOn(assignment, LocalDate.of(2026, 10, 31)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("The shift of 31 Oct 2026 is outside this assignment's working days (2 Dec 2026 to "
                        + "31 Dec 2027).");
        assertThatCode(() -> service.requireEmployedOn(assignment, LocalDate.of(2026, 12, 2))).doesNotThrowAnyException();
    }

    /** ... while accepted at 17:30, before that shift ended, the same day is their day 1. */
    @Test
    void requireEmployedOn_theShiftStillRunningWhenTheWorkerWasAccepted_isHisDayOne() {
        AssignmentFixture fixture = dayShiftAssignment();
        fixture.assignmentStartedAt = ist(LocalDate.of(2026, 12, 1), LocalTime.of(17, 30));
        VacancyAssignmentSummary assignment = fixture.build();
        AttendanceService service = service(clockAt(LocalDate.of(2026, 12, 10), LocalTime.NOON));

        assertThatCode(() -> service.requireEmployedOn(assignment, LocalDate.of(2026, 12, 1))).doesNotThrowAnyException();
    }

    /** Accepted after the vacancy's last shift ended (plan §18 AO-Q4): no working day at all, whatever the date. */
    @Test
    void requireEmployedOn_aWorkerAcceptedAfterTheVacancysLastShift_hasNoWorkingDays() {
        AssignmentFixture fixture = dayShiftAssignment();
        fixture.vacancyEndDate = LocalDate.of(2026, 12, 4);
        fixture.assignmentStartedAt = ist(LocalDate.of(2026, 12, 4), LocalTime.of(19, 0));
        VacancyAssignmentSummary assignment = fixture.build();
        AttendanceService service = service(clockAt(LocalDate.of(2026, 12, 10), LocalTime.NOON));

        String refusal = "This assignment has no working days: the worker was accepted at 19:00 on 4 Dec 2026, too late "
                + "for the vacancy's last shift (4 Dec 2026).";
        assertThatThrownBy(() -> service.requireEmployedOn(assignment, LocalDate.of(2026, 12, 4)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage(refusal);
        assertThatThrownBy(() -> service.requireEmployedOn(assignment, LocalDate.of(2026, 12, 5)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage(refusal);
    }

    // =================================================================================================
    // checkOut - the governing spec's own worked example: shift 9:00-18:00, grace 30 min
    // =================================================================================================

    @Test
    void checkOut_whenNoOpenPunch_throwsBusinessRuleException() {
        dayShiftAssignment().stub();
        stubOpenDays(); // no open day

        assertThatThrownBy(() -> service(clockAt(LocalDate.of(2026, 12, 1), LocalTime.of(18, 0)))
                .checkOut(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("No open check-in");
        verify(faceAuthService, never()).verify(any(), any(), any());
    }

    @Test
    void checkOut_whenFaceNotMatched_throwsBusinessRuleException() {
        dayShiftAssignment().stub();
        stubOpenDays(openPunch(LocalDate.of(2026, 12, 1), Instant.parse("2026-12-01T03:30:00Z")));
        when(faceAuthService.verify(eq(workerId), any(), anyString())).thenReturn(new FaceVerificationResult(false, 0.1));

        assertThatThrownBy(() -> service(clockAt(LocalDate.of(2026, 12, 1), LocalTime.of(18, 0)))
                .checkOut(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("Face verification failed");
        verify(attendances, never()).save(any());
    }

    @Test
    void checkOut_exactlyAtScheduledEnd_1800_noOvertimeRecorded() {
        dayShiftAssignment().stub();
        stubOpenDays(openPunch(LocalDate.of(2026, 12, 1), Instant.parse("2026-12-01T03:30:00Z")));
        stubMatchedFace();
        stubAutoSettings(30);
        stubSaveEchoesArgument();

        AttendanceFactView view = service(clockAt(LocalDate.of(2026, 12, 1), LocalTime.of(18, 0)))
                .checkOut(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);

        assertThat(view.overtimeMinutes()).isNull();
        assertThat(view.checkOutPrefilled()).isFalse();
        verify(approvalRepository, never()).save(any());
    }

    @Test
    void checkOut_leavingBeforeScheduledEnd_1700_noOvertimeNoGrace() {
        dayShiftAssignment().stub();
        stubOpenDays(openPunch(LocalDate.of(2026, 12, 1), Instant.parse("2026-12-01T03:30:00Z")));
        stubMatchedFace();
        stubAutoSettings(30);
        stubSaveEchoesArgument();

        AttendanceFactView view = service(clockAt(LocalDate.of(2026, 12, 1), LocalTime.of(17, 0)))
                .checkOut(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);

        assertThat(view.overtimeMinutes()).isNull();
    }

    @Test
    void checkOut_withinGraceAfterEnd_1815_noOvertime() {
        dayShiftAssignment().stub();
        stubOpenDays(openPunch(LocalDate.of(2026, 12, 1), Instant.parse("2026-12-01T03:30:00Z")));
        stubMatchedFace();
        stubAutoSettings(30);
        stubSaveEchoesArgument();

        AttendanceFactView view = service(clockAt(LocalDate.of(2026, 12, 1), LocalTime.of(18, 15)))
                .checkOut(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);

        assertThat(view.overtimeMinutes()).isNull();
    }

    @Test
    void checkOut_exactlyAtGraceBoundary_1830_stillNoOvertime() {
        dayShiftAssignment().stub();
        stubOpenDays(openPunch(LocalDate.of(2026, 12, 1), Instant.parse("2026-12-01T03:30:00Z")));
        stubMatchedFace();
        stubAutoSettings(30);
        stubSaveEchoesArgument();

        AttendanceFactView view = service(clockAt(LocalDate.of(2026, 12, 1), LocalTime.of(18, 30)))
                .checkOut(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);

        assertThat(view.overtimeMinutes()).isNull();
    }

    @Test
    void checkOut_oneMinutePastGrace_1831_belowOvertimeThreshold_stillPaidToScheduledEnd_noOvertimeRecorded() {
        dayShiftAssignment().stub(); // overtimeMinimumHours = 1 (60 min); only 31 min past end
        stubOpenDays(openPunch(LocalDate.of(2026, 12, 1), Instant.parse("2026-12-01T03:30:00Z")));
        stubMatchedFace();
        stubAutoSettings(30);
        stubSaveEchoesArgument();

        AttendanceFactView view = service(clockAt(LocalDate.of(2026, 12, 1), LocalTime.of(18, 31)))
                .checkOut(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);

        assertThat(view.overtimeMinutes()).isNull();
        verify(approvalRepository, never()).save(any());
    }

    @Test
    void checkOut_overtimeThresholdNotYetMet_59Minutes_noOvertimeRecorded() {
        dayShiftAssignment().stub();
        stubOpenDays(openPunch(LocalDate.of(2026, 12, 1), Instant.parse("2026-12-01T03:30:00Z")));
        stubMatchedFace();
        stubAutoSettings(30);
        stubSaveEchoesArgument();

        AttendanceFactView view = service(clockAt(LocalDate.of(2026, 12, 1), LocalTime.of(18, 59)))
                .checkOut(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);

        assertThat(view.overtimeMinutes()).isNull();
    }

    @Test
    void checkOut_overtimeThresholdExactlyMet_60Minutes_recordsFullActualOvertime() {
        dayShiftAssignment().stub();
        stubOpenDays(openPunch(LocalDate.of(2026, 12, 1), Instant.parse("2026-12-01T03:30:00Z")));
        stubMatchedFace();
        stubAutoSettings(30);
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
        stubOpenDays(openPunch(LocalDate.of(2026, 12, 1), Instant.parse("2026-12-01T03:30:00Z")));
        stubMatchedFace();
        stubAutoSettings(30);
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
        stubOpenDays(openPunch(LocalDate.of(2026, 12, 1), Instant.parse("2026-12-01T03:30:00Z")));
        stubMatchedFace();
        stubAutoSettings(30);
        stubSaveEchoesArgument();

        AttendanceFactView view = service(clockAt(LocalDate.of(2026, 12, 1), LocalTime.of(21, 0)))
                .checkOut(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);

        assertThat(view.overtimeMinutes()).isNull();
    }

    @Test
    void checkOut_wellPastOvertimeThreshold_recordsFullActualNotJustMinimum() {
        dayShiftAssignment().stub();
        stubOpenDays(openPunch(LocalDate.of(2026, 12, 1), Instant.parse("2026-12-01T03:30:00Z")));
        stubMatchedFace();
        stubAutoSettings(30);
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
        stubOpenDays(openPunch(LocalDate.of(2026, 12, 1), Instant.parse("2026-12-01T13:30:00Z")));
        stubMatchedFace();
        stubAutoSettings(30);
        stubSaveEchoesArgument();

        // Out at 21:00: 180 minutes after the shift end, but only the 120 after the check-in were worked.
        AttendanceFactView view = service(clockAt(LocalDate.of(2026, 12, 1), LocalTime.of(21, 0)))
                .checkOut(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);

        assertThat(view.overtimeMinutes()).isEqualTo(120);
    }

    @Test
    void checkOut_overtimeNotAllowedByVacancy_neverAppliesRegardlessOfTimePast() {
        AssignmentFixture fixture = dayShiftAssignment();
        fixture.overtimeAllowed = false;
        fixture.stub();
        stubOpenDays(openPunch(LocalDate.of(2026, 12, 1), Instant.parse("2026-12-01T03:30:00Z")));
        stubMatchedFace();
        stubAutoSettings(30);
        stubSaveEchoesArgument();

        AttendanceFactView view = service(clockAt(LocalDate.of(2026, 12, 1), LocalTime.of(21, 0)))
                .checkOut(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);

        assertThat(view.overtimeMinutes()).isNull();
    }

    // =================================================================================================
    // checkOut - the overtime decision (step 1h-2, plan §18 AJ-11, AL-2; the 22 Dec bug)
    // =================================================================================================

    @Test
    void checkOut_noOvertimeRecorded_opensNoOvertimeDecision_evenInManualMode() {
        dayShiftAssignment().stub();
        stubOpenDays(openPunch(LocalDate.of(2026, 12, 1), Instant.parse("2026-12-01T03:30:00Z")));
        stubMatchedFace();
        stubSettings(30, ApprovalMode.AUTO, ApprovalMode.MANUAL, ApprovalMode.AUTO, ApprovalMode.AUTO);
        stubSaveEchoesArgument();

        // 18:59: past the grace but short of the 60-minute minimum - no overtime recorded, so nothing to approve.
        AttendanceFactView view = service(clockAt(LocalDate.of(2026, 12, 1), LocalTime.of(18, 59)))
                .checkOut(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);

        assertThat(view.overtimeMinutes()).isNull();
        verify(approvalRepository, never()).save(any());
    }

    @Test
    void checkOut_overtimeApplies_manualMode_opensAnOvertimeDecisionForTheRecordedMinutes() {
        dayShiftAssignment().stub();
        stubOpenDays(openPunch(LocalDate.of(2026, 12, 1), Instant.parse("2026-12-01T03:30:00Z")));
        stubMatchedFace();
        stubSettings(30, ApprovalMode.AUTO, ApprovalMode.MANUAL, ApprovalMode.AUTO, ApprovalMode.AUTO);
        stubSaveEchoesArgument();
        Instant now = ist(LocalDate.of(2026, 12, 1), LocalTime.of(19, 0));

        AttendanceFactView view = service(clockAt(now))
                .checkOut(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);

        assertThat(view.overtimeMinutes()).isEqualTo(60);
        AttendanceApproval overtime = singleSavedDecision();
        assertPendingRequest(overtime, view.id(), ApprovalSubject.OVERTIME, now);
        assertThat(overtime.getRequestedMinutes()).isEqualTo(60);
        assertThat(overtime.getApprovedMinutes()).isNull();
    }

    @Test
    void checkOut_overtimeApplies_autoMode_opensNoDecision() {
        dayShiftAssignment().stub();
        stubOpenDays(openPunch(LocalDate.of(2026, 12, 1), Instant.parse("2026-12-01T03:30:00Z")));
        stubMatchedFace();
        stubAutoSettings(30);
        stubSaveEchoesArgument();

        AttendanceFactView view = service(clockAt(LocalDate.of(2026, 12, 1), LocalTime.of(19, 0)))
                .checkOut(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);

        assertThat(view.overtimeMinutes()).isEqualTo(60); // recorded, and paid as recorded (no decision)
        verify(approvalRepository, never()).save(any());
    }

    /** The 22 Dec bug: overtime must get its own decision whatever else the day is waiting for. */
    @Test
    void checkOut_overtimeWhileALateArrivalIsStillPending_stillOpensItsOwnOvertimeDecision() {
        dayShiftAssignment().stub();
        Attendance day = openPunch(LocalDate.of(2026, 12, 1), Instant.parse("2026-12-01T04:05:00Z")); // 9:35 IST - late
        AttendanceApproval lateArrival = AttendanceApproval.request(day.getId(), ApprovalSubject.LATE_ARRIVAL, null,
                day.getCheckInAt());
        when(approvalRepository.findByAttendanceIdAndSupersededAtIsNull(day.getId())).thenReturn(List.of(lateArrival));
        stubOpenDays(day);
        stubMatchedFace();
        stubSettings(30, ApprovalMode.MANUAL, ApprovalMode.MANUAL, ApprovalMode.AUTO, ApprovalMode.AUTO);
        stubSaveEchoesArgument();
        Instant now = ist(LocalDate.of(2026, 12, 1), LocalTime.of(19, 0));

        AttendanceFactView view = service(clockAt(now))
                .checkOut(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);

        assertThat(view.overtimeMinutes()).isEqualTo(60);
        AttendanceApproval overtime = singleSavedDecision();
        assertPendingRequest(overtime, day.getId(), ApprovalSubject.OVERTIME, now);
        assertThat(overtime.getRequestedMinutes()).isEqualTo(60);
        // The late arrival is decided on its own: untouched, still pending and current.
        assertThat(lateArrival.isPending()).isTrue();
        assertThat(lateArrival.isCurrent()).isTrue();
        verify(approvalRepository, never()).saveAndFlush(any());
    }

    /** The 22 Dec bug as found: a late arrival approved before the check-out let the overtime through unapproved. */
    @Test
    void checkOut_overtimeAfterTheLateArrivalWasApproved_stillOpensItsOwnOvertimeDecision() {
        dayShiftAssignment().stub();
        Attendance day = openPunch(LocalDate.of(2026, 12, 1), Instant.parse("2026-12-01T04:05:00Z")); // 9:35 IST - late
        AttendanceApproval lateArrival = AttendanceApproval.request(day.getId(), ApprovalSubject.LATE_ARRIVAL, null,
                day.getCheckInAt());
        lateArrival.approve(UUID.randomUUID(), ist(LocalDate.of(2026, 12, 1), LocalTime.of(12, 0)), null, null);
        when(approvalRepository.findByAttendanceIdAndSupersededAtIsNull(day.getId())).thenReturn(List.of(lateArrival));
        stubOpenDays(day);
        stubMatchedFace();
        stubSettings(30, ApprovalMode.MANUAL, ApprovalMode.MANUAL, ApprovalMode.AUTO, ApprovalMode.AUTO);
        stubSaveEchoesArgument();
        Instant now = ist(LocalDate.of(2026, 12, 1), LocalTime.of(19, 0));

        AttendanceFactView view = service(clockAt(now))
                .checkOut(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);

        assertThat(view.overtimeMinutes()).isEqualTo(60);
        AttendanceApproval overtime = singleSavedDecision();
        assertPendingRequest(overtime, day.getId(), ApprovalSubject.OVERTIME, now);
        assertThat(overtime.getRequestedMinutes()).isEqualTo(60);
        assertThat(lateArrival.getStatus()).isEqualTo(ApprovalStatus.APPROVED);
    }

    // =================================================================================================
    // checkOut - the forgotten check-out cut-off (step 1h-2, plan §18 AL-10, AJ-13)
    // =================================================================================================

    @Test
    void checkOut_oneMinuteBeforeTheCutOff_isStillTaken() {
        dayShiftAssignment().stub();
        stubOpenDays(openPunch(LocalDate.of(2026, 12, 1), Instant.parse("2026-12-01T03:30:00Z")));
        stubMatchedFace();
        stubAutoSettings(30);
        stubSaveEchoesArgument();

        // 21:59: the cut-off is 22:00 (the 18:00 shift end plus 4 hours).
        AttendanceFactView view = service(clockAt(LocalDate.of(2026, 12, 1), LocalTime.of(21, 59)))
                .checkOut(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);

        assertThat(view.checkOutAt()).isEqualTo(ist(LocalDate.of(2026, 12, 1), LocalTime.of(21, 59)));
        assertThat(view.checkOutPrefilled()).isFalse();
        assertThat(view.overtimeMinutes()).isEqualTo(239);
        verify(payrollSettingLookup)
                .getNumber(PayrollSettingKey.FORGOTTEN_CHECKOUT_CUTOFF_HOURS, LocalDate.of(2026, 12, 1));
    }

    @Test
    void checkOut_atTheCutOff_flagsTheDayAsAForgottenCheckOut_commitsTheFlag_thenRefusesWithCheckOutClosed() {
        dayShiftAssignment().stub();
        LocalDate tuesday = LocalDate.of(2026, 12, 1);
        Attendance open = openPunch(tuesday, ist(tuesday, LocalTime.of(9, 0)));
        stubOpenDays(open);
        stubAutoSettings(30);
        stubSaveEchoesArgument();
        // 22:00 = the 18:00 shift end plus the 4-hour cut-off: from now on this day's check-out is closed.
        Instant now = ist(tuesday, LocalTime.of(22, 0));

        assertThatThrownBy(() -> service(clockAt(now))
                .checkOut(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null))
                .isInstanceOfSatisfying(AttendanceTimeLimitException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(AttendanceTimeLimitException.CHECK_OUT_CLOSED);
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                })
                .hasMessageContaining("Check-out for the shift of 1 Dec 2026 closed at 22:00 on 1 Dec 2026")
                .hasMessageContaining("(18:00 on 1 Dec 2026)");

        // The day is flagged: pre-filled at the shift end, no overtime, the worker's check-out never taken.
        assertThat(open.getCheckOutAt()).isEqualTo(ist(tuesday, LocalTime.of(18, 0)));
        assertThat(open.isCheckOutPrefilled()).isTrue();
        assertThat(open.getOvertimeMinutes()).isNull();
        assertThat(open.getCheckOutFaceVerified()).isNull();
        AttendanceApproval flag = singleSavedDecision();
        assertPendingRequest(flag, open.getId(), ApprovalSubject.FORGOTTEN_CHECKOUT, now);
        // The flag is written in the check-out's own REQUIRES_NEW transaction, which commits before the refusal.
        InOrder order = inOrder(transactionManager, attendances, approvalRepository);
        order.verify(transactionManager).getTransaction(argThat(definition -> definition != null
                && definition.getPropagationBehavior() == TransactionDefinition.PROPAGATION_REQUIRES_NEW));
        order.verify(attendances).save(open);
        order.verify(approvalRepository).save(flag);
        order.verify(transactionManager).commit(transactionStatus);
        verify(transactionManager, never()).rollback(any());
        verify(faceAuthService, never()).verify(any(), any(), any()); // the cut-off is checked before the face
    }

    @Test
    void checkOut_withAnOlderOpenDayPastItsCutOff_flagsThatOne_andChecksOutTheNewerOne() {
        dayShiftAssignment().stub();
        LocalDate monday = LocalDate.of(2026, 11, 30);
        LocalDate tuesday = LocalDate.of(2026, 12, 1);
        Attendance older = openPunch(monday, ist(monday, LocalTime.of(9, 0)));    // cut-off 22:00 on Monday: passed
        Attendance newer = openPunch(tuesday, ist(tuesday, LocalTime.of(9, 0))); // cut-off 22:00 on Tuesday: not yet
        stubOpenDays(older, newer);
        stubMatchedFace();
        stubAutoSettings(30);
        stubSaveEchoesArgument();
        Instant now = ist(tuesday, LocalTime.of(18, 0));

        AttendanceFactView view = service(clockAt(now))
                .checkOut(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);

        assertThat(view.id()).isEqualTo(newer.getId());
        assertThat(view.checkOutAt()).isEqualTo(now);
        assertThat(view.checkOutPrefilled()).isFalse();
        assertThat(view.checkOutFaceVerified()).isTrue();
        assertThat(older.getCheckOutAt()).isEqualTo(ist(monday, LocalTime.of(18, 0)));
        assertThat(older.isCheckOutPrefilled()).isTrue();
        assertPendingRequest(singleSavedDecision(), older.getId(), ApprovalSubject.FORGOTTEN_CHECKOUT, now);
    }

    // =================================================================================================
    // checkOutClosesAt - the earlier of the cut-off and the next date's check-in opening, never before the shift end
    // (step 1h-3, plan §18 AO-Q1). Check-in and check-out both stop at it.
    // =================================================================================================

    /** A 20-hour 6:00-2:00 shift: 2 Dec's check-in opens at 4:00, before 1 Dec's 4-hour cut-off (6:00). */
    private AssignmentFixture twentyHourShiftAssignment() {
        AssignmentFixture fixture = dayShiftAssignment();
        fixture.shiftStart = LocalTime.of(6, 0);
        fixture.shiftEnd = LocalTime.of(2, 0);
        return fixture;
    }

    /** A 24-hour 8:00 shift: 2 Dec's check-in opens at 6:00, while the shift of 1 Dec still runs until 8:00. */
    private AssignmentFixture roundTheClockAssignment() {
        AssignmentFixture fixture = dayShiftAssignment();
        fixture.shiftStart = LocalTime.of(8, 0);
        fixture.shiftEnd = LocalTime.of(8, 0);
        return fixture;
    }

    /**
     * AO-Q1's bug: this day used to take its check-out until 6:00 (2:00 plus the cut-off), so a worker who forgot it
     * and came back at 4:00, when the next shift's check-in opens, was told to check out first - and that check-out
     * recorded overtime nobody worked. Now the day closes as the next check-in opens: it is flagged, and the check-in
     * goes on.
     */
    @Test
    void checkIn_aVeryLongShift_whenTheNextDatesCheckInOpens_flagsTheOpenDay_andTheCheckInGoesAhead() {
        twentyHourShiftAssignment().stub();
        LocalDate tuesday = LocalDate.of(2026, 12, 1);
        LocalDate wednesday = LocalDate.of(2026, 12, 2);
        Attendance open = openPunch(tuesday, ist(tuesday, LocalTime.of(6, 0))); // never checked out
        stubOpenDays(open);
        stubMatchedFace();
        stubAutoSettings(30);
        stubSaveEchoesArgument();
        Instant now = ist(wednesday, LocalTime.of(4, 0));

        AttendanceFactView view = service(clockAt(now))
                .checkIn(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);

        assertThat(view.attendanceDate()).isEqualTo(wednesday);
        assertThat(open.getCheckOutAt()).isEqualTo(ist(wednesday, LocalTime.of(2, 0))); // pre-filled at the shift end
        assertThat(open.isCheckOutPrefilled()).isTrue();
        assertThat(open.getOvertimeMinutes()).isNull();
        assertPendingRequest(singleSavedDecision(), open.getId(), ApprovalSubject.FORGOTTEN_CHECKOUT, now);
    }

    /** Until the next date's check-in opens the day still takes its check-out (no check-in could be taken then). */
    @Test
    void checkIn_aVeryLongShift_beforeTheNextDatesCheckInOpens_isRefused_checkOutFirst() {
        twentyHourShiftAssignment().stub();
        LocalDate tuesday = LocalDate.of(2026, 12, 1);
        Attendance open = openPunch(tuesday, ist(tuesday, LocalTime.of(6, 0)));
        stubOpenDays(open);

        assertThatThrownBy(() -> service(clockAt(LocalDate.of(2026, 12, 2), LocalTime.of(3, 59)))
                .checkIn(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("Still checked in for the shift of 1 Dec 2026: check out first (check-out is taken until "
                        + "04:00 on 2 Dec 2026).");
        assertThat(open.getCheckOutAt()).isNull();
        verify(attendances, never()).save(any());
        verify(faceAuthService, never()).verify(any(), any(), any());
    }

    @Test
    void checkOut_aVeryLongShift_oneMinuteBeforeTheNextDatesCheckInOpens_isTaken() {
        twentyHourShiftAssignment().stub();
        LocalDate tuesday = LocalDate.of(2026, 12, 1);
        stubOpenDays(openPunch(tuesday, ist(tuesday, LocalTime.of(6, 0))));
        stubMatchedFace();
        stubAutoSettings(30);
        stubSaveEchoesArgument();
        Instant now = ist(LocalDate.of(2026, 12, 2), LocalTime.of(3, 59));

        AttendanceFactView view = service(clockAt(now))
                .checkOut(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);

        assertThat(view.checkOutAt()).isEqualTo(now);
        assertThat(view.checkOutPrefilled()).isFalse();
        assertThat(view.overtimeMinutes()).isEqualTo(119); // from the 2:00 shift end (grace 30 min, starts after 1 h)
    }

    @Test
    void checkOut_aVeryLongShift_whenTheNextDatesCheckInOpens_isClosed_andTheDayFlaggedAtTheShiftEnd() {
        twentyHourShiftAssignment().stub();
        LocalDate tuesday = LocalDate.of(2026, 12, 1);
        Attendance open = openPunch(tuesday, ist(tuesday, LocalTime.of(6, 0)));
        stubOpenDays(open);
        stubMatchedFace();
        stubAutoSettings(30);
        stubSaveEchoesArgument();
        Instant now = ist(LocalDate.of(2026, 12, 2), LocalTime.of(4, 0)); // the cut-off would have been 6:00

        assertThatThrownBy(() -> service(clockAt(now))
                .checkOut(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null))
                .isInstanceOfSatisfying(AttendanceTimeLimitException.class,
                        e -> assertThat(e.getCode()).isEqualTo(AttendanceTimeLimitException.CHECK_OUT_CLOSED))
                .hasMessage("Check-out for the shift of 1 Dec 2026 closed at 04:00 on 2 Dec 2026. The day is flagged "
                        + "as a forgotten check-out with the check-out at the shift end (02:00 on 2 Dec 2026); an "
                        + "approver may move it earlier.");
        assertThat(open.getCheckOutAt()).isEqualTo(ist(LocalDate.of(2026, 12, 2), LocalTime.of(2, 0)));
        assertThat(open.isCheckOutPrefilled()).isTrue();
        assertThat(open.getOvertimeMinutes()).isNull();
        assertPendingRequest(singleSavedDecision(), open.getId(), ApprovalSubject.FORGOTTEN_CHECKOUT, now);
        verify(faceAuthService, never()).verify(any(), any(), any());
    }

    /**
     * The earliest check-in in force on the NEXT date decides (it opens that date's window), not the shift date's: a
     * settings change raises it from 2 to 3 hours from 2 Dec, so 2 Dec's check-in opens at 3:00 and 1 Dec stops taking
     * its check-out then, not at 4:00. The cut-off is the one in force on the shift date.
     */
    @Test
    void checkOut_closesWithTheNextDatesEarliestCheckIn_andTheShiftDatesCutOff() {
        twentyHourShiftAssignment().stub();
        LocalDate tuesday = LocalDate.of(2026, 12, 1);
        LocalDate wednesday = LocalDate.of(2026, 12, 2);
        stubOpenDays(openPunch(tuesday, ist(tuesday, LocalTime.of(6, 0))));
        stubMatchedFace(); // a wrong closing time would take the check-out instead of refusing it
        stubAutoSettings(30);
        stubSaveEchoesArgument();
        when(payrollSettingLookup.getNumber(PayrollSettingKey.EARLIEST_CHECK_IN_HOURS, wednesday))
                .thenReturn(new BigDecimal("3"));

        assertThatThrownBy(() -> service(clockAt(wednesday, LocalTime.of(3, 0)))
                .checkOut(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null))
                .isInstanceOfSatisfying(AttendanceTimeLimitException.class,
                        e -> assertThat(e.getCode()).isEqualTo(AttendanceTimeLimitException.CHECK_OUT_CLOSED))
                .hasMessageStartingWith("Check-out for the shift of 1 Dec 2026 closed at 03:00 on 2 Dec 2026.");
        verify(payrollSettingLookup).getNumber(PayrollSettingKey.FORGOTTEN_CHECKOUT_CUTOFF_HOURS, tuesday);
        verify(payrollSettingLookup).getNumber(PayrollSettingKey.EARLIEST_CHECK_IN_HOURS, wednesday);
        verify(payrollSettingLookup, never()).getNumber(PayrollSettingKey.EARLIEST_CHECK_IN_HOURS, tuesday);
        verify(payrollSettingLookup, never()).getNumber(PayrollSettingKey.FORGOTTEN_CHECKOUT_CUTOFF_HOURS, wednesday);
    }

    /**
     * The next calendar date closes the day whatever that date is for the assignment (plan §18 AO-Q1): a week-off still
     * takes a check-in (week-off work), and the vacancy's last day closes the same way, so the closing is a rule of the
     * vacancy's shift and the two settings alone.
     */
    @Test
    void checkOutClosesAt_theNextCalendarDateCounts_evenAWeekOff_orAfterTheVacancysLastDay() {
        AssignmentFixture fixture = twentyHourShiftAssignment();
        LocalDate saturday = LocalDate.of(2026, 12, 5); // the next date is Sunday, the week-off
        AttendanceService service = service(clockAt(saturday, LocalTime.NOON));

        assertThat(service.checkOutClosesAt(saturday, fixture.build()))
                .isEqualTo(ist(LocalDate.of(2026, 12, 6), LocalTime.of(4, 0)));
        fixture.vacancyEndDate = LocalDate.of(2026, 12, 1);
        assertThat(service.checkOutClosesAt(LocalDate.of(2026, 12, 1), fixture.build()))
                .isEqualTo(ist(LocalDate.of(2026, 12, 2), LocalTime.of(4, 0)));
    }

    /** A check-in inside the next window while a 24-hour shift still runs: "check out first", until the shift end. */
    @Test
    void checkIn_a24HourShift_inTheNextDatesWindowWhileItsShiftStillRuns_isRefused_checkOutFirst_untilItsEnd() {
        roundTheClockAssignment().stub();
        LocalDate tuesday = LocalDate.of(2026, 12, 1);
        Attendance open = openPunch(tuesday, ist(tuesday, LocalTime.of(8, 0)));
        stubOpenDays(open);

        assertThatThrownBy(() -> service(clockAt(LocalDate.of(2026, 12, 2), LocalTime.of(7, 0)))
                .checkIn(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("Still checked in for the shift of 1 Dec 2026: check out first (check-out is taken until "
                        + "08:00 on 2 Dec 2026).");
        verify(attendances, never()).save(any());
        verify(faceAuthService, never()).verify(any(), any(), any());
    }

    @Test
    void checkIn_a24HourShift_atItsEnd_flagsTheOpenDay_andChecksIntoTheNextShift() {
        roundTheClockAssignment().stub();
        LocalDate tuesday = LocalDate.of(2026, 12, 1);
        LocalDate wednesday = LocalDate.of(2026, 12, 2);
        Attendance open = openPunch(tuesday, ist(tuesday, LocalTime.of(8, 0)));
        stubOpenDays(open);
        stubMatchedFace();
        stubAutoSettings(30);
        stubSaveEchoesArgument();
        Instant now = ist(wednesday, LocalTime.of(8, 0));

        AttendanceFactView view = service(clockAt(now))
                .checkIn(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);

        assertThat(view.attendanceDate()).isEqualTo(wednesday);
        assertThat(open.getCheckOutAt()).isEqualTo(now); // pre-filled at the shift end
        assertThat(open.isCheckOutPrefilled()).isTrue();
        assertPendingRequest(singleSavedDecision(), open.getId(), ApprovalSubject.FORGOTTEN_CHECKOUT, now);
    }

    /**
     * The approved rule has no time after a 24-hour shift's end (plan §18 AO-Q1; a later floor would keep the day open
     * into the next shift, the very problem AO-Q1 fixes): a check-out five minutes late is refused and the day is
     * flagged at the shift end, 8:00 (before AO-Q1 it was taken until 12:00).
     */
    @Test
    void checkOut_a24HourShift_fiveMinutesAfterItsEnd_isClosed_andTheDayFlaggedAtTheShiftEnd() {
        roundTheClockAssignment().stub();
        LocalDate tuesday = LocalDate.of(2026, 12, 1);
        Attendance open = openPunch(tuesday, ist(tuesday, LocalTime.of(8, 0)));
        stubOpenDays(open);
        stubMatchedFace();
        stubAutoSettings(30);
        stubSaveEchoesArgument();
        Instant now = ist(LocalDate.of(2026, 12, 2), LocalTime.of(8, 5));

        assertThatThrownBy(() -> service(clockAt(now))
                .checkOut(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null))
                .isInstanceOfSatisfying(AttendanceTimeLimitException.class,
                        e -> assertThat(e.getCode()).isEqualTo(AttendanceTimeLimitException.CHECK_OUT_CLOSED))
                .hasMessage("Check-out for the shift of 1 Dec 2026 closed at 08:00 on 2 Dec 2026. The day is flagged "
                        + "as a forgotten check-out with the check-out at the shift end (08:00 on 2 Dec 2026); an "
                        + "approver may move it earlier.");
        assertThat(open.getCheckOutAt()).isEqualTo(ist(LocalDate.of(2026, 12, 2), LocalTime.of(8, 0)));
        assertThat(open.isCheckOutPrefilled()).isTrue();
        assertThat(open.getOvertimeMinutes()).isNull();
        assertPendingRequest(singleSavedDecision(), open.getId(), ApprovalSubject.FORGOTTEN_CHECKOUT, now);
        verify(faceAuthService, never()).verify(any(), any(), any());
    }

    // =================================================================================================
    // An assignment that ends (plan §18 AO-Q3): it takes no more check-outs, and its open day is flagged at its limit -
    // the shift end, or the moment of the ending when that came earlier (after an extension clash always the shift end).
    // A check-in asks once more, after the face, whether the assignment is still active.
    // =================================================================================================

    /** The day-shift assignment, ended at {@code endedAt} for {@code reason} (so no longer active). */
    private AssignmentFixture endedAssignment(Instant endedAt, AssignmentEndedReason reason) {
        AssignmentFixture fixture = dayShiftAssignment();
        fixture.active = false;
        fixture.assignmentEndedAt = endedAt;
        fixture.assignmentEndedReason = reason;
        return fixture;
    }

    @Test
    void checkIn_readsWhetherTheAssignmentIsStillActive_afterTheFace_andBeforeTheSave() {
        dayShiftAssignment().stub();
        stubOpenDays();
        stubMatchedFace();
        stubAutoSettings(30);
        stubSaveEchoesArgument();

        service(clockAt(LocalDate.of(2026, 12, 1), LocalTime.of(9, 0)))
                .checkIn(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);

        InOrder order = inOrder(faceAuthService, scheduleLookup, attendances);
        order.verify(faceAuthService).verify(eq(workerId), any(), anyString());
        order.verify(scheduleLookup).isActive(vacancyApplicationId);
        order.verify(attendances).save(any());
    }

    /** Active when the check-in started, ended while the face was being checked: refused, and nothing is saved. */
    @Test
    void checkIn_whenTheAssignmentEndedDuringTheFaceCheck_isRefusedAfterIt_andNothingIsSaved() {
        dayShiftAssignment().stub();
        stubOpenDays();
        stubMatchedFace();
        stubAutoSettings(30);
        when(scheduleLookup.isActive(vacancyApplicationId)).thenReturn(false);

        assertThatThrownBy(() -> service(clockAt(LocalDate.of(2026, 12, 1), LocalTime.of(9, 0)))
                .checkIn(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("This assignment is not currently active (already ended, or never accepted).");
        InOrder order = inOrder(faceAuthService, scheduleLookup);
        order.verify(faceAuthService).verify(eq(workerId), any(), anyString());
        order.verify(scheduleLookup).isActive(vacancyApplicationId);
        verify(attendances, never()).save(any());
        verify(approvalRepository, never()).save(any());
    }

    /** Removed at 14:00 while checked in since 9:00: a check-out at 15:00 is refused, and the day is flagged at 14:00. */
    @Test
    void checkOut_afterTheAssignmentEnded_flagsTheOpenDayAtTheEnding_commitsTheFlag_andRefusesNamingTheEnding() {
        LocalDate tuesday = LocalDate.of(2026, 12, 1);
        endedAssignment(ist(tuesday, LocalTime.of(14, 0)), AssignmentEndedReason.COMPANY_REMOVAL).stub();
        Attendance open = openPunch(tuesday, ist(tuesday, LocalTime.of(9, 0)));
        stubOpenDays(open);
        stubSaveEchoesArgument();
        Instant now = ist(tuesday, LocalTime.of(15, 0));

        assertThatThrownBy(() -> service(clockAt(now))
                .checkOut(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null))
                .isInstanceOfSatisfying(AttendanceTimeLimitException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(AttendanceTimeLimitException.CHECK_OUT_CLOSED);
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                })
                .hasMessage("This assignment ended at 14:00 on 1 Dec 2026, so it takes no more check-outs. The shift "
                        + "of 1 Dec 2026 is flagged as a forgotten check-out with the check-out at 14:00 on 1 Dec 2026; "
                        + "an approver may move it earlier.");

        assertThat(open.getCheckOutAt()).isEqualTo(ist(tuesday, LocalTime.of(14, 0)));
        assertThat(open.isCheckOutPrefilled()).isTrue();
        assertThat(open.getOvertimeMinutes()).isNull();
        assertThat(open.getCheckOutFaceVerified()).isNull();
        AttendanceApproval flag = singleSavedDecision();
        assertPendingRequest(flag, open.getId(), ApprovalSubject.FORGOTTEN_CHECKOUT, now);
        // Written in the check-out's own transaction, which commits before the refusal.
        InOrder order = inOrder(transactionManager, attendances, approvalRepository);
        order.verify(transactionManager).getTransaction(any());
        order.verify(attendances).save(open);
        order.verify(approvalRepository).save(flag);
        order.verify(transactionManager).commit(transactionStatus);
        verify(transactionManager, never()).rollback(any());
        // An ended assignment takes no check-out whatever the time: no face call, no setting read.
        verify(faceAuthService, never()).verify(any(), any(), any());
        verify(settingService, never()).getEffective(any(), any());
        verify(payrollSettingLookup, never()).getNumber(any(PayrollSettingKey.class), any(LocalDate.class));
    }

    /**
     * An extension clash at 11:00 ends the assignment too, so the check-out is refused all the same; the worker keeps the
     * old end date and finishes the shift, so the day is flagged at the shift end (the user's decision, 22 Dec).
     */
    @Test
    void checkOut_afterAnExtensionClash_isRefusedToo_andTheDayFlaggedAtTheShiftEnd() {
        LocalDate tuesday = LocalDate.of(2026, 12, 1);
        endedAssignment(ist(tuesday, LocalTime.of(11, 0)), AssignmentEndedReason.EXTENSION_CONFLICT).stub();
        Attendance open = openPunch(tuesday, ist(tuesday, LocalTime.of(9, 0)));
        stubOpenDays(open);
        stubSaveEchoesArgument();
        Instant now = ist(tuesday, LocalTime.of(15, 0));

        assertThatThrownBy(() -> service(clockAt(now))
                .checkOut(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null))
                .isInstanceOfSatisfying(AttendanceTimeLimitException.class,
                        e -> assertThat(e.getCode()).isEqualTo(AttendanceTimeLimitException.CHECK_OUT_CLOSED))
                .hasMessage("This assignment ended at 11:00 on 1 Dec 2026, so it takes no more check-outs. The shift "
                        + "of 1 Dec 2026 is flagged as a forgotten check-out with the check-out at 18:00 on 1 Dec 2026; "
                        + "an approver may move it earlier.");
        assertThat(open.getCheckOutAt()).isEqualTo(ist(tuesday, LocalTime.of(18, 0)));
        assertThat(open.isCheckOutPrefilled()).isTrue();
        assertPendingRequest(singleSavedDecision(), open.getId(), ApprovalSubject.FORGOTTEN_CHECKOUT, now);
        verify(faceAuthService, never()).verify(any(), any(), any());
    }

    @Test
    void checkOut_withNothingOpen_onAnEndedAssignment_saysWhenItEnded() {
        LocalDate tuesday = LocalDate.of(2026, 12, 1);
        endedAssignment(ist(tuesday, LocalTime.of(14, 0)), AssignmentEndedReason.COMPANY_REMOVAL).stub();
        stubOpenDays(); // the ending's listener flagged the day first

        assertThatThrownBy(() -> service(clockAt(tuesday, LocalTime.of(15, 0)))
                .checkOut(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("No open check-in to check out of on this assignment (it ended at 14:00 on 1 Dec 2026).");
        verify(attendances, never()).save(any());
        verify(faceAuthService, never()).verify(any(), any(), any());
    }

    @Test
    void checkOut_withNothingOpen_onARunningAssignment_saysJustThat() {
        dayShiftAssignment().stub();
        stubOpenDays();

        assertThatThrownBy(() -> service(clockAt(LocalDate.of(2026, 12, 1), LocalTime.of(18, 0)))
                .checkOut(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("No open check-in to check out of on this assignment.");
    }

    /**
     * Step 1h-4's hourly job flags a day whose check-out closed, so the day is no longer open. A late check-out for it
     * still gets {@code CHECK_OUT_CLOSED} while the flag waits for an approver, with the same text as before the flag
     * (review of step 1h-4), and nothing is saved or face-checked.
     */
    @Test
    void checkOut_forADayTheHourlyJobFlagged_isStillRefusedWithCheckOutClosed() {
        LocalDate tuesday = LocalDate.of(2026, 12, 1);
        dayShiftAssignment().stub();
        stubOpenDays(); // flagged at 22:05: no longer open
        Attendance flagged = openPunch(tuesday, ist(tuesday, LocalTime.of(9, 0)));
        flagged.markForgottenCheckout(ist(tuesday, LocalTime.of(18, 0)));
        when(attendances.findFirstByVacancyApplicationIdOrderByAttendanceDateDesc(vacancyApplicationId))
                .thenReturn(Optional.of(flagged));
        when(approvalRepository.findByAttendanceIdAndSupersededAtIsNull(flagged.getId())).thenReturn(List.of(
                AttendanceApproval.request(flagged.getId(), ApprovalSubject.FORGOTTEN_CHECKOUT, null,
                        ist(tuesday, LocalTime.of(22, 5)))));

        assertThatThrownBy(() -> service(clockAt(tuesday, LocalTime.of(23, 0)))
                .checkOut(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null))
                .isInstanceOfSatisfying(AttendanceTimeLimitException.class,
                        e -> assertThat(e.getCode()).isEqualTo(AttendanceTimeLimitException.CHECK_OUT_CLOSED))
                .hasMessage("Check-out for the shift of 1 Dec 2026 closed at 22:00 on 1 Dec 2026. The day is flagged "
                        + "as a forgotten check-out with the check-out at the shift end (18:00 on 1 Dec 2026); an "
                        + "approver may move it earlier.");
        verify(attendances, never()).save(any());
        verify(faceAuthService, never()).verify(any(), any(), any());
    }

    /**
     * An admin may flag a day as a forgotten check-out once its shift ended, before its check-out closes. Until it
     * closes (22:00 here) a check-out isn't told it closed - it hasn't: nothing is open, so it gets the plain refusal.
     */
    @Test
    void checkOut_forADayAnAdminFlaggedBeforeItsCheckOutClosed_saysNothingIsOpen() {
        LocalDate tuesday = LocalDate.of(2026, 12, 1);
        dayShiftAssignment().stub();
        stubOpenDays();
        Attendance flagged = openPunch(tuesday, ist(tuesday, LocalTime.of(9, 0)));
        flagged.markForgottenCheckout(ist(tuesday, LocalTime.of(18, 0)));
        when(attendances.findFirstByVacancyApplicationIdOrderByAttendanceDateDesc(vacancyApplicationId))
                .thenReturn(Optional.of(flagged));
        when(approvalRepository.findByAttendanceIdAndSupersededAtIsNull(flagged.getId())).thenReturn(List.of(
                AttendanceApproval.request(flagged.getId(), ApprovalSubject.FORGOTTEN_CHECKOUT, UUID.randomUUID(),
                        ist(tuesday, LocalTime.of(19, 0)))));

        assertThatThrownBy(() -> service(clockAt(tuesday, LocalTime.of(20, 0)))
                .checkOut(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null))
                .isNotInstanceOf(AttendanceTimeLimitException.class)
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("No open check-in to check out of on this assignment.");
        verify(attendances, never()).save(any());
        verify(faceAuthService, never()).verify(any(), any(), any());
    }

    /** Once the flag was decided, nothing about that day is pending: a check-out is told nothing is open. */
    @Test
    void checkOut_afterTheFlaggedDayWasDecided_saysNothingIsOpen() {
        LocalDate tuesday = LocalDate.of(2026, 12, 1);
        dayShiftAssignment().stub();
        stubOpenDays();
        Attendance flagged = openPunch(tuesday, ist(tuesday, LocalTime.of(9, 0)));
        flagged.markForgottenCheckout(ist(tuesday, LocalTime.of(18, 0)));
        AttendanceApproval decided = AttendanceApproval.request(flagged.getId(), ApprovalSubject.FORGOTTEN_CHECKOUT,
                null, ist(tuesday, LocalTime.of(22, 5)));
        decided.systemApprove(ist(LocalDate.of(2027, 1, 5), LocalTime.of(1, 0)));
        when(attendances.findFirstByVacancyApplicationIdOrderByAttendanceDateDesc(vacancyApplicationId))
                .thenReturn(Optional.of(flagged));
        when(approvalRepository.findByAttendanceIdAndSupersededAtIsNull(flagged.getId())).thenReturn(List.of(decided));

        assertThatThrownBy(() -> service(clockAt(LocalDate.of(2027, 1, 6), LocalTime.of(8, 0)))
                .checkOut(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("No open check-in to check out of on this assignment.");
    }

    /** Inside the check-out's own transaction, the open days are locked first and the assignment is read after. */
    @Test
    void checkOut_locksTheOpenDaysBeforeReadingTheAssignment_insideItsTransaction() {
        dayShiftAssignment().stub();
        LocalDate tuesday = LocalDate.of(2026, 12, 1);
        stubOpenDays(openPunch(tuesday, ist(tuesday, LocalTime.of(9, 0))));
        stubMatchedFace();
        stubAutoSettings(30);
        stubSaveEchoesArgument();

        service(clockAt(tuesday, LocalTime.of(18, 0)))
                .checkOut(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);

        InOrder order = inOrder(transactionManager, attendances, scheduleLookup);
        order.verify(transactionManager).getTransaction(any());
        order.verify(attendances).findOpenCheckInsForUpdate(vacancyApplicationId);
        order.verify(scheduleLookup).get(vacancyApplicationId);
        order.verify(transactionManager).commit(transactionStatus);
    }

    @Test
    void checkOut_unknownAssignment_isNotFound_andItsTransactionRolledBack() {
        when(scheduleLookup.get(vacancyApplicationId)).thenThrow(new ResourceNotFoundException("Vacancy application not found"));
        stubOpenDays();

        assertThatThrownBy(() -> service(clockAt(LocalDate.of(2026, 12, 1), LocalTime.of(18, 0)))
                .checkOut(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(transactionManager).rollback(transactionStatus);
        verify(attendances, never()).save(any());
    }

    @Test
    void flagForgottenCheckouts_withNothingOpen_returnsZero_withoutReadingTheAssignment() {
        stubOpenDays();

        int flagged = service(clockAt(LocalDate.of(2026, 12, 1), LocalTime.of(15, 0)))
                .flagForgottenCheckouts(vacancyApplicationId);

        assertThat(flagged).isZero();
        verify(attendances).findOpenCheckInsForUpdate(vacancyApplicationId);
        verify(scheduleLookup, never()).get(any());
        verify(attendances, never()).save(any());
        verify(approvalRepository, never()).save(any());
    }

    /**
     * The hourly job (step 1h-4, plan §18 AJ-13): a running assignment's open day is flagged once its check-out has
     * closed (09:00-18:00 with the 4-hour cut-off: 22:00), pre-filled at the shift end for an approver.
     */
    @Test
    void flagForgottenCheckouts_onARunningAssignment_flagsAnOpenDayOnceItsCheckOutHasClosed() {
        dayShiftAssignment().stub();
        LocalDate tuesday = LocalDate.of(2026, 12, 1);
        Attendance open = openPunch(tuesday, ist(tuesday, LocalTime.of(9, 0)));
        stubOpenDays(open);
        stubSaveEchoesArgument();
        Instant now = ist(tuesday, LocalTime.of(23, 5));

        int flagged = service(clockAt(now)).flagForgottenCheckouts(vacancyApplicationId);

        assertThat(flagged).isEqualTo(1);
        assertThat(open.getCheckOutAt()).isEqualTo(ist(tuesday, LocalTime.of(18, 0)));
        assertThat(open.isCheckOutPrefilled()).isTrue();
        assertThat(open.getOvertimeMinutes()).isNull();
        assertPendingRequest(singleSavedDecision(), open.getId(), ApprovalSubject.FORGOTTEN_CHECKOUT, now);
        verify(payrollSettingLookup).getNumber(PayrollSettingKey.FORGOTTEN_CHECKOUT_CUTOFF_HOURS, tuesday);
        verify(payrollSettingLookup).getNumber(PayrollSettingKey.EARLIEST_CHECK_IN_HOURS, tuesday.plusDays(1));
    }

    /** The closing moment itself flags (the check-out is refused from then on); a minute before, the day stays open. */
    @Test
    void flagForgottenCheckouts_onARunningAssignment_flagsFromTheClosingMoment_neverBefore() {
        dayShiftAssignment().stub();
        LocalDate tuesday = LocalDate.of(2026, 12, 1);
        Attendance open = openPunch(tuesday, ist(tuesday, LocalTime.of(9, 0)));
        stubOpenDays(open);
        stubSaveEchoesArgument();

        assertThat(service(clockAt(tuesday, LocalTime.of(21, 59))).flagForgottenCheckouts(vacancyApplicationId))
                .isZero();
        assertThat(open.getCheckOutAt()).isNull();
        verify(attendances, never()).save(any());
        verify(approvalRepository, never()).save(any());

        assertThat(service(clockAt(tuesday, LocalTime.of(22, 0))).flagForgottenCheckouts(vacancyApplicationId))
                .isEqualTo(1);
        assertThat(open.getCheckOutAt()).isEqualTo(ist(tuesday, LocalTime.of(18, 0)));
    }

    /** A setting with no value on the day: nothing is flagged and the job hears why (it logs it and goes on). */
    @Test
    void flagForgottenCheckouts_onARunningAssignment_withoutACutOffValue_flagsNothing_andSaysWhy() {
        dayShiftAssignment().stub();
        LocalDate tuesday = LocalDate.of(2026, 12, 1);
        Attendance open = openPunch(tuesday, ist(tuesday, LocalTime.of(9, 0)));
        stubOpenDays(open);
        when(payrollSettingLookup.getNumber(PayrollSettingKey.FORGOTTEN_CHECKOUT_CUTOFF_HOURS, tuesday))
                .thenThrow(new PayrollRateNotConfiguredException("No value for the forgotten check-out cut-off"));

        assertThatThrownBy(() -> service(clockAt(tuesday, LocalTime.of(23, 5)))
                .flagForgottenCheckouts(vacancyApplicationId))
                .isInstanceOf(PayrollRateNotConfiguredException.class);
        assertThat(open.getCheckOutAt()).isNull();
        verify(approvalRepository, never()).save(any());
    }

    /** The main case: removed by the company at 14:00 while checked in since 9:00. A redelivered event flags nothing. */
    @Test
    void flagForgottenCheckouts_aRemovalDuringTheShift_flagsTheOpenDayAtTheRemoval_andARepeatFlagsNothing() {
        LocalDate tuesday = LocalDate.of(2026, 12, 1);
        endedAssignment(ist(tuesday, LocalTime.of(14, 0)), AssignmentEndedReason.COMPANY_REMOVAL).stub();
        Attendance open = openPunch(tuesday, ist(tuesday, LocalTime.of(9, 0)));
        // The locked read finds the day open the first time; once flagged it is no longer open.
        when(attendances.findOpenCheckInsForUpdate(vacancyApplicationId)).thenReturn(List.of(open), List.of());
        stubSaveEchoesArgument();
        Instant now = ist(tuesday, LocalTime.of(14, 0, 2)); // the listener runs just after the ending commits
        AttendanceService service = service(clockAt(now));

        assertThat(service.flagForgottenCheckouts(vacancyApplicationId)).isEqualTo(1);
        assertThat(service.flagForgottenCheckouts(vacancyApplicationId)).isZero();

        assertThat(open.getCheckOutAt()).isEqualTo(ist(tuesday, LocalTime.of(14, 0)));
        assertThat(open.isCheckOutPrefilled()).isTrue();
        assertThat(open.getOvertimeMinutes()).isNull();
        assertPendingRequest(singleSavedDecision(), open.getId(), ApprovalSubject.FORGOTTEN_CHECKOUT, now);
        verify(faceAuthService, never()).verify(any(), any(), any());
        verify(payrollSettingLookup, never()).getNumber(any(PayrollSettingKey.class), any(LocalDate.class));
    }

    /** An extension clash at 11:00: the worker keeps the old end date and finishes the shift, so 18:00. */
    @Test
    void flagForgottenCheckouts_anExtensionClashDuringTheShift_flagsTheOpenDayAtTheShiftEnd() {
        LocalDate tuesday = LocalDate.of(2026, 12, 1);
        endedAssignment(ist(tuesday, LocalTime.of(11, 0)), AssignmentEndedReason.EXTENSION_CONFLICT).stub();
        Attendance open = openPunch(tuesday, ist(tuesday, LocalTime.of(9, 0)));
        stubOpenDays(open);
        stubSaveEchoesArgument();

        int flagged = service(clockAt(tuesday, LocalTime.of(11, 0))).flagForgottenCheckouts(vacancyApplicationId);

        assertThat(flagged).isEqualTo(1);
        assertThat(open.getCheckOutAt()).isEqualTo(ist(tuesday, LocalTime.of(18, 0)));
        assertThat(open.isCheckOutPrefilled()).isTrue();
    }

    /**
     * An auto-exit at 00:30 on 2 Dec ends the assignment long after the shift of an older open day (26 Nov, the last day
     * the worker came): that day is flagged at its own shift end, like any forgotten check-out.
     */
    @Test
    void flagForgottenCheckouts_anEndingAfterTheShiftEnd_flagsTheOpenDayAtTheShiftEnd() {
        LocalDate thursday = LocalDate.of(2026, 11, 26);
        Instant endedAt = ist(LocalDate.of(2026, 12, 2), LocalTime.of(0, 30));
        endedAssignment(endedAt, AssignmentEndedReason.AUTO_EXIT_ABSENCE).stub();
        Attendance open = openPunch(thursday, ist(thursday, LocalTime.of(9, 0)));
        stubOpenDays(open);
        stubSaveEchoesArgument();

        assertThat(service(clockAt(endedAt)).flagForgottenCheckouts(vacancyApplicationId)).isEqualTo(1);

        assertThat(open.getCheckOutAt()).isEqualTo(ist(thursday, LocalTime.of(18, 0)));
    }

    /**
     * A check-in that slipped in just after the ending (the race the re-check after the face narrows): the limit, 14:00,
     * is before the 14:30 check-in, so the day is flagged at the check-in - 0 minutes, never a check-out before it.
     */
    @Test
    void flagForgottenCheckouts_aCheckInAfterTheEnding_isFlaggedAtTheCheckIn_neverBeforeIt() {
        LocalDate tuesday = LocalDate.of(2026, 12, 1);
        endedAssignment(ist(tuesday, LocalTime.of(14, 0)), AssignmentEndedReason.COMPANY_REMOVAL).stub();
        Attendance open = openPunch(tuesday, ist(tuesday, LocalTime.of(14, 30)));
        stubOpenDays(open);
        stubSaveEchoesArgument();

        service(clockAt(tuesday, LocalTime.of(15, 0))).flagForgottenCheckouts(vacancyApplicationId);

        assertThat(open.getCheckOutAt()).isEqualTo(ist(tuesday, LocalTime.of(14, 30)));
        assertThat(open.isCheckOutPrefilled()).isTrue();
    }

    /** Every open day is flagged, each at its own limit: an older one at its shift end, today's at the removal. */
    @Test
    void flagForgottenCheckouts_flagsEveryOpenDay_eachAtItsOwnLimit() {
        LocalDate monday = LocalDate.of(2026, 11, 30);
        LocalDate tuesday = LocalDate.of(2026, 12, 1);
        endedAssignment(ist(tuesday, LocalTime.of(14, 0)), AssignmentEndedReason.COMPANY_REMOVAL).stub();
        Attendance older = openPunch(monday, ist(monday, LocalTime.of(9, 0)));
        Attendance newer = openPunch(tuesday, ist(tuesday, LocalTime.of(9, 0)));
        stubOpenDays(older, newer);
        stubSaveEchoesArgument();
        Instant now = ist(tuesday, LocalTime.of(14, 1));

        int flagged = service(clockAt(now)).flagForgottenCheckouts(vacancyApplicationId);

        assertThat(flagged).isEqualTo(2);
        assertThat(older.getCheckOutAt()).isEqualTo(ist(monday, LocalTime.of(18, 0)));
        assertThat(newer.getCheckOutAt()).isEqualTo(ist(tuesday, LocalTime.of(14, 0)));
        List<AttendanceApproval> decisions = savedDecisions(2);
        assertPendingRequest(decisions.get(0), older.getId(), ApprovalSubject.FORGOTTEN_CHECKOUT, now);
        assertPendingRequest(decisions.get(1), newer.getId(), ApprovalSubject.FORGOTTEN_CHECKOUT, now);
    }

    /** A 22:00-06:00 night shift, removed at 02:00 on 2 Dec while it ran: the shift of 1 Dec is flagged at 02:00. */
    @Test
    void flagForgottenCheckouts_aNightShiftRemovedAfterMidnight_isFlaggedAtTheRemoval() {
        LocalDate tuesday = LocalDate.of(2026, 12, 1);
        Instant removedAt = ist(LocalDate.of(2026, 12, 2), LocalTime.of(2, 0));
        AssignmentFixture fixture = endedAssignment(removedAt, AssignmentEndedReason.COMPANY_REMOVAL);
        fixture.shiftStart = LocalTime.of(22, 0);
        fixture.shiftEnd = LocalTime.of(6, 0);
        fixture.stub();
        Attendance open = openPunch(tuesday, ist(tuesday, LocalTime.of(22, 0)));
        stubOpenDays(open);
        stubSaveEchoesArgument();

        assertThat(service(clockAt(removedAt)).flagForgottenCheckouts(vacancyApplicationId)).isEqualTo(1);

        assertThat(open.getCheckOutAt()).isEqualTo(removedAt);
    }

    @Test
    void forgottenCheckoutLimit_isTheShiftEnd_orTheEndingWhenItCameEarlier_exceptAfterAnExtensionClash() {
        LocalDate tuesday = LocalDate.of(2026, 12, 1);
        Instant shiftEnd = ist(tuesday, LocalTime.of(18, 0));
        Instant at14 = ist(tuesday, LocalTime.of(14, 0));
        AttendanceService service = service(clockAt(tuesday, LocalTime.of(23, 0)));

        ForgottenCheckoutLimit running = service.forgottenCheckoutLimit(tuesday, dayShiftAssignment().build());
        assertThat(running).isEqualTo(new ForgottenCheckoutLimit(shiftEnd, false));
        assertThat(running.label()).isEqualTo("the shift end");

        ForgottenCheckoutLimit removed = service.forgottenCheckoutLimit(tuesday,
                endedAssignment(at14, AssignmentEndedReason.COMPANY_REMOVAL).build());
        assertThat(removed).isEqualTo(new ForgottenCheckoutLimit(at14, true));
        assertThat(removed.label()).isEqualTo("the moment the assignment ended");
        assertThat(service.forgottenCheckoutLimit(tuesday,
                endedAssignment(at14, AssignmentEndedReason.AUTO_EXIT_ABSENCE).build()))
                .isEqualTo(new ForgottenCheckoutLimit(at14, true));

        // An ending exactly at the shift end, or after it, leaves the shift end.
        assertThat(service.forgottenCheckoutLimit(tuesday,
                endedAssignment(shiftEnd, AssignmentEndedReason.COMPANY_REMOVAL).build()))
                .isEqualTo(new ForgottenCheckoutLimit(shiftEnd, false));
        assertThat(service.forgottenCheckoutLimit(tuesday,
                endedAssignment(ist(tuesday, LocalTime.of(20, 0)), AssignmentEndedReason.COMPANY_REMOVAL).build()))
                .isEqualTo(new ForgottenCheckoutLimit(shiftEnd, false));

        // An extension clash mid-shift: the worker finishes the shift.
        assertThat(service.forgottenCheckoutLimit(tuesday,
                endedAssignment(ist(tuesday, LocalTime.of(11, 0)), AssignmentEndedReason.EXTENSION_CONFLICT).build()))
                .isEqualTo(new ForgottenCheckoutLimit(shiftEnd, false));
    }

    @Test
    void endingCap_isNoneWhileRunning_theEnding_andAfterAnExtensionClashTheLaterOfTheEndingAndTheShiftEnd() {
        LocalDate tuesday = LocalDate.of(2026, 12, 1);
        Instant shiftEnd = ist(tuesday, LocalTime.of(18, 0));
        Instant at11 = ist(tuesday, LocalTime.of(11, 0));
        Instant at20 = ist(tuesday, LocalTime.of(20, 0));
        AttendanceService service = service(clockAt(tuesday, LocalTime.of(23, 0)));

        assertThat(service.endingCap(tuesday, dayShiftAssignment().build())).isNull();
        assertThat(service.endingCap(tuesday, endedAssignment(at11, AssignmentEndedReason.COMPANY_REMOVAL).build()))
                .isEqualTo(at11);
        assertThat(service.endingCap(tuesday, endedAssignment(at20, AssignmentEndedReason.COMPANY_REMOVAL).build()))
                .isEqualTo(at20);
        assertThat(service.endingCap(tuesday, endedAssignment(at11, AssignmentEndedReason.EXTENSION_CONFLICT).build()))
                .isEqualTo(shiftEnd);
        assertThat(service.endingCap(tuesday, endedAssignment(at20, AssignmentEndedReason.EXTENSION_CONFLICT).build()))
                .isEqualTo(at20);
    }

    // =================================================================================================
    // The day-final event (step 1h-3, plan §18 AP-4): publishIfFinal publishes only when DayPayStatus says the day has a
    // credit to make now; the check-out calls it on its recorded branch only, and check-in never
    // =================================================================================================

    /** The day-final events published, in order: exactly {@code count}. */
    private List<AttendanceDayFinalizedEvent> publishedEvents(int count) {
        ArgumentCaptor<AttendanceDayFinalizedEvent> published = ArgumentCaptor.forClass(AttendanceDayFinalizedEvent.class);
        verify(events, times(count)).publishEvent(published.capture());
        return published.getAllValues();
    }

    /** The fixture's assignment, paid as {@code type}. */
    private VacancyAssignmentSummary assignmentOfType(VacancyType type) {
        AssignmentFixture fixture = dayShiftAssignment();
        fixture.vacancyType = type;
        return fixture.build();
    }

    /** A manual entry rejected on Sun 6 Dec, a week-off (plan §18 AP-3): an unworked {@code WEEK_OFF} row. */
    private Attendance unworkedWeekOff() {
        LocalDate sunday = LocalDate.of(2026, 12, 6);
        Attendance row = withId(new Attendance(vacancyApplicationId, sunday, ist(sunday, LocalTime.of(9, 0)),
                ist(sunday, LocalTime.of(18, 0)), null, UUID.randomUUID(), false));
        row.rejectManualEntry(AttendanceStatus.WEEK_OFF);
        return row;
    }

    @Test
    void publishIfFinal_aCheckedOutDayWithNothingPending_publishesTheEventForThatDay() {
        LocalDate tuesday = LocalDate.of(2026, 12, 1);
        Attendance day = finalDay(tuesday, LocalTime.of(9, 0), LocalTime.of(18, 0));

        service(clockAt(tuesday, LocalTime.of(18, 0))).publishIfFinal(day, dayShiftAssignment().build());

        AttendanceDayFinalizedEvent event = publishedEvents(1).get(0);
        assertThat(event.attendanceId()).isEqualTo(day.getId());
        assertThat(event.vacancyApplicationId()).isEqualTo(vacancyApplicationId);
        assertThat(event.attendanceDate()).isEqualTo(tuesday);
        assertThat(event.eventId()).isNotNull();
        // Judged by the day's current decisions, read when it publishes.
        verify(approvalRepository).findByAttendanceIdAndSupersededAtIsNull(day.getId());
    }

    /** A pending overtime or week-off decision holds only its own extra pay (AJ-16): the day still publishes. */
    @Test
    void publishIfFinal_aPendingOvertimeOrWeekOffWorkDecision_stillPublishes() {
        LocalDate sunday = LocalDate.of(2026, 12, 6); // worked on the week-off, an hour past the shift end
        Attendance day = finalDay(sunday, LocalTime.of(9, 0), LocalTime.of(19, 0));
        Instant askedAt = ist(sunday, LocalTime.of(19, 0));
        when(approvalRepository.findByAttendanceIdAndSupersededAtIsNull(day.getId())).thenReturn(List.of(
                AttendanceApproval.request(day.getId(), ApprovalSubject.WEEK_OFF_WORK, null, askedAt),
                AttendanceApproval.overtime(day.getId(), 60, null, askedAt)));

        service(clockAt(askedAt)).publishIfFinal(day, dayShiftAssignment().build());

        assertThat(publishedEvents(1).get(0).attendanceId()).isEqualTo(day.getId());
    }

    @Test
    void publishIfFinal_aPendingDecisionAboutTheDayItself_publishesNothing() {
        LocalDate tuesday = LocalDate.of(2026, 12, 1);
        Attendance day = finalDay(tuesday, LocalTime.of(9, 35), LocalTime.of(18, 0)); // late: waiting for its decision
        when(approvalRepository.findByAttendanceIdAndSupersededAtIsNull(day.getId())).thenReturn(List.of(
                AttendanceApproval.request(day.getId(), ApprovalSubject.LATE_ARRIVAL, null, day.getCheckInAt())));

        service(clockAt(tuesday, LocalTime.of(18, 0))).publishIfFinal(day, dayShiftAssignment().build());

        verifyNoInteractions(events);
    }

    /** An unworked week-off row (AP-3) is a paid day off for Salary only: every other type pays it nothing. */
    @Test
    void publishIfFinal_anUnworkedWeekOffRow_publishesNothing_evenOnASalaryAssignment() {
        // Plan §18 AP-3: a Salary one is a paid day off, which the payroll walk pays like a week-off with no row, with
        // the same waits (for day 1, and for an earlier working day with no row yet). The event never announces it.
        Attendance weekOff = unworkedWeekOff();
        AttendanceService service = service(clockAt(LocalDate.of(2026, 12, 7), LocalTime.of(10, 0)));

        for (VacancyType type : VacancyType.values()) {
            service.publishIfFinal(weekOff, assignmentOfType(type));
        }

        verifyNoInteractions(events);
    }

    @Test
    void publishIfFinal_anOpenDay_anAbsence_orALeaveDay_publishesNothing() {
        LocalDate tuesday = LocalDate.of(2026, 12, 1);
        AttendanceService service = service(clockAt(tuesday, LocalTime.of(20, 0)));
        VacancyAssignmentSummary salary = assignmentOfType(VacancyType.SALARY);

        service.publishIfFinal(openPunch(tuesday, ist(tuesday, LocalTime.of(9, 0))), salary);
        for (AttendanceStatus absence : List.of(AttendanceStatus.ABSENT_UNEXCUSED, AttendanceStatus.ABSENT_EXCUSED,
                AttendanceStatus.ON_LEAVE_PAID)) {
            service.publishIfFinal(withId(new Attendance(vacancyApplicationId, tuesday, absence)), salary);
        }

        verifyNoInteractions(events);
    }

    @Test
    void publishIfFinal_pieceRate_publishesOnlyOnceTheDaysUnitsAreDecided() {
        LocalDate tuesday = LocalDate.of(2026, 12, 1);
        Attendance day = finalDay(tuesday, LocalTime.of(9, 0), LocalTime.of(18, 0));
        AttendanceService service = service(clockAt(tuesday, LocalTime.of(20, 0)));
        VacancyAssignmentSummary pieceRate = assignmentOfType(VacancyType.PIECE_RATE);

        service.publishIfFinal(day, pieceRate); // no units recorded yet
        AttendanceApproval units = AttendanceApproval.units(day.getId(), new BigDecimal("35"), UUID.randomUUID(),
                ist(tuesday, LocalTime.of(18, 30)));
        when(approvalRepository.findByAttendanceIdAndSupersededAtIsNull(day.getId())).thenReturn(List.of(units));
        service.publishIfFinal(day, pieceRate); // recorded, waiting for the checker
        verifyNoInteractions(events);

        units.approve(UUID.randomUUID(), ist(tuesday, LocalTime.of(19, 0)), null, new BigDecimal("35"));
        service.publishIfFinal(day, pieceRate);
        assertThat(publishedEvents(1).get(0).attendanceId()).isEqualTo(day.getId());
    }

    /** A check-out that is taken publishes the day's event inside its own transaction, after the save. */
    @Test
    void checkOut_recorded_publishesTheDayFinalizedEvent_afterTheSave_insideItsTransaction() {
        dayShiftAssignment().stub();
        LocalDate tuesday = LocalDate.of(2026, 12, 1);
        Attendance open = openPunch(tuesday, ist(tuesday, LocalTime.of(9, 0)));
        stubOpenDays(open);
        stubMatchedFace();
        stubAutoSettings(30);
        stubSaveEchoesArgument();

        service(clockAt(tuesday, LocalTime.of(18, 0)))
                .checkOut(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);

        AttendanceDayFinalizedEvent event = publishedEvents(1).get(0);
        assertThat(event.attendanceId()).isEqualTo(open.getId());
        assertThat(event.vacancyApplicationId()).isEqualTo(vacancyApplicationId);
        assertThat(event.attendanceDate()).isEqualTo(tuesday);
        InOrder order = inOrder(transactionManager, attendances, events);
        order.verify(transactionManager).getTransaction(any());
        order.verify(attendances).findOpenCheckInsForUpdate(vacancyApplicationId); // the day's row lock
        order.verify(attendances).save(open);
        order.verify(events).publishEvent(any(AttendanceDayFinalizedEvent.class));
        order.verify(transactionManager).commit(transactionStatus);
    }

    /** Overtime waiting for its decision (Manual mode) holds only the overtime pay: the check-out still publishes. */
    @Test
    void checkOut_withItsOvertimeWaitingForADecision_stillPublishes() {
        dayShiftAssignment().stub();
        LocalDate tuesday = LocalDate.of(2026, 12, 1);
        Attendance open = openPunch(tuesday, ist(tuesday, LocalTime.of(9, 0)));
        stubOpenDays(open);
        stubMatchedFace();
        stubSettings(30, ApprovalMode.AUTO, ApprovalMode.MANUAL, ApprovalMode.AUTO, ApprovalMode.AUTO);
        stubSaveEchoesArgument();
        Instant now = ist(tuesday, LocalTime.of(19, 0));
        // The day's current decisions as the database returns them once the check-out opened the overtime request.
        when(approvalRepository.findByAttendanceIdAndSupersededAtIsNull(open.getId()))
                .thenReturn(List.of(AttendanceApproval.overtime(open.getId(), 60, null, now)));

        service(clockAt(now)).checkOut(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);

        assertPendingRequest(singleSavedDecision(), open.getId(), ApprovalSubject.OVERTIME, now);
        assertThat(publishedEvents(1).get(0).attendanceId()).isEqualTo(open.getId());
    }

    /** A late arrival still waiting for its decision holds the whole day: the check-out publishes nothing. */
    @Test
    void checkOut_whileALateArrivalWaitsForItsDecision_publishesNothing() {
        dayShiftAssignment().stub();
        LocalDate tuesday = LocalDate.of(2026, 12, 1);
        Attendance day = openPunch(tuesday, ist(tuesday, LocalTime.of(9, 35)));
        when(approvalRepository.findByAttendanceIdAndSupersededAtIsNull(day.getId())).thenReturn(List.of(
                AttendanceApproval.request(day.getId(), ApprovalSubject.LATE_ARRIVAL, null, day.getCheckInAt())));
        stubOpenDays(day);
        stubMatchedFace();
        stubSettings(30, ApprovalMode.MANUAL, ApprovalMode.AUTO, ApprovalMode.AUTO, ApprovalMode.AUTO);
        stubSaveEchoesArgument();

        service(clockAt(tuesday, LocalTime.of(18, 0)))
                .checkOut(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);

        verify(attendances).save(day);
        verifyNoInteractions(events);
    }

    /** At the cut-off the day is flagged as a forgotten check-out instead, which waits for its decision: no event. */
    @Test
    void checkOut_atTheCutOff_publishesNothing() {
        dayShiftAssignment().stub();
        LocalDate tuesday = LocalDate.of(2026, 12, 1);
        stubOpenDays(openPunch(tuesday, ist(tuesday, LocalTime.of(9, 0))));
        stubAutoSettings(30);
        stubSaveEchoesArgument();

        assertThatThrownBy(() -> service(clockAt(tuesday, LocalTime.of(22, 0)))
                .checkOut(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null))
                .isInstanceOf(AttendanceTimeLimitException.class);

        verifyNoInteractions(events);
    }

    /** After the assignment ended no check-out is taken (the open day is flagged at the ending): no event. */
    @Test
    void checkOut_afterTheAssignmentEnded_publishesNothing() {
        LocalDate tuesday = LocalDate.of(2026, 12, 1);
        endedAssignment(ist(tuesday, LocalTime.of(14, 0)), AssignmentEndedReason.COMPANY_REMOVAL).stub();
        stubOpenDays(openPunch(tuesday, ist(tuesday, LocalTime.of(9, 0))));
        stubSaveEchoesArgument();

        assertThatThrownBy(() -> service(clockAt(tuesday, LocalTime.of(15, 0)))
                .checkOut(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null))
                .isInstanceOf(AttendanceTimeLimitException.class);

        verifyNoInteractions(events);
    }

    /** A check-in never makes a day final for pay: it publishes nothing. */
    @Test
    void checkIn_publishesNothing() {
        dayShiftAssignment().stub();
        stubOpenDays();
        stubMatchedFace();
        stubAutoSettings(30);
        stubSaveEchoesArgument();

        service(clockAt(LocalDate.of(2026, 12, 1), LocalTime.of(9, 0)))
                .checkIn(vacancyApplicationId, new byte[]{1}, "image/jpeg", null, null, false, null);

        verify(attendances).save(any());
        verifyNoInteractions(events);
    }

    // =================================================================================================
    // closeOutMissedDays
    // =================================================================================================

    private void stubNoRowsYet() {
        when(attendances.findLatestAttendanceDate(vacancyApplicationId)).thenReturn(Optional.empty());
    }

    /** The assignment's settled mark stands at {@code date} (plan §18 AP-5): the close-out scan starts the day after. */
    private void stubSettledThrough(LocalDate date) {
        when(payProgress.findSettledThrough(vacancyApplicationId)).thenReturn(Optional.of(date));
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
        stubSettledThrough(LocalDate.of(2026, 12, 1));
        when(attendances.findByVacancyApplicationIdAndAttendanceDate(vacancyApplicationId, LocalDate.of(2026, 12, 2)))
                .thenReturn(Optional.empty());
        when(leaveLookup.hasApprovedOrPendingLeave(vacancyApplicationId, LocalDate.of(2026, 12, 2))).thenReturn(false);
        when(payrollSettingLookup.getNumber(eq(PayrollSettingKey.AUTO_EXIT_ABSENCE_DAYS), any())).thenReturn(new BigDecimal("3"));
        when(attendances.findByVacancyApplicationIdAndStatusNotOrderByAttendanceDateDesc(eq(vacancyApplicationId),
                eq(AttendanceStatus.WEEK_OFF), any()))
                .thenReturn(List.of(mock(Attendance.class))); // only 1 row on file, not 3 -> no auto-exit
        stubSaveEchoesArgument();

        int created = service(clockAt(LocalDate.of(2026, 12, 3), LocalTime.of(0, 0))).closeOutMissedDays();

        assertThat(created).isEqualTo(1);
        verify(attendances).save(argThat(f ->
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
        stubSettledThrough(LocalDate.of(2026, 12, 1));
        when(attendances.findByVacancyApplicationIdAndAttendanceDate(vacancyApplicationId, LocalDate.of(2026, 12, 2)))
                .thenReturn(Optional.empty());
        when(leaveLookup.hasApprovedOrPendingLeave(vacancyApplicationId, LocalDate.of(2026, 12, 2))).thenReturn(false);
        when(payrollSettingLookup.getNumber(eq(PayrollSettingKey.AUTO_EXIT_ABSENCE_DAYS), any())).thenReturn(new BigDecimal("3"));
        when(attendances.findByVacancyApplicationIdAndStatusNotOrderByAttendanceDateDesc(eq(vacancyApplicationId),
                eq(AttendanceStatus.WEEK_OFF), any()))
                .thenReturn(List.of(mock(Attendance.class)));
        stubSaveEchoesArgument();

        int created = service(clockAt(LocalDate.of(2026, 12, 3), LocalTime.of(0, 0))).closeOutMissedDays();

        assertThat(created).isEqualTo(1);
        verify(attendances).save(argThat(f ->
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
        stubSettledThrough(LocalDate.of(2026, 12, 1));
        when(attendances.findByVacancyApplicationIdAndAttendanceDate(vacancyApplicationId, LocalDate.of(2026, 12, 2)))
                .thenReturn(Optional.empty());
        when(leaveLookup.hasApprovedOrPendingLeave(vacancyApplicationId, LocalDate.of(2026, 12, 2))).thenReturn(false);
        when(payrollSettingLookup.getNumber(eq(PayrollSettingKey.AUTO_EXIT_ABSENCE_DAYS), any())).thenReturn(new BigDecimal("3"));
        when(attendances.findByVacancyApplicationIdAndStatusNotOrderByAttendanceDateDesc(eq(vacancyApplicationId),
                eq(AttendanceStatus.WEEK_OFF), any()))
                .thenReturn(List.of(mock(Attendance.class)));
        stubSaveEchoesArgument();

        int created = service(clockAt(LocalDate.of(2026, 12, 3), LocalTime.of(0, 0))).closeOutMissedDays();

        assertThat(created).isEqualTo(1);
        verify(attendances).save(argThat(f ->
                f.getAttendanceDate().equals(LocalDate.of(2026, 12, 2)) && f.getStatus() == AttendanceStatus.ABSENT_UNEXCUSED));
    }

    /**
     * Step 1f review: a working day missed BEFORE a later check-in still gets its absence. The scan starts after
     * the settled mark (Mon 30 Nov), not after the newest row (Wed 2 Dec), so Tue 1 Dec is closed out - before
     * the fix it was skipped for ever and the payroll walk waited at it. The later PRESENT row means no auto-exit.
     */
    @Test
    void closeOutMissedDays_aMissedDayBehindALaterCheckIn_isStillClosedOut() {
        AssignmentFixture fixture = dayShiftAssignment();
        when(scheduleLookup.findActiveAssignmentIds()).thenReturn(List.of(vacancyApplicationId));
        when(scheduleLookup.get(vacancyApplicationId)).thenReturn(fixture.build());
        stubSettledThrough(LocalDate.of(2026, 11, 30));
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
        when(attendances.findByVacancyApplicationIdAndStatusNotOrderByAttendanceDateDesc(eq(vacancyApplicationId),
                eq(AttendanceStatus.WEEK_OFF), any()))
                .thenReturn(List.of(wednesday, tuesday, monday));
        stubSaveEchoesArgument();

        int created = service(clockAt(LocalDate.of(2026, 12, 3), LocalTime.of(0, 0))).closeOutMissedDays();

        assertThat(created).isEqualTo(1);
        verify(attendances, times(1)).save(any());
        verify(attendances).save(argThat(f ->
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
        // No settled mark yet; the worker's only row is Wed 2 Dec.
        when(attendances.findLatestAttendanceDate(vacancyApplicationId)).thenReturn(Optional.of(LocalDate.of(2026, 12, 2)));
        when(attendances.findAttendanceDatesBetween(vacancyApplicationId, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 2)))
                .thenReturn(List.of(LocalDate.of(2026, 12, 2)));
        when(attendances.findByVacancyApplicationIdAndAttendanceDate(vacancyApplicationId, LocalDate.of(2026, 12, 1)))
                .thenReturn(Optional.empty());
        when(leaveLookup.hasApprovedOrPendingLeave(vacancyApplicationId, LocalDate.of(2026, 12, 1))).thenReturn(false);
        when(payrollSettingLookup.getNumber(eq(PayrollSettingKey.AUTO_EXIT_ABSENCE_DAYS), any())).thenReturn(new BigDecimal("3"));
        when(attendances.findByVacancyApplicationIdAndStatusNotOrderByAttendanceDateDesc(eq(vacancyApplicationId),
                eq(AttendanceStatus.WEEK_OFF), any()))
                .thenReturn(List.of(new Attendance(vacancyApplicationId, LocalDate.of(2026, 12, 2), AttendanceStatus.PRESENT),
                        new Attendance(vacancyApplicationId, LocalDate.of(2026, 12, 1), AttendanceStatus.ABSENT_UNEXCUSED)));
        stubSaveEchoesArgument();

        int created = service(clockAt(LocalDate.of(2026, 12, 3), LocalTime.of(0, 0))).closeOutMissedDays();

        assertThat(created).isEqualTo(1);
        verify(attendances).save(argThat(f ->
                f.getAttendanceDate().equals(LocalDate.of(2026, 12, 1)) && f.getStatus() == AttendanceStatus.ABSENT_UNEXCUSED));
        verify(assignmentEnding, never()).endAssignment(any(), any(), any());
    }

    @Test
    void closeOutMissedDays_createsAbsentExcused_whenLeaveCovers() {
        AssignmentFixture fixture = dayShiftAssignment();
        when(scheduleLookup.findActiveAssignmentIds()).thenReturn(List.of(vacancyApplicationId));
        when(scheduleLookup.get(vacancyApplicationId)).thenReturn(fixture.build());
        when(attendances.findLatestAttendanceDate(vacancyApplicationId)).thenReturn(Optional.of(LocalDate.of(2026, 12, 1)));
        stubSettledThrough(LocalDate.of(2026, 12, 1));
        when(attendances.findByVacancyApplicationIdAndAttendanceDate(vacancyApplicationId, LocalDate.of(2026, 12, 2)))
                .thenReturn(Optional.empty());
        when(leaveLookup.hasApprovedOrPendingLeave(vacancyApplicationId, LocalDate.of(2026, 12, 2))).thenReturn(true);
        stubSaveEchoesArgument();

        service(clockAt(LocalDate.of(2026, 12, 3), LocalTime.of(0, 0))).closeOutMissedDays();

        verify(attendances).save(argThat(f -> f.getStatus() == AttendanceStatus.ABSENT_EXCUSED));
        verify(assignmentEnding, never()).endAssignment(any(), any(), any());
    }

    @Test
    void closeOutMissedDays_skipsConfiguredWeekOffDays() {
        AssignmentFixture fixture = dayShiftAssignment(); // Sunday is week-off
        when(scheduleLookup.findActiveAssignmentIds()).thenReturn(List.of(vacancyApplicationId));
        when(scheduleLookup.get(vacancyApplicationId)).thenReturn(fixture.build());
        // Last row 2026-12-05 (Saturday); 2026-12-06 is a Sunday (week-off, skip); boundary = 2026-12-06.
        when(attendances.findLatestAttendanceDate(vacancyApplicationId)).thenReturn(Optional.of(LocalDate.of(2026, 12, 5)));
        stubSettledThrough(LocalDate.of(2026, 12, 5));
        stubSaveEchoesArgument();

        int created = service(clockAt(LocalDate.of(2026, 12, 7), LocalTime.of(0, 0))).closeOutMissedDays();

        assertThat(created).isEqualTo(0);
        verify(attendances, never()).save(any());
    }

    // ---- review finding D3 (plan §18 AY-27): the week-off decision of an early check-in, after a festival change ----

    /** Sunday 6 Dec 2026, a week-off, checked in early on Saturday 23:45 for a shift that starts just after midnight. */
    private Attendance earlyCheckInForSunday() {
        LocalDate sunday = LocalDate.of(2026, 12, 6);
        Attendance row = openPunch(sunday, ist(LocalDate.of(2026, 12, 5), LocalTime.of(23, 45)));
        when(attendances.findOpenDayIdsOn(Set.of(sunday))).thenReturn(List.of(row.getId()));
        when(attendances.findByIdForUpdate(row.getId())).thenReturn(Optional.of(row));
        VacancyAssignmentSummary a = dayShiftAssignment().build();
        // With a designation and an address, so payroll can be asked to compare the two extras (the shared fixture has
        // neither, and a comparison that can't be asked opens the decision).
        VacancyAssignmentSummary assignment = new VacancyAssignmentSummary(a.vacancyApplicationId(), a.vacancyId(),
                a.workerId(), a.companyId(), a.active(), a.assignmentStartedAt(), a.vacancyType(), a.shiftStartTime(),
                a.shiftEndTime(), a.weekOffDays(), a.payRate(), a.overtimeAllowed(), a.payoutFrequency(),
                a.trialPeriodDays(), a.trialPeriodHours(), a.trialPeriodPaid(), a.autoRefillEnabled(),
                a.vacancyEndDate(), UUID.randomUUID(), UUID.randomUUID(), a.vacancyStartDate(), a.assignmentEndedAt(),
                a.assignmentEndedReason(), a.lunchDurationMinutes(), a.lunchPaid(), null);
        when(scheduleLookup.getAll(List.of(vacancyApplicationId))).thenReturn(Map.of(vacancyApplicationId, assignment));
        return row;
    }

    /**
     * Manual week-off mode: the check-in asked no week-off decision because the festival paid at least as much; the
     * festival is then deleted before its date begins, so the day now needs that decision, and it is opened.
     */
    @Test
    void recheckWeekOffWork_aFestivalGoneAfterAnEarlyCheckIn_opensTheWeekOffWorkDecision() {
        stubSettings(30, ApprovalMode.AUTO, ApprovalMode.AUTO, ApprovalMode.MANUAL, ApprovalMode.AUTO);
        Attendance row = earlyCheckInForSunday();
        Instant now = ist(LocalDate.of(2026, 12, 5), LocalTime.of(23, 50));

        assertThat(service(clockAt(now)).recheckWeekOffWorkOnFestivalDates(companyId, Set.of(row.getAttendanceDate())))
                .isOne();

        assertPendingRequests(savedDecisions(1), row.getId(), now, ApprovalSubject.WEEK_OFF_WORK);
    }

    /**
     * Left alone: the festival still pays at least the week-off extra, the Auto mode, another company's day, a day
     * already checked out, and a day whose decision is already open.
     */
    @Test
    void recheckWeekOffWork_leavesTheDayAlone_whenNoDecisionIsNeededOrOneIsAlreadyThere() {
        Attendance row = earlyCheckInForSunday();
        LocalDate sunday = row.getAttendanceDate();
        Instant now = ist(LocalDate.of(2026, 12, 5), LocalTime.of(23, 50));
        AttendanceService service = service(clockAt(now));

        stubSettings(30, ApprovalMode.AUTO, ApprovalMode.AUTO, ApprovalMode.AUTO, ApprovalMode.AUTO);
        assertThat(service.recheckWeekOffWorkOnFestivalDates(companyId, Set.of(sunday))).as("Auto mode").isZero();

        stubSettings(30, ApprovalMode.AUTO, ApprovalMode.AUTO, ApprovalMode.MANUAL, ApprovalMode.AUTO);
        assertThat(service.recheckWeekOffWorkOnFestivalDates(UUID.randomUUID(), Set.of(sunday)))
                .as("another company's festival").isZero();

        festivalsOn(sunday); // payroll (a mock) answers that the week-off extra doesn't pay more
        assertThat(service.recheckWeekOffWorkOnFestivalDates(companyId, Set.of(sunday)))
                .as("the festival still pays at least as much").isZero();

        doReturn(Map.of()).when(festivalLookup).festivals(any(), any(), any(), any(), any());
        when(approvalRepository.findByAttendanceIdAndSupersededAtIsNull(row.getId())).thenReturn(List.of(
                AttendanceApproval.request(row.getId(), ApprovalSubject.WEEK_OFF_WORK, null, row.getCheckInAt())));
        assertThat(service.recheckWeekOffWorkOnFestivalDates(companyId, Set.of(sunday)))
                .as("its decision is already open").isZero();

        when(approvalRepository.findByAttendanceIdAndSupersededAtIsNull(row.getId())).thenReturn(List.of());
        ReflectionTestUtils.setField(row, "checkOutAt", ist(sunday, LocalTime.of(9, 0)));
        assertThat(service.recheckWeekOffWorkOnFestivalDates(companyId, Set.of(sunday)))
                .as("already checked out").isZero();

        verify(approvalRepository, never()).save(any());
        assertThat(service.recheckWeekOffWorkOnFestivalDates(companyId, Set.of())).isZero();
    }

    /** Step 2f, plan §18 AY-5/AY-7: a festival is a day off like a week-off, so no absence is recorded for it. */
    @Test
    void closeOutMissedDays_skipsFestivals() {
        AssignmentFixture fixture = dayShiftAssignment();
        when(scheduleLookup.findActiveAssignmentIds()).thenReturn(List.of(vacancyApplicationId));
        when(scheduleLookup.get(vacancyApplicationId)).thenReturn(fixture.build());
        // Last row Monday 2026-12-07; Tuesday 2026-12-08 is a festival; boundary = 2026-12-08.
        when(attendances.findLatestAttendanceDate(vacancyApplicationId)).thenReturn(Optional.of(LocalDate.of(2026, 12, 7)));
        stubSettledThrough(LocalDate.of(2026, 12, 7));
        festivalsOn(LocalDate.of(2026, 12, 8));

        int created = service(clockAt(LocalDate.of(2026, 12, 9), LocalTime.of(0, 0))).closeOutMissedDays();

        assertThat(created).isZero();
        verify(attendances, never()).save(any());
    }

    /** AY-7: when day 1 is a festival, the day-1 no-show check waits for the next working day. */
    @Test
    void closeOutMissedDays_aFestivalOnDay1_movesTheDay1NoShowCheckToTheNextWorkingDay() {
        AssignmentFixture fixture = dayShiftAssignment();
        fixture.assignmentStartedAt = Instant.parse("2026-12-01T00:00:00Z"); // Tuesday 2026-12-01
        when(scheduleLookup.findActiveAssignmentIds()).thenReturn(List.of(vacancyApplicationId));
        when(scheduleLookup.get(vacancyApplicationId)).thenReturn(fixture.build());
        stubNoRowsYet();
        festivalsOn(LocalDate.of(2026, 12, 1));
        when(leaveLookup.hasApprovedOrPendingLeave(any(), any())).thenReturn(false);
        stubSaveEchoesArgument();

        assertThat(service(clockAt(LocalDate.of(2026, 12, 2), LocalTime.of(0, 0))).closeOutMissedDays()).isZero();
        verify(assignmentEnding, never()).endAssignment(any(), any(), any());

        service(clockAt(LocalDate.of(2026, 12, 3), LocalTime.of(0, 0))).closeOutMissedDays();
        verify(attendances).save(argThat(f -> f.getAttendanceDate().equals(LocalDate.of(2026, 12, 2))
                && f.getStatus() == AttendanceStatus.ABSENT_UNEXCUSED));
        verify(assignmentEnding).endAssignment(vacancyId, workerId, AssignmentEndedReason.DAY1_NO_SHOW);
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
        verify(attendances).save(argThat(f ->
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
        when(attendances.findByVacancyApplicationIdAndStatusNotOrderByAttendanceDateDesc(eq(vacancyApplicationId),
                eq(AttendanceStatus.WEEK_OFF), any()))
                .thenReturn(List.of(mock(Attendance.class))); // not 3 rows -> no auto-exit
        stubSaveEchoesArgument();

        int created = service(clockAt(LocalDate.of(2026, 12, 2), LocalTime.of(0, 0))).closeOutMissedDays();

        assertThat(created).isEqualTo(1);
        verify(attendances, times(1)).save(any());
        verify(attendances).save(argThat(f ->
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
        stubSettledThrough(LocalDate.of(2026, 12, 1));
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
        when(attendances.findByVacancyApplicationIdAndStatusNotOrderByAttendanceDateDesc(eq(vacancyApplicationId),
                eq(AttendanceStatus.WEEK_OFF), any()))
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
        stubSettledThrough(LocalDate.of(2026, 12, 1));
        when(attendances.findByVacancyApplicationIdAndAttendanceDate(vacancyApplicationId, LocalDate.of(2026, 12, 2)))
                .thenReturn(Optional.empty());
        when(leaveLookup.hasApprovedOrPendingLeave(vacancyApplicationId, LocalDate.of(2026, 12, 2))).thenReturn(false);
        when(payrollSettingLookup.getNumber(eq(PayrollSettingKey.AUTO_EXIT_ABSENCE_DAYS), any())).thenReturn(new BigDecimal("3"));
        Attendance present = new Attendance(vacancyApplicationId, LocalDate.of(2026, 11, 30), AttendanceStatus.PRESENT);
        Attendance day1 = new Attendance(vacancyApplicationId, LocalDate.of(2026, 12, 1), AttendanceStatus.ABSENT_UNEXCUSED);
        // The newest row (2026-12-02, being derived right now) is ALSO unexcused - 2 consecutive
        // (12-02 + 12-01) - but 11-30 (present) breaks the streak before a 3rd is reached.
        Attendance today = new Attendance(vacancyApplicationId, LocalDate.of(2026, 12, 2), AttendanceStatus.ABSENT_UNEXCUSED);
        when(attendances.findByVacancyApplicationIdAndStatusNotOrderByAttendanceDateDesc(eq(vacancyApplicationId),
                eq(AttendanceStatus.WEEK_OFF), any()))
                .thenReturn(List.of(today, day1, present)); // only 2 consecutive unexcused
        stubSaveEchoesArgument();

        service(clockAt(LocalDate.of(2026, 12, 3), LocalTime.of(0, 0))).closeOutMissedDays();

        verify(assignmentEnding, never()).endAssignment(any(), any(), any());
    }

    /**
     * The assignment's rows as PostgreSQL holds them, newest first. The auto-exit run's query answers as the database
     * would: it leaves out the status the service names and returns at most a page of rows.
     */
    private void stubRowsOnFileForTheRun(Attendance... newestFirst) {
        when(attendances.findByVacancyApplicationIdAndStatusNotOrderByAttendanceDateDesc(eq(vacancyApplicationId), any(),
                any())).thenAnswer(inv -> {
                    AttendanceStatus leftOut = inv.getArgument(1);
                    Pageable page = inv.getArgument(2);
                    return List.of(newestFirst).stream().filter(row -> row.getStatus() != leftOut)
                            .limit(page.getPageSize()).toList();
                });
    }

    /**
     * Plan §18 AP-3: a {@code WEEK_OFF} row (a manual entry rejected on a week-off) is skipped exactly like a week-off
     * with no row. Between the unexcused absences of Fri 4, Sat 5 and Mon 7 Dec, Sun 6 Dec's WEEK_OFF row doesn't break
     * the run: three in a row, so the assignment ends. Read unfiltered, the newest three rows would hold the WEEK_OFF row
     * and the run would look broken.
     */
    @Test
    void endIfAbsenceStreak_aWeekOffRowBetweenUnexcusedAbsences_doesNotBreakTheRun() {
        when(payrollSettingLookup.getNumber(eq(PayrollSettingKey.AUTO_EXIT_ABSENCE_DAYS), any())).thenReturn(new BigDecimal("3"));
        stubRowsOnFileForTheRun(
                new Attendance(vacancyApplicationId, LocalDate.of(2026, 12, 7), AttendanceStatus.ABSENT_UNEXCUSED),
                new Attendance(vacancyApplicationId, LocalDate.of(2026, 12, 6), AttendanceStatus.WEEK_OFF),
                new Attendance(vacancyApplicationId, LocalDate.of(2026, 12, 5), AttendanceStatus.ABSENT_UNEXCUSED),
                new Attendance(vacancyApplicationId, LocalDate.of(2026, 12, 4), AttendanceStatus.ABSENT_UNEXCUSED),
                new Attendance(vacancyApplicationId, LocalDate.of(2026, 12, 3), AttendanceStatus.PRESENT));

        boolean ended = service(clockAt(LocalDate.of(2026, 12, 8), LocalTime.of(0, 0)))
                .endIfAbsenceStreak(dayShiftAssignment().build(), LocalDate.of(2026, 12, 7));

        assertThat(ended).isTrue();
        verify(assignmentEnding).endAssignment(vacancyId, workerId, AssignmentEndedReason.AUTO_EXIT_ABSENCE);
        verify(attendances).findByVacancyApplicationIdAndStatusNotOrderByAttendanceDateDesc(vacancyApplicationId,
                AttendanceStatus.WEEK_OFF, PageRequest.of(0, 3));
    }

    /** ... and it never counts as an absence either: the unexcused absences around it are still only two. */
    @Test
    void endIfAbsenceStreak_aWeekOffRowNeverCountsAsAnAbsence() {
        when(payrollSettingLookup.getNumber(eq(PayrollSettingKey.AUTO_EXIT_ABSENCE_DAYS), any())).thenReturn(new BigDecimal("3"));
        stubRowsOnFileForTheRun(
                new Attendance(vacancyApplicationId, LocalDate.of(2026, 12, 7), AttendanceStatus.ABSENT_UNEXCUSED),
                new Attendance(vacancyApplicationId, LocalDate.of(2026, 12, 6), AttendanceStatus.WEEK_OFF),
                new Attendance(vacancyApplicationId, LocalDate.of(2026, 12, 5), AttendanceStatus.ABSENT_UNEXCUSED),
                new Attendance(vacancyApplicationId, LocalDate.of(2026, 12, 4), AttendanceStatus.PRESENT));

        boolean ended = service(clockAt(LocalDate.of(2026, 12, 8), LocalTime.of(0, 0)))
                .endIfAbsenceStreak(dayShiftAssignment().build(), LocalDate.of(2026, 12, 7));

        assertThat(ended).isFalse();
        verify(assignmentEnding, never()).endAssignment(any(), any(), any());
    }

    /**
     * Step 1h-2 (AN-1): a shift takes its check-in until it ends, so Wed 2 Dec's 22:00-06:00 shift is not missed before
     * 06:00 on Thu 3 Dec. Until then the close-out stops at Tue 1 Dec, which is already settled.
     */
    @Test
    void closeOutMissedDays_nightShift_beforeYesterdaysShiftEnds_doesNotCloseOutYesterdayYet() {
        AssignmentFixture fixture = dayShiftAssignment();
        fixture.shiftStart = LocalTime.of(22, 0);
        fixture.shiftEnd = LocalTime.of(6, 0);
        when(scheduleLookup.findActiveAssignmentIds()).thenReturn(List.of(vacancyApplicationId));
        when(scheduleLookup.get(vacancyApplicationId)).thenReturn(fixture.build());
        when(attendances.findLatestAttendanceDate(vacancyApplicationId)).thenReturn(Optional.of(LocalDate.of(2026, 12, 1)));
        stubSettledThrough(LocalDate.of(2026, 12, 1));
        stubSaveEchoesArgument();

        int created = service(clockAt(LocalDate.of(2026, 12, 3), LocalTime.of(5, 59))).closeOutMissedDays();

        assertThat(created).isZero();
        verify(attendances, never()).save(any());
    }

    /** ... and from 06:00 on Thu 3 Dec, when that shift has ended, Wed 2 Dec is closed out like any missed day. */
    @Test
    void closeOutMissedDays_nightShift_onceYesterdaysShiftHasEnded_closesOutYesterday() {
        AssignmentFixture fixture = dayShiftAssignment();
        fixture.shiftStart = LocalTime.of(22, 0);
        fixture.shiftEnd = LocalTime.of(6, 0);
        when(scheduleLookup.findActiveAssignmentIds()).thenReturn(List.of(vacancyApplicationId));
        when(scheduleLookup.get(vacancyApplicationId)).thenReturn(fixture.build());
        when(attendances.findLatestAttendanceDate(vacancyApplicationId)).thenReturn(Optional.of(LocalDate.of(2026, 12, 1)));
        stubSettledThrough(LocalDate.of(2026, 12, 1));
        when(attendances.findByVacancyApplicationIdAndAttendanceDate(vacancyApplicationId, LocalDate.of(2026, 12, 2)))
                .thenReturn(Optional.empty());
        when(leaveLookup.hasApprovedOrPendingLeave(vacancyApplicationId, LocalDate.of(2026, 12, 2))).thenReturn(false);
        when(payrollSettingLookup.getNumber(eq(PayrollSettingKey.AUTO_EXIT_ABSENCE_DAYS), any())).thenReturn(new BigDecimal("3"));
        when(attendances.findByVacancyApplicationIdAndStatusNotOrderByAttendanceDateDesc(eq(vacancyApplicationId),
                eq(AttendanceStatus.WEEK_OFF), any()))
                .thenReturn(List.of(mock(Attendance.class))); // not 3 rows -> no auto-exit
        stubSaveEchoesArgument();

        int created = service(clockAt(LocalDate.of(2026, 12, 3), LocalTime.of(6, 0))).closeOutMissedDays();

        assertThat(created).isEqualTo(1);
        verify(attendances).save(argThat(f ->
                f.getAttendanceDate().equals(LocalDate.of(2026, 12, 2)) && f.getStatus() == AttendanceStatus.ABSENT_UNEXCUSED));
    }

    /**
     * Plan §18 AO-Q4: accepted at 20:00 on Tue 1 Dec, after that day's 09:00-18:00 shift ended, the worker's day 1 is
     * Wed 2 Dec. The close-out never makes 1 Dec an absence (or a day-1 no-show); 2 Dec is, once its shift has ended.
     */
    @Test
    void closeOutMissedDays_workerAcceptedAfterThatDaysShiftEnded_startsTheNextDay() {
        AssignmentFixture fixture = dayShiftAssignment();
        fixture.assignmentStartedAt = ist(LocalDate.of(2026, 12, 1), LocalTime.of(20, 0));
        when(scheduleLookup.findActiveAssignmentIds()).thenReturn(List.of(vacancyApplicationId));
        when(scheduleLookup.get(vacancyApplicationId)).thenReturn(fixture.build());
        stubNoRowsYet();
        when(attendances.findByVacancyApplicationIdAndAttendanceDate(eq(vacancyApplicationId), any()))
                .thenReturn(Optional.empty());
        when(leaveLookup.hasApprovedOrPendingLeave(eq(vacancyApplicationId), any())).thenReturn(false);
        stubSaveEchoesArgument();

        // Noon on 2 Dec: the last ended shift is 1 Dec's, before day 1 - nothing to close.
        int createdOnTheSecond = service(clockAt(LocalDate.of(2026, 12, 2), LocalTime.NOON)).closeOutMissedDays();

        assertThat(createdOnTheSecond).isZero();
        verify(attendances, never()).save(any());
        verify(assignmentEnding, never()).endAssignment(any(), any(), any());

        // Midnight on 3 Dec: 2 Dec's shift, their day 1, has ended without them - a day-1 no-show.
        int createdOnTheThird = service(clockAt(LocalDate.of(2026, 12, 3), LocalTime.of(0, 0))).closeOutMissedDays();

        assertThat(createdOnTheThird).isEqualTo(1);
        verify(attendances, times(1)).save(any());
        verify(attendances).save(argThat(f ->
                f.getAttendanceDate().equals(LocalDate.of(2026, 12, 2)) && f.getStatus() == AttendanceStatus.ABSENT_UNEXCUSED));
        verify(assignmentEnding).endAssignment(vacancyId, workerId, AssignmentEndedReason.DAY1_NO_SHOW);
    }

    /** ... while accepted at 17:30, before that shift ended, 1 Dec itself is day 1: missing it is the day-1 no-show. */
    @Test
    void closeOutMissedDays_workerAcceptedWhileThatDaysShiftRan_missingItIsADay1NoShow() {
        AssignmentFixture fixture = dayShiftAssignment();
        fixture.assignmentStartedAt = ist(LocalDate.of(2026, 12, 1), LocalTime.of(17, 30));
        when(scheduleLookup.findActiveAssignmentIds()).thenReturn(List.of(vacancyApplicationId));
        when(scheduleLookup.get(vacancyApplicationId)).thenReturn(fixture.build());
        stubNoRowsYet();
        when(attendances.findByVacancyApplicationIdAndAttendanceDate(eq(vacancyApplicationId), any()))
                .thenReturn(Optional.empty());
        when(leaveLookup.hasApprovedOrPendingLeave(eq(vacancyApplicationId), any())).thenReturn(false);
        stubSaveEchoesArgument();

        int created = service(clockAt(LocalDate.of(2026, 12, 2), LocalTime.NOON)).closeOutMissedDays();

        assertThat(created).isEqualTo(1);
        verify(attendances).save(argThat(f ->
                f.getAttendanceDate().equals(LocalDate.of(2026, 12, 1)) && f.getStatus() == AttendanceStatus.ABSENT_UNEXCUSED));
        verify(assignmentEnding).endAssignment(vacancyId, workerId, AssignmentEndedReason.DAY1_NO_SHOW);
    }

    /**
     * Never goes back (plan §18 AO-Q4): accepted at 01:00 on Wed 2 Dec onto a 22:00-06:00 shift, while the shift of
     * Tue 1 Dec still runs. Day 1 is the shift of 2 Dec: 1 Dec is never closed out, and missing 2 Dec's shift (it ends
     * at 06:00 on 3 Dec) is the day-1 no-show.
     */
    @Test
    void closeOutMissedDays_nightShiftAcceptedAfterMidnight_neverClosesOutTheShiftStillRunning() {
        AssignmentFixture fixture = dayShiftAssignment();
        fixture.shiftStart = LocalTime.of(22, 0);
        fixture.shiftEnd = LocalTime.of(6, 0);
        fixture.assignmentStartedAt = ist(LocalDate.of(2026, 12, 2), LocalTime.of(1, 0));
        when(scheduleLookup.findActiveAssignmentIds()).thenReturn(List.of(vacancyApplicationId));
        when(scheduleLookup.get(vacancyApplicationId)).thenReturn(fixture.build());
        stubNoRowsYet();
        when(attendances.findByVacancyApplicationIdAndAttendanceDate(eq(vacancyApplicationId), any()))
                .thenReturn(Optional.empty());
        when(leaveLookup.hasApprovedOrPendingLeave(eq(vacancyApplicationId), any())).thenReturn(false);
        stubSaveEchoesArgument();

        // 06:00 on 2 Dec: the shift of 1 Dec has ended, but it was never theirs.
        assertThat(service(clockAt(LocalDate.of(2026, 12, 2), LocalTime.of(6, 0))).closeOutMissedDays()).isZero();
        verify(attendances, never()).save(any());

        // 06:00 on 3 Dec: the shift of 2 Dec, their day 1, has ended without them.
        assertThat(service(clockAt(LocalDate.of(2026, 12, 3), LocalTime.of(6, 0))).closeOutMissedDays()).isEqualTo(1);
        verify(attendances, times(1)).save(any());
        verify(attendances).save(argThat(f ->
                f.getAttendanceDate().equals(LocalDate.of(2026, 12, 2)) && f.getStatus() == AttendanceStatus.ABSENT_UNEXCUSED));
        verify(assignmentEnding).endAssignment(vacancyId, workerId, AssignmentEndedReason.DAY1_NO_SHOW);
    }

    /** Accepted after the vacancy's last shift ended (plan §18 AO-Q4): no day to close and no day-1 no-show. */
    @Test
    void closeOutMissedDays_workerAcceptedAfterTheVacancysLastShift_hasNoDayToClose() {
        AssignmentFixture fixture = dayShiftAssignment();
        fixture.vacancyEndDate = LocalDate.of(2026, 12, 4); // a Friday
        fixture.assignmentStartedAt = ist(LocalDate.of(2026, 12, 4), LocalTime.of(19, 0));
        when(scheduleLookup.findActiveAssignmentIds()).thenReturn(List.of(vacancyApplicationId));
        when(scheduleLookup.get(vacancyApplicationId)).thenReturn(fixture.build());
        stubNoRowsYet();
        stubSaveEchoesArgument();

        int created = service(clockAt(LocalDate.of(2026, 12, 7), LocalTime.NOON)).closeOutMissedDays();

        assertThat(created).isZero();
        verify(attendances, never()).save(any());
        verify(assignmentEnding, never()).endAssignment(any(), any(), any());
        // It finished normally: the run logs and skips an assignment that throws, which would also save nothing.
        verify(transactionManager).commit(transactionStatus);
        verify(transactionManager, never()).rollback(any());
    }

    /**
     * Every day a week-off: no working day, so nothing is closed out and nobody becomes a day-1 no-show. (The old day-1
     * search never stopped here, hence the timeout.)
     */
    @Test
    void closeOutMissedDays_everyDayAWeekOff_returnsWithoutADay1NoShow() {
        AssignmentFixture fixture = dayShiftAssignment();
        fixture.weekOffDays = EnumSet.allOf(DayOfWeek.class);
        fixture.assignmentStartedAt = ist(LocalDate.of(2026, 12, 1), LocalTime.of(8, 0));
        when(scheduleLookup.findActiveAssignmentIds()).thenReturn(List.of(vacancyApplicationId));
        when(scheduleLookup.get(vacancyApplicationId)).thenReturn(fixture.build());
        stubNoRowsYet();
        stubSaveEchoesArgument();

        int created = assertTimeoutPreemptively(Duration.ofSeconds(5),
                () -> service(clockAt(LocalDate.of(2026, 12, 9), LocalTime.NOON)).closeOutMissedDays());

        assertThat(created).isZero();
        verify(attendances, never()).save(any());
        verify(assignmentEnding, never()).endAssignment(any(), any(), any());
        // It finished normally: the run logs and skips an assignment that throws, which would also save nothing.
        verify(transactionManager).commit(transactionStatus);
        verify(transactionManager, never()).rollback(any());
    }

    /**
     * Step 1h-3 (plan §18 AP-6): the close-out's own transaction takes the assignment's day lock before it reads anything,
     * so a manual entry or a row-less paid day off of the same assignment runs wholly before or wholly after it.
     */
    @Test
    void closeOutMissedDays_takesTheAssignmentsDayLockFirst_insideItsTransaction() {
        when(scheduleLookup.findActiveAssignmentIds()).thenReturn(List.of(vacancyApplicationId));
        when(scheduleLookup.get(vacancyApplicationId)).thenReturn(dayShiftAssignment().build());
        stubSettledThrough(LocalDate.of(2026, 12, 2)); // settled through Wed 2 Dec, the last ended shift: nothing to do

        int created = service(clockAt(LocalDate.of(2026, 12, 3), LocalTime.of(10, 0))).closeOutMissedDays();

        assertThat(created).isZero();
        InOrder order = inOrder(transactionManager, attendances, scheduleLookup, payProgress);
        order.verify(transactionManager).getTransaction(argThat(definition -> definition != null
                && definition.getPropagationBehavior() == TransactionDefinition.PROPAGATION_REQUIRES_NEW));
        order.verify(attendances).lockAssignmentDays(CreditedDayLock.dayLockKey(vacancyApplicationId));
        order.verify(scheduleLookup).get(vacancyApplicationId);
        order.verify(payProgress).findSettledThrough(vacancyApplicationId);
        order.verify(transactionManager).commit(transactionStatus);
        verify(attendances, never()).save(any());
    }

    /**
     * Step 1h-3 (plan §18 AP-5): the scan resumes the day after the settled mark (Mon 30 Nov), and payroll is never
     * asked: its latest credit no longer says where the days stand.
     */
    @Test
    void closeOutMissedDays_resumesTheDayAfterTheSettledMark_withoutAskingPayroll() {
        when(scheduleLookup.findActiveAssignmentIds()).thenReturn(List.of(vacancyApplicationId));
        when(scheduleLookup.get(vacancyApplicationId)).thenReturn(dayShiftAssignment().build());
        when(attendances.findLatestAttendanceDate(vacancyApplicationId)).thenReturn(Optional.of(LocalDate.of(2026, 11, 30)));
        stubSettledThrough(LocalDate.of(2026, 11, 30));
        when(payrollSettingLookup.getNumber(eq(PayrollSettingKey.AUTO_EXIT_ABSENCE_DAYS), any())).thenReturn(new BigDecimal("3"));
        stubSaveEchoesArgument();

        int created = service(clockAt(LocalDate.of(2026, 12, 3), LocalTime.of(10, 0))).closeOutMissedDays();

        // Tue 1 and Wed 2 Dec were both missed: two absences, short of the 3-day auto-exit.
        assertThat(created).isEqualTo(2);
        verify(attendances).findAttendanceDatesBetween(vacancyApplicationId, LocalDate.of(2026, 12, 1),
                LocalDate.of(2026, 12, 2));
        verify(attendances).save(argThat(f -> f.getAttendanceDate().equals(LocalDate.of(2026, 12, 1))
                && f.getStatus() == AttendanceStatus.ABSENT_UNEXCUSED));
        verify(attendances).save(argThat(f -> f.getAttendanceDate().equals(LocalDate.of(2026, 12, 2))
                && f.getStatus() == AttendanceStatus.ABSENT_UNEXCUSED));
        verifyNoInteractions(payroll);
    }

    /** Step 1h-3 (plan §18 AP-5): a manual entry on or before the mark moves it back to the day before the entry. */
    @Test
    void reopenPayProgress_movesTheSettledMarkBackToTheDayBeforeTheDate() {
        service(clockAt(LocalDate.of(2026, 12, 10), LocalTime.NOON))
                .reopenPayProgress(vacancyApplicationId, LocalDate.of(2026, 12, 3));

        verify(payProgress).moveBack(vacancyApplicationId, LocalDate.of(2026, 12, 2));
        verifyNoMoreInteractions(payProgress);
        verifyNoInteractions(events);
    }

    // =================================================================================================
    // lastEndedShiftDate - the newest shift that has ended: where the close-out and the payroll sweep both stop
    // (step 1h-2, plan §18 AO-9, AO-19)
    // =================================================================================================

    @Test
    void lastEndedShiftDate_aDayShift_isYesterday_evenJustAfterMidnight() {
        VacancyAssignmentSummary dayShift = dayShiftAssignment().build(); // 9:00-18:00

        // 00:15 on Thu 3 Dec: Wed 2 Dec's shift ended at 18:00 on 2 Dec.
        Clock justAfterMidnight = clockAt(LocalDate.of(2026, 12, 3), LocalTime.of(0, 15));
        assertThat(AttendanceService.lastEndedShiftDate(dayShift, justAfterMidnight)).isEqualTo(LocalDate.of(2026, 12, 2));
    }

    @Test
    void lastEndedShiftDate_aNightShift_isTheDayBeforeYesterday_untilYesterdaysShiftEndsThisMorning() {
        AssignmentFixture fixture = dayShiftAssignment();
        fixture.shiftStart = LocalTime.of(22, 0);
        fixture.shiftEnd = LocalTime.of(6, 0);
        VacancyAssignmentSummary nightShift = fixture.build();
        LocalDate thursday = LocalDate.of(2026, 12, 3);

        // Wed 2 Dec's 22:00-06:00 shift runs until 06:00 on Thu 3 Dec: until then the last ended shift is Tue 1 Dec's.
        assertThat(AttendanceService.lastEndedShiftDate(nightShift, clockAt(thursday, LocalTime.of(0, 15))))
                .isEqualTo(LocalDate.of(2026, 12, 1));
        assertThat(AttendanceService.lastEndedShiftDate(nightShift, clockAt(thursday, LocalTime.of(5, 59))))
                .isEqualTo(LocalDate.of(2026, 12, 1));
        // At 06:00 exactly it has ended.
        assertThat(AttendanceService.lastEndedShiftDate(nightShift, clockAt(thursday, LocalTime.of(6, 0))))
                .isEqualTo(LocalDate.of(2026, 12, 2));
    }

    // =================================================================================================
    // isTrialPassed
    // =================================================================================================

    @Test
    void isTrialPassed_noTrialConfigured_returnsTrue() {
        dayShiftAssignment().stub(); // trialPeriodDays/Hours both null by default

        assertThat(service(clockAt(LocalDate.of(2026, 12, 1), LocalTime.NOON)).isTrialPassed(vacancyApplicationId)).isTrue();
    }

    /** A finished day punched online between these IST times: final unless the test gives it a pending decision. */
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

    /** The current decisions of the days the trial clock reads (one query per page of days). */
    private void stubCurrentDecisions(AttendanceApproval... decisions) {
        when(approvalRepository.findByAttendanceIdInAndSupersededAtIsNull(any())).thenReturn(List.of(decisions));
    }

    /** An Hourly vacancy on the fixture's 9:00-18:00 shift with a 60-minute unpaid lunch: 540 minutes, 480 paid. */
    private void hourTrial(int hours, int graceMinutes) {
        AssignmentFixture fixture = dayShiftAssignment();
        fixture.vacancyType = VacancyType.HOURLY;
        fixture.trialPeriodHours = hours;
        fixture.stub();
        stubAutoSettings(graceMinutes);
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
        stubAutoSettings(15);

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
        stubAutoSettings(5);
        assertThat(trialPassed()).isFalse();
    }

    /** Plan §18 AL-8: a day still waiting for a decision about the day itself isn't final, so it counts nothing yet. */
    @Test
    void isTrialPassed_aDayStillWaitingForADecisionAboutTheDayCountsNothing() {
        hourTrial(4, 15);
        Attendance waiting = finalDay(LocalDate.of(2026, 12, 1), LocalTime.of(9, 0), LocalTime.of(18, 0));
        stubPresentDays(waiting);
        stubCurrentDecisions(AttendanceApproval.request(waiting.getId(), ApprovalSubject.NORMAL_DAY, null,
                waiting.getCheckInAt()));

        assertThat(trialPassed()).isFalse();
    }

    /** A pending overtime or week-off decision gates only its own extra credit: the day's time still counts. */
    @Test
    void isTrialPassed_aPendingOvertimeOrWeekOffDecisionDoesNotHoldTheDayBack() {
        hourTrial(4, 15);
        // Sun 6 Dec, a week-off day worked 9:00-20:00: the whole shift is inside it, 480 paid minutes, past the 240.
        Attendance sunday = finalDay(LocalDate.of(2026, 12, 6), LocalTime.of(9, 0), LocalTime.of(20, 0));
        stubPresentDays(sunday);
        stubCurrentDecisions(AttendanceApproval.overtime(sunday.getId(), 120, null, sunday.getCheckOutAt()),
                AttendanceApproval.request(sunday.getId(), ApprovalSubject.WEEK_OFF_WORK, null, sunday.getCheckInAt()));

        assertThat(trialPassed()).isTrue();
    }

    @Test
    void isTrialPassed_aPieceRateDayCountsOnlyOnceItsUnitsAreApproved() {
        AssignmentFixture fixture = dayShiftAssignment();
        fixture.vacancyType = VacancyType.PIECE_RATE;
        fixture.trialPeriodHours = 4;
        fixture.stub();
        stubAutoSettings(15);
        Attendance day = finalDay(LocalDate.of(2026, 12, 1), LocalTime.of(9, 0), LocalTime.of(18, 0));
        stubPresentDays(day);
        assertThat(trialPassed()).isFalse(); // no units recorded yet

        UUID recorder = UUID.randomUUID();
        day.recordUnitsCompleted(new BigDecimal("40"), recorder);
        AttendanceApproval units = AttendanceApproval.units(day.getId(), new BigDecimal("40"), recorder,
                Instant.parse("2026-12-01T13:00:00Z"));
        stubCurrentDecisions(units);
        assertThat(trialPassed()).isFalse(); // recorded, still waiting for the checker

        units.approve(UUID.randomUUID(), Instant.parse("2026-12-01T14:00:00Z"), null, new BigDecimal("40"));
        assertThat(trialPassed()).isTrue();
    }

    @Test
    void isTrialPassed_salaryTrial_isItsDaysOfPaidMinutes_passedOnlyPastThem() {
        AssignmentFixture fixture = dayShiftAssignment(); // 480 paid minutes a day (9:00-18:00 less the unpaid lunch)
        fixture.vacancyType = VacancyType.SALARY;
        fixture.trialPeriodDays = 2; // threshold = 960 paid minutes
        fixture.stub();
        stubAutoSettings(15);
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
        // An empty page asks for no decisions at all.
        verify(approvalRepository, never()).findByAttendanceIdInAndSupersededAtIsNull(any());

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
        // One query for the decisions of each page read, never one per day.
        verify(approvalRepository, times(2)).findByAttendanceIdInAndSupersededAtIsNull(any());
    }

    // =================================================================================================
    // isFinalWorkedDay - the days the trial clock counts (plan §18 AL-8, AJ-10)
    // =================================================================================================

    private static final Instant DECIDED_AT = Instant.parse("2026-12-02T06:30:00Z");

    @Test
    void isFinalWorkedDay_aCheckedOutPresentDayWithNothingPending_isFinal() {
        Attendance day = finalDay(LocalDate.of(2026, 12, 1), LocalTime.of(9, 0), LocalTime.of(18, 0));

        assertThat(AttendanceService.isFinalWorkedDay(day, List.of(), false)).isTrue();
    }

    @Test
    void isFinalWorkedDay_anOpenDayOrAnAbsence_isNotFinal() {
        LocalDate tuesday = LocalDate.of(2026, 12, 1);
        Attendance open = openPunch(tuesday, ist(tuesday, LocalTime.of(9, 0)));
        Attendance absent = new Attendance(vacancyApplicationId, tuesday, AttendanceStatus.ABSENT_UNEXCUSED);

        assertThat(AttendanceService.isFinalWorkedDay(open, List.of(), false)).isFalse();
        assertThat(AttendanceService.isFinalWorkedDay(absent, List.of(), false)).isFalse();
    }

    /** Plan §18 AP-3: a manual entry rejected on a week-off is an unworked week-off: never a worked day. */
    @Test
    void isFinalWorkedDay_anUnworkedWeekOffRow_isNotFinal() {
        LocalDate sunday = LocalDate.of(2026, 12, 6);
        Attendance weekOff = new Attendance(vacancyApplicationId, sunday, ist(sunday, LocalTime.of(9, 0)),
                ist(sunday, LocalTime.of(18, 0)), null, UUID.randomUUID(), false);
        weekOff.rejectManualEntry(AttendanceStatus.WEEK_OFF);

        assertThat(AttendanceService.isFinalWorkedDay(weekOff, List.of(), false)).isFalse();
        assertThat(AttendanceService.isFinalWorkedDay(weekOff, List.of(), true)).isFalse();
    }

    @Test
    void isFinalWorkedDay_aPendingDecisionAboutTheDayItself_holdsTheDay() {
        Attendance day = finalDay(LocalDate.of(2026, 12, 1), LocalTime.of(9, 0), LocalTime.of(18, 0));
        UUID id = day.getId();
        Instant at = day.getCheckInAt();
        List<AttendanceApproval> dayDecisions = List.of(
                AttendanceApproval.manualEntry(id, UUID.randomUUID(), day.getCheckInAt(), day.getCheckOutAt(), at),
                AttendanceApproval.request(id, ApprovalSubject.FORGOTTEN_CHECKOUT, null, at),
                AttendanceApproval.request(id, ApprovalSubject.LATE_ARRIVAL, null, at),
                AttendanceApproval.request(id, ApprovalSubject.NORMAL_DAY, null, at));

        for (AttendanceApproval pending : dayDecisions) {
            assertThat(AttendanceService.isFinalWorkedDay(day, List.of(pending), false))
                    .as(pending.getSubject().name()).isFalse();
        }
    }

    /** Once decided the day is final: an approved late arrival, and a rejected normal day (still paid, AN-3). */
    @Test
    void isFinalWorkedDay_onceTheDayDecisionIsDecided_theDayIsFinal() {
        Attendance day = finalDay(LocalDate.of(2026, 12, 1), LocalTime.of(9, 35), LocalTime.of(18, 0));
        AttendanceApproval lateArrival = AttendanceApproval.request(day.getId(), ApprovalSubject.LATE_ARRIVAL, null,
                day.getCheckInAt());
        lateArrival.approve(UUID.randomUUID(), DECIDED_AT, null, null);
        AttendanceApproval normalDay = AttendanceApproval.request(day.getId(), ApprovalSubject.NORMAL_DAY, null,
                day.getCheckInAt());
        normalDay.reject(UUID.randomUUID(), DECIDED_AT, "Came without the site badge");

        assertThat(AttendanceService.isFinalWorkedDay(day, List.of(lateArrival), false)).isTrue();
        assertThat(AttendanceService.isFinalWorkedDay(day, List.of(normalDay), false)).isTrue();
    }

    @Test
    void isFinalWorkedDay_aPendingOvertimeOrWeekOffWorkDecision_doesNotHoldTheDay() {
        Attendance sunday = finalDay(LocalDate.of(2026, 12, 6), LocalTime.of(9, 0), LocalTime.of(20, 0));
        List<AttendanceApproval> extras = List.of(
                AttendanceApproval.overtime(sunday.getId(), 120, null, sunday.getCheckOutAt()),
                AttendanceApproval.request(sunday.getId(), ApprovalSubject.WEEK_OFF_WORK, null, sunday.getCheckInAt()));

        assertThat(AttendanceService.isFinalWorkedDay(sunday, extras, false)).isTrue();
    }

    @Test
    void isFinalWorkedDay_pieceRate_isFinalOnlyOnceItsUnitsAreDecided() {
        Attendance day = finalDay(LocalDate.of(2026, 12, 1), LocalTime.of(9, 0), LocalTime.of(18, 0));
        assertThat(AttendanceService.isFinalWorkedDay(day, List.of(), true)).isFalse(); // no units recorded yet

        AttendanceApproval units = AttendanceApproval.units(day.getId(), new BigDecimal("40"), UUID.randomUUID(),
                day.getCheckOutAt());
        assertThat(AttendanceService.isFinalWorkedDay(day, List.of(units), true)).isFalse(); // waiting for the checker

        units.approve(UUID.randomUUID(), DECIDED_AT, null, new BigDecimal("35"));
        assertThat(AttendanceService.isFinalWorkedDay(day, List.of(units), true)).isTrue(); // approved, here fewer
    }

    /** AN-4: rejected units are decided too - the day is credited with 0 units. */
    @Test
    void isFinalWorkedDay_pieceRate_rejectedUnitsAreDecidedToo() {
        Attendance day = finalDay(LocalDate.of(2026, 12, 1), LocalTime.of(9, 0), LocalTime.of(18, 0));
        AttendanceApproval units = AttendanceApproval.units(day.getId(), new BigDecimal("40"), UUID.randomUUID(),
                day.getCheckOutAt());
        units.reject(UUID.randomUUID(), DECIDED_AT, "The count was not checked on site");

        assertThat(AttendanceService.isFinalWorkedDay(day, List.of(units), true)).isTrue();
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

    @Test
    void get_showsTheDaysCurrentDecisions_oldestRequestFirst_withTheOverdueFlag() {
        Attendance day = finalDay(LocalDate.of(2026, 12, 1), LocalTime.of(9, 35), LocalTime.of(19, 0));
        when(attendances.findById(day.getId())).thenReturn(Optional.of(day));
        AttendanceApproval overtime = AttendanceApproval.overtime(day.getId(), 60, null, day.getCheckOutAt());
        AttendanceApproval lateArrival = AttendanceApproval.request(day.getId(), ApprovalSubject.LATE_ARRIVAL, null,
                day.getCheckInAt());
        when(approvalRepository.findByAttendanceIdAndSupersededAtIsNull(day.getId()))
                .thenReturn(List.of(overtime, lateArrival));

        // Read at 10:36 the next day: the late arrival has waited over 24 hours (overdue), the overtime not yet.
        AttendanceFactView view = service(clockAt(LocalDate.of(2026, 12, 2), LocalTime.of(10, 36))).get(day.getId());

        assertThat(view.approvals()).extracting(AttendanceApprovalView::subject)
                .containsExactly(ApprovalSubject.LATE_ARRIVAL, ApprovalSubject.OVERTIME);
        assertThat(view.approvals()).extracting(AttendanceApprovalView::overdue).containsExactly(true, false);
    }
}
