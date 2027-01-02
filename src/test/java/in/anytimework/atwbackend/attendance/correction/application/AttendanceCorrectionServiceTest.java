package in.anytimework.atwbackend.attendance.correction.application;

import in.anytimework.atwbackend.attendance.domain.ApprovalMode;
import in.anytimework.atwbackend.attendance.domain.ApprovalStatus;
import in.anytimework.atwbackend.attendance.domain.ApprovalSubject;
import in.anytimework.atwbackend.attendance.domain.Attendance;
import in.anytimework.atwbackend.attendance.domain.AttendanceAdjustment;
import in.anytimework.atwbackend.attendance.domain.AttendanceAdjustmentRepository;
import in.anytimework.atwbackend.attendance.domain.AttendanceApproval;
import in.anytimework.atwbackend.attendance.domain.AttendanceApprovalRepository;
import in.anytimework.atwbackend.attendance.domain.AttendanceRepository;
import in.anytimework.atwbackend.attendance.domain.EntryMethod;
import in.anytimework.atwbackend.identity.application.lookup.AdminActorLookupService;
import in.anytimework.atwbackend.payroll.application.lookup.CorrectionMeta;
import in.anytimework.atwbackend.payroll.application.lookup.CorrectionPreview;
import in.anytimework.atwbackend.payroll.application.lookup.CorrectionResult;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCorrectionService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCreditIngestionService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest;
import in.anytimework.atwbackend.shared.exception.ConflictException;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentLookupService;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentSummary;
import in.anytimework.atwbackend.vacancy.domain.PayoutFrequency;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import in.anytimework.atwbackend.attendance.application.AttendanceApprovalService;
import in.anytimework.atwbackend.attendance.application.AttendanceApprovals;
import in.anytimework.atwbackend.attendance.application.AttendanceDayCreditor;
import in.anytimework.atwbackend.attendance.application.AttendanceService;
import in.anytimework.atwbackend.attendance.application.AttendanceSettingService;
import in.anytimework.atwbackend.attendance.application.AttendanceSettingView;
import in.anytimework.atwbackend.attendance.application.CreditedDayLock;
import in.anytimework.atwbackend.attendance.application.FestivalCalendarFixtures;
import in.anytimework.atwbackend.attendance.application.SalaryMonthPoster;

/**
 * {@link AttendanceCorrectionService} with the real write-back, the real facts-to-Day builder
 * ({@link AttendanceDayCreditor#correctedRequest}), the real {@link AttendanceApprovals} and the real
 * {@link CreditedDayLock} (payroll redesign step 2a-2, plan §18 AS-44, AS-50, AS-55, AS-59 to AS-61): the cheap,
 * exact checks of brief §6.1 that need no database.
 * <ul>
 *   <li><b>One Day for preview and approval (AS-44).</b> The request payroll previews at the maker's preview, the one it
 *       previews again at the submit, and the one the approval posts are equal, component by component: a preview
 *       shows exactly what the approval will post.</li>
 *   <li><b>The write-back invariant (AS-50).</b> In Manual overtime mode the Day payroll is handed pays exactly the
 *       overtime minutes the correction sent ({@code paidOvertimeMinutes == minutes sent}), through the decided
 *       OVERTIME row the write-back writes for the minutes the corrected times record.</li>
 *   <li>The decided rows a correction writes (APPROVED by the checker, or SELF_APPROVED by the maker), the change
 *       summary and the adjustment rows (AS-59, AS-61), and that a submit whose amounts changed since the preview is a
 *       409 that writes nothing.</li>
 * </ul>
 * The attendance, approval and adjustment repositories are mocks; the approvals repository answers from an in-memory
 * table of every decision a test saved (superseded ones too), the way the real queries do. Payroll's correction engine
 * is a mock that captures what it is handed. The clock is fixed in Asia/Kolkata on 25 Dec 2026; the day corrected is
 * Monday 5 Oct 2026 of a vacancy running 1-31 Oct 2026, 09:00-18:00 with an unpaid one-hour lunch and Sunday off.
 */
