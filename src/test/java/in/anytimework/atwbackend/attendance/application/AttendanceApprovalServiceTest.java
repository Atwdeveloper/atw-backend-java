package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.payroll.application.lookup.FestivalLookup;
import in.anytimework.atwbackend.attendance.domain.ApprovalStatus;
import in.anytimework.atwbackend.attendance.domain.ApprovalSubject;
import in.anytimework.atwbackend.attendance.domain.Attendance;
import in.anytimework.atwbackend.attendance.domain.AttendanceAdjustment;
import in.anytimework.atwbackend.attendance.domain.AttendanceAdjustmentRepository;
import in.anytimework.atwbackend.attendance.domain.AttendanceApproval;
import in.anytimework.atwbackend.attendance.domain.AttendanceApprovalRepository;
import in.anytimework.atwbackend.attendance.domain.AttendanceRepository;
import in.anytimework.atwbackend.attendance.domain.AttendanceStatus;
import in.anytimework.atwbackend.attendance.domain.CorrectionFacts;
import in.anytimework.atwbackend.attendance.domain.EntryMethod;
import in.anytimework.atwbackend.identity.application.lookup.AdminActorLookupService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCorrectionService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCreditIngestionService;
import in.anytimework.atwbackend.payroll.application.lookup.PostedCorrection;
import in.anytimework.atwbackend.shared.api.BulkActionFailure;
import in.anytimework.atwbackend.shared.api.BulkActionResult;
import in.anytimework.atwbackend.shared.api.PageResponse;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import in.anytimework.atwbackend.shared.kernel.ActorRef;
import in.anytimework.atwbackend.shared.kernel.ActorType;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentLookupService;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentSummary;
import in.anytimework.atwbackend.vacancy.domain.AssignmentEndedReason;
import in.anytimework.atwbackend.vacancy.domain.PayoutFrequency;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import in.anytimework.atwbackend.worker.application.lookup.WorkerLookupService;
import in.anytimework.atwbackend.worker.application.lookup.WorkerSummary;
import in.anytimework.atwbackend.worker.domain.WorkerStatus;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import in.anytimework.atwbackend.attendance.correction.application.AttendanceCorrectionService;

/**
 * Pure unit tests (no Spring context, no database) for {@link AttendanceApprovalService}, the attendance approvals
 * queue (payroll redesign step 1h-2, plan §18 AL-2, AJ-13, AJ-14, AN-2..AN-4, AO-17, AO-20): who may decide a request
 * and the order the rows are locked in, what each subject's approval may change, what a rejection does per subject
 * (never for a manual entry on a day with a face-verified check-out), bulk approval's one-transaction-per-request
 * rule, and the queue's list, its paging order and its counts. The repositories and lookups are mocks;
 * {@link AttendanceApprovals} is the real one over the mocked approval repository. The queue's filters are checked by
 * running the {@link Specification} the service built against mocked criteria objects.
 *
 * <p>The clock is fixed at 10:00 IST on Wednesday 2 December 2026. The days are on Tuesday 1 December, on a Daily
 * vacancy's 09:00-18:00 shift.</p>
 *
 * <p>Step 1h-3 (plan §18 AP-3, AP-4, AP-6): on a day already credited to payroll only overtime and week-off work can be
 * decided, and every other request is refused word for word; every decision offers the day to payroll
 * ({@code AttendanceService#publishIfFinal}, verified on the mock); and a rejected manual entry on a week-off date
 * leaves an unworked week-off, never an absence. The credited-day lock is a REAL {@link CreditedDayLock} over a mocked
 * payroll lookup ({@link #payroll}); no day is credited unless a test says so ({@link #credited}).</p>
 *
 * <p>Step 2a-2 (plan §18 AS-13, AS-17, AS-56..AS-58): a correction request is decided on a credited day, approved only
 * with a fingerprint and then handed to the correction service (a mock here, {@link #correctionService}), answered
 * from payroll's posted record when approved again, refused in bulk and by the system, and rejected with no follow-up;
 * the queue reads payroll's posted corrections once per page.</p>
 */
@SuppressWarnings({"unchecked", "rawtypes"})
class AttendanceApprovalServiceTest {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final LocalDate DAY = LocalDate.of(2026, 12, 1);
    private static final Instant NOW = ist(DAY.plusDays(1), 10, 0);
    private static final Instant SHIFT_END = ist(DAY, 18, 0);
    /** When an admin entered a day or its units (20:00 IST), and when a forgotten check-out was flagged (22:00 IST). */
    private static final Instant ENTERED_AT = ist(DAY, 20, 0);
    private static final Instant FLAGGED_AT = ist(DAY, 22, 0);
    /** Sunday 29 November 2026: the vacancy's week-off before {@link #DAY}. */
    private static final LocalDate SUNDAY = LocalDate.of(2026, 11, 29);
    /** {@code CreditedDayLock.LockedEdit.DECISION}'s refusal for {@link #DAY}, word for word (plan §18 AP-6). */
    private static final String DECISION_LOCKED = "The shift of 1 Dec 2026 is already credited to payroll, so this "
            + "request can't be decided any more: on a credited day only overtime, week-off work and correction "
            + "requests can still be approved or rejected. To change anything else, send a correction request for the "
            + "day.";
    /** The fingerprint of the preview a correction's maker and its checker reviewed in these tests (64 hex). */
    private static final String FINGERPRINT = "ab".repeat(32);

    private final AttendanceApprovalRepository approvalRepository = mock(AttendanceApprovalRepository.class);
    private final AttendanceRepository attendances = mock(AttendanceRepository.class);
    private final AttendanceAdjustmentRepository adjustments = mock(AttendanceAdjustmentRepository.class);
    private final AttendanceService attendanceService = mock(AttendanceService.class);
    /** Payroll's lookup behind the real {@link CreditedDayLock}: Mockito's default answer is "no credit on the day". */
    private final PayrollCreditIngestionService payroll = mock(PayrollCreditIngestionService.class);
    private final VacancyAssignmentLookupService assignmentLookup = mock(VacancyAssignmentLookupService.class);
    private final WorkerLookupService workerLookup = mock(WorkerLookupService.class);
    private final AdminActorLookupService adminActorLookup = mock(AdminActorLookupService.class);
    /** Payroll's posted corrections, read back for the queue (AS-58): an empty map unless a test says otherwise. */
    private final PayrollCorrectionService payrollCorrections = mock(PayrollCorrectionService.class);
    /** Applies an approved correction request (step 2a-2), behind the lazy provider the service takes. */
    private final AttendanceCorrectionService correctionService = mock(AttendanceCorrectionService.class);
    private final ObjectProvider<AttendanceCorrectionService> correctionServiceProvider = mock(ObjectProvider.class);
    // A plain mock standing in for a real transaction manager: bulk approval runs each request in its own
    // REQUIRES_NEW transaction through a TransactionTemplate, which commits or rolls back the status it was handed.
    private final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
    private final TransactionStatus transactionStatus = mock(TransactionStatus.class);
    private final Clock clock = Clock.fixed(NOW, IST);

    private final UUID vacancyApplicationId = UUID.randomUUID();
    private final UUID vacancyId = UUID.randomUUID();
    private final UUID workerId = UUID.randomUUID();
    private final UUID companyId = UUID.randomUUID();
    /** Entered the days and the units: the maker. */
    private final UUID makerAdminId = UUID.randomUUID();
    /** Decides the requests in these tests. */
    private final UUID approverAdminId = UUID.randomUUID();
    /** A second approver, for decisions taken earlier. */
    private final UUID otherApproverId = UUID.randomUUID();

    /** A Daily vacancy, 09:00-18:00 with a 60-minute unpaid lunch, Sunday off. */
    private final VacancyAssignmentSummary assignment = new VacancyAssignmentSummary(vacancyApplicationId, vacancyId,
            workerId, companyId, true, ist(LocalDate.of(2026, 11, 2), 10, 0), VacancyType.DAILY, LocalTime.of(9, 0),
            LocalTime.of(18, 0), Set.of(DayOfWeek.SUNDAY), new BigDecimal("800.00"), true, PayoutFrequency.DAILY,
            null, null, false, false, LocalDate.of(2026, 12, 31), null, null, LocalDate.of(2026, 11, 2), null, null,
            60, false, null);

    private AttendanceApprovalService service() {
        return new AttendanceApprovalService(approvalRepository,
                new AttendanceApprovals(approvalRepository, adminActorLookup), attendances, adjustments,
                attendanceService, new CreditedDayLock(payroll, attendances), assignmentLookup, workerLookup,
                adminActorLookup, payrollCorrections, correctionServiceProvider,
                new FestivalCalendar(festivalLookup, payroll, clock), clock, transactionManager);
    }

    @BeforeEach
    void lookups() {
        when(assignmentLookup.get(vacancyApplicationId)).thenReturn(assignment);
        when(workerLookup.getAll(any())).thenReturn(Map.of(workerId,
                new WorkerSummary(workerId, "WRK0000042", "Asha Worker", WorkerStatus.ACTIVE)));
        when(adminActorLookup.findNames(any())).thenReturn(Map.of(makerAdminId, "Maker Admin",
                approverAdminId, "Approver Admin", otherApproverId, "Other Approver"));
        // A forgotten check-out may move no later than its limit: the shift end on this running assignment (AO-Q3).
        when(attendanceService.forgottenCheckoutLimit(any(), any())).thenReturn(new ForgottenCheckoutLimit(SHIFT_END, false));
        when(correctionServiceProvider.getObject()).thenReturn(correctionService);
    }

    // ---- fixtures ---------------------------------------------------------------------------------------------

    private static Instant ist(LocalDate date, int hour, int minute) {
        return date.atTime(hour, minute).atZone(IST).toInstant();
    }

    private static Attendance withId(Attendance day) {
        ReflectionTestUtils.setField(day, "id", UUID.randomUUID());
        return day;
    }

    /** A face-verified punch on {@code date}: in at 09:20 (late), out at 19:30 with 90 minutes of overtime. */
    private Attendance punchedDay(LocalDate date) {
        Attendance day = new Attendance(vacancyApplicationId, date, ist(date, 9, 20), null, null, false, null, true,
                0.97);
        day.recordCheckOut(ist(date, 19, 30), null, null, false, null, true, 0.97, 90);
        return withId(day);
    }

    private Attendance punchedDay() {
        return punchedDay(DAY);
    }

    /** A day {@code recordedBy} entered by hand: 09:00-18:30, so 30 minutes of overtime. */
    private Attendance manualDay(UUID recordedBy) {
        return withId(new Attendance(vacancyApplicationId, DAY, ist(DAY, 9, 0), ist(DAY, 18, 30), 30, recordedBy,
                false));
    }

    /**
     * A day the maker entered by hand (check-in 09:00) without a check-out, on which the worker then checked out by
     * face at 18:30 with 30 minutes of overtime: a MANUAL row with a face-verified check-out (plan §18 AO-17).
     */
    private Attendance manualDayCheckedOutByFace() {
        Attendance day = new Attendance(vacancyApplicationId, DAY, ist(DAY, 9, 0), null, null, makerAdminId, false);
        day.recordCheckOut(ist(DAY, 18, 30), null, null, false, "device-1", true, 0.97, 30);
        return withId(day);
    }

    /** A punch in at 09:00 that was never checked out, flagged: its check-out pre-filled at the 18:00 shift end. */
    private Attendance forgottenCheckoutDay() {
        Attendance day = new Attendance(vacancyApplicationId, DAY, ist(DAY, 9, 0), null, null, false, null, true, 0.97);
        day.markForgottenCheckout(SHIFT_END);
        return withId(day);
    }

    /** A pending decision of {@code subject} on {@code day}, asked for by {@code requestedBy} (null: a punch or the system). */
    private static AttendanceApproval pending(ApprovalSubject subject, Attendance day, UUID requestedBy) {
        return switch (subject) {
            case MANUAL_ENTRY -> AttendanceApproval.manualEntry(day.getId(), requestedBy, day.getCheckInAt(),
                    day.getCheckOutAt(), ENTERED_AT);
            case OVERTIME -> AttendanceApproval.overtime(day.getId(), 30, requestedBy, ENTERED_AT);
            case UNITS -> AttendanceApproval.units(day.getId(), new BigDecimal("12.50"), requestedBy, ENTERED_AT);
            case CORRECTION -> correction(day, requestedBy);
            default -> AttendanceApproval.request(day.getId(), subject, requestedBy, ENTERED_AT);
        };
    }

    /**
     * A pending correction of {@code day} asked for by {@code requestedBy} (step 2a-2): its check-out moved to 19:00,
     * with the day's facts as the prior ones and the preview's amounts (+88.89) and {@link #FINGERPRINT}.
     */
    private static AttendanceApproval correction(Attendance day, UUID requestedBy) {
        Instant checkIn = day.getCheckInAt() != null ? day.getCheckInAt() : ist(DAY, 9, 0);
        return AttendanceApproval.correction(day.getId(), requestedBy,
                new CorrectionFacts(null, checkIn, ist(DAY, 19, 0), null, null, false),
                CorrectionFacts.prior(day.getStatus(), day.getCheckInAt(), day.getCheckOutAt(), day.getUnitsCompleted(),
                        day.getOvertimeMinutes()),
                "The worker stayed until 19:00 to finish the stock count.", FINGERPRINT,
                new BigDecimal("88.888889"), new BigDecimal("88.888889"), ENTERED_AT);
    }

    /**
     * Gives {@code decision} an id and stubs the reads approve and reject make to lock it: the day it belongs to, the
     * day's locked row, then the decision's locked row.
     */
    private UUID stored(AttendanceApproval decision, Attendance day) {
        UUID approvalId = UUID.randomUUID();
        ReflectionTestUtils.setField(decision, "id", approvalId);
        when(approvalRepository.findAttendanceIdById(approvalId)).thenReturn(Optional.of(day.getId()));
        when(attendances.findByIdForUpdate(day.getId())).thenReturn(Optional.of(day));
        when(approvalRepository.findByIdForUpdate(approvalId)).thenReturn(Optional.of(decision));
        return approvalId;
    }