class AttendanceCorrectionServiceTest {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final LocalDate OCT_1 = LocalDate.of(2026, 10, 1);
    private static final LocalDate OCT_5 = LocalDate.of(2026, 10, 5);
    private static final Instant NOW = Instant.parse("2026-12-25T04:30:00Z");
    /** When the day's earlier decisions were made: long before the correction. */
    private static final Instant EARLIER = Instant.parse("2026-10-05T13:30:00Z");
    private static final Instant NINE_AM = ist(OCT_5, LocalTime.of(9, 0));
    private static final Instant SIX_PM = ist(OCT_5, LocalTime.of(18, 0));
    private static final Instant EIGHT_PM = ist(OCT_5, LocalTime.of(20, 0));
    private static final Instant TEN_PM = ist(OCT_5, LocalTime.of(22, 0));
    private static final String FINGERPRINT = "0123456789abcdef".repeat(4);
    private static final String OTHER_FINGERPRINT = "fedcba9876543210".repeat(4);
    private static final String REASON = "The worker stayed until 20:00 for the stock count.";

    private final AttendanceRepository attendances = mock(AttendanceRepository.class);
    private final AttendanceApprovalRepository approvalRepository = mock(AttendanceApprovalRepository.class);
    private final AttendanceAdjustmentRepository adjustments = mock(AttendanceAdjustmentRepository.class);
    private final AdminActorLookupService adminActorLookup = mock(AdminActorLookupService.class);
    private final AttendanceApprovals approvals = new AttendanceApprovals(approvalRepository, adminActorLookup);
    private final AttendanceApprovalService approvalService = mock(AttendanceApprovalService.class);
    private final AttendanceService attendanceService = mock(AttendanceService.class);
    private final VacancyAssignmentLookupService assignmentLookup = mock(VacancyAssignmentLookupService.class);
    private final PayrollCreditIngestionService payroll = mock(PayrollCreditIngestionService.class);
    private final CreditedDayLock creditedDayLock = new CreditedDayLock(payroll, attendances);
    private final AttendanceSettingService settingService = mock(AttendanceSettingService.class);
    private final PayrollCorrectionService payrollCorrections = mock(PayrollCorrectionService.class);
    private final Clock clock = Clock.fixed(NOW, IST);
    private final AttendanceDayCreditor creditor = new AttendanceDayCreditor(attendances, approvals,
            attendanceService, assignmentLookup, payroll, creditedDayLock, mock(SalaryMonthPoster.class),
            FestivalCalendarFixtures.none(clock), clock, mock(PlatformTransactionManager.class));
    private final AttendanceCorrectionService service = new AttendanceCorrectionService(attendances,
            approvalRepository, adjustments, approvals, approvalService, attendanceService, creditor,
            creditedDayLock, settingService, assignmentLookup, payrollCorrections,
            mock(ApplicationEventPublisher.class), clock);

    private final UUID assignmentId = UUID.randomUUID();
    private final UUID vacancyId = UUID.randomUUID();
    private final UUID workerId = UUID.randomUUID();
    private final UUID companyId = UUID.randomUUID();
    private final UUID dayId = UUID.randomUUID();
    private final UUID maker = UUID.randomUUID();
    private final UUID checker = UUID.randomUUID();

    /** The decisions table behind the mocked repository: every decision saved, superseded ones too. */
    private final List<AttendanceApproval> decisions = new ArrayList<>();
    /** Every adjustment row the approval saved. */
    private final List<AttendanceAdjustment> savedAdjustments = new ArrayList<>();

    @BeforeEach
    void stubTheDayAroundTheCorrection() {
        when(approvalRepository.findByAttendanceIdAndSupersededAtIsNull(any())).thenAnswer(invocation ->
                current(invocation.getArgument(0)));
        when(approvalRepository.findByAttendanceIdAndSubjectAndSupersededAtIsNull(any(), any())).thenAnswer(
                invocation -> {
                    UUID attendanceId = invocation.getArgument(0);
                    ApprovalSubject subject = invocation.getArgument(1);
                    return current(attendanceId).stream().filter(d -> d.getSubject() == subject).findFirst();
                });
        when(approvalRepository.save(any(AttendanceApproval.class))).thenAnswer(invocation ->
                stored(invocation.getArgument(0)));
        when(approvalRepository.saveAndFlush(any(AttendanceApproval.class))).thenAnswer(invocation ->
                stored(invocation.getArgument(0)));
        when(adjustments.saveAll(any())).thenAnswer(invocation -> {
            Iterable<AttendanceAdjustment> rows = invocation.getArgument(0);
            rows.forEach(savedAdjustments::add);
            return List.of();
        });
        // Another admin holds the approve permission, so the maker never self-approves (unless a test says so).
        when(adminActorLookup.existsOtherAdminWithPermission(any(), any())).thenReturn(true);
        when(payroll.hasCreditOn(assignmentId, OCT_5)).thenReturn(true);
        // A first entry's checks: inside the check-in window, check-outs taken until 22:00, no ending.
        when(attendanceService.inCheckInWindow(any(), any(), any())).thenReturn(true);
        when(attendanceService.shiftEndAt(any(), any())).thenReturn(SIX_PM);
        when(attendanceService.checkOutClosesAt(any(), any())).thenReturn(TEN_PM);
        // Overtime counts from 60 minutes after the shift end (Overtime Pay's default "starts after" hour).
        when(attendanceService.minimumOvertimeMinutes(any(), any())).thenReturn(OptionalInt.of(60));
        // Every corrected day here is a whole shift inside 09:00-18:00.
        when(attendanceService.minutesInShift(any(), any())).thenReturn(540L);
        when(settingService.getEffective(any(), any())).thenReturn(new AttendanceSettingView(companyId, 30,
                ApprovalMode.AUTO, ApprovalMode.MANUAL, ApprovalMode.AUTO, ApprovalMode.AUTO, LocalDate.of(2026, 1, 1),
                true));
    }

    // ============================================================================================== the tests