    /** Bulk approval asks the transaction manager for a new transaction per request. */
    private void transactionsAvailable() {
        when(transactionManager.getTransaction(any())).thenReturn(transactionStatus);
    }

    /** Payroll holds a credit of this test's assignment on {@code date}: the day is locked (plan §18 AP-6). */
    private void credited(LocalDate date) {
        when(payroll.hasCreditOn(vacancyApplicationId, date)).thenReturn(true);
    }

    /** Asserts {@code call} is refused as a credited day: 422 {@code DAY_CREDITED} with exactly {@code message}. */
    private static void assertDayCredited(ThrowingCallable call, String message) {
        assertThatThrownBy(call)
                .isInstanceOfSatisfying(DayCreditedException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(e.getCode()).isEqualTo("DAY_CREDITED");
                })
                .hasMessage(message);
    }

    // =================================================================================================================
    // who may decide, and the locks
    // =================================================================================================================

    @Test
    void approve_aLateArrival_answersWithTheDecisionAndTheDayItIsAbout() {
        Attendance day = punchedDay();
        AttendanceApproval late = AttendanceApproval.request(day.getId(), ApprovalSubject.LATE_ARRIVAL, null,
                day.getCheckInAt());
        UUID id = stored(late, day);

        AttendanceApprovalQueueItem item = service().approve(id, approverAdminId, null, null, null);

        assertThat(late.getStatus()).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(late.getDecidedByAdminId()).isEqualTo(approverAdminId);
        assertThat(late.getDecidedAt()).isEqualTo(NOW);
        verify(approvalRepository).save(late);
        assertThat(item.approval().id()).isEqualTo(id);
        assertThat(item.approval().status()).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(item.approval().requestedBy()).isNull();
        assertThat(item.approval().decidedBy())
                .isEqualTo(new ActorRef(approverAdminId, "Approver Admin", ActorType.ADMIN));
        assertThat(item.vacancyApplicationId()).isEqualTo(vacancyApplicationId);
        assertThat(item.vacancyId()).isEqualTo(vacancyId);
        assertThat(item.companyId()).isEqualTo(companyId);
        assertThat(item.workerId()).isEqualTo(workerId);
        assertThat(item.workerCode()).isEqualTo("WRK0000042");
        assertThat(item.workerName()).isEqualTo("Asha Worker");
        assertThat(item.attendanceDate()).isEqualTo(DAY);
        assertThat(item.attendanceStatus()).isEqualTo(AttendanceStatus.PRESENT);
        assertThat(item.entryMethod()).isEqualTo(EntryMethod.ONLINE_PUNCH);
        assertThat(item.checkInAt()).isEqualTo(ist(DAY, 9, 20));
        assertThat(item.checkOutAt()).isEqualTo(ist(DAY, 19, 30));
        assertThat(item.checkOutPrefilled()).isFalse();
        assertThat(item.overtimeMinutes()).isEqualTo(90);
    }

    @Test
    void approve_locksTheDayFirst_thenTheRequest() {
        Attendance day = punchedDay();
        AttendanceApproval normal = AttendanceApproval.request(day.getId(), ApprovalSubject.NORMAL_DAY, null,
                day.getCheckInAt());
        UUID id = stored(normal, day);

        service().approve(id, approverAdminId, null, null, null);

        InOrder order = inOrder(approvalRepository, attendances, payroll, attendanceService);
        order.verify(approvalRepository).findAttendanceIdById(id);
        order.verify(attendances).findByIdForUpdate(day.getId());
        order.verify(approvalRepository).findByIdForUpdate(id);
        // Step 1h-3: a normal day holds the day, so payroll's answer is read under both locks (plan §18 AP-6); the day
        // is offered to payroll once the decision is saved (AP-4).
        order.verify(payroll).hasCreditOn(vacancyApplicationId, DAY);
        order.verify(approvalRepository).save(normal);
        order.verify(attendanceService).publishIfFinal(day, assignment);
        // Deciding always has the day's row to lock, so the day lock (never taken after a row lock) isn't taken.
        verify(attendances, never()).lockAssignmentDays(anyLong());
    }

    @Test
    void reject_locksTheDayFirst_thenTheRequest() {
        Attendance day = punchedDay();
        AttendanceApproval normal = AttendanceApproval.request(day.getId(), ApprovalSubject.NORMAL_DAY, null,
                day.getCheckInAt());
        UUID id = stored(normal, day);

        service().reject(id, approverAdminId, "Not on the company's list for that day.");

        InOrder order = inOrder(approvalRepository, attendances, payroll, attendanceService);
        order.verify(approvalRepository).findAttendanceIdById(id);
        order.verify(attendances).findByIdForUpdate(day.getId());
        order.verify(approvalRepository).findByIdForUpdate(id);
        // Step 1h-3, as for approve (plan §18 AP-6, AP-4).
        order.verify(payroll).hasCreditOn(vacancyApplicationId, DAY);
        order.verify(approvalRepository).save(normal);
        order.verify(attendanceService).publishIfFinal(day, assignment);
        verify(attendances, never()).lockAssignmentDays(anyLong());
    }

    @Test
    void approveOrReject_withoutASignedInAdmin_isRefused_beforeAnythingIsRead() {
        UUID id = UUID.randomUUID();

        assertThatThrownBy(() -> service().approve(id, null, null, null, null))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("signed-in admin");
        assertThatThrownBy(() -> service().reject(id, null, "Not on the company's list for that day."))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("signed-in admin");
        verifyNoInteractions(approvalRepository, attendances);
    }

    @Test
    void approveOrReject_anUnknownRequest_isNotFound() {
        UUID id = UUID.randomUUID();
        when(approvalRepository.findAttendanceIdById(id)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service().approve(id, approverAdminId, null, null, null))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("Attendance request not found");
        assertThatThrownBy(() -> service().reject(id, approverAdminId, "Not on the company's list for that day."))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("Attendance request not found");
        verify(attendances, never()).findByIdForUpdate(any());
    }

    @Test
    void approveOrReject_aRequestNoLongerPending_isRefused() {
        Attendance day = manualDay(makerAdminId);
        AttendanceApproval approved = AttendanceApproval.request(day.getId(), ApprovalSubject.WEEK_OFF_WORK,
                makerAdminId, ENTERED_AT);
        approved.approve(otherApproverId, ENTERED_AT.plus(Duration.ofHours(1)), null, null);
        UUID approvedId = stored(approved, day);
        AttendanceApproval selfApproved = AttendanceApproval.manualEntry(day.getId(), makerAdminId, day.getCheckInAt(),
                day.getCheckOutAt(), ENTERED_AT);
        selfApproved.selfApprove(ENTERED_AT);
        UUID selfApprovedId = stored(selfApproved, day);
        AttendanceApproval cancelled = AttendanceApproval.overtime(day.getId(), 30, makerAdminId, ENTERED_AT);
        cancelled.supersede(ENTERED_AT.plus(Duration.ofHours(2)));
        UUID cancelledId = stored(cancelled, day);

        assertThatThrownBy(() -> service().approve(approvedId, approverAdminId, null, null, null))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("no longer waiting")
                .hasMessageContaining("APPROVED");
        assertThatThrownBy(() -> service().reject(approvedId, approverAdminId, "Not agreed with the company."))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("APPROVED");
        assertThatThrownBy(() -> service().approve(selfApprovedId, approverAdminId, null, null, null))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("SELF_APPROVED");
        assertThatThrownBy(() -> service().approve(cancelledId, approverAdminId, null, null, null))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("CANCELLED");
        verify(approvalRepository, never()).save(any());
    }

    @ParameterizedTest
    @EnumSource(value = ApprovalSubject.class, names = "FORGOTTEN_CHECKOUT", mode = EnumSource.Mode.EXCLUDE)
    void approve_byTheAdminWhoMadeTheRequest_isRefused(ApprovalSubject subject) {
        // Maker-checker (MS §7.4): a manual entry, its overtime and week-off decisions, and units need a DIFFERENT admin.
        Attendance day = manualDay(approverAdminId);
        AttendanceApproval request = pending(subject, day, approverAdminId);
        UUID id = stored(request, day);

        assertThatThrownBy(() -> service().approve(id, approverAdminId, null, null, null))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("different admin");
        assertThat(request.isPending()).isTrue();
        verify(approvalRepository, never()).save(any());
    }

    @ParameterizedTest
    @EnumSource(value = ApprovalSubject.class, names = "FORGOTTEN_CHECKOUT", mode = EnumSource.Mode.EXCLUDE)
    void reject_byTheAdminWhoMadeTheRequest_isRefused(ApprovalSubject subject) {
        Attendance day = manualDay(approverAdminId);
        AttendanceApproval request = pending(subject, day, approverAdminId);
        UUID id = stored(request, day);

        assertThatThrownBy(() -> service().reject(id, approverAdminId, "Entered by mistake."))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("different admin");
        assertThat(request.isPending()).isTrue();
        verify(approvalRepository, never()).save(any());
        verify(attendances, never()).save(any());
    }

    @Test
    void approve_aForgottenCheckoutFlaggedByTheSameAdmin_isAllowed() {
        // Flagging a forgotten check-out is not entering attendance, so whoever flagged it may approve it.
        Attendance day = forgottenCheckoutDay();
        AttendanceApproval flag = AttendanceApproval.request(day.getId(), ApprovalSubject.FORGOTTEN_CHECKOUT,
                approverAdminId, FLAGGED_AT);
        UUID id = stored(flag, day);

        service().approve(id, approverAdminId, null, null, null);

        assertThat(flag.getStatus()).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(flag.getDecidedByAdminId()).isEqualTo(approverAdminId);
    }

    // =================================================================================================================
    // approve: overtime
    // =================================================================================================================

    @Test
    void approve_overtimeWithoutMinutes_approvesAllTheMinutesRecorded() {
        Attendance day = punchedDay();
        AttendanceApproval overtime = AttendanceApproval.overtime(day.getId(), 90, null, day.getCheckOutAt());
        UUID id = stored(overtime, day);

        AttendanceApprovalQueueItem item = service().approve(id, approverAdminId, null, null, null);

        assertThat(overtime.getStatus()).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(overtime.getApprovedMinutes()).isEqualTo(90);
        assertThat(item.approval().approvedMinutes()).isEqualTo(90);
        verify(approvalRepository).save(overtime);
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 60, 90})
    void approve_overtimeForTheMinutesRecordedOrFewer(int minutes) {
        // The approver may cut the minutes (plan §18 AJ-11: 3 hours cut to 2).
        Attendance day = punchedDay();
        AttendanceApproval overtime = AttendanceApproval.overtime(day.getId(), 90, null, day.getCheckOutAt());
        UUID id = stored(overtime, day);

        service().approve(id, approverAdminId, minutes, null, null);

        assertThat(overtime.getStatus()).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(overtime.getApprovedMinutes()).isEqualTo(minutes);
        assertThat(overtime.getRequestedMinutes()).isEqualTo(90);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -30, 91})
    void approve_overtimeOutsideOneToTheMinutesRecorded_isRefused(int minutes) {
        Attendance day = punchedDay();
        AttendanceApproval overtime = AttendanceApproval.overtime(day.getId(), 90, null, day.getCheckOutAt());
        UUID id = stored(overtime, day);

        assertThatThrownBy(() -> service().approve(id, approverAdminId, minutes, null, null))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("between 1 and the 90 minutes recorded");
        assertThat(overtime.isPending()).isTrue();
        verify(approvalRepository, never()).save(any());
    }

    @Test
    void approve_overtime_refusesTheFieldsOfOtherSubjects() {
        Attendance day = punchedDay();
        AttendanceApproval overtime = AttendanceApproval.overtime(day.getId(), 90, null, day.getCheckOutAt());
        UUID id = stored(overtime, day);

        assertThatThrownBy(() -> service().approve(id, approverAdminId, null, new BigDecimal("2"), null))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("approvedUnits");
        assertThatThrownBy(() -> service().approve(id, approverAdminId, 60, null, SHIFT_END))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("checkOutAt");
        assertThat(overtime.isPending()).isTrue();
        verify(approvalRepository, never()).save(any());
    }

    // =================================================================================================================
    // approve: units
    // =================================================================================================================

    @Test
    void approve_unitsWithoutACount_approvesAllTheUnitsRecorded() {
        Attendance day = punchedDay();
        AttendanceApproval units = AttendanceApproval.units(day.getId(), new BigDecimal("12.50"), makerAdminId,
                ENTERED_AT);
        UUID id = stored(units, day);

        AttendanceApprovalQueueItem item = service().approve(id, approverAdminId, null, null, null);

        assertThat(units.getStatus()).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(units.getApprovedUnits()).isEqualByComparingTo("12.50");
        assertThat(item.approval().approvedUnits()).isEqualByComparingTo("12.50");
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "7.25", "12.50"})
    void approve_unitsForTheCountRecordedOrFewer_noneIncluded(String approved) {
        // Plan §18 AN-4: the recorded count or a lower one.
        Attendance day = punchedDay();
        AttendanceApproval units = AttendanceApproval.units(day.getId(), new BigDecimal("12.50"), makerAdminId,
                ENTERED_AT);
        UUID id = stored(units, day);

        service().approve(id, approverAdminId, null, new BigDecimal(approved), null);

        assertThat(units.getStatus()).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(units.getApprovedUnits()).isEqualByComparingTo(approved);
    }

    @ParameterizedTest
    @ValueSource(strings = {"-0.01", "12.51"})
    void approve_unitsOutsideZeroToTheCountRecorded_isRefused(String approved) {
        Attendance day = punchedDay();
        AttendanceApproval units = AttendanceApproval.units(day.getId(), new BigDecimal("12.50"), makerAdminId,
                ENTERED_AT);
        UUID id = stored(units, day);

        assertThatThrownBy(() -> service().approve(id, approverAdminId, null, new BigDecimal(approved), null))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("between 0 and the 12.5 units recorded");
        assertThat(units.isPending()).isTrue();
        verify(approvalRepository, never()).save(any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"12.345", "12.400"})
    void approve_unitsWithMoreThan2Decimals_isRefused_aTrailingZeroCountingAsOne(String approved) {
        // The request's @Digits(integer = 8, fraction = 2), checked by the service too (plan §18 AO-20): the column
        // would round a third decimal away (12.345 would be saved as 12.35).
        Attendance day = punchedDay();
        AttendanceApproval units = AttendanceApproval.units(day.getId(), new BigDecimal("12.50"), makerAdminId,
                ENTERED_AT);
        UUID id = stored(units, day);

        assertThatThrownBy(() -> service().approve(id, approverAdminId, null, new BigDecimal(approved), null))
                .isInstanceOf(ValidationException.class)
                .hasMessage("approvedUnits can have at most 8 digits before the decimal point and 2 after it.");
        assertThat(units.isPending()).isTrue();
        verify(approvalRepository, never()).save(any());
    }

    @Test
    void approve_units_refusesTheFieldsOfOtherSubjects() {
        Attendance day = punchedDay();
        AttendanceApproval units = AttendanceApproval.units(day.getId(), new BigDecimal("12.50"), makerAdminId,
                ENTERED_AT);
        UUID id = stored(units, day);

        assertThatThrownBy(() -> service().approve(id, approverAdminId, 30, null, null))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("approvedMinutes");
        assertThatThrownBy(() -> service().approve(id, approverAdminId, null, null, SHIFT_END))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("checkOutAt");
        assertThat(units.isPending()).isTrue();
    }

    // =================================================================================================================
    // approve: forgotten check-out
    // =================================================================================================================

    @Test
    void approve_aForgottenCheckoutAsItStands_keepsTheShiftEnd() {
        Attendance day = forgottenCheckoutDay();
        AttendanceApproval flag = AttendanceApproval.request(day.getId(), ApprovalSubject.FORGOTTEN_CHECKOUT, null,
                FLAGGED_AT);
        UUID id = stored(flag, day);

        AttendanceApprovalQueueItem item = service().approve(id, approverAdminId, null, null, null);

        assertThat(flag.getStatus()).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(day.getCheckOutAt()).isEqualTo(SHIFT_END);
        assertThat(item.checkOutAt()).isEqualTo(SHIFT_END);
        assertThat(item.checkOutPrefilled()).isTrue();
        verify(adjustments, never()).save(any());
        verify(attendances, never()).save(any());
    }

    @Test
    void approve_aForgottenCheckoutAtAnEarlierTime_movesTheCheckOut_andLogsTheChange() {
        // Plan §18 AJ-13: the approver may move the pre-filled time earlier, never later.
        Attendance day = forgottenCheckoutDay();
        AttendanceApproval flag = AttendanceApproval.request(day.getId(), ApprovalSubject.FORGOTTEN_CHECKOUT, null,
                FLAGGED_AT);
        UUID id = stored(flag, day);
        Instant leftAt = ist(DAY, 17, 0);

        AttendanceApprovalQueueItem item = service().approve(id, approverAdminId, null, null, leftAt);

        assertThat(day.getCheckOutAt()).isEqualTo(leftAt);
        assertThat(day.isCheckOutPrefilled()).isTrue();
        verify(attendanceService).forgottenCheckoutLimit(DAY, assignment);
        ArgumentCaptor<AttendanceAdjustment> logged = ArgumentCaptor.forClass(AttendanceAdjustment.class);
        verify(adjustments).save(logged.capture());
        assertThat(logged.getValue().getAttendanceId()).isEqualTo(day.getId());
        assertThat(logged.getValue().getFieldName()).isEqualTo("check_out_at");
        assertThat(logged.getValue().getOldValue()).isEqualTo(SHIFT_END.toString());
        assertThat(logged.getValue().getNewValue()).isEqualTo(leftAt.toString());
        assertThat(logged.getValue().getChangedByAdminId()).isEqualTo(approverAdminId);
        verify(attendances).save(day);
        assertThat(flag.getStatus()).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(item.checkOutAt()).isEqualTo(leftAt);
        assertThat(item.checkOutPrefilled()).isTrue();
    }

    @Test
    void approve_aForgottenCheckoutMayMoveAsEarlyAsTheCheckIn() {
        Attendance day = forgottenCheckoutDay();
        AttendanceApproval flag = AttendanceApproval.request(day.getId(), ApprovalSubject.FORGOTTEN_CHECKOUT, null,
                FLAGGED_AT);
        UUID id = stored(flag, day);

        service().approve(id, approverAdminId, null, null, ist(DAY, 9, 0));

        assertThat(day.getCheckOutAt()).isEqualTo(ist(DAY, 9, 0));
        assertThat(flag.getStatus()).isEqualTo(ApprovalStatus.APPROVED);
    }

    @Test
    void approve_aForgottenCheckoutAtThePrefilledTime_changesNothingOnTheDay() {
        Attendance day = forgottenCheckoutDay();
        AttendanceApproval flag = AttendanceApproval.request(day.getId(), ApprovalSubject.FORGOTTEN_CHECKOUT, null,
                FLAGGED_AT);
        UUID id = stored(flag, day);

        service().approve(id, approverAdminId, null, null, SHIFT_END);

        assertThat(flag.getStatus()).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(day.getCheckOutAt()).isEqualTo(SHIFT_END);
        verify(adjustments, never()).save(any());
        verify(attendances, never()).save(any());
    }

    @Test
    void approve_aForgottenCheckoutBeforeTheCheckIn_isRefused() {
        Attendance day = forgottenCheckoutDay();
        AttendanceApproval flag = AttendanceApproval.request(day.getId(), ApprovalSubject.FORGOTTEN_CHECKOUT, null,
                FLAGGED_AT);
        UUID id = stored(flag, day);
        when(attendanceService.timeText(ist(DAY, 9, 0))).thenReturn("09:00 on 1 Dec 2026");
        when(attendanceService.timeText(SHIFT_END)).thenReturn("18:00 on 1 Dec 2026");

        assertThatThrownBy(() -> service().approve(id, approverAdminId, null, null, ist(DAY, 8, 59)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("between the check-in (09:00 on 1 Dec 2026) and the shift end (18:00 on 1 Dec 2026)");
        assertThat(flag.isPending()).isTrue();
        assertThat(day.getCheckOutAt()).isEqualTo(SHIFT_END);
        verify(adjustments, never()).save(any());
        verify(approvalRepository, never()).save(any());
    }

    @Test
    void approve_aForgottenCheckoutAfterTheShiftEnd_isRefused() {
        Attendance day = forgottenCheckoutDay();
        AttendanceApproval flag = AttendanceApproval.request(day.getId(), ApprovalSubject.FORGOTTEN_CHECKOUT, null,
                FLAGGED_AT);
        UUID id = stored(flag, day);

        assertThatThrownBy(() -> service().approve(id, approverAdminId, null, null, ist(DAY, 18, 1)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("between the check-in");
        assertThat(flag.isPending()).isTrue();
        assertThat(day.getCheckOutAt()).isEqualTo(SHIFT_END);
        verify(adjustments, never()).save(any());
    }

    /**
     * Plan §18 AO-Q3: removed at 14:00 while checked in since 09:00, the day was pre-filled at the removal - its limit
     * ({@link AttendanceService#forgottenCheckoutLimit}). The approver may move it earlier, never past the ending.
     */
    @Test
    void approve_aForgottenCheckoutOfAnEndedAssignment_mayMoveEarlier_butNotPastTheEnding() {
        Instant removedAt = ist(DAY, 14, 0);
        VacancyAssignmentSummary removed = new VacancyAssignmentSummary(vacancyApplicationId, vacancyId, workerId,
                companyId, false, ist(LocalDate.of(2026, 11, 2), 10, 0), VacancyType.DAILY, LocalTime.of(9, 0),
                LocalTime.of(18, 0), Set.of(DayOfWeek.SUNDAY), new BigDecimal("800.00"), true, PayoutFrequency.DAILY,
                null, null, false, false, LocalDate.of(2026, 12, 31), null, null, LocalDate.of(2026, 11, 2), removedAt,
                AssignmentEndedReason.COMPANY_REMOVAL, 60, false, null);
        when(assignmentLookup.get(vacancyApplicationId)).thenReturn(removed);
        when(attendanceService.forgottenCheckoutLimit(DAY, removed)).thenReturn(new ForgottenCheckoutLimit(removedAt, true));
        when(attendanceService.timeText(ist(DAY, 9, 0))).thenReturn("09:00 on 1 Dec 2026");
        when(attendanceService.timeText(removedAt)).thenReturn("14:00 on 1 Dec 2026");
        Attendance day = withId(new Attendance(vacancyApplicationId, DAY, ist(DAY, 9, 0), null, null, false, null, true,
                0.97));
        day.markForgottenCheckout(removedAt);
        AttendanceApproval flag = AttendanceApproval.request(day.getId(), ApprovalSubject.FORGOTTEN_CHECKOUT, null,
                removedAt);
        UUID id = stored(flag, day);

        assertThatThrownBy(() -> service().approve(id, approverAdminId, null, null, ist(DAY, 15, 0)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("A forgotten check-out must be between the check-in (09:00 on 1 Dec 2026) and the moment the "
                        + "assignment ended (14:00 on 1 Dec 2026).");
        assertThat(flag.isPending()).isTrue();
        assertThat(day.getCheckOutAt()).isEqualTo(removedAt);
        verify(adjustments, never()).save(any());

        service().approve(id, approverAdminId, null, null, ist(DAY, 13, 0));

        assertThat(day.getCheckOutAt()).isEqualTo(ist(DAY, 13, 0));
        assertThat(flag.getStatus()).isEqualTo(ApprovalStatus.APPROVED);
    }

    @Test
    void approve_aForgottenCheckout_refusesMinutesAndUnits() {
        Attendance day = forgottenCheckoutDay();
        AttendanceApproval flag = AttendanceApproval.request(day.getId(), ApprovalSubject.FORGOTTEN_CHECKOUT, null,
                FLAGGED_AT);
        UUID id = stored(flag, day);

        assertThatThrownBy(() -> service().approve(id, approverAdminId, 30, null, null))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("approvedMinutes");
        assertThatThrownBy(() -> service().approve(id, approverAdminId, null, BigDecimal.ONE, null))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("approvedUnits");
        assertThat(flag.isPending()).isTrue();
    }

    // =================================================================================================================
    // approve: the day and week-off requests
    // =================================================================================================================

    @ParameterizedTest
    @EnumSource(value = ApprovalSubject.class, names = {"MANUAL_ENTRY", "LATE_ARRIVAL", "NORMAL_DAY", "WEEK_OFF_WORK"})
    void approve_aDayOrWeekOffRequest_asItStands(ApprovalSubject subject) {
        Attendance day = manualDay(makerAdminId);
        AttendanceApproval request = pending(subject, day, makerAdminId);
        UUID id = stored(request, day);

        service().approve(id, approverAdminId, null, null, null);

        assertThat(request.getStatus()).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(request.getDecidedByAdminId()).isEqualTo(approverAdminId);
        assertThat(request.getApprovedMinutes()).isNull();
        assertThat(request.getApprovedUnits()).isNull();
        verify(approvalRepository).save(request);
        verify(attendances, never()).save(any());
    }

    @ParameterizedTest
    @EnumSource(value = ApprovalSubject.class, names = {"MANUAL_ENTRY", "LATE_ARRIVAL", "NORMAL_DAY", "WEEK_OFF_WORK"})
    void approve_aDayOrWeekOffRequest_takesNoChanges(ApprovalSubject subject) {
        Attendance day = manualDay(makerAdminId);
        AttendanceApproval request = pending(subject, day, makerAdminId);
        UUID id = stored(request, day);

        assertThatThrownBy(() -> service().approve(id, approverAdminId, 30, null, null))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("approved as it is");
        assertThatThrownBy(() -> service().approve(id, approverAdminId, null, BigDecimal.ONE, null))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("approved as it is");
        assertThatThrownBy(() -> service().approve(id, approverAdminId, null, null, ist(DAY, 17, 0)))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("approved as it is");
        assertThat(request.isPending()).isTrue();
        verify(approvalRepository, never()).save(any());
    }

    // =================================================================================================================
    // reject
    // =================================================================================================================

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "\t\n"})
    void reject_withoutAReason_isRefused_beforeAnythingIsRead(String reason) {
        assertThatThrownBy(() -> service().reject(UUID.randomUUID(), approverAdminId, reason))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("reason is required");
        verifyNoInteractions(approvalRepository, attendances);
    }

    @Test
    void reject_aReasonOver500CharactersOnceTrimmed_isRefused() {
        // 501 characters once the line break at the end is removed (plan §18 AO-20: counted after trimming).
        assertThatThrownBy(() -> service().reject(UUID.randomUUID(), approverAdminId, "x".repeat(501) + "\n"))
                .isInstanceOf(ValidationException.class)
                .hasMessage("The reason can be at most 500 characters.");
        verifyNoInteractions(approvalRepository, attendances);
    }

    @Test
    void reject_keepsTheReasonWithoutTheSurroundingSpaces_upTo500Characters() {
        Attendance day = punchedDay();
        AttendanceApproval late = AttendanceApproval.request(day.getId(), ApprovalSubject.LATE_ARRIVAL, null,
                day.getCheckInAt());
        UUID id = stored(late, day);
        String reason = "x".repeat(500);

        AttendanceApprovalQueueItem item = service().reject(id, approverAdminId, "  " + reason + "  ");

        assertThat(late.getStatus()).isEqualTo(ApprovalStatus.REJECTED);
        assertThat(late.getRejectReason()).isEqualTo(reason);
        assertThat(late.getDecidedByAdminId()).isEqualTo(approverAdminId);
        assertThat(late.getDecidedAt()).isEqualTo(NOW);
        assertThat(item.approval().rejectReason()).isEqualTo(reason);
        verify(approvalRepository).save(late);
    }

    @Test
    void reject_a500CharacterReasonEndingInALineBreak_isAccepted_andKeptWithoutIt() {
        // Plan §18 AO-20: the 500 characters are counted after trimming, so the line break a text box often adds at
        // the end doesn't count.
        Attendance day = punchedDay();
        AttendanceApproval late = AttendanceApproval.request(day.getId(), ApprovalSubject.LATE_ARRIVAL, null,
                day.getCheckInAt());
        UUID id = stored(late, day);
        String reason = "x".repeat(500);

        service().reject(id, approverAdminId, reason + "\n");

        assertThat(late.getStatus()).isEqualTo(ApprovalStatus.REJECTED);
        assertThat(late.getRejectReason()).hasSize(500).isEqualTo(reason);
        verify(approvalRepository).save(late);
    }

    @Test
    void reject_aForgottenCheckout_isRefused_approveItInstead() {
        Attendance day = forgottenCheckoutDay();
        AttendanceApproval flag = AttendanceApproval.request(day.getId(), ApprovalSubject.FORGOTTEN_CHECKOUT, null,
                FLAGGED_AT);
        UUID id = stored(flag, day);

        assertThatThrownBy(() -> service().reject(id, approverAdminId, "The worker left early."))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("can't be rejected");
        assertThat(flag.isPending()).isTrue();
        verify(approvalRepository, never()).save(any());
        verify(attendances, never()).save(any());
    }

    @Test
    void reject_aManualEntry_makesTheDayAnUnexcusedAbsence_retiresItsOtherDecisions_andChecksTheAutoExitRun() {
        Attendance day = manualDay(makerAdminId);
        AttendanceApproval entry = AttendanceApproval.manualEntry(day.getId(), makerAdminId, day.getCheckInAt(),
                day.getCheckOutAt(), ENTERED_AT);
        AttendanceApproval overtime = AttendanceApproval.overtime(day.getId(), 30, makerAdminId, ENTERED_AT);
        overtime.approve(otherApproverId, ENTERED_AT.plus(Duration.ofHours(1)), 30, null);
        AttendanceApproval weekOff = AttendanceApproval.request(day.getId(), ApprovalSubject.WEEK_OFF_WORK,
                makerAdminId, ENTERED_AT);
        UUID id = stored(entry, day);
        when(approvalRepository.findByAttendanceIdAndSupersededAtIsNull(day.getId()))
                .thenReturn(List.of(entry, overtime, weekOff));
        when(attendanceService.absenceStatus(vacancyApplicationId, DAY)).thenReturn(AttendanceStatus.ABSENT_UNEXCUSED);

        AttendanceApprovalQueueItem item = service().reject(id, approverAdminId,
                "  The worker was not on site that day.  ");

        // The decision: rejected with its reason; the entered times stay on it (plan §18 AN-2).
        assertThat(entry.getStatus()).isEqualTo(ApprovalStatus.REJECTED);
        assertThat(entry.getRejectReason()).isEqualTo("The worker was not on site that day.");
        assertThat(entry.getDecidedByAdminId()).isEqualTo(approverAdminId);
        assertThat(entry.getDecidedAt()).isEqualTo(NOW);
        assertThat(entry.isCurrent()).isTrue();
        assertThat(entry.getEnteredCheckInAt()).isEqualTo(ist(DAY, 9, 0));
        assertThat(entry.getEnteredCheckOutAt()).isEqualTo(ist(DAY, 18, 30));
        verify(approvalRepository).save(entry);
        // The day: an absence, without its times or overtime; still a MANUAL row (where it came from).
        verify(attendanceService).absenceStatus(vacancyApplicationId, DAY);
        assertThat(day.getStatus()).isEqualTo(AttendanceStatus.ABSENT_UNEXCUSED);
        assertThat(day.getCheckInAt()).isNull();
        assertThat(day.getCheckOutAt()).isNull();
        assertThat(day.getOvertimeMinutes()).isNull();
        assertThat(day.getEntryMethod()).isEqualTo(EntryMethod.MANUAL);
        // Its other decisions are retired: nothing is left to decide on an absence. The pending one is cancelled; the
        // overtime approved earlier keeps its decision as history.
        assertThat(weekOff.getStatus()).isEqualTo(ApprovalStatus.CANCELLED);
        assertThat(weekOff.getSupersededAt()).isEqualTo(NOW);
        assertThat(overtime.getStatus()).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(overtime.getSupersededAt()).isEqualTo(NOW);
        verify(approvalRepository).flush();
        // An unexcused absence counts toward the auto-exit run, checked once the day is saved as one.
        InOrder order = inOrder(attendances, attendanceService);
        order.verify(attendances).save(day);
        order.verify(attendanceService).endIfAbsenceStreak(assignment, DAY);
        // Then the day, as the rejection leaves it, is offered to payroll (step 1h-3, plan §18 AP-4).
        order.verify(attendanceService).publishIfFinal(day, assignment);
        // The answer shows the day as it is now.
        assertThat(item.attendanceStatus()).isEqualTo(AttendanceStatus.ABSENT_UNEXCUSED);
        assertThat(item.checkInAt()).isNull();
        assertThat(item.checkOutAt()).isNull();
        assertThat(item.approval().status()).isEqualTo(ApprovalStatus.REJECTED);
        assertThat(item.approval().rejectReason()).isEqualTo("The worker was not on site that day.");
        assertThat(item.approval().requestedBy()).isEqualTo(new ActorRef(makerAdminId, "Maker Admin", ActorType.ADMIN));
    }

    @Test
    void reject_aManualEntryOnALeaveDay_makesItAnExcusedAbsence_thatNeverCountsTowardAutoExit() {
        Attendance day = manualDay(makerAdminId);
        AttendanceApproval entry = AttendanceApproval.manualEntry(day.getId(), makerAdminId, day.getCheckInAt(),
                day.getCheckOutAt(), ENTERED_AT);
        UUID id = stored(entry, day);
        when(approvalRepository.findByAttendanceIdAndSupersededAtIsNull(day.getId())).thenReturn(List.of(entry));
        when(attendanceService.absenceStatus(vacancyApplicationId, DAY)).thenReturn(AttendanceStatus.ABSENT_EXCUSED);

        service().reject(id, approverAdminId, "The worker was on leave that day.");

        assertThat(entry.getStatus()).isEqualTo(ApprovalStatus.REJECTED);
        assertThat(day.getStatus()).isEqualTo(AttendanceStatus.ABSENT_EXCUSED);
        assertThat(day.getCheckInAt()).isNull();
        verify(attendances).save(day);
        verify(attendanceService, never()).endIfAbsenceStreak(any(), any());
    }

    /** The company festival calendar's lookup: no festival unless a test gives one (step 2f). */
    private final FestivalLookup festivalLookup = mock(FestivalLookup.class);

    /** Step 2f, plan §18 AY-5/AY-7: a festival is a day off like a week-off, so a rejected entry on one is no absence. */
    @Test
    void reject_aManualEntryOnAFestival_makesItAnUnworkedDayOff_notAnAbsence() {
        LocalDate tuesday = SUNDAY.plusDays(2);
        when(festivalLookup.festivals(any(), any(), any(), any(), any())).thenReturn(Map.of(tuesday,
                new FestivalLookup.FestivalDay(UUID.randomUUID(), companyId, tuesday, "Diwali", new BigDecimal("2"))));
        Attendance day = withId(new Attendance(vacancyApplicationId, tuesday, ist(tuesday, 9, 0),
                ist(tuesday, 18, 0), null, makerAdminId, false));
        AttendanceApproval entry = pending(ApprovalSubject.MANUAL_ENTRY, day, makerAdminId);
        UUID id = stored(entry, day);
        when(approvalRepository.findByAttendanceIdAndSupersededAtIsNull(day.getId())).thenReturn(List.of(entry));

        service().reject(id, approverAdminId, "The worker was not on site that day.");

        assertThat(day.getStatus()).isEqualTo(AttendanceStatus.WEEK_OFF);
        verify(attendanceService, never()).absenceStatus(any(), any());
        verify(attendanceService, never()).endIfAbsenceStreak(any(), any());
    }

    @Test
    void reject_aManualEntryOnAWeekOffDate_makesItAnUnworkedWeekOff_notAnAbsence() {
        // Plan §18 AP-3: Sunday is the vacancy's week-off, so the worker owed no work that day. A rejected entry leaves
        // an unworked week-off - no absence (leave isn't asked, nothing counts toward the auto-exit run), and a Salary
        // assignment is paid the day off.
        Attendance day = withId(new Attendance(vacancyApplicationId, SUNDAY, ist(SUNDAY, 9, 0), ist(SUNDAY, 18, 30), 30,
                makerAdminId, false));
        AttendanceApproval entry = pending(ApprovalSubject.MANUAL_ENTRY, day, makerAdminId);
        AttendanceApproval overtime = pending(ApprovalSubject.OVERTIME, day, makerAdminId);
        AttendanceApproval weekOffWork = pending(ApprovalSubject.WEEK_OFF_WORK, day, makerAdminId);
        UUID id = stored(entry, day);
        when(approvalRepository.findByAttendanceIdAndSupersededAtIsNull(day.getId()))
                .thenReturn(List.of(entry, overtime, weekOffWork));

        AttendanceApprovalQueueItem item = service().reject(id, approverAdminId,
                "The worker was not on site that day.");

        assertThat(entry.getStatus()).isEqualTo(ApprovalStatus.REJECTED);
        assertThat(entry.getRejectReason()).isEqualTo("The worker was not on site that day.");
        // The day: an unworked week-off, without its times or overtime; still a MANUAL row (where it came from).
        assertThat(day.getStatus()).isEqualTo(AttendanceStatus.WEEK_OFF);
        assertThat(day.getCheckInAt()).isNull();
        assertThat(day.getCheckOutAt()).isNull();
        assertThat(day.getOvertimeMinutes()).isNull();
        assertThat(day.getEntryMethod()).isEqualTo(EntryMethod.MANUAL);
        verify(attendanceService, never()).absenceStatus(any(), any());
        verify(attendanceService, never()).endIfAbsenceStreak(any(), any());
        // Its other decisions are retired as for any rejected entry (plan §18 AO-7).
        assertThat(overtime.getStatus()).isEqualTo(ApprovalStatus.CANCELLED);
        assertThat(weekOffWork.getStatus()).isEqualTo(ApprovalStatus.CANCELLED);
        assertThat(List.of(overtime, weekOffWork)).allSatisfy(d -> assertThat(d.getSupersededAt()).isEqualTo(NOW));
        verify(approvalRepository).flush();
        // Saved, then offered to payroll as it now is (plan §18 AP-4).
        InOrder order = inOrder(attendances, attendanceService);
        order.verify(attendances).save(day);
        order.verify(attendanceService).publishIfFinal(day, assignment);
        assertThat(item.attendanceStatus()).isEqualTo(AttendanceStatus.WEEK_OFF);
        assertThat(item.checkInAt()).isNull();
    }

    @Test
    void reject_aManualEntryOnADayWithAFaceVerifiedCheckOut_isRefused_andChangesNothing() {
        // Plan §18 AO-17: entered by hand at 10:00 without a check-out, then the worker checked out by face. That
        // punch proves the worker was there, so the entry can't make the day an absence (it would drop the punch); a
        // new entry without a check-out corrects the check-in instead.
        Attendance day = manualDayCheckedOutByFace();
        AttendanceApproval entry = AttendanceApproval.manualEntry(day.getId(), makerAdminId, ist(DAY, 9, 0), null,
                ist(DAY, 10, 0));
        AttendanceApproval overtime = AttendanceApproval.overtime(day.getId(), 30, null, day.getCheckOutAt());
        UUID id = stored(entry, day);
        when(approvalRepository.findByAttendanceIdAndSupersededAtIsNull(day.getId()))
                .thenReturn(List.of(entry, overtime));
        when(attendanceService.timeText(ist(DAY, 18, 30))).thenReturn("18:30 on 1 Dec 2026");

        assertThatThrownBy(() -> service().reject(id, approverAdminId, "The worker was not on site that day."))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("This day has a face-verified check-out (18:30 on 1 Dec 2026), so the worker was there and "
                        + "the manual entry can't be rejected. To correct its check-in, enter the day again without a "
                        + "check-out (the face check-out stays), then decide that entry.");

        // The entry still waits for a decision.
        assertThat(entry.getStatus()).isEqualTo(ApprovalStatus.PENDING);
        assertThat(entry.getRejectReason()).isNull();
        assertThat(entry.getDecidedByAdminId()).isNull();
        // The day is still the worked day, punch included.
        assertThat(day.getStatus()).isEqualTo(AttendanceStatus.PRESENT);
        assertThat(day.getCheckInAt()).isEqualTo(ist(DAY, 9, 0));
        assertThat(day.getCheckOutAt()).isEqualTo(ist(DAY, 18, 30));
        assertThat(day.getCheckOutFaceVerified()).isTrue();
        assertThat(day.getOvertimeMinutes()).isEqualTo(30);
        // Nothing was saved, and the day's other decisions were not retired.
        assertThat(overtime.isPending()).isTrue();
        assertThat(overtime.isCurrent()).isTrue();
        verify(approvalRepository, never()).save(any());
        verify(approvalRepository, never()).flush();
        verify(attendances, never()).save(any());
        verify(attendanceService, never()).absenceStatus(any(), any());
        verify(attendanceService, never()).endIfAbsenceStreak(any(), any());
    }

    @Test
    void reject_aManualEntryOnAFlaggedDay_clearsTheTimes_butKeepsTheForgottenCheckoutMark() {
        // Plan §18 AO-5, AO-7: entered without a check-out, then flagged as a forgotten check-out when the worker
        // never checked out. The rejected day keeps the mark, so a corrected entry must give a check-out no later than
        // the shift end.
        Attendance day = withId(new Attendance(vacancyApplicationId, DAY, ist(DAY, 9, 0), null, null, makerAdminId,
                false));
        day.markForgottenCheckout(SHIFT_END);
        AttendanceApproval entry = AttendanceApproval.manualEntry(day.getId(), makerAdminId, ist(DAY, 9, 0), null,
                ist(DAY, 10, 0));
        AttendanceApproval flag = AttendanceApproval.request(day.getId(), ApprovalSubject.FORGOTTEN_CHECKOUT, null,
                FLAGGED_AT);
        UUID id = stored(entry, day);
        when(approvalRepository.findByAttendanceIdAndSupersededAtIsNull(day.getId())).thenReturn(List.of(entry, flag));
        when(attendanceService.absenceStatus(vacancyApplicationId, DAY)).thenReturn(AttendanceStatus.ABSENT_UNEXCUSED);

        AttendanceApprovalQueueItem item = service().reject(id, approverAdminId,
                "The worker was not on site that day.");

        assertThat(entry.getStatus()).isEqualTo(ApprovalStatus.REJECTED);
        assertThat(day.getStatus()).isEqualTo(AttendanceStatus.ABSENT_UNEXCUSED);
        assertThat(day.getCheckInAt()).isNull();
        assertThat(day.getCheckOutAt()).isNull();
        assertThat(day.isCheckOutPrefilled()).isTrue();
        verify(attendances).save(day);
        // The pending flag is retired with the day's other open requests: nothing is left to decide on an absence.
        assertThat(flag.getStatus()).isEqualTo(ApprovalStatus.CANCELLED);
        assertThat(flag.getSupersededAt()).isEqualTo(NOW);
        assertThat(item.checkOutPrefilled()).isTrue();
        assertThat(item.checkInAt()).isNull();
        assertThat(item.checkOutAt()).isNull();
    }

    @ParameterizedTest
    @EnumSource(value = ApprovalSubject.class, names = {"LATE_ARRIVAL", "NORMAL_DAY"})
    void reject_aLateArrivalOrNormalDay_flagsItButLeavesTheDayPaid(ApprovalSubject subject) {
        // Plan §18 AJ-14, AN-3: the face-verified day is still paid for the time worked; the reason is a flag.
        Attendance day = punchedDay();
        AttendanceApproval request = AttendanceApproval.request(day.getId(), subject, null, day.getCheckInAt());
        UUID id = stored(request, day);

        AttendanceApprovalQueueItem item = service().reject(id, approverAdminId, "Came late without telling anyone.");

        assertThat(request.getStatus()).isEqualTo(ApprovalStatus.REJECTED);
        assertThat(request.getRejectReason()).isEqualTo("Came late without telling anyone.");
        assertThat(day.getStatus()).isEqualTo(AttendanceStatus.PRESENT);
        assertThat(day.getCheckInAt()).isEqualTo(ist(DAY, 9, 20));
        assertThat(day.getCheckOutAt()).isEqualTo(ist(DAY, 19, 30));
        assertThat(day.getOvertimeMinutes()).isEqualTo(90);
        verify(attendances, never()).save(any());
        verify(attendanceService, never()).absenceStatus(any(), any());
        verify(attendanceService, never()).endIfAbsenceStreak(any(), any());
        verify(approvalRepository, never()).findByAttendanceIdAndSupersededAtIsNull(any());
        assertThat(item.attendanceStatus()).isEqualTo(AttendanceStatus.PRESENT);
    }

    @ParameterizedTest
    @EnumSource(value = ApprovalSubject.class, names = {"OVERTIME", "WEEK_OFF_WORK", "UNITS"})
    void reject_overtimeWeekOffWorkOrUnits_leavesTheRecordedDayAsItIs(ApprovalSubject subject) {
        // What isn't paid (the overtime, the week-off extra, the units) is read from the decision (AJ-14, AN-4).
        Attendance day = manualDay(makerAdminId);
        AttendanceApproval request = pending(subject, day, makerAdminId);
        UUID id = stored(request, day);

        service().reject(id, approverAdminId, "Not agreed with the company.");

        assertThat(request.getStatus()).isEqualTo(ApprovalStatus.REJECTED);
        assertThat(request.getApprovedMinutes()).isNull();
        assertThat(request.getApprovedUnits()).isNull();
        assertThat(day.getStatus()).isEqualTo(AttendanceStatus.PRESENT);
        assertThat(day.getCheckInAt()).isEqualTo(ist(DAY, 9, 0));
        assertThat(day.getOvertimeMinutes()).isEqualTo(30);
        verify(attendances, never()).save(any());
        verify(attendanceService, never()).absenceStatus(any(), any());
    }

    @Test
    void reject_units_paysNoUnits() {
        // Plan §18 AN-4: rejected units are not paid; the day is credited with 0 units.
        Attendance day = punchedDay();
        day.recordUnitsCompleted(new BigDecimal("12.50"), makerAdminId);
        AttendanceApproval units = AttendanceApproval.units(day.getId(), new BigDecimal("12.50"), makerAdminId,
                ENTERED_AT);
        UUID id = stored(units, day);

        service().reject(id, approverAdminId, "The count doesn't match the company's sheet.");

        assertThat(AttendanceApprovals.unitsDecided(List.of(units))).isTrue();
        assertThat(AttendanceApprovals.paidUnits(List.of(units))).isEqualByComparingTo("0");
        assertThat(day.getUnitsCompleted()).isEqualByComparingTo("12.50");
    }

    // =================================================================================================================
    // bulkApprove
    // =================================================================================================================

    @Test
    void bulkApprove_approvesEachRequestInItsOwnNewTransaction_andReportsTheOnesThatFail() {
        transactionsAvailable();
        Attendance lateDay = punchedDay();
        AttendanceApproval late = AttendanceApproval.request(lateDay.getId(), ApprovalSubject.LATE_ARRIVAL, null,
                lateDay.getCheckInAt());
        UUID lateId = stored(late, lateDay);
        Attendance overtimeDay = punchedDay(DAY.minusDays(1));
        AttendanceApproval overtime = AttendanceApproval.overtime(overtimeDay.getId(), 90, null,
                overtimeDay.getCheckOutAt());
        UUID overtimeId = stored(overtime, overtimeDay);
        Attendance ownDay = manualDay(approverAdminId);
        AttendanceApproval ownEntry = AttendanceApproval.manualEntry(ownDay.getId(), approverAdminId,
                ownDay.getCheckInAt(), ownDay.getCheckOutAt(), ENTERED_AT);
        UUID ownEntryId = stored(ownEntry, ownDay);
        UUID unknownId = UUID.randomUUID();
        when(approvalRepository.findAttendanceIdById(unknownId)).thenReturn(Optional.empty());

        BulkActionResult result = service().bulkApprove(List.of(lateId, ownEntryId, unknownId, overtimeId, lateId),
                approverAdminId);

        assertThat(result.successCount()).isEqualTo(2);
        assertThat(result.failures()).containsExactly(
                new BulkActionFailure(ownEntryId, "You made this request, so a different admin must decide it."),
                new BulkActionFailure(unknownId, "Attendance request not found"));
        assertThat(late.getStatus()).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(overtime.getStatus()).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(overtime.getApprovedMinutes()).isEqualTo(90);
        assertThat(ownEntry.isPending()).isTrue();
        // One new transaction per request (the repeated id is approved once); the failed ones roll back.
        ArgumentCaptor<TransactionDefinition> transactions = ArgumentCaptor.forClass(TransactionDefinition.class);
        verify(transactionManager, times(4)).getTransaction(transactions.capture());
        assertThat(transactions.getAllValues()).allSatisfy(definition -> assertThat(definition.getPropagationBehavior())
                .isEqualTo(TransactionDefinition.PROPAGATION_REQUIRES_NEW));
        verify(transactionManager, times(2)).commit(transactionStatus);
        verify(transactionManager, times(2)).rollback(transactionStatus);
    }

    @Test
    void bulkApprove_takesEachRequestAsItStands() {
        transactionsAvailable();
        Attendance flaggedDay = forgottenCheckoutDay();
        AttendanceApproval flag = AttendanceApproval.request(flaggedDay.getId(), ApprovalSubject.FORGOTTEN_CHECKOUT,
                null, FLAGGED_AT);
        UUID flagId = stored(flag, flaggedDay);
        Attendance unitsDay = punchedDay(DAY.minusDays(1));
        AttendanceApproval units = AttendanceApproval.units(unitsDay.getId(), new BigDecimal("12.50"), makerAdminId,
                ENTERED_AT);
        UUID unitsId = stored(units, unitsDay);

        BulkActionResult result = service().bulkApprove(List.of(flagId, unitsId), approverAdminId);

        assertThat(result.successCount()).isEqualTo(2);
        assertThat(result.failures()).isEmpty();
        // A forgotten check-out at the shift end already filled in; units in full.
        assertThat(flag.getStatus()).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(flaggedDay.getCheckOutAt()).isEqualTo(SHIFT_END);
        verify(adjustments, never()).save(any());
        assertThat(units.getStatus()).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(units.getApprovedUnits()).isEqualByComparingTo("12.50");
    }

    @Test
    void bulkApprove_anUnexpectedError_isReportedWithoutItsDetails() {
        transactionsAvailable();
        UUID brokenId = UUID.randomUUID();
        when(approvalRepository.findAttendanceIdById(brokenId)).thenThrow(new IllegalStateException("connection reset"));
        Attendance day = punchedDay();
        AttendanceApproval normal = AttendanceApproval.request(day.getId(), ApprovalSubject.NORMAL_DAY, null,
                day.getCheckInAt());
        UUID normalId = stored(normal, day);

        BulkActionResult result = service().bulkApprove(List.of(brokenId, normalId), approverAdminId);

        assertThat(result.successCount()).isEqualTo(1);
        assertThat(result.failures())
                .containsExactly(new BulkActionFailure(brokenId, "Unexpected error; see the server logs."));
        assertThat(normal.getStatus()).isEqualTo(ApprovalStatus.APPROVED);
    }

    @Test
    void bulkApprove_needsOneTo200Requests() {
        List<UUID> tooMany = Stream.generate(UUID::randomUUID).limit(201).toList();

        assertThatThrownBy(() -> service().bulkApprove(null, approverAdminId))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("approvalIds is required");
        assertThatThrownBy(() -> service().bulkApprove(List.of(), approverAdminId))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("approvalIds is required");
        assertThatThrownBy(() -> service().bulkApprove(tooMany, approverAdminId))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("At most 200");
        verify(transactionManager, never()).getTransaction(any());
    }

    @Test
    void bulkApprove_takesUpTo200Requests() {
        transactionsAvailable();
        List<UUID> ids = Stream.generate(UUID::randomUUID).limit(AttendanceApprovalService.MAX_BULK).toList();

        // None of them exists, but each one is still tried in its own transaction.
        BulkActionResult result = service().bulkApprove(ids, approverAdminId);

        assertThat(result.successCount()).isZero();
        assertThat(result.failures()).hasSize(200)
                .allSatisfy(failure -> assertThat(failure.reason()).isEqualTo("Attendance request not found"));
        verify(transactionManager, times(200)).getTransaction(any());
    }

    // =================================================================================================================
    // step 1h-4: billing-day approvals by the system (plan §18 AL-7, AJ-15)
    // =================================================================================================================

    @Test
    void systemApprovePending_approvesEachPendingRequestAsRecorded_inItsOwnTransaction_andOffersTheDayToPayroll() {
        transactionsAvailable();
        // Pre-filled at 14:00, before the shift end, as an assignment that ended at 14:00 leaves its open day (AO-Q3):
        // the system keeps that time; a reset to the shift end would show.
        Attendance flaggedDay = withId(new Attendance(vacancyApplicationId, DAY, ist(DAY, 9, 0), null, null, false, null,
                true, 0.97));
        flaggedDay.markForgottenCheckout(ist(DAY, 14, 0));
        AttendanceApproval flag = AttendanceApproval.request(flaggedDay.getId(), ApprovalSubject.FORGOTTEN_CHECKOUT,
                null, FLAGGED_AT);
        UUID flagId = stored(flag, flaggedDay);
        Attendance overtimeDay = punchedDay(DAY.minusDays(1));
        AttendanceApproval overtime = AttendanceApproval.overtime(overtimeDay.getId(), 90, null,
                overtimeDay.getCheckOutAt());
        UUID overtimeId = stored(overtime, overtimeDay);
        Attendance unitsDay = punchedDay(DAY.minusDays(2));
        AttendanceApproval units = AttendanceApproval.units(unitsDay.getId(), new BigDecimal("12.50"), makerAdminId,
                ENTERED_AT);
        UUID unitsId = stored(units, unitsDay);
        // The maker's own entry: maker-checker is about people, so it doesn't stop the system (MS §7.4).
        Attendance manual = manualDay(makerAdminId);
        AttendanceApproval entry = AttendanceApproval.manualEntry(manual.getId(), makerAdminId, manual.getCheckInAt(),
                manual.getCheckOutAt(), ENTERED_AT);
        UUID entryId = stored(entry, manual);
        LocalDate before = LocalDate.of(2027, 1, 1);
        when(approvalRepository.findPendingIdsOnDaysBefore(before))
                .thenReturn(List.of(flagId, overtimeId, unitsId, entryId));

        AttendanceApprovalService.SystemApprovals result = service().systemApprovePending(before);

        assertThat(result).isEqualTo(new AttendanceApprovalService.SystemApprovals(4, 4, 0, 0));
        assertThat(List.of(flag, overtime, units, entry)).allSatisfy(decision -> {
            assertThat(decision.getStatus()).isEqualTo(ApprovalStatus.SYSTEM_APPROVED);
            assertThat(decision.getDecidedByAdminId()).isNull();
            assertThat(decision.getDecidedAt()).isEqualTo(NOW);
        });
        // The forgotten check-out as pre-filled (never reset, AO-Q3), overtime and units in full.
        assertThat(flaggedDay.getCheckOutAt()).isEqualTo(ist(DAY, 14, 0));
        verify(adjustments, never()).save(any());
        assertThat(overtime.getApprovedMinutes()).isEqualTo(90);
        assertThat(units.getApprovedUnits()).isEqualByComparingTo("12.50");
        verify(approvalRepository).save(flag);
        verify(attendanceService).publishIfFinal(flaggedDay, assignment); // plan §18 AP-4
        verify(attendanceService).publishIfFinal(manual, assignment);
        ArgumentCaptor<TransactionDefinition> transactions = ArgumentCaptor.forClass(TransactionDefinition.class);
        verify(transactionManager, times(4)).getTransaction(transactions.capture());
        assertThat(transactions.getAllValues()).allSatisfy(definition -> assertThat(definition.getPropagationBehavior())
                .isEqualTo(TransactionDefinition.PROPAGATION_REQUIRES_NEW));
        verify(transactionManager, times(4)).commit(transactionStatus);
    }

    @Test
    void systemApprovePending_skipsWhatCanNoLongerBeApproved_countsAnUnexpectedFailure_andTheOthersGoThrough() {
        transactionsAvailable();
        // Decided by an admin after the list was read.
        Attendance decidedDay = punchedDay(DAY.minusDays(1));
        AttendanceApproval decided = AttendanceApproval.request(decidedDay.getId(), ApprovalSubject.NORMAL_DAY, null,
                decidedDay.getCheckInAt());
        decided.approve(approverAdminId, ENTERED_AT, null, null);
        UUID decidedId = stored(decided, decidedDay);
        // A day payroll has credited: only its overtime (or week-off work) can still be decided (AP-6).
        Attendance creditedDay = punchedDay();
        credited(DAY);
        AttendanceApproval late = AttendanceApproval.request(creditedDay.getId(), ApprovalSubject.LATE_ARRIVAL, null,
                creditedDay.getCheckInAt());
        UUID lateId = stored(late, creditedDay);
        AttendanceApproval overtime = AttendanceApproval.overtime(creditedDay.getId(), 90, null,
                creditedDay.getCheckOutAt());
        UUID overtimeId = stored(overtime, creditedDay);
        UUID brokenId = UUID.randomUUID();
        when(approvalRepository.findAttendanceIdById(brokenId)).thenThrow(new IllegalStateException("connection reset"));
        LocalDate before = LocalDate.of(2027, 1, 1);
        when(approvalRepository.findPendingIdsOnDaysBefore(before))
                .thenReturn(List.of(decidedId, lateId, brokenId, overtimeId));

        AttendanceApprovalService.SystemApprovals result = service().systemApprovePending(before);

        assertThat(result).isEqualTo(new AttendanceApprovalService.SystemApprovals(4, 1, 2, 1));
        assertThat(decided.getStatus()).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(decided.getDecidedByAdminId()).isEqualTo(approverAdminId);
        assertThat(late.isPending()).isTrue();
        assertThat(overtime.getStatus()).isEqualTo(ApprovalStatus.SYSTEM_APPROVED);
        assertThat(overtime.getApprovedMinutes()).isEqualTo(90);
        verify(transactionManager, times(3)).rollback(transactionStatus);
        verify(transactionManager, times(1)).commit(transactionStatus);
    }

    @Test
    void systemApprovePending_withNothingPending_doesNothing() {
        LocalDate before = LocalDate.of(2027, 1, 1);
        when(approvalRepository.findPendingIdsOnDaysBefore(before)).thenReturn(List.of());

        assertThat(service().systemApprovePending(before))
                .isEqualTo(new AttendanceApprovalService.SystemApprovals(0, 0, 0, 0));
        verify(transactionManager, never()).getTransaction(any());
    }

    // =================================================================================================================
    // step 1h-3: the credited-day lock (plan §18 AP-6) and offering the day to payroll (AP-4)
    // =================================================================================================================

    @Test
    void approve_overtimeOnACreditedDay_forFewerMinutes_isAllowed_withoutAskingPayroll() {
        // The shift was credited once its check-out was final; its overtime is a separate credit of its own, so it can
        // still be approved - for fewer minutes too (plan §18 AO-6) - and payroll isn't even asked.
        Attendance day = punchedDay();
        AttendanceApproval overtime = AttendanceApproval.overtime(day.getId(), 90, null, day.getCheckOutAt());
        UUID id = stored(overtime, day);
        credited(DAY);

        service().approve(id, approverAdminId, 60, null, null);

        assertThat(overtime.getStatus()).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(overtime.getApprovedMinutes()).isEqualTo(60);
        verify(payroll, never()).hasCreditOn(any(), any());
        verify(attendanceService).publishIfFinal(day, assignment);
    }

    @Test
    void reject_weekOffWorkOnACreditedDay_isAllowed_withoutAskingPayroll() {
        // Sunday 29 Nov, the week-off, was worked and its shift credited. Rejecting the week-off work pays the hours
        // without the week-off extra - a separate credit of its own - and changes no attendance fact.
        Attendance day = punchedDay(SUNDAY);
        AttendanceApproval weekOffWork = AttendanceApproval.request(day.getId(), ApprovalSubject.WEEK_OFF_WORK, null,
                day.getCheckInAt());
        UUID id = stored(weekOffWork, day);
        credited(SUNDAY);

        service().reject(id, approverAdminId, "The company didn't ask for Sunday work.");

        assertThat(weekOffWork.getStatus()).isEqualTo(ApprovalStatus.REJECTED);
        assertThat(day.getStatus()).isEqualTo(AttendanceStatus.PRESENT);
        assertThat(day.getCheckInAt()).isEqualTo(ist(SUNDAY, 9, 20));
        verify(payroll, never()).hasCreditOn(any(), any());
        verify(attendances, never()).save(any());
        verify(attendanceService).publishIfFinal(day, assignment);
    }

    @ParameterizedTest
    @EnumSource(value = ApprovalSubject.class, names = {"OVERTIME", "WEEK_OFF_WORK", "CORRECTION"},
            mode = EnumSource.Mode.EXCLUDE)
    void approveOrReject_anyOtherRequestOnACreditedDay_isRefusedWithDayCredited_andChangesNothing(
            ApprovalSubject subject) {
        // None can normally be pending on a credited day (its first credit needs every day-holding decision made), so
        // this is the backstop for requests opened before step 1h-3 and for bugs.
        Attendance day = manualDay(makerAdminId);
        AttendanceApproval request = pending(subject, day, makerAdminId);
        UUID id = stored(request, day);
        credited(DAY);

        assertDayCredited(() -> service().approve(id, approverAdminId, null, null, null), DECISION_LOCKED);
        assertDayCredited(() -> service().reject(id, approverAdminId, "Not agreed with the company."), DECISION_LOCKED);

        assertThat(request.isPending()).isTrue();
        assertThat(day.getStatus()).isEqualTo(AttendanceStatus.PRESENT);
        assertThat(day.getCheckInAt()).isEqualTo(ist(DAY, 9, 0));
        verify(approvalRepository, never()).save(any());
        verify(attendances, never()).save(any());
        verify(attendanceService, never()).absenceStatus(any(), any());
        verify(attendanceService, never()).publishIfFinal(any(), any());
    }

    @Test
    void approveOrReject_aRequestNoLongerPendingOnACreditedDay_saysSo_withoutAskingPayroll() {
        // Already decided: that is the answer, whatever payroll holds - the pending check comes first.
        Attendance day = manualDay(makerAdminId);
        AttendanceApproval entry = pending(ApprovalSubject.MANUAL_ENTRY, day, makerAdminId);
        entry.approve(otherApproverId, ENTERED_AT.plus(Duration.ofHours(1)), null, null);
        UUID id = stored(entry, day);
        credited(DAY);

        assertThatThrownBy(() -> service().approve(id, approverAdminId, null, null, null))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("This request is no longer waiting for a decision (it is APPROVED).");
        assertThatThrownBy(() -> service().reject(id, approverAdminId, "Not agreed with the company."))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("This request is no longer waiting for a decision (it is APPROVED).");
        verify(payroll, never()).hasCreditOn(any(), any());
        verify(attendanceService, never()).publishIfFinal(any(), any());
    }

    @Test
    void approve_theMakersOwnRequestOnACreditedDay_getsTheCreditedDayRefusal() {
        // The lock is checked before maker-checker: whoever asks, the day can't change any more.
        Attendance day = manualDay(approverAdminId);
        AttendanceApproval entry = pending(ApprovalSubject.MANUAL_ENTRY, day, approverAdminId);
        UUID id = stored(entry, day);
        credited(DAY);

        assertDayCredited(() -> service().approve(id, approverAdminId, null, null, null), DECISION_LOCKED);

        assertThat(entry.isPending()).isTrue();
        verify(approvalRepository, never()).save(any());
    }

    @Test
    void bulkApprove_onACreditedDay_approvesTheOvertime_andReportsTheManualEntryWithTheLockMessage() {
        // Each request is decided in its own transaction, so the refused one fails alone (plan §18 AP-6).
        transactionsAvailable();
        Attendance day = manualDay(makerAdminId);
        AttendanceApproval entry = pending(ApprovalSubject.MANUAL_ENTRY, day, makerAdminId);
        UUID entryId = stored(entry, day);
        AttendanceApproval overtime = pending(ApprovalSubject.OVERTIME, day, makerAdminId);
        UUID overtimeId = stored(overtime, day);
        credited(DAY);

        BulkActionResult result = service().bulkApprove(List.of(entryId, overtimeId), approverAdminId);

        assertThat(result.successCount()).isEqualTo(1);
        assertThat(result.failures()).containsExactly(new BulkActionFailure(entryId, DECISION_LOCKED));
        assertThat(entry.isPending()).isTrue();
        assertThat(overtime.getStatus()).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(overtime.getApprovedMinutes()).isEqualTo(30);
        verify(transactionManager).commit(transactionStatus);
        verify(transactionManager).rollback(transactionStatus);
        verify(attendanceService).publishIfFinal(day, assignment); // once: for the approved overtime
    }

    @ParameterizedTest
    // A correction is approved with a fingerprint, and the correction service follows it up (tested below).
    @EnumSource(value = ApprovalSubject.class, names = "CORRECTION", mode = EnumSource.Mode.EXCLUDE)
    void approve_offersTheDayToPayroll_onceTheDecisionIsSaved(ApprovalSubject subject) {
        Attendance day = manualDay(makerAdminId);
        AttendanceApproval request = pending(subject, day, makerAdminId);
        UUID id = stored(request, day);

        service().approve(id, approverAdminId, null, null, null);

        // Plan §18 AP-4: inside the decision's transaction, after the save; payroll is told only if the day is final.
        InOrder order = inOrder(approvalRepository, attendanceService);
        order.verify(approvalRepository).save(request);
        order.verify(attendanceService).publishIfFinal(day, assignment);
    }

    @ParameterizedTest
    // A rejected correction changes nothing, so the day isn't offered again (tested below).
    @EnumSource(value = ApprovalSubject.class, names = {"FORGOTTEN_CHECKOUT", "CORRECTION"},
            mode = EnumSource.Mode.EXCLUDE)
    void reject_offersTheDayToPayroll_asTheRejectionLeavesIt(ApprovalSubject subject) {
        Attendance day = manualDay(makerAdminId);
        AttendanceApproval request = pending(subject, day, makerAdminId);
        UUID id = stored(request, day);
        when(attendanceService.absenceStatus(vacancyApplicationId, DAY)).thenReturn(AttendanceStatus.ABSENT_UNEXCUSED);

        service().reject(id, approverAdminId, "Not agreed with the company.");

        // Plan §18 AP-4: after the rejection is saved - for a manual entry, after the day is saved as an absence too.
        InOrder order = inOrder(approvalRepository, attendances, attendanceService);
        order.verify(approvalRepository).save(request);
        if (subject == ApprovalSubject.MANUAL_ENTRY) {
            order.verify(attendances).save(day);
        }
        order.verify(attendanceService).publishIfFinal(day, assignment);
    }

    @Test
    void approveOrReject_refusedForAnotherReason_offersNothingToPayroll() {
        // The maker's own request: refused, nothing decided, so there is nothing new to credit.
        Attendance day = manualDay(approverAdminId);
        AttendanceApproval entry = pending(ApprovalSubject.MANUAL_ENTRY, day, approverAdminId);
        UUID id = stored(entry, day);

        assertThatThrownBy(() -> service().approve(id, approverAdminId, null, null, null))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("You made this request, so a different admin must decide it.");
        assertThatThrownBy(() -> service().reject(id, approverAdminId, "Entered by mistake."))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("You made this request, so a different admin must decide it.");
        verify(attendanceService, never()).publishIfFinal(any(), any());
    }

    // =================================================================================================================
    // list
    // =================================================================================================================

    private final Root root = mock(Root.class);
    private final CriteriaQuery query = mock(CriteriaQuery.class);
    private final CriteriaBuilder cb = mock(CriteriaBuilder.class);
    private final Map<String, Path> paths = new HashMap<>();

    private static AttendanceApprovalSearchCriteria noFilters() {
        return new AttendanceApprovalSearchCriteria(null, null, null, null, null, null, null, null);
    }

    /** Runs the list and returns the {@link Specification} it handed to the repository. */
    private Specification<AttendanceApproval> listAndCaptureSpec(AttendanceApprovalSearchCriteria criteria,
                                                                 Pageable pageable) {
        when(approvalRepository.findAll(any(Specification.class), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of()));
        service().list(criteria, pageable);
        ArgumentCaptor<Specification> captor = ArgumentCaptor.forClass(Specification.class);
        verify(approvalRepository).findAll(captor.capture(), any(Pageable.class));
        return captor.getValue();
    }

    /** Evaluates a specification against mocked criteria objects: each attribute name gets its own path. */
    private void evaluate(Specification<AttendanceApproval> spec) {
        when(root.get(anyString())).thenAnswer(invocation -> paths.computeIfAbsent(invocation.getArgument(0),
                name -> mock(Path.class)));
        spec.toPredicate(root, query, cb);
    }

    @Test
    void list_byDefault_showsThePendingRequests_oldestFirst() {
        when(approvalRepository.findAll(any(Specification.class), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of()));

        service().list(noFilters(), PageRequest.of(2, 25));

        ArgumentCaptor<Specification> specs = ArgumentCaptor.forClass(Specification.class);
        ArgumentCaptor<Pageable> pages = ArgumentCaptor.forClass(Pageable.class);
        verify(approvalRepository).findAll(specs.capture(), pages.capture());
        assertThat(pages.getValue().getPageNumber()).isEqualTo(2);
        assertThat(pages.getValue().getPageSize()).isEqualTo(25);
        assertThat(pages.getValue().getSort())
                .isEqualTo(Sort.by(Sort.Order.asc("requestedAt"), Sort.Order.asc("id")));
        evaluate(specs.getValue());
        verify(cb).equal(paths.get("status"), ApprovalStatus.PENDING);
        assertThat(paths).containsOnlyKeys("status");
    }

    @Test
    void list_sortedByAnAllowedColumn_keepsThatSort_withTheIdLast() {
        // Plan §18 AO-20: many requests share a status (and requests opened together one requestedAt), so the id
        // breaks the ties; without it, paging could show one request on two pages and skip another.
        assertThat(AttendanceApprovalService.ALLOWED_SORT)
                .containsExactlyInAnyOrder("requestedAt", "decidedAt", "subject", "status");
        when(approvalRepository.findAll(any(Specification.class), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of()));

        service().list(noFilters(), PageRequest.of(1, 20, Sort.by("status")));

        ArgumentCaptor<Pageable> pages = ArgumentCaptor.forClass(Pageable.class);
        verify(approvalRepository).findAll(any(Specification.class), pages.capture());
        assertThat(pages.getValue().getPageNumber()).isEqualTo(1);
        assertThat(pages.getValue().getPageSize()).isEqualTo(20);
        assertThat(pages.getValue().getSort()).isEqualTo(Sort.by(Sort.Order.asc("status"), Sort.Order.asc("id")));
    }

    @Test
    void list_sortedBySeveralColumns_keepsTheirOrderAndDirections_withTheIdLast() {
        when(approvalRepository.findAll(any(Specification.class), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of()));

        service().list(noFilters(), PageRequest.of(0, 50,
                Sort.by(Sort.Order.desc("decidedAt"), Sort.Order.asc("subject"))));

        ArgumentCaptor<Pageable> pages = ArgumentCaptor.forClass(Pageable.class);
        verify(approvalRepository).findAll(any(Specification.class), pages.capture());
        assertThat(pages.getValue().getPageNumber()).isZero();
        assertThat(pages.getValue().getPageSize()).isEqualTo(50);
        assertThat(pages.getValue().getSort()).isEqualTo(Sort.by(Sort.Order.desc("decidedAt"),
                Sort.Order.asc("subject"), Sort.Order.asc("id")));
    }

    @Test
    void list_sortedByAColumnNotAllowed_isRefused_beforeAnyQuery() {
        Pageable pageable = PageRequest.of(0, 20, Sort.by("workerName"));

        assertThatThrownBy(() -> service().list(noFilters(), pageable))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("workerName");
        verifyNoInteractions(approvalRepository);
    }

    @Test
    void list_overdue_keepsThePendingRequestsWaiting24HoursOrMore() {
        Specification<AttendanceApproval> spec = listAndCaptureSpec(new AttendanceApprovalSearchCriteria(null, null,
                null, null, null, null, null, true), PageRequest.of(0, 20));
        evaluate(spec);

        verify(cb).equal(paths.get("status"), ApprovalStatus.PENDING);
        verify(cb).lessThanOrEqualTo(paths.get("requestedAt"), NOW.minus(Duration.ofHours(24)));
    }

    @ParameterizedTest
    @EnumSource(value = ApprovalStatus.class, names = "PENDING", mode = EnumSource.Mode.EXCLUDE)
    void list_overdue_withAnotherStatus_isRefused(ApprovalStatus status) {
        AttendanceApprovalSearchCriteria criteria = new AttendanceApprovalSearchCriteria(status, null, null, null, null,
                null, null, true);

        assertThatThrownBy(() -> service().list(criteria, PageRequest.of(0, 20)))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("overdue applies to pending requests only");
        verifyNoInteractions(approvalRepository);
    }

    @Test
    void list_byStatusAndSubject_filtersOnBoth() {
        // For example the rejected normal days ATW staff follow up as flags (plan §18 AN-3).
        Specification<AttendanceApproval> spec = listAndCaptureSpec(new AttendanceApprovalSearchCriteria(
                ApprovalStatus.REJECTED, ApprovalSubject.NORMAL_DAY, null, null, null, null, null, null),
                PageRequest.of(0, 20));
        evaluate(spec);

        verify(cb).equal(paths.get("status"), ApprovalStatus.REJECTED);
        verify(cb).equal(paths.get("subject"), ApprovalSubject.NORMAL_DAY);
        assertThat(paths).containsOnlyKeys("status", "subject");
    }

    @Test
    void list_fromAfterTo_isRefused() {
        AttendanceApprovalSearchCriteria criteria = new AttendanceApprovalSearchCriteria(null, null, null, null, null,
                DAY, DAY.minusDays(1), null);

        assertThatThrownBy(() -> service().list(criteria, PageRequest.of(0, 20)))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("from must be on or before to");
        verifyNoInteractions(approvalRepository);
    }

    @Test
    void list_aCompanyWithNoAssignments_isAnEmptyPage_withoutAQuery() {
        when(assignmentLookup.applicationIdsForCompany(companyId)).thenReturn(List.of());

        PageResponse<AttendanceApprovalQueueItem> page = service().list(new AttendanceApprovalSearchCriteria(null, null,
                companyId, null, null, null, null, null), PageRequest.of(0, 20));

        assertThat(page.content()).isEmpty();
        assertThat(page.totalElements()).isZero();
        verifyNoInteractions(approvalRepository);
    }

    @Test
    void list_aVacancyAndDates_narrowToTheDaysOfItsAssignmentsBetweenThem() {
        UUID otherAssignmentId = UUID.randomUUID();
        when(assignmentLookup.applicationIdsForVacancy(vacancyId)).thenReturn(List.of(vacancyApplicationId,
                otherAssignmentId));
        LocalDate from = LocalDate.of(2026, 11, 1);
        LocalDate to = LocalDate.of(2026, 11, 30);
        Specification<AttendanceApproval> spec = listAndCaptureSpec(new AttendanceApprovalSearchCriteria(null, null,
                companyId, vacancyId, null, from, to, null), PageRequest.of(0, 20));
        Subquery subquery = mock(Subquery.class);
        Root attendanceRoot = mock(Root.class);
        Map<String, Path> attendancePaths = new HashMap<>();
        when(query.subquery(UUID.class)).thenReturn(subquery);
        when(subquery.from(Attendance.class)).thenReturn(attendanceRoot);
        when(subquery.select(any())).thenReturn(subquery);
        when(attendanceRoot.get(anyString())).thenAnswer(invocation -> attendancePaths.computeIfAbsent(
                invocation.getArgument(0), name -> mock(Path.class)));

        evaluate(spec);

        // The decision's day must be one of the vacancy's assignments' days between the dates: a subquery on
        // attendance, which holds both columns. The vacancy wins over the company (the most specific filter).
        verify(attendancePaths.get("vacancyApplicationId")).in(Set.of(vacancyApplicationId, otherAssignmentId));
        verify(cb).greaterThanOrEqualTo(attendancePaths.get("attendanceDate"), from);
        verify(cb).lessThanOrEqualTo(attendancePaths.get("attendanceDate"), to);
        verify(subquery).select(attendancePaths.get("id"));
        assertThat(paths).containsOnlyKeys("status", "attendanceId");
        verify(assignmentLookup, never()).applicationIdsForCompany(any());
    }

    @Test
    void list_mapsEachRequestToItsDayAndWorker_readingThemOncePerPage() {
        Attendance day = punchedDay();
        AttendanceApproval late = AttendanceApproval.request(day.getId(), ApprovalSubject.LATE_ARRIVAL, null,
                day.getCheckInAt());
        AttendanceApproval overtime = AttendanceApproval.overtime(day.getId(), 90, null, day.getCheckOutAt());
        ReflectionTestUtils.setField(late, "id", UUID.randomUUID());
        ReflectionTestUtils.setField(overtime, "id", UUID.randomUUID());
        Pageable pageable = PageRequest.of(0, 20);
        when(approvalRepository.findAll(any(Specification.class), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(late, overtime), pageable, 2));
        when(attendances.findAllById(any())).thenReturn(List.of(day));
        when(assignmentLookup.getAll(any())).thenReturn(Map.of(vacancyApplicationId, assignment));

        PageResponse<AttendanceApprovalQueueItem> page = service().list(noFilters(), pageable);

        assertThat(page.totalElements()).isEqualTo(2);
        assertThat(page.content()).extracting(item -> item.approval().id())
                .containsExactly(late.getId(), overtime.getId());
        assertThat(page.content()).allSatisfy(item -> {
            assertThat(item.vacancyApplicationId()).isEqualTo(vacancyApplicationId);
            assertThat(item.vacancyId()).isEqualTo(vacancyId);
            assertThat(item.companyId()).isEqualTo(companyId);
            assertThat(item.workerCode()).isEqualTo("WRK0000042");
            assertThat(item.workerName()).isEqualTo("Asha Worker");
            assertThat(item.attendanceDate()).isEqualTo(DAY);
            assertThat(item.attendanceStatus()).isEqualTo(AttendanceStatus.PRESENT);
        });
        // The late arrival has waited since 09:20 yesterday (over 24 hours), the overtime since 19:30 (under).
        assertThat(page.content()).extracting(item -> item.approval().overdue()).containsExactly(true, false);
        verify(attendances).findAllById(List.of(day.getId()));
        verify(assignmentLookup).getAll(List.of(vacancyApplicationId));
        verify(workerLookup).getAll(List.of(workerId));
        verifyNoInteractions(payrollCorrections); // no approved correction on the page
        assertThat(page.content()).allSatisfy(item -> assertThat(item.correction()).isNull());
    }

    // =================================================================================================================
    // correction requests (step 2a-2, plan §18 AS-13, AS-17, AS-56..AS-58)
    // =================================================================================================================

    /** What payroll posted for {@code approvalId}: a header with no credit (amounts 0), enough for the queue's echo. */
    private static PostedCorrection posted(UUID approvalId, boolean selfApproved) {
        return PostedCorrection.of(UUID.randomUUID(), approvalId, NOW.minus(Duration.ofMinutes(5)), selfApproved,
                "Check-out 18:30 → 19:00", List.of());
    }

    @Test
    void approve_aCorrection_onACreditedDay_handsItToTheCorrectionService_andAnswersWithWhatWasPosted() {
        Attendance day = manualDay(makerAdminId);
        AttendanceApproval request = correction(day, makerAdminId);
        UUID id = stored(request, day);
        credited(DAY);
        // The correction service marks the request approved (and saves it, posts, publishes) under the same locks.
        doAnswer(call -> {
            request.approve(approverAdminId, NOW, null, null);
            return null;
        }).when(correctionService).approveLocked(request, day, assignment, approverAdminId, FINGERPRINT, false);
        PostedCorrection posted = posted(id, false);
        when(payrollCorrections.findPosted(List.of(id))).thenReturn(Map.of(id, posted));

        AttendanceApprovalQueueItem item = service().approve(id, approverAdminId, null, null, null, FINGERPRINT);

        verify(correctionService).approveLocked(request, day, assignment, approverAdminId, FINGERPRINT, false);
        // The day is already credited, and that is no reason to refuse a correction (AS-57): payroll isn't asked.
        verify(payroll, never()).hasCreditOn(any(), any());
        // The correction service saves the decision and follows it up; the approval service adds nothing (AS-54).
        verify(approvalRepository, never()).save(any());
        verify(attendanceService, never()).publishIfFinal(any(), any());
        assertThat(item.approval().status()).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(item.correction()).isNotNull();
        assertThat(item.correction().reason()).isEqualTo("The worker stayed until 19:00 to finish the stock count.");
        assertThat(item.correction().corrected().checkOutAt()).isEqualTo(ist(DAY, 19, 0));
        assertThat(item.correction().corrected().status()).isNull();
        assertThat(item.correction().prior().checkOutAt()).isEqualTo(ist(DAY, 18, 30));
        assertThat(item.correction().prior().status()).isEqualTo(AttendanceStatus.PRESENT);
        assertThat(item.correction().prior().absent()).isFalse();
        assertThat(item.correction().previewFingerprint()).isEqualTo(FINGERPRINT);
        assertThat(item.correction().previewGrossChange()).isEqualByComparingTo("88.888889");
        // 1 December, seen at 10:00 IST on 2 December: one day old (AS-19).
        assertThat(item.correction().dayAgeDays()).isEqualTo(1);
        assertThat(item.correction().posted()).isSameAs(posted);
        verify(payrollCorrections).findPosted(List.of(id));
    }

    @Test
    void approve_aCorrectionWithoutAFingerprint_isRefusedWith400_andChangesNothing() {
        Attendance day = manualDay(makerAdminId);
        AttendanceApproval request = correction(day, makerAdminId);
        UUID id = stored(request, day);

        assertThatThrownBy(() -> service().approve(id, approverAdminId, null, null, null))
                .isInstanceOf(ValidationException.class)
                .hasMessage("A correction is approved with the fingerprint of the preview you reviewed (fingerprint).");

        assertThat(request.isPending()).isTrue();
        verify(correctionService, never()).approveLocked(any(), any(), any(), any(), any(), anyBoolean());
        verify(approvalRepository, never()).save(any());
    }

    @Test
    void approve_aCorrectionWithAFigure_isRefusedWith400_itIsApprovedAsSubmitted() {
        Attendance day = manualDay(makerAdminId);
        UUID id = stored(correction(day, makerAdminId), day);

        assertThatThrownBy(() -> service().approve(id, approverAdminId, 30, null, null, FINGERPRINT))
                .isInstanceOf(ValidationException.class)
                .hasMessage("A CORRECTION request is approved as it is: approvedMinutes, approvedUnits and checkOutAt "
                        + "don't apply.");
        verify(correctionService, never()).approveLocked(any(), any(), any(), any(), any(), anyBoolean());
    }

    @Test
    void approve_aCorrectionWithAMalformedFingerprint_isRefusedWith400() {
        Attendance day = manualDay(makerAdminId);
        UUID id = stored(correction(day, makerAdminId), day);

        assertThatThrownBy(() -> service().approve(id, approverAdminId, null, null, null, "AB".repeat(32)))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("64 lower-case hexadecimal characters");
        verify(correctionService, never()).approveLocked(any(), any(), any(), any(), any(), anyBoolean());
    }

    @ParameterizedTest
    @EnumSource(value = ApprovalSubject.class, names = "CORRECTION", mode = EnumSource.Mode.EXCLUDE)
    void approve_anyOtherRequestWithAFingerprint_isRefusedWith400(ApprovalSubject subject) {
        Attendance day = manualDay(makerAdminId);
        AttendanceApproval request = pending(subject, day, makerAdminId);
        UUID id = stored(request, day);

        assertThatThrownBy(() -> service().approve(id, approverAdminId, null, null, null, FINGERPRINT))
                .isInstanceOf(ValidationException.class)
                .hasMessage("fingerprint doesn't apply to " + (subject == ApprovalSubject.OVERTIME ? "an " : "a ")
                        + subject + " request.");
        assertThat(request.isPending()).isTrue();
        verify(approvalRepository, never()).save(any());
    }

    @Test
    void approve_aCorrectionApprovedBefore_answersWithWhatWasPosted_andWritesNothing() {
        // AS-58: a retried approve (a lost answer, a double click) gets the same answer, never a second posting.
        Attendance day = manualDay(makerAdminId);
        AttendanceApproval request = correction(day, makerAdminId);
        request.approve(otherApproverId, ENTERED_AT.plus(Duration.ofHours(1)), null, null);
        UUID id = stored(request, day);
        PostedCorrection posted = posted(id, false);
        when(payrollCorrections.findPosted(List.of(id))).thenReturn(Map.of(id, posted));

        AttendanceApprovalQueueItem item = service().approve(id, approverAdminId, null, null, null, FINGERPRINT);

        assertThat(item.approval().status()).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(item.correction().posted()).isSameAs(posted);
        verify(correctionService, never()).approveLocked(any(), any(), any(), any(), any(), anyBoolean());
        verify(approvalRepository, never()).save(any());
        verify(attendanceService, never()).publishIfFinal(any(), any());
    }

    @Test
    void approve_aSelfApprovedCorrection_againByItsMaker_answersWithWhatWasPosted() {
        // The status comes first (brief §5.3): approved is the answer, whoever asks again; nothing is decided.
        Attendance day = manualDay(makerAdminId);
        AttendanceApproval request = correction(day, makerAdminId);
        request.selfApprove(ENTERED_AT);
        UUID id = stored(request, day);
        PostedCorrection posted = posted(id, true);
        when(payrollCorrections.findPosted(List.of(id))).thenReturn(Map.of(id, posted));

        AttendanceApprovalQueueItem item = service().approve(id, makerAdminId, null, null, null, FINGERPRINT);

        assertThat(item.approval().status()).isEqualTo(ApprovalStatus.SELF_APPROVED);
        assertThat(item.correction().posted()).isSameAs(posted);
        verify(correctionService, never()).approveLocked(any(), any(), any(), any(), any(), anyBoolean());
        verify(approvalRepository, never()).save(any());
    }

    @Test
    void approve_aRejectedOrReplacedCorrection_saysItIsNoLongerWaiting() {
        Attendance day = manualDay(makerAdminId);
        AttendanceApproval rejected = correction(day, makerAdminId);
        rejected.reject(otherApproverId, ENTERED_AT.plus(Duration.ofHours(1)), "The times were right.");
        UUID rejectedId = stored(rejected, day);
        // Replaced: approved, then superseded by a newer correction of the day.
        AttendanceApproval replaced = correction(day, makerAdminId);
        replaced.approve(otherApproverId, ENTERED_AT.plus(Duration.ofHours(1)), null, null);
        replaced.supersede(ENTERED_AT.plus(Duration.ofHours(2)));
        UUID replacedId = stored(replaced, day);

        assertThatThrownBy(() -> service().approve(rejectedId, approverAdminId, null, null, null, FINGERPRINT))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("This request is no longer waiting for a decision (it is REJECTED).");
        assertThatThrownBy(() -> service().approve(replacedId, approverAdminId, null, null, null, FINGERPRINT))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("This request is no longer waiting for a decision (it is APPROVED).");
        verify(correctionService, never()).approveLocked(any(), any(), any(), any(), any(), anyBoolean());
        verifyNoInteractions(payrollCorrections);
    }

    @Test
    void reject_aCorrection_onACreditedDay_onlyRecordsTheRejection() {
        // AS-13: the day keeps its credited facts and pay; no absence, no follow-up, nothing offered to payroll again.
        Attendance day = manualDay(makerAdminId);
        AttendanceApproval request = correction(day, makerAdminId);
        UUID id = stored(request, day);
        credited(DAY);

        AttendanceApprovalQueueItem item = service().reject(id, approverAdminId, "  The 18:30 check-out was right.  ");

        assertThat(request.getStatus()).isEqualTo(ApprovalStatus.REJECTED);
        assertThat(request.getRejectReason()).isEqualTo("The 18:30 check-out was right.");
        assertThat(request.getDecidedByAdminId()).isEqualTo(approverAdminId);
        verify(approvalRepository).save(request);
        assertThat(day.getCheckOutAt()).isEqualTo(ist(DAY, 18, 30));
        verify(attendances, never()).save(any());
        verify(attendanceService, never()).absenceStatus(any(), any());
        verify(attendanceService, never()).publishIfFinal(any(), any());
        verify(payroll, never()).hasCreditOn(any(), any());
        verify(correctionService, never()).approveLocked(any(), any(), any(), any(), any(), anyBoolean());
        verifyNoInteractions(payrollCorrections);
        assertThat(item.correction()).isNotNull();
        assertThat(item.correction().posted()).isNull();
    }

    @Test
    void reject_aCorrectionByItsMaker_isRefused() {
        Attendance day = manualDay(makerAdminId);
        AttendanceApproval request = correction(day, makerAdminId);
        UUID id = stored(request, day);

        assertThatThrownBy(() -> service().reject(id, makerAdminId, "Sent by mistake."))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("different admin");
        assertThat(request.isPending()).isTrue();
    }

    @Test
    void bulkApprove_refusesACorrection_itemByItem_andApprovesTheOthers() {
        transactionsAvailable();
        Attendance day = manualDay(makerAdminId);
        AttendanceApproval request = correction(day, makerAdminId);
        UUID correctionId = stored(request, day);
        AttendanceApproval overtime = pending(ApprovalSubject.OVERTIME, day, makerAdminId);
        UUID overtimeId = stored(overtime, day);

        BulkActionResult result = service().bulkApprove(List.of(correctionId, overtimeId), approverAdminId);

        assertThat(result.successCount()).isEqualTo(1);
        assertThat(result.failures()).containsExactly(new BulkActionFailure(correctionId,
                "A correction request is approved on its own, after reviewing its amounts: open it and approve it."));
        assertThat(request.isPending()).isTrue();
        assertThat(overtime.getStatus()).isEqualTo(ApprovalStatus.APPROVED);
        verify(correctionService, never()).approveLocked(any(), any(), any(), any(), any(), anyBoolean());
    }

    @Test
    void systemApprove_aCorrection_isRefused_andChangesNothing() {
        // Never on billing day's list (AS-17); refused here too, as the entity and V84 refuse it.
        transactionsAvailable();
        Attendance day = manualDay(makerAdminId);
        AttendanceApproval request = correction(day, makerAdminId);
        UUID id = stored(request, day);

        assertThatThrownBy(() -> service().systemApprove(id))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("A CORRECTION request is never approved by the system");

        assertThat(request.isPending()).isTrue();
        verify(approvalRepository, never()).save(any());
        verify(attendanceService, never()).publishIfFinal(any(), any());
    }

    @Test
    void list_readsPayrollsPostedCorrectionsOncePerPage_forTheApprovedCorrectionsOnly() {
        Attendance day = punchedDay();
        AttendanceApproval approved = correction(day, makerAdminId);
        approved.approve(approverAdminId, NOW.minus(Duration.ofHours(1)), null, null);
        AttendanceApproval selfApproved = correction(day, makerAdminId);
        selfApproved.selfApprove(ENTERED_AT);
        AttendanceApproval waiting = correction(day, makerAdminId);
        AttendanceApproval overtime = AttendanceApproval.overtime(day.getId(), 90, null, day.getCheckOutAt());
        for (AttendanceApproval a : List.of(approved, selfApproved, waiting, overtime)) {
            ReflectionTestUtils.setField(a, "id", UUID.randomUUID());
        }
        Pageable pageable = PageRequest.of(0, 20);
        when(approvalRepository.findAll(any(Specification.class), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(approved, selfApproved, waiting, overtime), pageable, 4));
        when(attendances.findAllById(any())).thenReturn(List.of(day));
        when(assignmentLookup.getAll(any())).thenReturn(Map.of(vacancyApplicationId, assignment));
        PostedCorrection posted = posted(approved.getId(), false);
        when(payrollCorrections.findPosted(any())).thenReturn(Map.of(approved.getId(), posted));

        PageResponse<AttendanceApprovalQueueItem> page = service().list(noFilters(), pageable);

        verify(payrollCorrections, times(1)).findPosted(List.of(approved.getId(), selfApproved.getId()));
        assertThat(page.content()).extracting(item -> item.correction() == null ? null : item.correction().posted())
                .containsExactly(posted, null, null, null);
        assertThat(page.content().get(2).correction()).isNotNull(); // waiting: its details, nothing posted yet
        assertThat(page.content().get(3).correction()).isNull(); // overtime: no correction details
    }

    // =================================================================================================================
    // summary
    // =================================================================================================================

    private static AttendanceApprovalRepository.SubjectCount count(ApprovalSubject subject, long pending,
                                                                   long overdue) {
        return new AttendanceApprovalRepository.SubjectCount() {
            @Override
            public ApprovalSubject getSubject() {
                return subject;
            }

            @Override
            public long getPending() {
                return pending;
            }

            @Override
            public long getOverdue() {
                return overdue;
            }
        };
    }

    @Test
    void summary_listsEverySubject_withZerosWhereNothingWaits() {
        when(approvalRepository.countPendingBySubject(NOW.minus(Duration.ofHours(24))))
                .thenReturn(List.of(count(ApprovalSubject.OVERTIME, 5, 2), count(ApprovalSubject.MANUAL_ENTRY, 3, 0)));

        AttendanceApprovalSummaryView summary = service().summary(null, null, null);

        assertThat(summary.pending()).isEqualTo(8);
        assertThat(summary.overdue()).isEqualTo(2);
        assertThat(summary.bySubject()).containsExactly(
                new AttendanceApprovalSummaryView.SubjectCount(ApprovalSubject.MANUAL_ENTRY, 3, 0),
                new AttendanceApprovalSummaryView.SubjectCount(ApprovalSubject.FORGOTTEN_CHECKOUT, 0, 0),
                new AttendanceApprovalSummaryView.SubjectCount(ApprovalSubject.LATE_ARRIVAL, 0, 0),
                new AttendanceApprovalSummaryView.SubjectCount(ApprovalSubject.NORMAL_DAY, 0, 0),
                new AttendanceApprovalSummaryView.SubjectCount(ApprovalSubject.OVERTIME, 5, 2),
                new AttendanceApprovalSummaryView.SubjectCount(ApprovalSubject.WEEK_OFF_WORK, 0, 0),
                new AttendanceApprovalSummaryView.SubjectCount(ApprovalSubject.UNITS, 0, 0),
                new AttendanceApprovalSummaryView.SubjectCount(ApprovalSubject.CORRECTION, 0, 0));
        verify(approvalRepository, never()).countPendingBySubjectForAssignments(any(), any());
    }

    @Test
    void summary_forAVacancy_countsTheDaysOfItsAssignmentsOnly() {
        UUID otherAssignmentId = UUID.randomUUID();
        when(assignmentLookup.applicationIdsForVacancy(vacancyId)).thenReturn(List.of(vacancyApplicationId,
                otherAssignmentId));
        when(approvalRepository.countPendingBySubjectForAssignments(NOW.minus(Duration.ofHours(24)),
                Set.of(vacancyApplicationId, otherAssignmentId))).thenReturn(List.of(count(ApprovalSubject.UNITS, 4, 1)));

        AttendanceApprovalSummaryView summary = service().summary(companyId, vacancyId, null);

        assertThat(summary.pending()).isEqualTo(4);
        assertThat(summary.overdue()).isEqualTo(1);
        assertThat(summary.bySubject()).hasSize(ApprovalSubject.values().length)
                .contains(new AttendanceApprovalSummaryView.SubjectCount(ApprovalSubject.UNITS, 4, 1));
        verify(approvalRepository, never()).countPendingBySubject(any());
        verify(assignmentLookup, never()).applicationIdsForCompany(any());
    }

    @Test
    void summary_forACompanyWithNoAssignments_isAllZeros_withoutAQuery() {
        when(assignmentLookup.applicationIdsForCompany(companyId)).thenReturn(List.of());

        AttendanceApprovalSummaryView summary = service().summary(companyId, null, null);

        assertThat(summary.pending()).isZero();
        assertThat(summary.overdue()).isZero();
        assertThat(summary.bySubject()).extracting(AttendanceApprovalSummaryView.SubjectCount::subject)
                .containsExactly(ApprovalSubject.values());
        assertThat(summary.bySubject()).allSatisfy(row -> {
            assertThat(row.pending()).isZero();
            assertThat(row.overdue()).isZero();
        });
        verifyNoInteractions(approvalRepository);
    }
}