    /**
     * Manual overtime mode, the check-out corrected from 18:00 to 20:00 with 90 of the 120 overtime minutes approved:
     * the preview, the submit and the approval hand payroll one and the same Day, which pays exactly the 90 minutes
     * sent; the approval writes the decided OVERTIME row (120 recorded, 90 approved, made by the maker, approved by the
     * checker), the times and the recorded minutes to the row, the change summary and one adjustment per changed field.
     */
    @Test
    void manualOvertimeCorrected_previewSubmitAndApprovalHandPayrollTheSameDay_payingExactlyTheMinutesSent() {
        VacancyAssignmentSummary assignment = assignment(VacancyType.DAILY, new BigDecimal("800.00"), true);
        Attendance row = worked(SIX_PM);
        when(attendanceService.recordedOvertimeMinutes(eq(NINE_AM), eq(EIGHT_PM), eq(OCT_5), any())).thenReturn(120);
        payrollPreview(List.of("OVERTIME"), BigDecimal.ZERO, FINGERPRINT);
        CorrectionCommand command = new CorrectionCommand(NINE_AM, EIGHT_PM, null, 90, false, REASON);

        CorrectionPreviewView view = service.preview(assignmentId, OCT_5, command, maker);
        service.submit(assignmentId, OCT_5, command, FINGERPRINT, maker);
        AttendanceApproval request = theOnly(ApprovalSubject.CORRECTION);
        service.approveLocked(request, row, assignment, checker, FINGERPRINT, false);

        // One Day for preview, submit and approval (AS-44).
        ArgumentCaptor<PayrollIngestionRequest> previewed = ArgumentCaptor.forClass(PayrollIngestionRequest.class);
        verify(payrollCorrections, times(2)).previewCorrection(previewed.capture());
        ArgumentCaptor<PayrollIngestionRequest> posted = ArgumentCaptor.forClass(PayrollIngestionRequest.class);
        ArgumentCaptor<CorrectionMeta> meta = ArgumentCaptor.forClass(CorrectionMeta.class);
        verify(payrollCorrections).correctDay(posted.capture(), meta.capture());
        assertThat(previewed.getAllValues()).as("the maker's preview and the submit's").hasSize(2)
                .allSatisfy(r -> assertThat(r).isEqualTo(posted.getValue()));

        // The write-back invariant (AS-50): the Day pays exactly the minutes sent.
        PayrollIngestionRequest.Day day = posted.getValue().day();
        assertThat(day.overtimeMinutes()).as("paidOvertimeMinutes == the minutes sent").isEqualTo(90);
        assertThat(day.attendanceId()).isEqualTo(dayId);
        assertThat(day.checkInAt()).isEqualTo(NINE_AM);
        assertThat(day.checkOutAt()).isEqualTo(EIGHT_PM);
        assertThat(day.unitsCompleted()).isNull();
        assertThat(view.corrected().overtimeMinutes()).as("the preview shows the minutes it would pay").isEqualTo(90);
        assertThat(view.prior().overtimeMinutes()).as("none paid before: 0, not null, on an overtime vacancy")
                .isEqualTo(0);
        assertThat(view.selfApproval().willSelfApprove()).isFalse();
        assertThat(view.selfApproval().waitsBecause())
                .isEqualTo("Another admin with the approve permission will review it.");
        assertThat(view.newCreditTypes()).containsExactly("OVERTIME");

        // The decided OVERTIME row and the approved request.
        AttendanceApproval overtime = theOnly(ApprovalSubject.OVERTIME);
        assertThat(overtime.getStatus()).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(overtime.getRequestedMinutes()).as("the minutes the corrected times record").isEqualTo(120);
        assertThat(overtime.getApprovedMinutes()).as("the minutes the correction sent").isEqualTo(90);
        assertThat(overtime.getRequestedByAdminId()).isEqualTo(maker);
        assertThat(overtime.getDecidedByAdminId()).isEqualTo(checker);
        assertThat(request.getStatus()).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(request.getDecidedByAdminId()).isEqualTo(checker);
        assertThat(request.getRequestedByAdminId()).isEqualTo(maker);

        // The row as the approval left it (AS-60: a changed time is entered by hand, by the maker).
        assertThat(row.getCheckOutAt()).isEqualTo(EIGHT_PM);
        assertThat(row.getOvertimeMinutes()).as("the recorded minutes").isEqualTo(120);
        assertThat(row.getEntryMethod()).isEqualTo(EntryMethod.MANUAL);
        assertThat(row.getRecordedByAdminId()).isEqualTo(maker);

        // What payroll is told, and the audit rows (AS-59, AS-61).
        assertThat(meta.getValue().attendanceApprovalId()).isEqualTo(request.getId());
        assertThat(meta.getValue().reason()).isEqualTo(REASON);
        assertThat(meta.getValue().requestedByAdminId()).isEqualTo(maker);
        assertThat(meta.getValue().approvedByAdminId()).isEqualTo(checker);
        assertThat(meta.getValue().selfApproved()).isFalse();
        assertThat(meta.getValue().expectedFingerprint()).isEqualTo(FINGERPRINT);
        assertThat(meta.getValue().changeSummary()).isEqualTo("Check-out 18:00 → 20:00; overtime 0 → 90 min");
        assertThat(savedAdjustments)
                .extracting(AttendanceAdjustment::getFieldName, AttendanceAdjustment::getOldValue,
                        AttendanceAdjustment::getNewValue, AttendanceAdjustment::getChangedByAdminId,
                        AttendanceAdjustment::getReason)
                .containsExactly(
                        tuple("check_out_at", "2026-10-05T12:30:00Z", "2026-10-05T14:30:00Z", checker, REASON),
                        tuple("overtime_minutes", "0", "90", checker, REASON));

        // The follow-ups: the day event (new OVERTIME pay is credited after the commit), the settled mark.
        verify(attendanceService).publishIfFinal(row, assignment);
        verify(attendanceService).reopenPayProgress(assignmentId, OCT_5);
        verify(attendanceService, never()).endIfAbsenceStreak(any(), any());
        verify(attendances).lockAssignmentDays(anyLong());
    }

    /**
     * A Piece Rate day's units corrected from 40 to 44: preview, submit and approval hand payroll the same Day, paying
     * the 44 units; the approval replaces the day's UNITS decision with one for 44, made by the maker and approved by
     * the checker (the old one is superseded, its decision kept).
     */
    @Test
    void pieceRateUnitsCorrected_previewSubmitAndApprovalHandPayrollTheSameDay_payingTheNewUnits() {
        VacancyAssignmentSummary assignment = assignment(VacancyType.PIECE_RATE, new BigDecimal("25.00"), false);
        Attendance row = worked(SIX_PM);
        row.recordUnitsCompleted(new BigDecimal("40"), maker);
        AttendanceApproval oldUnits = AttendanceApproval.units(dayId, new BigDecimal("40"), maker, EARLIER);
        oldUnits.approve(checker, EARLIER, null, new BigDecimal("40"));
        stored(oldUnits);
        payrollPreview(List.of(), new BigDecimal("100.000000"), FINGERPRINT);
        CorrectionCommand command = new CorrectionCommand(NINE_AM, SIX_PM, new BigDecimal("44"), null, false,
                "Four more pieces were counted.");

        service.preview(assignmentId, OCT_5, command, maker);
        service.submit(assignmentId, OCT_5, command, FINGERPRINT, maker);
        AttendanceApproval request = theOnly(ApprovalSubject.CORRECTION);
        service.approveLocked(request, row, assignment, checker, FINGERPRINT, false);

        ArgumentCaptor<PayrollIngestionRequest> previewed = ArgumentCaptor.forClass(PayrollIngestionRequest.class);
        verify(payrollCorrections, times(2)).previewCorrection(previewed.capture());
        ArgumentCaptor<PayrollIngestionRequest> posted = ArgumentCaptor.forClass(PayrollIngestionRequest.class);
        ArgumentCaptor<CorrectionMeta> meta = ArgumentCaptor.forClass(CorrectionMeta.class);
        verify(payrollCorrections).correctDay(posted.capture(), meta.capture());
        assertThat(previewed.getAllValues()).hasSize(2).allSatisfy(r -> assertThat(r).isEqualTo(posted.getValue()));
        assertThat(posted.getValue().day().unitsCompleted()).isEqualByComparingTo("44");
        assertThat(posted.getValue().day().overtimeMinutes()).as("Piece Rate pays no overtime").isNull();

        AttendanceApproval units = theOnly(ApprovalSubject.UNITS);
        assertThat(units).isNotSameAs(oldUnits);
        assertThat(units.getStatus()).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(units.getRequestedUnits()).isEqualByComparingTo("44");
        assertThat(units.getApprovedUnits()).isEqualByComparingTo("44");
        assertThat(units.getRequestedByAdminId()).isEqualTo(maker);
        assertThat(units.getDecidedByAdminId()).isEqualTo(checker);
        assertThat(oldUnits.isCurrent()).as("the old decision is superseded").isFalse();
        assertThat(oldUnits.getStatus()).as("and keeps its decision").isEqualTo(ApprovalStatus.APPROVED);
        assertThat(row.getUnitsCompleted()).isEqualByComparingTo("44");

        assertThat(meta.getValue().changeSummary()).isEqualTo("Units 40 → 44");
        assertThat(savedAdjustments)
                .extracting(AttendanceAdjustment::getFieldName, AttendanceAdjustment::getOldValue,
                        AttendanceAdjustment::getNewValue)
                .containsExactly(tuple("units_completed", "40", "44"));
    }

    /**
     * No other admin holds the approve permission, so the maker's submit self-approves (AS-55): the correction of a
     * Manual mode day from 120 approved overtime minutes to 60 writes its OVERTIME row SELF_APPROVED by the maker for
     * 60 of the 120 recorded minutes, the request is SELF_APPROVED, payroll is told it was self-approved by the maker,
     * and the Day it posts pays the 60 minutes.
     */
    @Test
    void aSelfApprovedManualOvertimeCorrection_writesItsOvertimeSelfApprovedByTheMaker_forFewerMinutes() {
        when(adminActorLookup.existsOtherAdminWithPermission(any(), any())).thenReturn(false);
        VacancyAssignmentSummary assignment = assignment(VacancyType.DAILY, new BigDecimal("800.00"), true);
        Attendance row = worked(EIGHT_PM);
        ReflectionTestUtils.setField(row, "overtimeMinutes", 120);
        AttendanceApproval oldOvertime = AttendanceApproval.overtime(dayId, 120, null, EARLIER);
        oldOvertime.approve(checker, EARLIER, 120, null);
        stored(oldOvertime);
        when(attendanceService.recordedOvertimeMinutes(eq(NINE_AM), eq(EIGHT_PM), eq(OCT_5), any())).thenReturn(120);
        payrollPreview(List.of(), new BigDecimal("-177.777778"), FINGERPRINT);
        CorrectionCommand command = new CorrectionCommand(NINE_AM, EIGHT_PM, null, 60, false,
                "Only one hour of overtime was authorised.");

        CorrectionPreviewView view = service.preview(assignmentId, OCT_5, command, maker);
        service.submit(assignmentId, OCT_5, command, FINGERPRINT, maker);

        assertThat(view.selfApproval().willSelfApprove()).isTrue();
        assertThat(view.selfApproval().waitsBecause()).isNull();
        assertThat(view.prior().overtimeMinutes()).isEqualTo(120);
        assertThat(view.corrected().overtimeMinutes()).isEqualTo(60);
        AttendanceApproval request = theOnly(ApprovalSubject.CORRECTION);
        assertThat(request.getStatus()).isEqualTo(ApprovalStatus.SELF_APPROVED);
        assertThat(request.getDecidedByAdminId()).isEqualTo(maker);
        AttendanceApproval overtime = theOnly(ApprovalSubject.OVERTIME);
        assertThat(overtime).isNotSameAs(oldOvertime);
        assertThat(overtime.getStatus()).isEqualTo(ApprovalStatus.SELF_APPROVED);
        assertThat(overtime.getRequestedMinutes()).isEqualTo(120);
        assertThat(overtime.getApprovedMinutes()).isEqualTo(60);
        assertThat(overtime.getRequestedByAdminId()).isEqualTo(maker);
        assertThat(overtime.getDecidedByAdminId()).isEqualTo(maker);
        assertThat(oldOvertime.isCurrent()).isFalse();

        ArgumentCaptor<PayrollIngestionRequest> posted = ArgumentCaptor.forClass(PayrollIngestionRequest.class);
        ArgumentCaptor<CorrectionMeta> meta = ArgumentCaptor.forClass(CorrectionMeta.class);
        verify(payrollCorrections).correctDay(posted.capture(), meta.capture());
        assertThat(posted.getValue().day().overtimeMinutes()).isEqualTo(60);
        assertThat(meta.getValue().selfApproved()).isTrue();
        assertThat(meta.getValue().requestedByAdminId()).isEqualTo(maker);
        assertThat(meta.getValue().approvedByAdminId()).isEqualTo(maker);
        assertThat(meta.getValue().changeSummary()).isEqualTo("Overtime 120 → 60 min");
        assertThat(savedAdjustments)
                .extracting(AttendanceAdjustment::getFieldName, AttendanceAdjustment::getOldValue,
                        AttendanceAdjustment::getNewValue, AttendanceAdjustment::getChangedByAdminId)
                .containsExactly(tuple("overtime_minutes", "120", "60", maker));
        assertThat(row.getRecordedByAdminId()).as("the times didn't change, so nobody entered them by hand")
                .isNull();
        assertThat(row.getOvertimeMinutes()).isEqualTo(120);
    }

    /**
     * The submit works the preview out again: when its fingerprint is no longer the one the maker reviewed (the month
     * was released meanwhile, say), it is a 409 with AS-8's text and nothing is written - no request, no decision, no
     * adjustment, nothing posted.
     */
    @Test
    void aSubmitWhoseAmountsChangedSinceThePreview_isA409_andWritesNothing() {
        assignment(VacancyType.DAILY, new BigDecimal("800.00"), false);
        worked(ist(OCT_5, LocalTime.of(17, 0)));
        payrollPreview(List.of(), new BigDecimal("88.888889"), OTHER_FINGERPRINT);
        CorrectionCommand command = new CorrectionCommand(NINE_AM, SIX_PM, null, null, false,
                "The worker left at 18:00.");

        assertThatThrownBy(() -> service.submit(assignmentId, OCT_5, command, FINGERPRINT, maker))
                .isInstanceOf(ConflictException.class)
                .hasMessage("The amounts changed since they were reviewed (the month was released, or another change "
                        + "reached this day). Review the correction again.");

        assertThat(decisions).isEmpty();
        assertThat(savedAdjustments).isEmpty();
        verify(payrollCorrections, never()).correctDay(any(), any());
        verify(approvalRepository, never()).save(any(AttendanceApproval.class));
        verify(approvalRepository, never()).saveAndFlush(any(AttendanceApproval.class));
    }

    // ================================================================================================ fixtures

    /**
     * The assignment as the vacancy module describes it: accepted at midnight IST on 1 Oct 2026, running 1-31 Oct,
     * 09:00-18:00 with an unpaid one-hour lunch, Sunday off, no trial; the lookup returns it.
     */
    private VacancyAssignmentSummary assignment(VacancyType type, BigDecimal payRate, boolean overtimeAllowed) {
        VacancyAssignmentSummary summary = new VacancyAssignmentSummary(assignmentId, vacancyId, workerId, companyId,
                true, OCT_1.atStartOfDay(IST).toInstant(), type, LocalTime.of(9, 0), LocalTime.of(18, 0),
                Set.of(DayOfWeek.SUNDAY), payRate, overtimeAllowed,
                type == VacancyType.SALARY ? PayoutFrequency.MONTHLY : PayoutFrequency.DAILY, null, null, false,
                false, LocalDate.of(2026, 10, 31), UUID.randomUUID(), UUID.randomUUID(), OCT_1, null, null, 60, false,
                null);
        when(assignmentLookup.get(assignmentId)).thenReturn(summary);
        return summary;
    }

    /** Monday 5 Oct worked from 09:00 to {@code checkOut}, no overtime recorded; both repository reads return it. */
    private Attendance worked(Instant checkOut) {
        Attendance row = new Attendance(assignmentId, OCT_5, NINE_AM, checkOut, null, null, false);
        ReflectionTestUtils.setField(row, "id", dayId);
        when(attendances.findByVacancyApplicationIdAndAttendanceDate(assignmentId, OCT_5)).thenReturn(Optional.of(row));
        when(attendances.findByVacancyApplicationIdAndAttendanceDateForUpdate(assignmentId, OCT_5))
                .thenReturn(Optional.of(row));
        return row;
    }

    /**
     * Payroll's preview of the correction (its own amounts are payroll's tests' business), stubbed for every call,
     * and the result of posting it.
     */
    private CorrectionPreview payrollPreview(List<String> newCreditTypes, BigDecimal grossChange, String fingerprint) {
        CorrectionPreview preview = new CorrectionPreview(assignmentId, OCT_5, List.of(), newCreditTypes, List.of(),
                grossChange, grossChange, fingerprint);
        when(payrollCorrections.previewCorrection(any())).thenReturn(preview);
        when(payrollCorrections.correctDay(any(), any())).thenReturn(
                new CorrectionResult(UUID.randomUUID(), false, List.of(), preview));
        return preview;
    }

    /** The day's current decisions, as the real query returns them. */
    private List<AttendanceApproval> current(UUID attendanceId) {
        return decisions.stream().filter(d -> d.isCurrent() && d.getAttendanceId().equals(attendanceId)).toList();
    }

    /** The one current decision of {@code subject} on the day. */
    private AttendanceApproval theOnly(ApprovalSubject subject) {
        List<AttendanceApproval> found = current(dayId).stream().filter(d -> d.getSubject() == subject).toList();
        assertThat(found).as("current " + subject + " decisions").hasSize(1);
        return found.getFirst();
    }

    /** Saves a decision into the table (once), giving it an id as the database would. */
    private AttendanceApproval stored(AttendanceApproval decision) {
        if (decision.getId() == null) {
            ReflectionTestUtils.setField(decision, "id", UUID.randomUUID());
        }
        if (decisions.stream().noneMatch(d -> d == decision)) {
            decisions.add(decision);
        }
        return decision;
    }

    private static Instant ist(LocalDate date, LocalTime time) {
        return date.atTime(time).atZone(IST).toInstant();
    }
}
