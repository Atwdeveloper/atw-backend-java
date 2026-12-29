package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.attendance.domain.ApprovalMode;
import in.anytimework.atwbackend.attendance.domain.ApprovalStatus;
import in.anytimework.atwbackend.attendance.domain.ApprovalSubject;
import in.anytimework.atwbackend.attendance.domain.Attendance;
import in.anytimework.atwbackend.attendance.domain.AttendanceAdjustment;
import in.anytimework.atwbackend.attendance.domain.AttendanceAdjustmentRepository;
import in.anytimework.atwbackend.attendance.domain.AttendanceApproval;
import in.anytimework.atwbackend.attendance.domain.AttendanceApprovalRepository;
import in.anytimework.atwbackend.attendance.domain.AttendanceRepository;
import in.anytimework.atwbackend.attendance.domain.AttendanceStatus;
import in.anytimework.atwbackend.attendance.domain.EntryMethod;
import in.anytimework.atwbackend.identity.application.lookup.AdminActorLookupService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCreditIngestionService;
import in.anytimework.atwbackend.shared.api.BulkActionFailure;
import in.anytimework.atwbackend.shared.api.BulkActionResult;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentLookupService;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentSummary;
import in.anytimework.atwbackend.vacancy.domain.AssignmentEndedReason;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import in.anytimework.atwbackend.worker.application.lookup.WorkerLookupService;
import in.anytimework.atwbackend.worker.application.lookup.WorkerSummary;
import in.anytimework.atwbackend.worker.domain.WorkerStatus;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Pure unit tests (no Spring context, no DB) for {@link ManualAttendanceService}: the manual-entry rules, the decisions
 * an entry opens (payroll redesign step 1h-2, plan §18 AL-2), the "flag as forgotten check-out" button and a Piece Rate
 * day's units. Approving and rejecting moved to {@link AttendanceApprovalService} and are tested there.
 *
 * <p>The decisions go through a REAL {@link AttendanceApprovals} over an in-memory stand-in for
 * {@link AttendanceApprovalRepository} ({@link #savedApprovals}), so the tests check what is actually saved: which
 * decisions, their status and figures, and what was superseded. Like the database's
 * {@code uq_attendance_approval_current}, the stand-in refuses a second current decision of one subject on a day.
 * {@link AttendanceService} is a mock: its time rules (the employed days, the check-in window, the shift end, when the
 * check-out closes, the forgotten check-out limit and the ending cap, the overtime arithmetic) are tested in its own
 * test, and here they are stubbed for a 09:00-18:00 shift whose check-out closes 4 hours after its end (the forgotten
 * check-out cut-off), on a running assignment (the limit is the shift end, no ending cap). The tests of an ended
 * assignment (plan §18 AO-Q3) stub the limit and the cap that assignment has.</p>
 *
 * <p>The credited-day lock (payroll redesign step 1h-3, plan §18 AP-6) is a REAL {@link CreditedDayLock} over a mocked
 * payroll lookup ({@link #payroll}), so its refusals are checked word for word; no day is credited unless a test says
 * so ({@link #credited}). {@code AttendanceService#reopenPayProgress} and {@code #publishIfFinal} (AP-5, AP-4) are
 * verified on the mock.</p>
 *
 * <p>The clock is fixed at 12:00 IST on Tuesday 1 December 2026, so Monday 30 November is yesterday: its shift ended at
 * 18:00 and stopped taking a check-out at 22:00. The default assignment is a Daily vacancy with Sunday off (29 November
 * is a Sunday). Another admin holds {@code attendance.approve}, so a maker's requests wait for a decision unless a test
 * says otherwise.</p>
 */
class ManualAttendanceServiceTest {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    /** How {@code AttendanceService#timeText} shows a time in messages. */
    private static final DateTimeFormatter TIME_TEXT = DateTimeFormatter.ofPattern("HH:mm 'on' d MMM yyyy", Locale.ENGLISH);
    private static final LocalDate DAY = LocalDate.of(2026, 11, 30);    // Monday: yesterday
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 1);   // Tuesday
    private static final LocalDate SUNDAY = LocalDate.of(2026, 11, 29); // the vacancy's week-off day
    private static final Instant NOW = at(TODAY, 12, 0);
    /** When the decisions a test puts in the store beforehand were asked for (earlier today). */
    private static final Instant EARLIER = at(TODAY, 8, 0);
    /** The refusal for an assignment whose pay is settled (plan §18 AP-1), word for word. */
    private static final String SETTLED = "This assignment's pay is settled, so attendance can't be entered or changed "
            + "here any more. A day already credited to payroll can still be corrected with a correction request.";

    private final AttendanceRepository attendances = mock(AttendanceRepository.class);
    private final AttendanceAdjustmentRepository adjustments = mock(AttendanceAdjustmentRepository.class);
    private final AttendanceApprovalRepository approvalRepository = mock(AttendanceApprovalRepository.class);
    private final AttendanceService attendanceService = mock(AttendanceService.class);
    /** Payroll's lookup behind the real {@link CreditedDayLock}: Mockito's default answer is "no credit on the day". */
    private final PayrollCreditIngestionService payroll = mock(PayrollCreditIngestionService.class);
    private final AttendanceSettingService settingService = mock(AttendanceSettingService.class);
    private final VacancyAssignmentLookupService vacancyApplicationLookup = mock(VacancyAssignmentLookupService.class);
    private final WorkerLookupService workerLookup = mock(WorkerLookupService.class);
    private final AdminActorLookupService adminActorLookup = mock(AdminActorLookupService.class);
    private final AttendanceApprovals approvals = new AttendanceApprovals(approvalRepository, adminActorLookup);
    // A plain mock standing in for a real transaction manager - recordManualAttendanceBulk wraps each
    // item in its own REQUIRES_NEW transaction (see that method's own Javadoc); getTransaction() must
    // return a non-null status for TransactionTemplate's own internals to run the callback at all.
    private final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);

    /** Every decision saved, in the order first saved: the store behind {@link #approvalRepository}. */
    private final List<AttendanceApproval> savedApprovals = new ArrayList<>();

    private final UUID vacancyApplicationId = UUID.randomUUID();
    private final UUID vacancyId = UUID.randomUUID();
    private final UUID workerId = UUID.randomUUID();
    private final UUID companyId = UUID.randomUUID();
    private final UUID recordedByAdminId = UUID.randomUUID();
    private final UUID approvingAdminId = UUID.randomUUID();
    private final UUID flaggingAdminId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        // The decision store: a save keeps the decision (with an id, as JPA would give it); the finders read it back.
        when(approvalRepository.save(any(AttendanceApproval.class))).thenAnswer(inv -> store(inv.getArgument(0)));
        when(approvalRepository.saveAndFlush(any(AttendanceApproval.class))).thenAnswer(inv -> store(inv.getArgument(0)));
        when(approvalRepository.findByAttendanceIdAndSupersededAtIsNull(any())).thenAnswer(inv -> {
            UUID attendanceId = inv.getArgument(0);
            return savedApprovals.stream().filter(d -> d.getAttendanceId().equals(attendanceId) && d.isCurrent()).toList();
        });
        when(approvalRepository.findByAttendanceIdAndSubjectAndSupersededAtIsNull(any(), any())).thenAnswer(inv -> {
            UUID attendanceId = inv.getArgument(0);
            ApprovalSubject subject = inv.getArgument(1);
            return savedApprovals.stream()
                    .filter(d -> d.getAttendanceId().equals(attendanceId) && d.getSubject() == subject && d.isCurrent())
                    .findFirst();
        });
        when(approvalRepository.findByAttendanceIdOrderByCreatedAtAsc(any())).thenAnswer(inv -> {
            UUID attendanceId = inv.getArgument(0);
            return savedApprovals.stream().filter(d -> d.getAttendanceId().equals(attendanceId)).toList();
        });

        when(attendances.save(any(Attendance.class))).thenAnswer(inv -> withId(inv.getArgument(0)));
        when(vacancyApplicationLookup.get(vacancyApplicationId)).thenReturn(dayShift());
        when(workerLookup.getAll(any()))
                .thenReturn(Map.of(workerId, new WorkerSummary(workerId, "WRK0000001", "Jane Worker", WorkerStatus.ACTIVE)));
        when(adminActorLookup.findNames(any())).thenReturn(Map.of(recordedByAdminId, "Asha Admin"));
        when(adminActorLookup.existsOtherAdminWithPermission(any(), eq("attendance.approve"))).thenReturn(true);
        // Overtime Manual (the default since plan §18 AJ-11), week-off work Auto.
        when(settingService.getEffective(any(), any())).thenReturn(setting(ApprovalMode.MANUAL, ApprovalMode.AUTO));

        // AttendanceService's time rules for a 09:00-18:00 shift with a 4-hour cut-off. The answers accept nulls:
        // Mockito calls a stubbed method with nulls when a test stubs it again.
        when(attendanceService.inCheckInWindow(any(), any(), any())).thenReturn(true);
        when(attendanceService.shiftEndAt(any(), any())).thenAnswer(inv -> hourOf(inv.getArgument(0), 18));
        when(attendanceService.checkOutClosesAt(any(), any())).thenAnswer(inv -> hourOf(inv.getArgument(0), 22));
        // A running assignment (plan §18 AO-Q3): a forgotten check-out's limit is the shift end, and no ending caps it.
        when(attendanceService.forgottenCheckoutLimit(any(), any()))
                .thenAnswer(inv -> new ForgottenCheckoutLimit(hourOf(inv.getArgument(0), 18), false));
        when(attendanceService.endingCap(any(), any())).thenReturn(null);
        when(attendanceService.timeText(any())).thenAnswer(inv -> {
            Instant instant = inv.getArgument(0);
            return instant == null ? null : TIME_TEXT.format(instant.atZone(IST));
        });
        // Mockito would answer 0 for an Integer; the real method answers null for "no overtime".
        when(attendanceService.recordedOvertimeMinutes(any(), any(), any(), any())).thenReturn(null);

        when(transactionManager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
    }

    private ManualAttendanceService service() {
        return serviceAt(NOW);
    }

    /** The service with its clock fixed at {@code now}: {@link #NOW}, unless a test needs another moment. */
    private ManualAttendanceService serviceAt(Instant now) {
        return new ManualAttendanceService(attendances, adjustments, approvals, attendanceService,
                new CreditedDayLock(payroll, attendances), settingService, vacancyApplicationLookup, workerLookup,
                adminActorLookup, FestivalCalendarFixtures.none(Clock.fixed(now, IST)), Clock.fixed(now, IST),
                transactionManager);
    }

    // ---- fixtures ---------------------------------------------------------------------------------

    private static Instant at(LocalDate date, int hour, int minute) {
        return date.atTime(hour, minute).atZone(IST).toInstant();
    }

    /** {@code hour}:00 IST on {@code date}; null for a null date (see the note in {@link #setUp()}). */
    private static Instant hourOf(LocalDate date, int hour) {
        return date == null ? null : at(date, hour, 0);
    }

    /** The assignment as the vacancy module describes it: a 09:00-18:00 shift, Sunday off, employed since 1 Nov. */
    private VacancyAssignmentSummary assignment(UUID applicationId, VacancyType type) {
        return new VacancyAssignmentSummary(applicationId, vacancyId, workerId, companyId, true,
                at(LocalDate.of(2026, 11, 1), 10, 0), type, LocalTime.of(9, 0), LocalTime.of(18, 0),
                Set.of(DayOfWeek.SUNDAY), new BigDecimal("800.00"), true, null, null, null, false, false, null, null,
                null, LocalDate.of(2026, 11, 1), null, null, 60, false, null);
    }

    private VacancyAssignmentSummary dayShift() {
        return assignment(vacancyApplicationId, VacancyType.DAILY);
    }

    private VacancyAssignmentSummary pieceRate() {
        return assignment(vacancyApplicationId, VacancyType.PIECE_RATE);
    }

    /** {@link #dayShift()}'s assignment, no longer active: it ended at {@code endedAt} for {@code reason}. */
    private VacancyAssignmentSummary endedAt(Instant endedAt, AssignmentEndedReason reason) {
        return new VacancyAssignmentSummary(vacancyApplicationId, vacancyId, workerId, companyId, false,
                at(LocalDate.of(2026, 11, 1), 10, 0), VacancyType.DAILY, LocalTime.of(9, 0), LocalTime.of(18, 0),
                Set.of(DayOfWeek.SUNDAY), new BigDecimal("800.00"), true, null, null, null, false, false, null, null,
                null, LocalDate.of(2026, 11, 1), endedAt, reason, 60, false, null);
    }

    /** {@link #dayShift()}'s assignment, but with the worker accepted at {@code acceptedAt}. */
    private VacancyAssignmentSummary acceptedAt(Instant acceptedAt) {
        return new VacancyAssignmentSummary(vacancyApplicationId, vacancyId, workerId, companyId, true, acceptedAt,
                VacancyType.DAILY, LocalTime.of(9, 0), LocalTime.of(18, 0), Set.of(DayOfWeek.SUNDAY),
                new BigDecimal("800.00"), true, null, null, null, false, false, null, null, null,
                LocalDate.of(2026, 11, 1), null, null, 60, false, null);
    }

    /** {@code type}'s assignment as {@link #assignment} has it, ended at 20:00 on 30 Nov and its pay settled since. */
    private VacancyAssignmentSummary settled(UUID applicationId, VacancyType type) {
        return new VacancyAssignmentSummary(applicationId, vacancyId, workerId, companyId, false,
                at(LocalDate.of(2026, 11, 1), 10, 0), type, LocalTime.of(9, 0), LocalTime.of(18, 0),
                Set.of(DayOfWeek.SUNDAY), new BigDecimal("800.00"), true, null, null, null, false, false, null, null,
                null, LocalDate.of(2026, 11, 1), at(DAY, 20, 0), AssignmentEndedReason.COMPANY_REMOVAL, 60, false,
                at(TODAY, 9, 0));
    }

    /** The company's attendance setting in force: 15 minutes' grace, late arrivals and normal days Auto. */
    private AttendanceSettingView setting(ApprovalMode overtimeMode, ApprovalMode weekOffWorkMode) {
        return new AttendanceSettingView(companyId, 15, ApprovalMode.AUTO, overtimeMode, weekOffWorkMode,
                ApprovalMode.AUTO, null, false);
    }

    private static Attendance withId(Attendance row) {
        if (row.getId() == null) {
            ReflectionTestUtils.setField(row, "id", UUID.randomUUID());
        }
        return row;
    }

    /** A day the worker punched in for online (face-verified) at 09:00, not checked out. */
    private Attendance punchedIn(LocalDate date) {
        return withId(new Attendance(vacancyApplicationId, date, at(date, 9, 0), null, null, false, "device-1", true, 0.97));
    }

    /** A day punched in online at 09:00 and out at 18:00. */
    private Attendance punchedInAndOut(LocalDate date) {
        Attendance row = punchedIn(date);
        row.recordCheckOut(at(date, 18, 0), null, null, false, "device-1", true, 0.97, null);
        return row;
    }

    /** A day an admin entered by hand before this test ({@code checkOut} may be null). */
    private Attendance enteredEarlier(LocalDate date, Instant checkIn, Instant checkOut, Integer overtimeMinutes) {
        return withId(new Attendance(vacancyApplicationId, date, checkIn, checkOut, overtimeMinutes, recordedByAdminId,
                false));
    }

    /**
     * 30 Nov entered with a check-in only, flagged as a forgotten check-out (pre-filled at the 18:00 shift end) and
     * approved with the check-out moved to 17:00: the day stays capped at the shift end for ever.
     */
    private Attendance flaggedAndApproved() {
        Attendance flagged = enteredEarlier(DAY, at(DAY, 9, 0), null, null);
        flagged.markForgottenCheckout(at(DAY, 18, 0));
        flagged.editCheckOutAt(at(DAY, 17, 0));
        seed(AttendanceApproval.request(flagged.getId(), ApprovalSubject.FORGOTTEN_CHECKOUT, flaggingAdminId, EARLIER))
                .approve(approvingAdminId, EARLIER, null, null);
        return flagged;
    }

    /**
     * 30 Nov entered by hand with a check-in only (09:00), its entry still waiting for a decision, and then checked out
     * by face at 18:00: a face-verified check-out on a MANUAL row, which no manual entry may change (plan §18 AO-17).
     */
    private Attendance enteredThenCheckedOutByFace() {
        return enteredThenCheckedOutByFaceAt(at(DAY, 18, 0));
    }

    /** {@link #enteredThenCheckedOutByFace()} with the face check-out at {@code faceCheckOut}, to the second. */
    private Attendance enteredThenCheckedOutByFaceAt(Instant faceCheckOut) {
        Attendance row = enteredEarlier(DAY, at(DAY, 9, 0), null, null);
        seed(AttendanceApproval.manualEntry(row.getId(), recordedByAdminId, at(DAY, 9, 0), null, EARLIER));
        row.recordCheckOut(faceCheckOut, null, null, false, "device-1", true, 0.95, null);
        return row;
    }

    /**
     * 30 Nov entered with a check-in only, flagged as a forgotten check-out (pre-filled at the 18:00 shift end), then
     * its entry rejected, as {@code AttendanceApprovalService.reject} leaves such a day: absent with no times, the
     * entry REJECTED, the forgotten check-out still waiting cancelled, the day still flagged (plan §18 AO-5, AO-7).
     */
    private Attendance flaggedAndRejected() {
        Attendance row = enteredEarlier(DAY, at(DAY, 9, 0), null, null);
        AttendanceApproval entry = seed(AttendanceApproval.manualEntry(row.getId(), recordedByAdminId, at(DAY, 9, 0),
                null, EARLIER));
        row.markForgottenCheckout(at(DAY, 18, 0));
        AttendanceApproval forgotten = seed(AttendanceApproval.request(row.getId(), ApprovalSubject.FORGOTTEN_CHECKOUT,
                flaggingAdminId, EARLIER));
        entry.reject(approvingAdminId, EARLIER, "The worker was not on site.");
        row.rejectManualEntry(AttendanceStatus.ABSENT_UNEXCUSED);
        forgotten.supersede(EARLIER);
        return row;
    }

    /**
     * Sunday 29 Nov (the week-off) entered by hand, then its entry rejected, as
     * {@code AttendanceApprovalService.reject} leaves such a day (plan §18 AP-3): an unworked week-off without times,
     * the entry REJECTED.
     */
    private Attendance rejectedOnTheWeekOff() {
        Attendance row = enteredEarlier(SUNDAY, at(SUNDAY, 9, 0), at(SUNDAY, 18, 0), null);
        AttendanceApproval entry = seed(AttendanceApproval.manualEntry(row.getId(), recordedByAdminId, at(SUNDAY, 9, 0),
                at(SUNDAY, 18, 0), EARLIER));
        entry.reject(approvingAdminId, EARLIER, "The worker was not on site.");
        row.rejectManualEntry(AttendanceStatus.WEEK_OFF);
        return row;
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

    /** The refusal of an entry on a credited shift ({@code LockedEdit.ENTRY}), word for word. */
    private static String entryLocked(String date) {
        return "The shift of " + date + " is already credited to payroll, so its attendance is locked and can't be "
                + "entered again. Overtime or week-off work still waiting for a decision can be approved (overtime "
                + "with fewer minutes) or rejected; to change anything else, send a correction request for the day.";
    }

    /** The refusal of an entry on a week-off credited as a paid day off ({@code LockedEdit.ENTRY_PAID_DAY_OFF}). */
    private static String paidDayOffLocked(String date) {
        return "The week-off of " + date + " is already credited to payroll as a paid day off, so attendance can't be "
                + "entered for it. To record work on it, send a correction request for the day.";
    }

    /** The refusal of units on a credited shift ({@code LockedEdit.UNITS}), word for word. */
    private static String unitsLocked(String date) {
        return "The shift of " + date + " is already credited to payroll with its approved units, so units can't be "
                + "recorded again. To change the count, send a correction request for the day.";
    }

    /** {@code count} different assignment ids. */
    private static List<UUID> randomIds(int count) {
        return Stream.generate(UUID::randomUUID).limit(count).toList();
    }

    private void stubExistingRow(Attendance row) {
        when(attendances.findByVacancyApplicationIdAndAttendanceDateForUpdate(vacancyApplicationId, row.getAttendanceDate()))
                .thenReturn(Optional.of(row));
    }

    /** Saves a decision as the repository would (an id on first save), refusing a second current one per day and subject. */
    private AttendanceApproval store(AttendanceApproval decision) {
        if (decision.getId() == null) {
            ReflectionTestUtils.setField(decision, "id", UUID.randomUUID());
        }
        boolean secondCurrent = decision.isCurrent() && savedApprovals.stream().anyMatch(saved -> saved != decision
                && saved.isCurrent() && saved.getAttendanceId().equals(decision.getAttendanceId())
                && saved.getSubject() == decision.getSubject());
        if (secondCurrent) {
            throw new IllegalStateException("uq_attendance_approval_current: a second current " + decision.getSubject());
        }
        if (savedApprovals.stream().noneMatch(saved -> saved == decision)) {
            savedApprovals.add(decision);
        }
        return decision;
    }

    /** Puts a decision in the store before the code under test runs. */
    private AttendanceApproval seed(AttendanceApproval decision) {
        return store(decision);
    }

    /** The current decision of {@code subject} in the store, if any (every test but the bulk ones works on one day). */
    private Optional<AttendanceApproval> currentOf(ApprovalSubject subject) {
        return savedApprovals.stream().filter(d -> d.getSubject() == subject && d.isCurrent()).findFirst();
    }

    private AttendanceApproval current(ApprovalSubject subject) {
        return currentOf(subject).orElseThrow(() -> new AssertionError("No current " + subject + " decision was saved"));
    }

    // =================================================================================================
    // recordManualAttendance - the rules
    // =================================================================================================

    @Test
    void recordManualAttendance_whenCheckInAtNull_throwsValidationException() {
        assertThatThrownBy(() -> service().recordManualAttendance(vacancyApplicationId, DAY, null, null, recordedByAdminId))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("checkInAt");
    }

    @Test
    void recordManualAttendance_whenAttendanceDateNull_throwsValidationException() {
        assertThatThrownBy(() -> service().recordManualAttendance(vacancyApplicationId, null, at(DAY, 9, 0), null,
                recordedByAdminId))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("attendanceDate");
    }

    @Test
    void recordManualAttendance_whenCheckOutBeforeCheckIn_throwsValidationException() {
        assertThatThrownBy(() -> service().recordManualAttendance(vacancyApplicationId, DAY, at(DAY, 10, 0), at(DAY, 9, 0),
                recordedByAdminId))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("checkOutAt cannot be before checkInAt");
        verify(attendances, never()).save(any());
    }

    @Test
    void recordManualAttendance_whenCheckInStillToCome_throwsValidationException() {
        assertThatThrownBy(() -> service().recordManualAttendance(vacancyApplicationId, TODAY, NOW.plusSeconds(60), null,
                recordedByAdminId))
                .isInstanceOf(ValidationException.class)
                .hasMessage("Attendance can't be recorded for a time still to come.");
        verify(vacancyApplicationLookup, never()).get(any());
        verify(attendances, never()).save(any());
    }

    @Test
    void recordManualAttendance_whenCheckOutStillToCome_throwsValidationException() {
        // Today's shift ends at 18:00, six hours from now.
        assertThatThrownBy(() -> service().recordManualAttendance(vacancyApplicationId, TODAY, at(TODAY, 9, 0),
                at(TODAY, 18, 0), recordedByAdminId))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("still to come");
        verify(attendances, never()).save(any());
    }

    @Test
    void recordManualAttendance_whenVacancyApplicationNotFound_throwsResourceNotFound() {
        when(vacancyApplicationLookup.get(vacancyApplicationId))
                .thenThrow(new ResourceNotFoundException("Vacancy application not found"));

        assertThatThrownBy(() -> service().recordManualAttendance(vacancyApplicationId, DAY, at(DAY, 9, 0), null,
                recordedByAdminId))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(attendances, never()).save(any());
    }

    @Test
    void recordManualAttendance_whenNotEmployedOnTheDate_throwsBusinessRuleException() {
        doThrow(new BusinessRuleException("The shift of 30 Nov 2026 is outside this assignment's working days "
                + "(1 Dec 2026 onwards).")).when(attendanceService).requireEmployedOn(any(), eq(DAY));

        assertThatThrownBy(() -> service().recordManualAttendance(vacancyApplicationId, DAY, at(DAY, 9, 0), at(DAY, 18, 0),
                recordedByAdminId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("outside this assignment's working days");
        verify(attendances, never()).save(any());
        assertThat(savedApprovals).isEmpty();
    }

    @Test
    void recordManualAttendance_whenCheckInOutsideTheShiftsCheckInWindow_throwsBusinessRuleException() {
        // AN-1: the window runs from the earliest check-in up to the shift end, so 18:30 is too late for 30 Nov's shift.
        when(attendanceService.inCheckInWindow(any(), eq(DAY), eq(at(DAY, 18, 30)))).thenReturn(false);
        when(attendanceService.checkInWindowText(any(), eq(DAY))).thenReturn("07:00 on 30 Nov 2026 to 18:00 on 30 Nov 2026");

        assertThatThrownBy(() -> service().recordManualAttendance(vacancyApplicationId, DAY, at(DAY, 18, 30),
                at(DAY, 20, 0), recordedByAdminId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("The check-in must be inside the check-in window of the shift of 30 Nov 2026 "
                        + "(07:00 on 30 Nov 2026 to 18:00 on 30 Nov 2026).");
        verify(attendances, never()).save(any());
        assertThat(savedApprovals).isEmpty();
    }

    @Test
    void recordManualAttendance_overAFaceVerifiedCheckIn_isRefused() {
        Attendance punched = punchedIn(DAY);
        stubExistingRow(punched);

        assertThatThrownBy(() -> service().recordManualAttendance(vacancyApplicationId, DAY, at(DAY, 9, 0), at(DAY, 18, 0),
                recordedByAdminId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("face-verified check-in, which a manual entry can't replace")
                .hasMessageContaining("flag a forgotten check-out instead");
        assertThat(punched.getEntryMethod()).isEqualTo(EntryMethod.ONLINE_PUNCH);
        assertThat(punched.getCheckOutAt()).isNull();
        verify(attendances, never()).save(any());
    }

    @ParameterizedTest
    @ValueSource(ints = {17, 19})
    void recordManualAttendance_changingAFaceVerifiedCheckOut_isRefused(int checkOutHour) {
        // Plan §18 AO-17: a face check-out is evidence, like a face check-in; no other time replaces it, earlier or
        // later.
        Attendance day = enteredThenCheckedOutByFace();
        AttendanceApproval pendingEntry = current(ApprovalSubject.MANUAL_ENTRY);
        stubExistingRow(day);

        assertThatThrownBy(() -> service().recordManualAttendance(vacancyApplicationId, DAY, at(DAY, 9, 0),
                at(DAY, checkOutHour, 0), recordedByAdminId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("This day's check-out (18:00 on 30 Nov 2026) was face-verified, which a manual entry can't "
                        + "replace; leave the check-out out to keep it.");
        assertThat(day.getCheckOutAt()).isEqualTo(at(DAY, 18, 0));
        assertThat(day.getCheckOutFaceVerified()).isTrue();
        verify(attendances, never()).save(any());
        // No decision opened: the entry already waiting is still the day's current one.
        assertThat(savedApprovals).containsExactly(pendingEntry);
        assertThat(pendingEntry.isCurrent()).isTrue();
        assertThat(pendingEntry.isPending()).isTrue();
    }

    @Test
    void recordManualAttendance_faceVerifiedCheckOut_enteredAgainWithTheSameTime_isAccepted() {
        Attendance day = enteredThenCheckedOutByFace();
        stubExistingRow(day);

        // The check-in corrected to 09:15; the check-out given as the face punch recorded it.
        service().recordManualAttendance(vacancyApplicationId, DAY, at(DAY, 9, 15), at(DAY, 18, 0), recordedByAdminId);

        verify(attendances).save(day);
        assertThat(day.getCheckInAt()).isEqualTo(at(DAY, 9, 15));
        assertThat(day.getCheckOutAt()).isEqualTo(at(DAY, 18, 0));
        assertThat(day.getCheckOutFaceVerified()).isTrue();
        AttendanceApproval entry = current(ApprovalSubject.MANUAL_ENTRY);
        assertThat(entry.getStatus()).isEqualTo(ApprovalStatus.PENDING);
        assertThat(entry.getEnteredCheckInAt()).isEqualTo(at(DAY, 9, 15));
        assertThat(entry.getEnteredCheckOutAt()).isEqualTo(at(DAY, 18, 0));
    }

    @Test
    void recordManualAttendance_faceVerifiedCheckOut_reEntryWithoutCheckOut_keepsTheFaceCheckOut() {
        // Plan §18 AO-17: how such a day's check-in is corrected, as its entry can't be rejected.
        Attendance day = enteredThenCheckedOutByFace();
        AttendanceApproval oldEntry = current(ApprovalSubject.MANUAL_ENTRY);
        stubExistingRow(day);

        // 30 Nov's cut-off has passed, but the day keeps its check-out, so the entry doesn't leave it open.
        AttendanceDetailView result = service().recordManualAttendance(vacancyApplicationId, DAY, at(DAY, 9, 15), null,
                recordedByAdminId);

        assertThat(result.row().checkInAt()).isEqualTo(at(DAY, 9, 15));
        assertThat(result.row().checkOutAt()).isEqualTo(at(DAY, 18, 0));
        assertThat(day.getCheckOutFaceVerified()).isTrue();
        assertThat(day.getCheckOutFaceScore()).isEqualTo(0.95);
        verify(attendanceService).recordedOvertimeMinutes(at(DAY, 9, 15), at(DAY, 18, 0), DAY, dayShift());
        assertThat(oldEntry.getStatus()).isEqualTo(ApprovalStatus.CANCELLED);
        AttendanceApproval entry = current(ApprovalSubject.MANUAL_ENTRY);
        assertThat(entry.getStatus()).isEqualTo(ApprovalStatus.PENDING);
        assertThat(entry.getEnteredCheckInAt()).isEqualTo(at(DAY, 9, 15));
        assertThat(entry.getEnteredCheckOutAt()).isEqualTo(at(DAY, 18, 0)); // the face check-out the day kept
    }

    @Test
    void recordManualAttendance_faceVerifiedCheckOut_sentBackToTheMinute_keepsTheExactPunch() {
        // The app shows times to the minute, so an admin correcting the check-in sends the face check-out back as
        // 18:00 when the punch was at 18:00:37: the same check-out, kept to the second (plan §18 AO-17).
        Instant facePunch = at(DAY, 18, 0).plusSeconds(37);
        Attendance day = enteredThenCheckedOutByFaceAt(facePunch);
        stubExistingRow(day);

        AttendanceDetailView result = service().recordManualAttendance(vacancyApplicationId, DAY, at(DAY, 9, 15),
                at(DAY, 18, 0), recordedByAdminId);

        assertThat(result.row().checkInAt()).isEqualTo(at(DAY, 9, 15));
        assertThat(day.getCheckOutAt()).isEqualTo(facePunch);
        assertThat(day.getCheckOutFaceVerified()).isTrue();
        verify(attendanceService).recordedOvertimeMinutes(at(DAY, 9, 15), facePunch, DAY, dayShift());
        AttendanceApproval entry = current(ApprovalSubject.MANUAL_ENTRY);
        assertThat(entry.getStatus()).isEqualTo(ApprovalStatus.PENDING);
        assertThat(entry.getEnteredCheckOutAt()).isEqualTo(facePunch);
    }

    @Test
    void recordManualAttendance_faceVerifiedCheckOut_sentAsTheNextMinute_isRefused() {
        Attendance day = enteredThenCheckedOutByFaceAt(at(DAY, 18, 0).plusSeconds(37));
        stubExistingRow(day);

        assertThatThrownBy(() -> service().recordManualAttendance(vacancyApplicationId, DAY, at(DAY, 9, 15),
                at(DAY, 18, 1), recordedByAdminId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("This day's check-out (18:00 on 30 Nov 2026) was face-verified, which a manual entry can't "
                        + "replace; leave the check-out out to keep it.");
        assertThat(day.getCheckOutAt()).isEqualTo(at(DAY, 18, 0).plusSeconds(37));
        verify(attendances, never()).save(any());
    }

    @Test
    void recordManualAttendance_checkInAfterTheFaceVerifiedCheckOut_isRefused_namingTheFaceCheckOut() {
        // The worker checked out by face at 12:00; a corrected check-in of 13:00 can't be right. "Enter the check-out
        // time too" would be wrong advice here: a face check-out can't be changed.
        Attendance day = enteredThenCheckedOutByFaceAt(at(DAY, 12, 0));
        stubExistingRow(day);

        assertThatThrownBy(() -> service().recordManualAttendance(vacancyApplicationId, DAY, at(DAY, 13, 0), null,
                recordedByAdminId))
                .isInstanceOf(ValidationException.class)
                .hasMessage("This day's face-verified check-out (12:00 on 30 Nov 2026) is before this check-in; enter "
                        + "a check-in before it.");
        assertThat(day.getCheckInAt()).isEqualTo(at(DAY, 9, 0));
        verify(attendances, never()).save(any());
    }

    @Test
    void recordManualAttendance_whileTheDaysForgottenCheckoutWaitsForADecision_isRefused() {
        // Entered with a check-in only, then flagged as a forgotten check-out; nobody has decided the flag yet.
        Attendance flagged = enteredEarlier(DAY, at(DAY, 9, 0), null, null);
        flagged.markForgottenCheckout(at(DAY, 18, 0));
        AttendanceApproval forgotten = seed(AttendanceApproval.request(flagged.getId(), ApprovalSubject.FORGOTTEN_CHECKOUT,
                flaggingAdminId, EARLIER));
        stubExistingRow(flagged);

        assertThatThrownBy(() -> service().recordManualAttendance(vacancyApplicationId, DAY, at(DAY, 9, 0), at(DAY, 17, 0),
                recordedByAdminId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("This day's forgotten check-out is waiting for a decision; decide it first.");
        assertThat(forgotten.isPending()).isTrue();
        assertThat(forgotten.isCurrent()).isTrue();
        assertThat(savedApprovals).containsExactly(forgotten);
        verify(attendances, never()).save(any());
    }

    @Test
    void recordManualAttendance_flaggedDay_checkOutLaterThanTheShiftEnd_isRefused() {
        Attendance flagged = flaggedAndApproved();
        stubExistingRow(flagged);

        assertThatThrownBy(() -> service().recordManualAttendance(vacancyApplicationId, DAY, at(DAY, 9, 0), at(DAY, 18, 1),
                recordedByAdminId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("This day was a forgotten check-out, so its check-out can't be later than the shift end "
                        + "(18:00 on 30 Nov 2026).");
        assertThat(flagged.getCheckOutAt()).isEqualTo(at(DAY, 17, 0));
        verify(attendances, never()).save(any());
    }

    @Test
    void recordManualAttendance_flaggedDay_checkOutAtTheShiftEnd_isAccepted() {
        Attendance flagged = flaggedAndApproved();
        stubExistingRow(flagged);

        service().recordManualAttendance(vacancyApplicationId, DAY, at(DAY, 9, 0), at(DAY, 18, 0), recordedByAdminId);

        assertThat(flagged.getCheckOutAt()).isEqualTo(at(DAY, 18, 0));
        assertThat(flagged.getEntryMethod()).isEqualTo(EntryMethod.MANUAL);
        assertThat(flagged.isCheckOutPrefilled()).isTrue(); // a permanent fact: the day stays capped at the shift end
        verify(attendances).save(flagged);
    }

    @Test
    void recordManualAttendance_flaggedDayAfterARejectedEntry_withoutCheckOut_isRefused() {
        Attendance rejected = flaggedAndRejected();
        // Plan §18 AO-7: the rejection cleared the day's times but kept its flag.
        assertThat(rejected.isCheckOutPrefilled()).isTrue();
        assertThat(rejected.getCheckOutAt()).isNull();
        AttendanceApproval rejectedEntry = current(ApprovalSubject.MANUAL_ENTRY);
        stubExistingRow(rejected);
        // The same evening: 30 Nov's shift has ended but takes a check-out until 22:00, so only the flag stops the day
        // being left open again, where a face check-out could later record overtime past the shift end.
        Instant thatEvening = at(DAY, 20, 0);

        assertThatThrownBy(() -> serviceAt(thatEvening).recordManualAttendance(vacancyApplicationId, DAY, at(DAY, 9, 0),
                null, recordedByAdminId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("This day was a forgotten check-out, so it can't be left open again; enter its check-out "
                        + "time too (no later than the shift end, 18:00 on 30 Nov 2026).");
        assertThat(rejected.getStatus()).isEqualTo(AttendanceStatus.ABSENT_UNEXCUSED);
        assertThat(rejected.getCheckInAt()).isNull();
        verify(attendances, never()).save(any());
        assertThat(current(ApprovalSubject.MANUAL_ENTRY)).isSameAs(rejectedEntry);
        assertThat(savedApprovals).hasSize(2);
    }

    @Test
    void recordManualAttendance_flaggedDayAfterARejectedEntry_checkOutAtTheShiftEnd_isAccepted() {
        Attendance rejected = flaggedAndRejected();
        AttendanceApproval rejectedEntry = current(ApprovalSubject.MANUAL_ENTRY);
        stubExistingRow(rejected);

        AttendanceDetailView result = service().recordManualAttendance(vacancyApplicationId, DAY, at(DAY, 9, 0),
                at(DAY, 18, 0), recordedByAdminId);

        verify(attendances).save(rejected);
        assertThat(result.row().status()).isEqualTo(AttendanceStatus.PRESENT);
        assertThat(result.row().checkInAt()).isEqualTo(at(DAY, 9, 0));
        assertThat(result.row().checkOutAt()).isEqualTo(at(DAY, 18, 0));
        assertThat(result.row().checkOutPrefilled()).isTrue(); // still flagged: capped at the shift end for ever
        assertThat(rejectedEntry.getStatus()).isEqualTo(ApprovalStatus.REJECTED); // kept as history
        assertThat(rejectedEntry.getSupersededAt()).isEqualTo(NOW);
        AttendanceApproval entry = current(ApprovalSubject.MANUAL_ENTRY);
        assertThat(entry.getStatus()).isEqualTo(ApprovalStatus.PENDING);
        assertThat(entry.getEnteredCheckOutAt()).isEqualTo(at(DAY, 18, 0));
    }

    @Test
    void recordManualAttendance_flaggedDayAfterARejectedEntry_checkOutLaterThanTheShiftEnd_isRefused() {
        Attendance rejected = flaggedAndRejected();
        stubExistingRow(rejected);

        assertThatThrownBy(() -> service().recordManualAttendance(vacancyApplicationId, DAY, at(DAY, 9, 0),
                at(DAY, 18, 30), recordedByAdminId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("This day was a forgotten check-out, so its check-out can't be later than the shift end "
                        + "(18:00 on 30 Nov 2026).");
        assertThat(rejected.getStatus()).isEqualTo(AttendanceStatus.ABSENT_UNEXCUSED);
        verify(attendances, never()).save(any());
    }

    @Test
    void recordManualAttendance_checkOutOnFileBeforeTheNewCheckIn_isRefused() {
        Attendance earlier = enteredEarlier(DAY, at(DAY, 9, 0), at(DAY, 12, 0), null);
        stubExistingRow(earlier);

        assertThatThrownBy(() -> service().recordManualAttendance(vacancyApplicationId, DAY, at(DAY, 13, 0), null,
                recordedByAdminId))
                .isInstanceOf(ValidationException.class)
                .hasMessage("The check-out on file (12:00 on 30 Nov 2026) is before this check-in; enter the check-out "
                        + "time too.");
        verify(attendances, never()).save(any());
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 9})
    void recordManualAttendance_checkInAtOrAfterTheAssignmentEnded_isRefused(int endedAtHour) {
        // An auto-exit recorded at 00:15, or a removal at 09:00 sharp, ends the assignment before a 09:00 check-in on
        // the same date: the date is still an employed day, but nobody works after the ending (plan §18 AO-18).
        Instant endedAt = at(DAY, endedAtHour, endedAtHour == 0 ? 15 : 0);
        when(vacancyApplicationLookup.get(vacancyApplicationId))
                .thenReturn(endedAt(endedAt, AssignmentEndedReason.AUTO_EXIT_ABSENCE));

        assertThatThrownBy(() -> service().recordManualAttendance(vacancyApplicationId, DAY, at(DAY, 9, 0),
                at(DAY, 18, 0), recordedByAdminId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("The assignment ended at " + TIME_TEXT.format(endedAt.atZone(IST)) + ", so a check-in at "
                        + "09:00 on 30 Nov 2026 can't be recorded: attendance must start before the ending.");
        verify(attendances, never()).save(any());
        assertThat(savedApprovals).isEmpty();
    }

    @Test
    void recordManualAttendance_checkInBeforeTheAssignmentEnded_isAccepted() {
        // Removed at 17:00 after working since 09:00: that day is still recorded.
        when(vacancyApplicationLookup.get(vacancyApplicationId))
                .thenReturn(endedAt(at(DAY, 17, 0), AssignmentEndedReason.COMPANY_REMOVAL));

        AttendanceDetailView result = service().recordManualAttendance(vacancyApplicationId, DAY, at(DAY, 9, 0),
                at(DAY, 17, 0), recordedByAdminId);

        assertThat(result.row().checkInAt()).isEqualTo(at(DAY, 9, 0));
        assertThat(result.row().checkOutAt()).isEqualTo(at(DAY, 17, 0));
        assertThat(current(ApprovalSubject.MANUAL_ENTRY).getStatus()).isEqualTo(ApprovalStatus.PENDING);
    }

    // ---- plan §18 AO-Q3: an ended assignment takes no check-out after its ending, and no day is left open ----

    /** The ending cap AttendanceService works out for the day (tested there): stubbed for one ended assignment. */
    private void stubEndingCap(LocalDate date, Instant cap) {
        when(attendanceService.endingCap(eq(date), any())).thenReturn(cap);
    }

    @Test
    void recordManualAttendance_checkOutAfterTheAssignmentEnded_isRefused() {
        // Removed at 14:00 after working since 09:00: the day's check-out can't be after the removal.
        when(vacancyApplicationLookup.get(vacancyApplicationId))
                .thenReturn(endedAt(at(DAY, 14, 0), AssignmentEndedReason.COMPANY_REMOVAL));
        stubEndingCap(DAY, at(DAY, 14, 0));

        assertThatThrownBy(() -> service().recordManualAttendance(vacancyApplicationId, DAY, at(DAY, 9, 0),
                at(DAY, 15, 0), recordedByAdminId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("The assignment ended at 14:00 on 30 Nov 2026, so a check-out at 15:00 on 30 Nov 2026 "
                        + "can't be recorded: attendance must end by the ending.");
        verify(attendances, never()).save(any());
        assertThat(savedApprovals).isEmpty();
    }

    @Test
    void recordManualAttendance_checkOutAtTheMomentTheAssignmentEnded_isAccepted() {
        when(vacancyApplicationLookup.get(vacancyApplicationId))
                .thenReturn(endedAt(at(DAY, 14, 0), AssignmentEndedReason.COMPANY_REMOVAL));
        stubEndingCap(DAY, at(DAY, 14, 0));

        AttendanceDetailView result = service().recordManualAttendance(vacancyApplicationId, DAY, at(DAY, 9, 0),
                at(DAY, 14, 0), recordedByAdminId);

        assertThat(result.row().checkOutAt()).isEqualTo(at(DAY, 14, 0));
        assertThat(current(ApprovalSubject.MANUAL_ENTRY).getStatus()).isEqualTo(ApprovalStatus.PENDING);
    }

    @Test
    void recordManualAttendance_afterAnExtensionClash_theCheckOutMayRunToTheShiftEnd_butNoLater() {
        // An extension clash ended the assignment at 11:00, but the worker keeps the old end date and finishes the
        // shift: the day's check-out may be as late as its 18:00 shift end, the cap AttendanceService.endingCap gives.
        when(vacancyApplicationLookup.get(vacancyApplicationId))
                .thenReturn(endedAt(at(DAY, 11, 0), AssignmentEndedReason.EXTENSION_CONFLICT));
        stubEndingCap(DAY, at(DAY, 18, 0));

        assertThatThrownBy(() -> service().recordManualAttendance(vacancyApplicationId, DAY, at(DAY, 9, 0),
                at(DAY, 18, 30), recordedByAdminId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("The assignment ended at 11:00 on 30 Nov 2026 (an extension clash), so this day's check-out "
                        + "can be at most its shift end (18:00 on 30 Nov 2026); a check-out at 18:30 on 30 Nov 2026 "
                        + "can't be recorded.");
        verify(attendances, never()).save(any());

        AttendanceDetailView result = service().recordManualAttendance(vacancyApplicationId, DAY, at(DAY, 9, 0),
                at(DAY, 18, 0), recordedByAdminId);

        assertThat(result.row().checkOutAt()).isEqualTo(at(DAY, 18, 0));
    }

    @Test
    void recordManualAttendance_withoutCheckOut_onAnEndedAssignment_isRefused_theDayCantBeLeftOpen() {
        // Removed at 10:00 today: today's shift would still take a check-out until 22:00, but an ended assignment takes
        // no more check-outs, so a day left open would never close.
        when(vacancyApplicationLookup.get(vacancyApplicationId))
                .thenReturn(endedAt(at(TODAY, 10, 0), AssignmentEndedReason.COMPANY_REMOVAL));

        assertThatThrownBy(() -> service().recordManualAttendance(vacancyApplicationId, TODAY, at(TODAY, 9, 0), null,
                recordedByAdminId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("The assignment ended at 10:00 on 1 Dec 2026, so this day can't be left open; enter its "
                        + "check-out time too.");
        verify(attendances, never()).save(any());
        assertThat(savedApprovals).isEmpty();
    }

    @Test
    void recordManualAttendance_flaggedDayOfAnEndedAssignment_isCappedAtTheEnding_namingIt() {
        // 30 Nov flagged as a forgotten check-out, its entry then rejected (flaggedAndRejected), on an assignment removed
        // at 14:00: the day's forgotten check-out limit is the removal (AttendanceService.forgottenCheckoutLimit).
        Attendance rejected = flaggedAndRejected();
        stubExistingRow(rejected);
        when(vacancyApplicationLookup.get(vacancyApplicationId))
                .thenReturn(endedAt(at(DAY, 14, 0), AssignmentEndedReason.COMPANY_REMOVAL));
        when(attendanceService.forgottenCheckoutLimit(eq(DAY), any()))
                .thenReturn(new ForgottenCheckoutLimit(at(DAY, 14, 0), true));
        stubEndingCap(DAY, at(DAY, 14, 0));

        assertThatThrownBy(() -> service().recordManualAttendance(vacancyApplicationId, DAY, at(DAY, 9, 0), null,
                recordedByAdminId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("This day was a forgotten check-out, so it can't be left open again; enter its check-out "
                        + "time too (no later than the moment the assignment ended, 14:00 on 30 Nov 2026).");
        assertThatThrownBy(() -> service().recordManualAttendance(vacancyApplicationId, DAY, at(DAY, 9, 0),
                at(DAY, 15, 0), recordedByAdminId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("This day was a forgotten check-out, so its check-out can't be later than the moment the "
                        + "assignment ended (14:00 on 30 Nov 2026).");
        verify(attendances, never()).save(any());

        AttendanceDetailView result = service().recordManualAttendance(vacancyApplicationId, DAY, at(DAY, 9, 0),
                at(DAY, 14, 0), recordedByAdminId);

        assertThat(result.row().checkOutAt()).isEqualTo(at(DAY, 14, 0));
        assertThat(result.row().checkOutPrefilled()).isTrue();
    }

    @Test
    void recordManualAttendance_checkInBeforeTheWorkerWasAccepted_isRefused() {
        // Accepted at 17:30 on 30 Nov, before that day's 18:00 shift end: 30 Nov is their day 1, but nobody works before
        // they were accepted (plan §18 AO-Q4).
        when(vacancyApplicationLookup.get(vacancyApplicationId)).thenReturn(acceptedAt(at(DAY, 17, 30)));

        assertThatThrownBy(() -> service().recordManualAttendance(vacancyApplicationId, DAY, at(DAY, 9, 0),
                at(DAY, 18, 0), recordedByAdminId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("The worker was accepted at 17:30 on 30 Nov 2026, so a check-in at 09:00 on 30 Nov 2026 "
                        + "can't be recorded: attendance must start after the acceptance.");
        verify(attendances, never()).save(any());
        assertThat(savedApprovals).isEmpty();
    }

    @Test
    void recordManualAttendance_checkInInTheMinuteOfTheAcceptance_isAccepted_aMinuteEarlierIsNot() {
        // Read to the minute, as the app shows both: accepted at 17:30:40, a check-in typed as 17:30 is not before it.
        Instant acceptedAt = at(DAY, 17, 30).plusSeconds(40);
        when(vacancyApplicationLookup.get(vacancyApplicationId)).thenReturn(acceptedAt(acceptedAt));

        assertThatThrownBy(() -> service().recordManualAttendance(vacancyApplicationId, DAY, at(DAY, 17, 29),
                at(DAY, 17, 59), recordedByAdminId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("The worker was accepted at 17:30 on 30 Nov 2026, so a check-in at 17:29 on 30 Nov 2026 "
                        + "can't be recorded: attendance must start after the acceptance.");

        AttendanceDetailView result = service().recordManualAttendance(vacancyApplicationId, DAY, at(DAY, 17, 30),
                at(DAY, 17, 59), recordedByAdminId);

        assertThat(result.row().checkInAt()).isEqualTo(at(DAY, 17, 30));
    }

    @Test
    void recordManualAttendance_noCheckOut_whileAnotherDayIsOpen_isRefused() {
        when(attendances.existsOpenCheckInOnOtherDate(vacancyApplicationId, TODAY)).thenReturn(true);

        assertThatThrownBy(() -> service().recordManualAttendance(vacancyApplicationId, TODAY, at(TODAY, 9, 0), null,
                recordedByAdminId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("still checked in on another day");
        verify(attendances, never()).save(any());
    }

    @Test
    void recordManualAttendance_checkOutAtTheCutOff_isRefused_theLimitAPunchHas() {
        // 30 Nov's shift stopped taking a check-out at 22:00 (18:00 + the 4-hour cut-off), plan §18 AO-15.
        assertThatThrownBy(() -> service().recordManualAttendance(vacancyApplicationId, DAY, at(DAY, 9, 0),
                at(DAY, 22, 0), recordedByAdminId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("The check-out must be before the shift of 30 Nov 2026 stops taking check-outs "
                        + "(22:00 on 30 Nov 2026), the same limit a punch has.");
        verify(attendances, never()).save(any());
    }

    @Test
    void recordManualAttendance_aMistypedNextMorningCheckOut_isRefused() {
        assertThatThrownBy(() -> service().recordManualAttendance(vacancyApplicationId, DAY, at(DAY, 9, 0),
                at(TODAY, 6, 0), recordedByAdminId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("stops taking check-outs");
        verify(attendances, never()).save(any());
    }

    @Test
    void recordManualAttendance_checkOutJustBeforeTheCutOff_isAccepted() {
        AttendanceDetailView result = service().recordManualAttendance(vacancyApplicationId, DAY, at(DAY, 9, 0),
                at(DAY, 21, 59), recordedByAdminId);

        assertThat(result.row().checkOutAt()).isEqualTo(at(DAY, 21, 59));
        assertThat(current(ApprovalSubject.MANUAL_ENTRY).getEnteredCheckOutAt()).isEqualTo(at(DAY, 21, 59));
    }

    /**
     * Plan §18 AO-Q1: an entry's check-out limit is the day's check-out closing time as {@link AttendanceService} works
     * it out for the entry's date and assignment - here 21:00, as when a 12-hour earliest check-in opens the next
     * date's window before the cut-off (22:00).
     */
    @Test
    void recordManualAttendance_checkOutLimit_isTheDaysCheckOutClosingTime_forThatDateAndAssignment() {
        when(attendanceService.checkOutClosesAt(eq(DAY), any())).thenReturn(at(DAY, 21, 0));

        assertThatThrownBy(() -> service().recordManualAttendance(vacancyApplicationId, DAY, at(DAY, 9, 0),
                at(DAY, 21, 0), recordedByAdminId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("The check-out must be before the shift of 30 Nov 2026 stops taking check-outs "
                        + "(21:00 on 30 Nov 2026), the same limit a punch has.");
        AttendanceDetailView result = service().recordManualAttendance(vacancyApplicationId, DAY, at(DAY, 9, 0),
                at(DAY, 20, 59), recordedByAdminId);

        assertThat(result.row().checkOutAt()).isEqualTo(at(DAY, 20, 59));
        verify(attendanceService, times(2)).checkOutClosesAt(DAY, dayShift());
    }

    /**
     * Plan §18 AO-Q1 (review fix): a day can close AT its shift end - a 24-hour shift, or a long one whose next
     * check-in opens by then. An entry still takes that shift end, the full shift, as a forgotten check-out pre-filled
     * there would; a minute later is refused, naming the shift end.
     */
    @Test
    void recordManualAttendance_onADayThatClosesAtItsShiftEnd_theShiftEndIsAccepted_aMinuteLaterIsRefused() {
        // A 24-hour shift from 08:00: 30 Nov's shift ends, and stops taking check-outs, at 08:00 on 1 Dec.
        when(attendanceService.shiftEndAt(eq(DAY), any())).thenReturn(at(TODAY, 8, 0));
        when(attendanceService.checkOutClosesAt(eq(DAY), any())).thenReturn(at(TODAY, 8, 0));

        assertThatThrownBy(() -> service().recordManualAttendance(vacancyApplicationId, DAY, at(DAY, 8, 0),
                at(TODAY, 8, 1), recordedByAdminId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("The check-out can be at most the shift end (08:00 on 1 Dec 2026): the shift of 30 Nov 2026 "
                        + "stops taking check-outs at its end, the same limit a punch has.");
        verify(attendances, never()).save(any());

        AttendanceDetailView result = service().recordManualAttendance(vacancyApplicationId, DAY, at(DAY, 8, 0),
                at(TODAY, 8, 0), recordedByAdminId);

        assertThat(result.row().checkOutAt()).isEqualTo(at(TODAY, 8, 0));
        assertThat(current(ApprovalSubject.MANUAL_ENTRY).getEnteredCheckOutAt()).isEqualTo(at(TODAY, 8, 0));
    }

    /**
     * Plan §18 AO-Q3 (review fix): on an ended assignment, a check-out past both the ending's cap and the day's
     * closing time is refused naming the cap - the limit that binds - not the later closing time. An ending after
     * the closing time leaves the closing time binding.
     */
    @Test
    void recordManualAttendance_checkOutPastTheClosingTime_onAnEndedAssignment_namesTheLimitThatBinds() {
        // Removed at 14:00: 30 Nov's check-out closes at 22:00, but the removal comes first.
        when(vacancyApplicationLookup.get(vacancyApplicationId))
                .thenReturn(endedAt(at(DAY, 14, 0), AssignmentEndedReason.COMPANY_REMOVAL));
        stubEndingCap(DAY, at(DAY, 14, 0));

        assertThatThrownBy(() -> service().recordManualAttendance(vacancyApplicationId, DAY, at(DAY, 9, 0),
                at(DAY, 22, 30), recordedByAdminId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("The assignment ended at 14:00 on 30 Nov 2026, so a check-out at 22:30 on 30 Nov 2026 "
                        + "can't be recorded: attendance must end by the ending.");

        // An extension clash at 11:00 caps the day at its 18:00 shift end.
        when(vacancyApplicationLookup.get(vacancyApplicationId))
                .thenReturn(endedAt(at(DAY, 11, 0), AssignmentEndedReason.EXTENSION_CONFLICT));
        stubEndingCap(DAY, at(DAY, 18, 0));

        assertThatThrownBy(() -> service().recordManualAttendance(vacancyApplicationId, DAY, at(DAY, 9, 0),
                at(DAY, 22, 30), recordedByAdminId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("The assignment ended at 11:00 on 30 Nov 2026 (an extension clash), so this day's check-out "
                        + "can be at most its shift end (18:00 on 30 Nov 2026); a check-out at 22:30 on 30 Nov 2026 "
                        + "can't be recorded.");

        // Removed at 10:00 the next morning: for 30 Nov the closing time binds.
        when(vacancyApplicationLookup.get(vacancyApplicationId))
                .thenReturn(endedAt(at(TODAY, 10, 0), AssignmentEndedReason.COMPANY_REMOVAL));
        stubEndingCap(DAY, at(TODAY, 10, 0));

        assertThatThrownBy(() -> service().recordManualAttendance(vacancyApplicationId, DAY, at(DAY, 9, 0),
                at(DAY, 22, 30), recordedByAdminId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("The check-out must be before the shift of 30 Nov 2026 stops taking check-outs "
                        + "(22:00 on 30 Nov 2026), the same limit a punch has.");
        verify(attendances, never()).save(any());
        assertThat(savedApprovals).isEmpty();
    }

    @Test
    void recordManualAttendance_noCheckOut_afterTheDaysCutOff_isRefused() {
        // 30 Nov's shift ended at 18:00 and stopped taking a check-out at 22:00; it is now 12:00 on 1 Dec.
        assertThatThrownBy(() -> service().recordManualAttendance(vacancyApplicationId, DAY, at(DAY, 9, 0), null,
                recordedByAdminId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("The shift of 30 Nov 2026 no longer takes a check-out (it closed at 22:00 on 30 Nov 2026); "
                        + "enter the check-out time too.");
        verify(attendances, never()).save(any());
    }

    @Test
    void recordManualAttendance_noCheckOut_exactlyAtTheCutOff_isRefused() {
        when(attendanceService.checkOutClosesAt(eq(TODAY), any())).thenReturn(NOW);

        assertThatThrownBy(() -> service().recordManualAttendance(vacancyApplicationId, TODAY, at(TODAY, 9, 0), null,
                recordedByAdminId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("no longer takes a check-out");
        verify(attendances, never()).save(any());
    }

    @Test
    void recordManualAttendance_noCheckOut_beforeTheCutOff_leavesTheDayOpen() {
        // Today's shift takes its check-out until 22:00, so the worker may stay checked in.
        AttendanceDetailView result = service().recordManualAttendance(vacancyApplicationId, TODAY, at(TODAY, 9, 0), null,
                recordedByAdminId);

        assertThat(result.row().checkInAt()).isEqualTo(at(TODAY, 9, 0));
        assertThat(result.row().checkOutAt()).isNull();
        assertThat(result.row().overtimeMinutes()).isNull();
        AttendanceApproval entry = current(ApprovalSubject.MANUAL_ENTRY);
        assertThat(entry.getEnteredCheckInAt()).isEqualTo(at(TODAY, 9, 0));
        assertThat(entry.getEnteredCheckOutAt()).isNull();
    }

    @Test
    void recordManualAttendance_existingRow_reappliesAndOverwritesEntryMethodToManual() {
        // A close-out absence the worker did come for after all: the same row is corrected, never a second one made.
        Attendance absence = withId(new Attendance(vacancyApplicationId, DAY, AttendanceStatus.ABSENT_UNEXCUSED));
        stubExistingRow(absence);

        AttendanceDetailView result = service().recordManualAttendance(vacancyApplicationId, DAY, at(DAY, 9, 0),
                at(DAY, 18, 0), recordedByAdminId);

        assertThat(result.row().id()).isEqualTo(absence.getId());
        assertThat(result.row().status()).isEqualTo(AttendanceStatus.PRESENT);
        assertThat(result.row().entryMethod()).isEqualTo(EntryMethod.MANUAL);
        assertThat(result.row().checkInAt()).isEqualTo(at(DAY, 9, 0));
        assertThat(result.row().checkOutAt()).isEqualTo(at(DAY, 18, 0));
        verify(attendances).save(absence);
        assertThat(current(ApprovalSubject.MANUAL_ENTRY).getAttendanceId()).isEqualTo(absence.getId());
    }

    @Test
    void recordManualAttendance_reEntryWithoutCheckOut_keepsTheCheckOutOnFileAndWorksOvertimeOutFromIt() {
        Attendance earlier = enteredEarlier(DAY, at(DAY, 9, 30), at(DAY, 20, 0), null);
        stubExistingRow(earlier);
        when(attendanceService.recordedOvertimeMinutes(eq(at(DAY, 9, 0)), eq(at(DAY, 20, 0)), eq(DAY), any()))
                .thenReturn(120);

        // Only the check-in is corrected. 30 Nov's cut-off has passed, but the day keeps its check-out, so it isn't open.
        service().recordManualAttendance(vacancyApplicationId, DAY, at(DAY, 9, 0), null, recordedByAdminId);

        assertThat(earlier.getCheckInAt()).isEqualTo(at(DAY, 9, 0));
        assertThat(earlier.getCheckOutAt()).isEqualTo(at(DAY, 20, 0));
        assertThat(earlier.getOvertimeMinutes()).isEqualTo(120);
        AttendanceApproval entry = current(ApprovalSubject.MANUAL_ENTRY);
        assertThat(entry.getEnteredCheckInAt()).isEqualTo(at(DAY, 9, 0));
        assertThat(entry.getEnteredCheckOutAt()).isEqualTo(at(DAY, 20, 0)); // the check-out the entry gave the day
        assertThat(current(ApprovalSubject.OVERTIME).getRequestedMinutes()).isEqualTo(120);
    }

    // =================================================================================================
    // recordManualAttendance - the decisions it opens
    // =================================================================================================

    @Test
    void recordManualAttendance_noOtherEligibleApprover_selfApproves() {
        when(adminActorLookup.existsOtherAdminWithPermission(recordedByAdminId, "attendance.approve")).thenReturn(false);

        AttendanceDetailView result = service().recordManualAttendance(vacancyApplicationId, DAY, at(DAY, 9, 0),
                at(DAY, 18, 0), recordedByAdminId);

        AttendanceApproval entry = current(ApprovalSubject.MANUAL_ENTRY);
        assertThat(entry.getStatus()).isEqualTo(ApprovalStatus.SELF_APPROVED);
        assertThat(entry.getRequestedByAdminId()).isEqualTo(recordedByAdminId);
        assertThat(entry.getDecidedByAdminId()).isEqualTo(recordedByAdminId);
        assertThat(entry.getDecidedAt()).isEqualTo(NOW);
        assertThat(entry.getEnteredCheckInAt()).isEqualTo(at(DAY, 9, 0));
        assertThat(entry.getEnteredCheckOutAt()).isEqualTo(at(DAY, 18, 0));
        assertThat(result.row().entryMethod()).isEqualTo(EntryMethod.MANUAL);
        assertThat(result.row().approvals())
                .extracting(AttendanceApprovalView::subject, AttendanceApprovalView::status)
                .containsExactly(tuple(ApprovalSubject.MANUAL_ENTRY, ApprovalStatus.SELF_APPROVED));
    }

    @Test
    void recordManualAttendance_otherEligibleApproverExists_pendingApproval() {
        AttendanceDetailView result = service().recordManualAttendance(vacancyApplicationId, DAY, at(DAY, 9, 0),
                at(DAY, 18, 0), recordedByAdminId);

        assertThat(result.row().status()).isEqualTo(AttendanceStatus.PRESENT);
        assertThat(result.row().entryMethod()).isEqualTo(EntryMethod.MANUAL);
        assertThat(result.row().bulkEntry()).isFalse();
        // The full detail view (a bulk entry builds none): the worker, the recorder's name, the decisions.
        assertThat(result.row().workerName()).isEqualTo("Jane Worker");
        assertThat(result.recordedBy().name()).isEqualTo("Asha Admin");
        AttendanceApproval entry = current(ApprovalSubject.MANUAL_ENTRY);
        assertThat(entry.getAttendanceId()).isEqualTo(result.row().id());
        assertThat(entry.getStatus()).isEqualTo(ApprovalStatus.PENDING);
        assertThat(entry.getRequestedByAdminId()).isEqualTo(recordedByAdminId);
        assertThat(entry.getRequestedAt()).isEqualTo(NOW);
        assertThat(entry.getDecidedByAdminId()).isNull();
        assertThat(entry.getEnteredCheckInAt()).isEqualTo(at(DAY, 9, 0));
        assertThat(entry.getEnteredCheckOutAt()).isEqualTo(at(DAY, 18, 0));
        // No overtime and not a week-off day: the entry is the day's only decision.
        assertThat(savedApprovals).containsExactly(entry);
        assertThat(result.row().approvals()).singleElement().satisfies(view -> {
            assertThat(view.subject()).isEqualTo(ApprovalSubject.MANUAL_ENTRY);
            assertThat(view.status()).isEqualTo(ApprovalStatus.PENDING);
            assertThat(view.requestedBy().name()).isEqualTo("Asha Admin");
            assertThat(view.decidedBy()).isNull();
        });
        assertThat(result.approvalHistory()).hasSize(1);
    }

    @Test
    void recordManualAttendance_overtimeInManualMode_opensAnOvertimeDecision() {
        when(attendanceService.recordedOvertimeMinutes(eq(at(DAY, 9, 0)), eq(at(DAY, 20, 0)), eq(DAY), any()))
                .thenReturn(120);

        AttendanceDetailView result = service().recordManualAttendance(vacancyApplicationId, DAY, at(DAY, 9, 0),
                at(DAY, 20, 0), recordedByAdminId);

        assertThat(result.row().overtimeMinutes()).isEqualTo(120); // what the entered times record
        AttendanceApproval overtime = current(ApprovalSubject.OVERTIME);
        assertThat(overtime.getStatus()).isEqualTo(ApprovalStatus.PENDING);
        assertThat(overtime.getRequestedMinutes()).isEqualTo(120);
        assertThat(overtime.getApprovedMinutes()).isNull();
        assertThat(overtime.getRequestedByAdminId()).isEqualTo(recordedByAdminId);
        assertThat(current(ApprovalSubject.MANUAL_ENTRY).getStatus()).isEqualTo(ApprovalStatus.PENDING);
    }

    @Test
    void recordManualAttendance_overtimeInManualMode_noOtherApprover_selfApprovesTheRecordedMinutes() {
        when(adminActorLookup.existsOtherAdminWithPermission(recordedByAdminId, "attendance.approve")).thenReturn(false);
        when(attendanceService.recordedOvertimeMinutes(eq(at(DAY, 9, 0)), eq(at(DAY, 20, 0)), eq(DAY), any()))
                .thenReturn(120);

        service().recordManualAttendance(vacancyApplicationId, DAY, at(DAY, 9, 0), at(DAY, 20, 0), recordedByAdminId);

        AttendanceApproval overtime = current(ApprovalSubject.OVERTIME);
        assertThat(overtime.getStatus()).isEqualTo(ApprovalStatus.SELF_APPROVED);
        assertThat(overtime.getApprovedMinutes()).isEqualTo(120);
        assertThat(overtime.getDecidedByAdminId()).isEqualTo(recordedByAdminId);
    }

    @Test
    void recordManualAttendance_overtimeInAutoMode_opensNoOvertimeDecision() {
        when(settingService.getEffective(any(), any())).thenReturn(setting(ApprovalMode.AUTO, ApprovalMode.AUTO));
        when(attendanceService.recordedOvertimeMinutes(eq(at(DAY, 9, 0)), eq(at(DAY, 20, 0)), eq(DAY), any()))
                .thenReturn(120);

        AttendanceDetailView result = service().recordManualAttendance(vacancyApplicationId, DAY, at(DAY, 9, 0),
                at(DAY, 20, 0), recordedByAdminId);

        assertThat(result.row().overtimeMinutes()).isEqualTo(120); // recorded, and paid without a decision
        assertThat(currentOf(ApprovalSubject.OVERTIME)).isEmpty();
        assertThat(savedApprovals).extracting(AttendanceApproval::getSubject)
                .containsExactly(ApprovalSubject.MANUAL_ENTRY);
    }

    @Test
    void recordManualAttendance_reEntryWithNoOvertime_supersedesTheOldOvertimeDecision() {
        Attendance earlier = enteredEarlier(DAY, at(DAY, 9, 0), at(DAY, 20, 0), 120);
        AttendanceApproval oldOvertime = seed(AttendanceApproval.overtime(earlier.getId(), 120, recordedByAdminId, EARLIER));
        stubExistingRow(earlier);

        // The check-out corrected to the shift end: the times record no overtime.
        service().recordManualAttendance(vacancyApplicationId, DAY, at(DAY, 9, 0), at(DAY, 18, 0), recordedByAdminId);

        assertThat(earlier.getOvertimeMinutes()).isNull();
        assertThat(oldOvertime.getStatus()).isEqualTo(ApprovalStatus.CANCELLED);
        assertThat(oldOvertime.getSupersededAt()).isEqualTo(NOW);
        assertThat(currentOf(ApprovalSubject.OVERTIME)).isEmpty();
    }

    @Test
    void recordManualAttendance_reEntryWithOvertime_replacesTheOvertimeDecision() {
        Attendance earlier = enteredEarlier(DAY, at(DAY, 9, 0), at(DAY, 20, 0), 120);
        AttendanceApproval oldOvertime = seed(AttendanceApproval.overtime(earlier.getId(), 120, recordedByAdminId, EARLIER));
        oldOvertime.approve(approvingAdminId, EARLIER, 60, null);
        stubExistingRow(earlier);
        when(attendanceService.recordedOvertimeMinutes(eq(at(DAY, 9, 0)), eq(at(DAY, 21, 0)), eq(DAY), any()))
                .thenReturn(180);

        service().recordManualAttendance(vacancyApplicationId, DAY, at(DAY, 9, 0), at(DAY, 21, 0), recordedByAdminId);

        // The decision already made stays as history; the new minutes wait for a new one.
        assertThat(oldOvertime.getStatus()).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(oldOvertime.getApprovedMinutes()).isEqualTo(60);
        assertThat(oldOvertime.getSupersededAt()).isEqualTo(NOW);
        AttendanceApproval overtime = current(ApprovalSubject.OVERTIME);
        assertThat(overtime.getStatus()).isEqualTo(ApprovalStatus.PENDING);
        assertThat(overtime.getRequestedMinutes()).isEqualTo(180);
        assertThat(earlier.getOvertimeMinutes()).isEqualTo(180);
    }

    @Test
    void recordManualAttendance_weekOffDayInManualMode_opensAWeekOffWorkDecision() {
        when(settingService.getEffective(any(), any())).thenReturn(setting(ApprovalMode.MANUAL, ApprovalMode.MANUAL));

        service().recordManualAttendance(vacancyApplicationId, SUNDAY, at(SUNDAY, 9, 0), at(SUNDAY, 18, 0),
                recordedByAdminId);

        AttendanceApproval weekOff = current(ApprovalSubject.WEEK_OFF_WORK);
        assertThat(weekOff.getStatus()).isEqualTo(ApprovalStatus.PENDING);
        assertThat(weekOff.getRequestedByAdminId()).isEqualTo(recordedByAdminId);
        assertThat(weekOff.getRequestedAt()).isEqualTo(NOW);
        assertThat(current(ApprovalSubject.MANUAL_ENTRY).getStatus()).isEqualTo(ApprovalStatus.PENDING);
    }

    @Test
    void recordManualAttendance_weekOffDayInAutoMode_opensNoWeekOffWorkDecision() {
        service().recordManualAttendance(vacancyApplicationId, SUNDAY, at(SUNDAY, 9, 0), at(SUNDAY, 18, 0),
                recordedByAdminId);

        assertThat(currentOf(ApprovalSubject.WEEK_OFF_WORK)).isEmpty();
    }

    @Test
    void recordManualAttendance_workingDayInManualWeekOffMode_opensNoWeekOffWorkDecision() {
        when(settingService.getEffective(any(), any())).thenReturn(setting(ApprovalMode.MANUAL, ApprovalMode.MANUAL));

        service().recordManualAttendance(vacancyApplicationId, DAY, at(DAY, 9, 0), at(DAY, 18, 0), recordedByAdminId);

        assertThat(currentOf(ApprovalSubject.WEEK_OFF_WORK)).isEmpty();
    }

    @Test
    void recordManualAttendance_weekOffDayEnteredAgain_keepsTheCurrentWeekOffWorkDecision() {
        when(settingService.getEffective(any(), any())).thenReturn(setting(ApprovalMode.MANUAL, ApprovalMode.MANUAL));
        Attendance earlier = enteredEarlier(SUNDAY, at(SUNDAY, 9, 0), at(SUNDAY, 17, 0), null);
        AttendanceApproval weekOff = seed(AttendanceApproval.request(earlier.getId(), ApprovalSubject.WEEK_OFF_WORK,
                recordedByAdminId, EARLIER));
        weekOff.approve(approvingAdminId, EARLIER, null, null);
        stubExistingRow(earlier);

        service().recordManualAttendance(vacancyApplicationId, SUNDAY, at(SUNDAY, 9, 0), at(SUNDAY, 18, 0),
                recordedByAdminId);

        // Already decided for this day: kept as it is, never asked again.
        assertThat(current(ApprovalSubject.WEEK_OFF_WORK)).isSameAs(weekOff);
        assertThat(weekOff.getStatus()).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(savedApprovals).filteredOn(d -> d.getSubject() == ApprovalSubject.WEEK_OFF_WORK).hasSize(1);
    }

    @Test
    void recordManualAttendance_supersedesTheForgottenCheckoutLateArrivalAndNormalDayDecisions() {
        // A flagged day whose forgotten check-out was approved, also carrying pending late-arrival and normal-day
        // decisions (put straight into the store: this test is about what an entry does with them, not how they came).
        Attendance flagged = flaggedAndApproved();
        AttendanceApproval forgotten = current(ApprovalSubject.FORGOTTEN_CHECKOUT);
        AttendanceApproval late = seed(AttendanceApproval.request(flagged.getId(), ApprovalSubject.LATE_ARRIVAL, null,
                EARLIER));
        AttendanceApproval normalDay = seed(AttendanceApproval.request(flagged.getId(), ApprovalSubject.NORMAL_DAY, null,
                EARLIER));
        stubExistingRow(flagged);

        service().recordManualAttendance(vacancyApplicationId, DAY, at(DAY, 9, 0), at(DAY, 17, 30), recordedByAdminId);

        assertThat(forgotten.getStatus()).isEqualTo(ApprovalStatus.APPROVED); // decided: kept as history
        assertThat(late.getStatus()).isEqualTo(ApprovalStatus.CANCELLED);     // still pending: cancelled
        assertThat(normalDay.getStatus()).isEqualTo(ApprovalStatus.CANCELLED);
        assertThat(List.of(forgotten, late, normalDay)).allSatisfy(d -> assertThat(d.getSupersededAt()).isEqualTo(NOW));
        assertThat(savedApprovals).filteredOn(AttendanceApproval::isCurrent)
                .extracting(AttendanceApproval::getSubject)
                .containsExactly(ApprovalSubject.MANUAL_ENTRY);
    }

    @Test
    void recordManualAttendance_enteredAgain_replacesThePendingManualEntry() {
        Attendance earlier = enteredEarlier(DAY, at(DAY, 9, 30), at(DAY, 18, 0), null);
        AttendanceApproval oldEntry = seed(AttendanceApproval.manualEntry(earlier.getId(), recordedByAdminId,
                at(DAY, 9, 30), at(DAY, 18, 0), EARLIER));
        stubExistingRow(earlier);

        AttendanceDetailView result = service().recordManualAttendance(vacancyApplicationId, DAY, at(DAY, 9, 0),
                at(DAY, 18, 0), recordedByAdminId);

        assertThat(oldEntry.getStatus()).isEqualTo(ApprovalStatus.CANCELLED);
        assertThat(oldEntry.getSupersededAt()).isEqualTo(NOW);
        AttendanceApproval newEntry = current(ApprovalSubject.MANUAL_ENTRY);
        assertThat(newEntry).isNotSameAs(oldEntry);
        assertThat(newEntry.getStatus()).isEqualTo(ApprovalStatus.PENDING);
        assertThat(newEntry.getEnteredCheckInAt()).isEqualTo(at(DAY, 9, 0));
        // The detail view's history shows both, oldest first; only the new one is current.
        assertThat(result.approvalHistory()).extracting(AttendanceApprovalView::status)
                .containsExactly(ApprovalStatus.CANCELLED, ApprovalStatus.PENDING);
        assertThat(result.row().approvals()).extracting(AttendanceApprovalView::id).containsExactly(newEntry.getId());
    }

    @Test
    void recordManualAttendance_afterARejectedEntry_theDayIsPresentAgainWithANewDecision() {
        // Plan §18 AN-2: the rejected entry left the day Absent; the admin enters a corrected one.
        Attendance rejected = enteredEarlier(DAY, at(DAY, 9, 0), at(DAY, 18, 0), null);
        AttendanceApproval oldEntry = seed(AttendanceApproval.manualEntry(rejected.getId(), recordedByAdminId,
                at(DAY, 9, 0), at(DAY, 18, 0), EARLIER));
        oldEntry.reject(approvingAdminId, EARLIER, "The worker was not on site.");
        rejected.rejectManualEntry(AttendanceStatus.ABSENT_UNEXCUSED);
        stubExistingRow(rejected);

        AttendanceDetailView result = service().recordManualAttendance(vacancyApplicationId, DAY, at(DAY, 10, 0),
                at(DAY, 18, 0), recordedByAdminId);

        assertThat(result.row().status()).isEqualTo(AttendanceStatus.PRESENT);
        assertThat(result.row().checkInAt()).isEqualTo(at(DAY, 10, 0));
        assertThat(result.row().checkOutAt()).isEqualTo(at(DAY, 18, 0));
        // The rejection and its reason stay on the record as history.
        assertThat(oldEntry.getStatus()).isEqualTo(ApprovalStatus.REJECTED);
        assertThat(oldEntry.getRejectReason()).isEqualTo("The worker was not on site.");
        assertThat(oldEntry.getSupersededAt()).isEqualTo(NOW);
        AttendanceApproval newEntry = current(ApprovalSubject.MANUAL_ENTRY);
        assertThat(newEntry.getStatus()).isEqualTo(ApprovalStatus.PENDING);
        assertThat(newEntry.getEnteredCheckInAt()).isEqualTo(at(DAY, 10, 0));
        assertThat(result.approvalHistory()).hasSize(2);
    }

    // =================================================================================================
    // recordManualAttendanceBulk
    // =================================================================================================

    @Test
    void recordManualAttendanceBulk_partialSuccess_returnsFailuresForInvalidOnes() {
        UUID goodId = UUID.randomUUID();
        UUID badId = UUID.randomUUID();
        when(vacancyApplicationLookup.get(goodId)).thenReturn(assignment(goodId, VacancyType.DAILY));
        when(vacancyApplicationLookup.get(badId)).thenThrow(new ResourceNotFoundException("Vacancy application not found"));

        BulkActionResult result = service().recordManualAttendanceBulk(List.of(goodId, badId), DAY, at(DAY, 9, 0),
                at(DAY, 18, 0), recordedByAdminId);

        assertThat(result.successCount()).isEqualTo(1);
        assertThat(result.failures()).containsExactly(new BulkActionFailure(badId, "Vacancy application not found"));
        ArgumentCaptor<Attendance> saved = ArgumentCaptor.forClass(Attendance.class);
        verify(attendances).save(saved.capture());
        assertThat(saved.getValue().getVacancyApplicationId()).isEqualTo(goodId);
        assertThat(saved.getValue().isBulkEntry()).isTrue();
        assertThat(savedApprovals).extracting(AttendanceApproval::getAttendanceId, AttendanceApproval::getSubject)
                .containsExactly(tuple(saved.getValue().getId(), ApprovalSubject.MANUAL_ENTRY));
        // Each item ran in a transaction of its own: the good one committed, the refused one rolled back.
        verify(transactionManager).commit(any());
        verify(transactionManager).rollback(any());
    }

    @Test
    void recordManualAttendanceBulk_unexpectedError_isReportedForThatItemAndTheRestGoOn() {
        UUID brokenId = UUID.randomUUID();
        UUID goodId = UUID.randomUUID();
        when(vacancyApplicationLookup.get(brokenId)).thenThrow(new IllegalStateException("connection reset"));
        when(vacancyApplicationLookup.get(goodId)).thenReturn(assignment(goodId, VacancyType.DAILY));

        BulkActionResult result = service().recordManualAttendanceBulk(List.of(brokenId, goodId), DAY, at(DAY, 9, 0),
                at(DAY, 18, 0), recordedByAdminId);

        // The details go to the server log only, never to the caller.
        assertThat(result.failures())
                .containsExactly(new BulkActionFailure(brokenId, "Unexpected error; see the server logs."));
        assertThat(result.successCount()).isEqualTo(1);
    }

    @ParameterizedTest
    @NullAndEmptySource
    void recordManualAttendanceBulk_withoutIds_isRefused(List<UUID> ids) {
        assertThatThrownBy(() -> service().recordManualAttendanceBulk(ids, DAY, at(DAY, 9, 0), at(DAY, 18, 0),
                recordedByAdminId))
                .isInstanceOf(ValidationException.class)
                .hasMessage("vacancyApplicationIds is required.");
        verify(transactionManager, never()).getTransaction(any());
        verify(attendances, never()).save(any());
    }

    @Test
    void recordManualAttendanceBulk_moreThan200Ids_isRefused_countingTheListAsSent() {
        List<UUID> twoHundredAndOne = randomIds(ManualAttendanceService.MAX_BULK + 1);
        // 200 assignments, one of them sent twice: 201 ids, counted as the request's own limit counts them.
        List<UUID> twoHundredAndARepeat = new ArrayList<>(randomIds(ManualAttendanceService.MAX_BULK));
        twoHundredAndARepeat.add(twoHundredAndARepeat.getFirst());

        assertThatThrownBy(() -> service().recordManualAttendanceBulk(twoHundredAndOne, DAY, at(DAY, 9, 0),
                at(DAY, 18, 0), recordedByAdminId))
                .isInstanceOf(ValidationException.class)
                .hasMessage("At most 200 assignments can be entered at once.");
        assertThatThrownBy(() -> service().recordManualAttendanceBulk(twoHundredAndARepeat, DAY, at(DAY, 9, 0),
                at(DAY, 18, 0), recordedByAdminId))
                .isInstanceOf(ValidationException.class)
                .hasMessage("At most 200 assignments can be entered at once.");
        verify(vacancyApplicationLookup, never()).get(any());
        verify(transactionManager, never()).getTransaction(any());
    }

    @Test
    void recordManualAttendanceBulk_200Ids_areAllEntered() {
        when(vacancyApplicationLookup.get(any())).thenAnswer(inv -> assignment(inv.getArgument(0), VacancyType.DAILY));

        BulkActionResult result = service().recordManualAttendanceBulk(randomIds(ManualAttendanceService.MAX_BULK), DAY,
                at(DAY, 9, 0), at(DAY, 18, 0), recordedByAdminId);

        assertThat(result.successCount()).isEqualTo(200);
        assertThat(result.failures()).isEmpty();
        verify(attendances, times(200)).save(any());
    }

    @Test
    void recordManualAttendanceBulk_aRepeatedId_isEnteredOnce() {
        List<UUID> ids = List.of(vacancyApplicationId, vacancyApplicationId);

        BulkActionResult result = service().recordManualAttendanceBulk(ids, DAY, at(DAY, 9, 0), at(DAY, 18, 0),
                recordedByAdminId);

        // Entered twice, the second would replace the first's fresh entry and be counted again.
        assertThat(result.successCount()).isEqualTo(1);
        assertThat(result.failures()).isEmpty();
        verify(vacancyApplicationLookup).get(vacancyApplicationId);
        verify(attendances).save(any());
        verify(transactionManager).commit(any());
        assertThat(savedApprovals).extracting(AttendanceApproval::getSubject)
                .containsExactly(ApprovalSubject.MANUAL_ENTRY);
    }

    @Test
    void recordManualAttendanceBulk_buildsNoDetailViews() {
        UUID otherId = UUID.randomUUID();
        when(vacancyApplicationLookup.get(otherId)).thenReturn(assignment(otherId, VacancyType.DAILY));

        BulkActionResult result = service().recordManualAttendanceBulk(List.of(vacancyApplicationId, otherId), DAY,
                at(DAY, 9, 0), at(DAY, 18, 0), recordedByAdminId);

        assertThat(result.successCount()).isEqualTo(2);
        assertThat(result.failures()).isEmpty();
        // The answer is a count, so none of the single entry's detail-view lookups is made: the worker, the edits, the
        // decision history, the admin names.
        verify(workerLookup, never()).getAll(any());
        verify(adjustments, never()).findByAttendanceIdOrderByCreatedAtAsc(any());
        verify(approvalRepository, never()).findByAttendanceIdOrderByCreatedAtAsc(any());
        verify(adminActorLookup, never()).findNames(any());
    }

    // =================================================================================================
    // markForgottenCheckout
    // =================================================================================================

    @Test
    void markForgottenCheckout_whenNotFound_throwsResourceNotFoundException() {
        when(attendances.findByIdForUpdate(any())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service().markForgottenCheckout(UUID.randomUUID(), flaggingAdminId))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void markForgottenCheckout_whenNoCheckIn_throwsBusinessRuleException() {
        Attendance absence = withId(new Attendance(vacancyApplicationId, DAY, AttendanceStatus.ABSENT_UNEXCUSED));
        when(attendances.findByIdForUpdate(absence.getId())).thenReturn(Optional.of(absence));

        assertThatThrownBy(() -> service().markForgottenCheckout(absence.getId(), flaggingAdminId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("no check-in");
        verify(attendanceService, never()).flagForgottenCheckout(any(), any(), any(), any());
    }

    @Test
    void markForgottenCheckout_whenAlreadyFlagged_throwsBusinessRuleException() {
        Attendance flagged = punchedIn(DAY);
        flagged.markForgottenCheckout(at(DAY, 18, 0));
        when(attendances.findByIdForUpdate(flagged.getId())).thenReturn(Optional.of(flagged));

        assertThatThrownBy(() -> service().markForgottenCheckout(flagged.getId(), flaggingAdminId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("This day is already flagged as a forgotten check-out.");
        verify(attendanceService, never()).flagForgottenCheckout(any(), any(), any(), any());
    }

    @Test
    void markForgottenCheckout_whenRealCheckOutAlready_throwsBusinessRuleException() {
        Attendance checkedOut = punchedInAndOut(DAY);
        when(attendances.findByIdForUpdate(checkedOut.getId())).thenReturn(Optional.of(checkedOut));

        assertThatThrownBy(() -> service().markForgottenCheckout(checkedOut.getId(), flaggingAdminId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("This day already has a check-out recorded.");
        verify(attendanceService, never()).flagForgottenCheckout(any(), any(), any(), any());
    }

    @Test
    void markForgottenCheckout_beforeTheShiftEnds_throwsBusinessRuleException() {
        // Today's 09:00-18:00 shift is still going on at 12:00.
        Attendance open = punchedIn(TODAY);
        when(attendances.findByIdForUpdate(open.getId())).thenReturn(Optional.of(open));

        assertThatThrownBy(() -> service().markForgottenCheckout(open.getId(), flaggingAdminId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("The shift of 1 Dec 2026 hasn't ended yet (it ends at 18:00 on 1 Dec 2026); the worker can "
                        + "still check out.");
        verify(attendanceService, never()).flagForgottenCheckout(any(), any(), any(), any());
    }

    @Test
    void markForgottenCheckout_afterTheShiftEnds_flagsTheDayWithTheFlaggingAdmin() {
        Attendance open = punchedIn(DAY);
        when(attendances.findByIdForUpdate(open.getId())).thenReturn(Optional.of(open));
        // AttendanceService does the flag (tested there). This stand-in does what it does, so the returned view can be
        // checked: pre-fill the shift end and ask for a FORGOTTEN_CHECKOUT decision.
        doAnswer(inv -> {
            Attendance row = inv.getArgument(0);
            row.markForgottenCheckout(at(DAY, 18, 0));
            approvals.open(AttendanceApproval.request(row.getId(), ApprovalSubject.FORGOTTEN_CHECKOUT, inv.getArgument(2),
                    inv.getArgument(3)));
            return null;
        }).when(attendanceService).flagForgottenCheckout(any(), any(), any(), any());

        AttendanceDetailView result = service().markForgottenCheckout(open.getId(), flaggingAdminId);

        verify(attendanceService).flagForgottenCheckout(open, dayShift(), flaggingAdminId, NOW);
        assertThat(result.row().checkOutAt()).isEqualTo(at(DAY, 18, 0));
        assertThat(result.row().checkOutPrefilled()).isTrue();
        assertThat(result.row().approvals()).singleElement().satisfies(view -> {
            assertThat(view.subject()).isEqualTo(ApprovalSubject.FORGOTTEN_CHECKOUT);
            assertThat(view.status()).isEqualTo(ApprovalStatus.PENDING);
            assertThat(view.requestedBy().id()).isEqualTo(flaggingAdminId);
        });
    }

    @Test
    void markForgottenCheckout_beforeTheShiftEnds_isAllowed_onceTheAssignmentHasEnded() {
        // Removed at 10:00 while checked in since 09:00: the worker can't check out any more (plan §18 AO-Q3), so the
        // day may be flagged at once, though today's shift runs until 18:00.
        Attendance open = punchedIn(TODAY);
        when(attendances.findByIdForUpdate(open.getId())).thenReturn(Optional.of(open));
        VacancyAssignmentSummary removed = endedAt(at(TODAY, 10, 0), AssignmentEndedReason.COMPANY_REMOVAL);
        when(vacancyApplicationLookup.get(vacancyApplicationId)).thenReturn(removed);

        service().markForgottenCheckout(open.getId(), flaggingAdminId);

        verify(attendanceService).flagForgottenCheckout(open, removed, flaggingAdminId, NOW);
    }

    @Test
    void markForgottenCheckout_exactlyAtTheShiftEnd_isAllowed() {
        Attendance open = punchedIn(TODAY);
        when(attendances.findByIdForUpdate(open.getId())).thenReturn(Optional.of(open));
        when(attendanceService.shiftEndAt(eq(TODAY), any())).thenReturn(NOW);

        service().markForgottenCheckout(open.getId(), flaggingAdminId);

        verify(attendanceService).flagForgottenCheckout(open, dayShift(), flaggingAdminId, NOW);
    }

    // =================================================================================================
    // getDetail - one day's full history (plan §18 AO-16)
    // =================================================================================================

    @Test
    void getDetail_returnsTheRowWithItsCurrentDecisions_everyDecisionEverMade_andEveryEdit() {
        Attendance day = enteredEarlier(DAY, at(DAY, 9, 0), at(DAY, 18, 0), null);
        when(attendances.findById(day.getId())).thenReturn(Optional.of(day));
        AttendanceApproval first = seed(AttendanceApproval.manualEntry(day.getId(), recordedByAdminId, at(DAY, 9, 30),
                at(DAY, 18, 0), EARLIER));
        first.supersede(EARLIER);
        AttendanceApproval second = seed(AttendanceApproval.manualEntry(day.getId(), recordedByAdminId, at(DAY, 9, 0),
                at(DAY, 18, 0), EARLIER));
        AttendanceAdjustment edit = new AttendanceAdjustment(day.getId(), "checkOutAt", "2026-11-30T12:30:00Z",
                "2026-11-30T12:00:00Z", approvingAdminId, null);
        when(adjustments.findByAttendanceIdOrderByCreatedAtAsc(day.getId())).thenReturn(List.of(edit));

        AttendanceDetailView detail = service().getDetail(day.getId());

        assertThat(detail.row().id()).isEqualTo(day.getId());
        assertThat(detail.row().approvals()).extracting(AttendanceApprovalView::id).containsExactly(second.getId());
        assertThat(detail.approvalHistory()).extracting(AttendanceApprovalView::id, AttendanceApprovalView::status)
                .containsExactly(tuple(first.getId(), ApprovalStatus.CANCELLED), tuple(second.getId(), ApprovalStatus.PENDING));
        assertThat(detail.adjustments()).singleElement().satisfies(a -> {
            assertThat(a.fieldName()).isEqualTo("checkOutAt");
            assertThat(a.changedBy().id()).isEqualTo(approvingAdminId);
        });
        assertThat(detail.recordedBy().id()).isEqualTo(recordedByAdminId);
    }

    @Test
    void getDetail_unknownId_isNotFound() {
        UUID unknown = UUID.randomUUID();
        when(attendances.findById(unknown)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service().getDetail(unknown)).isInstanceOf(ResourceNotFoundException.class);
    }

    // =================================================================================================
    // recordUnitsCompleted
    // =================================================================================================

    @Test
    void recordUnitsCompleted_nullUnits_throwsValidationException() {
        assertThatThrownBy(() -> service().recordUnitsCompleted(UUID.randomUUID(), null, recordedByAdminId))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("unitsCompleted");
    }

    @Test
    void recordUnitsCompleted_negativeUnits_throwsValidationException() {
        assertThatThrownBy(() -> service().recordUnitsCompleted(UUID.randomUUID(), new BigDecimal("-1"), recordedByAdminId))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("unitsCompleted");
    }

    @ParameterizedTest
    @ValueSource(strings = {"12.345", "12.340", "123456789"})
    void recordUnitsCompleted_moreThan2DecimalsOr8DigitsBeforeThePoint_isRefused(String units) {
        // The column holds 8 digits before the point and 2 after it; it would round a third decimal away. Counted as
        // the request's @Digits counts them, so a trailing zero is a decimal too: 12.340 is refused at the API as well.
        Attendance day = punchedInAndOut(DAY);
        when(attendances.findByIdForUpdate(day.getId())).thenReturn(Optional.of(day));
        when(vacancyApplicationLookup.get(vacancyApplicationId)).thenReturn(pieceRate());

        assertThatThrownBy(() -> service().recordUnitsCompleted(day.getId(), new BigDecimal(units), recordedByAdminId))
                .isInstanceOf(ValidationException.class)
                .hasMessage("unitsCompleted can have at most 8 digits before the decimal point and 2 after it.");
        assertThat(day.getUnitsCompleted()).isNull();
        verify(attendances, never()).save(any());
        assertThat(savedApprovals).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"12.34", "12.3", "99999999.99"})
    void recordUnitsCompleted_upTo8DigitsBeforeThePointAnd2After_isAccepted(String units) {
        Attendance day = punchedInAndOut(DAY);
        when(attendances.findByIdForUpdate(day.getId())).thenReturn(Optional.of(day));
        when(vacancyApplicationLookup.get(vacancyApplicationId)).thenReturn(pieceRate());

        AttendanceDetailView result = service().recordUnitsCompleted(day.getId(), new BigDecimal(units),
                recordedByAdminId);

        assertThat(result.row().unitsCompleted()).isEqualByComparingTo(units);
        AttendanceApproval decision = current(ApprovalSubject.UNITS);
        assertThat(decision.getStatus()).isEqualTo(ApprovalStatus.PENDING);
        assertThat(decision.getRequestedUnits()).isEqualByComparingTo(units);
    }

    @Test
    void recordUnitsCompleted_attendanceNotFound_throwsResourceNotFoundException() {
        when(attendances.findByIdForUpdate(any())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service().recordUnitsCompleted(UUID.randomUUID(), new BigDecimal("5"), recordedByAdminId))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void recordUnitsCompleted_nonPresentDay_throwsBusinessRuleException() {
        Attendance absence = withId(new Attendance(vacancyApplicationId, DAY, AttendanceStatus.ABSENT_UNEXCUSED));
        when(attendances.findByIdForUpdate(absence.getId())).thenReturn(Optional.of(absence));

        assertThatThrownBy(() -> service().recordUnitsCompleted(absence.getId(), new BigDecimal("5"), recordedByAdminId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("PRESENT day");
        assertThat(savedApprovals).isEmpty();
    }

    @Test
    void recordUnitsCompleted_nonPieceRateAssignment_throwsBusinessRuleException() {
        Attendance day = punchedInAndOut(DAY);
        when(attendances.findByIdForUpdate(day.getId())).thenReturn(Optional.of(day)); // the assignment is DAILY

        assertThatThrownBy(() -> service().recordUnitsCompleted(day.getId(), new BigDecimal("5"), recordedByAdminId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("PIECE_RATE");
        assertThat(day.getUnitsCompleted()).isNull();
        assertThat(savedApprovals).isEmpty();
    }

    @Test
    void recordUnitsCompleted_noOtherEligibleApprover_selfApproves() {
        Attendance day = punchedInAndOut(DAY);
        when(attendances.findByIdForUpdate(day.getId())).thenReturn(Optional.of(day));
        when(vacancyApplicationLookup.get(vacancyApplicationId)).thenReturn(pieceRate());
        when(adminActorLookup.existsOtherAdminWithPermission(recordedByAdminId, "attendance.approve")).thenReturn(false);

        AttendanceDetailView result = service().recordUnitsCompleted(day.getId(), new BigDecimal("12"), recordedByAdminId);

        assertThat(result.row().unitsCompleted()).isEqualByComparingTo("12");
        assertThat(day.getUnitsRecordedByAdminId()).isEqualTo(recordedByAdminId);
        AttendanceApproval units = current(ApprovalSubject.UNITS);
        assertThat(units.getAttendanceId()).isEqualTo(day.getId());
        assertThat(units.getStatus()).isEqualTo(ApprovalStatus.SELF_APPROVED);
        assertThat(units.getRequestedUnits()).isEqualByComparingTo("12");
        assertThat(units.getApprovedUnits()).isEqualByComparingTo("12");
        assertThat(units.getDecidedByAdminId()).isEqualTo(recordedByAdminId);
    }

    @Test
    void recordUnitsCompleted_otherEligibleApproverExists_pendingApproval() {
        Attendance day = punchedInAndOut(DAY);
        when(attendances.findByIdForUpdate(day.getId())).thenReturn(Optional.of(day));
        when(vacancyApplicationLookup.get(vacancyApplicationId)).thenReturn(pieceRate());

        AttendanceDetailView result = service().recordUnitsCompleted(day.getId(), new BigDecimal("12"), recordedByAdminId);

        AttendanceApproval units = current(ApprovalSubject.UNITS);
        assertThat(units.getStatus()).isEqualTo(ApprovalStatus.PENDING);
        assertThat(units.getRequestedUnits()).isEqualByComparingTo("12");
        assertThat(units.getApprovedUnits()).isNull();
        assertThat(units.getRequestedByAdminId()).isEqualTo(recordedByAdminId);
        assertThat(result.row().approvals()).extracting(AttendanceApprovalView::subject, AttendanceApprovalView::status)
                .containsExactly(tuple(ApprovalSubject.UNITS, ApprovalStatus.PENDING));
    }

    @Test
    void recordUnitsCompleted_enteredAgain_replacesTheCurrentUnitsDecision() {
        Attendance day = punchedInAndOut(DAY);
        day.recordUnitsCompleted(new BigDecimal("10"), recordedByAdminId);
        AttendanceApproval oldUnits = seed(AttendanceApproval.units(day.getId(), new BigDecimal("10"), recordedByAdminId,
                EARLIER));
        when(attendances.findByIdForUpdate(day.getId())).thenReturn(Optional.of(day));
        when(vacancyApplicationLookup.get(vacancyApplicationId)).thenReturn(pieceRate());

        service().recordUnitsCompleted(day.getId(), new BigDecimal("12"), recordedByAdminId);

        assertThat(day.getUnitsCompleted()).isEqualByComparingTo("12");
        assertThat(oldUnits.getStatus()).isEqualTo(ApprovalStatus.CANCELLED);
        assertThat(oldUnits.getSupersededAt()).isEqualTo(NOW);
        AttendanceApproval units = current(ApprovalSubject.UNITS);
        assertThat(units.getStatus()).isEqualTo(ApprovalStatus.PENDING);
        assertThat(units.getRequestedUnits()).isEqualByComparingTo("12");
    }

    // =================================================================================================
    // step 1h-3 - the credited-day lock (plan §18 AP-6), settled assignments (AP-1), and payroll's part (AP-4, AP-5)
    // =================================================================================================

    @Test
    void recordManualAttendance_onACreditedDay_isRefusedWithDayCredited_andChangesNothing() {
        // Entered earlier, approved, and credited to payroll since: its attendance is locked.
        Attendance day = enteredEarlier(DAY, at(DAY, 9, 30), at(DAY, 18, 0), null);
        AttendanceApproval entry = seed(AttendanceApproval.manualEntry(day.getId(), recordedByAdminId, at(DAY, 9, 30),
                at(DAY, 18, 0), EARLIER));
        entry.approve(approvingAdminId, EARLIER, null, null);
        stubExistingRow(day);
        credited(DAY);

        assertDayCredited(() -> service().recordManualAttendance(vacancyApplicationId, DAY, at(DAY, 9, 0),
                at(DAY, 18, 0), recordedByAdminId), entryLocked("30 Nov 2026"));

        assertThat(day.getCheckInAt()).isEqualTo(at(DAY, 9, 30));
        verify(attendances, never()).save(any());
        assertThat(savedApprovals).containsExactly(entry);
        assertThat(entry.isCurrent()).isTrue();
        verify(attendanceService, never()).reopenPayProgress(any(), any());
        verify(attendanceService, never()).publishIfFinal(any(), any());
    }

    @Test
    void recordManualAttendance_onASalaryWeekOffPaidAsADayOff_isRefusedWithThePaidDayOffMessage() {
        // Sunday 29 Nov has no attendance: the Salary assignment was credited a paid day off for it (plan §18 AP-3).
        when(vacancyApplicationLookup.get(vacancyApplicationId))
                .thenReturn(assignment(vacancyApplicationId, VacancyType.SALARY));
        credited(SUNDAY);

        assertDayCredited(() -> service().recordManualAttendance(vacancyApplicationId, SUNDAY, at(SUNDAY, 9, 0),
                at(SUNDAY, 18, 0), recordedByAdminId), paidDayOffLocked("29 Nov 2026"));

        verify(attendances, never()).save(any());
        assertThat(savedApprovals).isEmpty();
    }

    @Test
    void recordManualAttendance_onAWeekOffRowPaidAsADayOff_isRefusedWithThePaidDayOffMessage() {
        // A rejected entry left Sunday 29 Nov an unworked week-off (plan §18 AP-3), since credited to the Salary
        // assignment as a paid day off.
        when(vacancyApplicationLookup.get(vacancyApplicationId))
                .thenReturn(assignment(vacancyApplicationId, VacancyType.SALARY));
        Attendance weekOff = rejectedOnTheWeekOff();
        stubExistingRow(weekOff);
        credited(SUNDAY);

        assertDayCredited(() -> service().recordManualAttendance(vacancyApplicationId, SUNDAY, at(SUNDAY, 9, 0),
                at(SUNDAY, 18, 0), recordedByAdminId), paidDayOffLocked("29 Nov 2026"));

        assertThat(weekOff.getStatus()).isEqualTo(AttendanceStatus.WEEK_OFF);
        verify(attendances, never()).save(any());
    }

    @Test
    void recordManualAttendance_onACreditedWorkedWeekOff_isRefusedWithTheShiftMessage() {
        // Sunday 29 Nov was worked (entered by hand) and credited since: a shift, not a paid day off.
        Attendance worked = enteredEarlier(SUNDAY, at(SUNDAY, 9, 0), at(SUNDAY, 18, 0), null);
        stubExistingRow(worked);
        credited(SUNDAY);

        assertDayCredited(() -> service().recordManualAttendance(vacancyApplicationId, SUNDAY, at(SUNDAY, 9, 30),
                at(SUNDAY, 18, 0), recordedByAdminId), entryLocked("29 Nov 2026"));

        assertThat(worked.getCheckInAt()).isEqualTo(at(SUNDAY, 9, 0));
        verify(attendances, never()).save(any());
    }

    @Test
    void recordManualAttendance_onAWeekOffRowNotCredited_isEnteredAgain_asADayWorked() {
        // The same unworked week-off on the Daily assignment: no paid day off, so nothing is credited, and the
        // corrected entry goes through like any other.
        Attendance weekOff = rejectedOnTheWeekOff();
        stubExistingRow(weekOff);

        AttendanceDetailView result = service().recordManualAttendance(vacancyApplicationId, SUNDAY, at(SUNDAY, 9, 0),
                at(SUNDAY, 18, 0), recordedByAdminId);

        assertThat(result.row().id()).isEqualTo(weekOff.getId());
        assertThat(result.row().status()).isEqualTo(AttendanceStatus.PRESENT);
        assertThat(result.row().entryMethod()).isEqualTo(EntryMethod.MANUAL);
        assertThat(result.row().checkInAt()).isEqualTo(at(SUNDAY, 9, 0));
        assertThat(result.row().credited()).isFalse();
        verify(payroll, times(2)).hasCreditOn(vacancyApplicationId, SUNDAY); // the lock, then the answer's flag
        verify(attendances).save(weekOff);
        assertThat(current(ApprovalSubject.MANUAL_ENTRY).getStatus()).isEqualTo(ApprovalStatus.PENDING);
        verify(attendanceService).reopenPayProgress(vacancyApplicationId, SUNDAY);
        verify(attendanceService).publishIfFinal(weekOff, dayShift());
    }

    @Test
    void recordManualAttendance_onACreditedDay_isRefusedBeforeEveryTimeRule() {
        // The check-in is outside the shift's window and the check-out past its closing time, but the day is credited:
        // its attendance is locked whatever the times say, so the lock's refusal is the one given.
        when(attendanceService.inCheckInWindow(any(), eq(DAY), eq(at(DAY, 18, 30)))).thenReturn(false);
        credited(DAY);

        assertDayCredited(() -> service().recordManualAttendance(vacancyApplicationId, DAY, at(DAY, 18, 30),
                at(DAY, 23, 0), recordedByAdminId), entryLocked("30 Nov 2026"));

        verify(attendanceService, never()).inCheckInWindow(any(), any(), any());
        verify(attendanceService, never()).checkOutClosesAt(any(), any());
        verify(attendances, never()).save(any());
        verify(attendanceService, never()).reopenPayProgress(any(), any());
        verify(attendanceService, never()).publishIfFinal(any(), any());
    }

    @Test
    void recordManualAttendance_locksTheDayThenTheRow_andReadsTheCreditUnderBoth_beforeAnyTimeRuleOrWrite() {
        // A close-out absence the worker did come for, entered again.
        Attendance absence = withId(new Attendance(vacancyApplicationId, DAY, AttendanceStatus.ABSENT_UNEXCUSED));
        stubExistingRow(absence);

        service().recordManualAttendance(vacancyApplicationId, DAY, at(DAY, 9, 0), at(DAY, 18, 0), recordedByAdminId);

        // The global lock order (plan §18 AP-6): the assignment's day lock (the day may have no row yet), then the
        // day's row; payroll's answer is read under both, before the time rules, and the day is written after it.
        InOrder order = inOrder(attendanceService, attendances, payroll);
        order.verify(attendanceService).requireEmployedOn(dayShift(), DAY);
        order.verify(attendances).lockAssignmentDays(CreditedDayLock.dayLockKey(vacancyApplicationId));
        order.verify(attendances).findByVacancyApplicationIdAndAttendanceDateForUpdate(vacancyApplicationId, DAY);
        order.verify(payroll).hasCreditOn(vacancyApplicationId, DAY);
        order.verify(attendanceService).inCheckInWindow(dayShift(), DAY, at(DAY, 9, 0));
        order.verify(attendances).save(absence);
        order.verify(attendanceService).reopenPayProgress(vacancyApplicationId, DAY);
        order.verify(attendanceService).publishIfFinal(absence, dayShift());
    }

    @Test
    void recordManualAttendance_onADateNotEmployed_isRefusedBeforeAnyLockOrCreditRead() {
        doThrow(new BusinessRuleException("The shift of 30 Nov 2026 is outside this assignment's working days "
                + "(1 Dec 2026 onwards).")).when(attendanceService).requireEmployedOn(any(), eq(DAY));

        assertThatThrownBy(() -> service().recordManualAttendance(vacancyApplicationId, DAY, at(DAY, 9, 0),
                at(DAY, 18, 0), recordedByAdminId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("outside this assignment's working days");

        verify(attendances, never()).lockAssignmentDays(anyLong());
        verify(attendances, never()).findByVacancyApplicationIdAndAttendanceDateForUpdate(any(), any());
        verifyNoInteractions(payroll);
    }

    @Test
    void recordManualAttendance_onASettledAssignment_isRefused_beforeAnyLockOrOtherRule() {
        when(vacancyApplicationLookup.get(vacancyApplicationId))
                .thenReturn(settled(vacancyApplicationId, VacancyType.DAILY));

        assertThatThrownBy(() -> service().recordManualAttendance(vacancyApplicationId, DAY, at(DAY, 9, 0),
                at(DAY, 18, 0), recordedByAdminId))
                .isInstanceOfSatisfying(BusinessRuleException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT))
                .hasMessage(SETTLED);

        // Plan §18 AP-1: refused as soon as the assignment is read - no employed-day check, no lock, no credit read.
        verify(attendanceService, never()).requireEmployedOn(any(), any());
        verify(attendances, never()).lockAssignmentDays(anyLong());
        verify(attendances, never()).findByVacancyApplicationIdAndAttendanceDateForUpdate(any(), any());
        verifyNoInteractions(payroll);
        verify(attendances, never()).save(any());
        assertThat(savedApprovals).isEmpty();
        verify(attendanceService, never()).reopenPayProgress(any(), any());
        verify(attendanceService, never()).publishIfFinal(any(), any());
    }

    @Test
    void recordManualAttendance_accepted_movesTheSettledMarkBack_andOffersTheDayToPayroll_afterItsDecisions() {
        // No other admin could approve: the entry is self-approved, so it may leave the day final at once.
        when(adminActorLookup.existsOtherAdminWithPermission(recordedByAdminId, "attendance.approve"))
                .thenReturn(false);

        AttendanceDetailView result = service().recordManualAttendance(vacancyApplicationId, DAY, at(DAY, 9, 0),
                at(DAY, 18, 0), recordedByAdminId);

        ArgumentCaptor<Attendance> saved = ArgumentCaptor.forClass(Attendance.class);
        verify(attendances).save(saved.capture());
        AttendanceApproval entry = current(ApprovalSubject.MANUAL_ENTRY);
        assertThat(entry.getStatus()).isEqualTo(ApprovalStatus.SELF_APPROVED);
        // Inside the entry's transaction, once the day and its decision are saved (plan §18 AP-5, AP-4).
        InOrder order = inOrder(attendances, approvalRepository, attendanceService);
        order.verify(attendances).save(saved.getValue());
        order.verify(approvalRepository).save(entry);
        order.verify(attendanceService).reopenPayProgress(vacancyApplicationId, DAY);
        order.verify(attendanceService).publishIfFinal(saved.getValue(), dayShift());
        // Payroll credits the day after the commit, so the answer still shows it as not credited.
        assertThat(result.row().id()).isEqualTo(saved.getValue().getId());
        assertThat(result.row().credited()).isFalse();
    }

    @Test
    void recordManualAttendanceBulk_aCreditedDayOrASettledAssignment_failsAlone_theOthersAreEntered() {
        UUID creditedId = UUID.randomUUID();
        UUID settledId = UUID.randomUUID();
        UUID goodId = UUID.randomUUID();
        when(vacancyApplicationLookup.get(creditedId)).thenReturn(assignment(creditedId, VacancyType.DAILY));
        when(vacancyApplicationLookup.get(settledId)).thenReturn(settled(settledId, VacancyType.DAILY));
        when(vacancyApplicationLookup.get(goodId)).thenReturn(assignment(goodId, VacancyType.DAILY));
        when(payroll.hasCreditOn(creditedId, DAY)).thenReturn(true);

        BulkActionResult result = service().recordManualAttendanceBulk(List.of(creditedId, settledId, goodId), DAY,
                at(DAY, 9, 0), at(DAY, 18, 0), recordedByAdminId);

        assertThat(result.successCount()).isEqualTo(1);
        assertThat(result.failures()).containsExactly(
                new BulkActionFailure(creditedId, entryLocked("30 Nov 2026")),
                new BulkActionFailure(settledId, SETTLED));
        ArgumentCaptor<Attendance> saved = ArgumentCaptor.forClass(Attendance.class);
        verify(attendances).save(saved.capture());
        assertThat(saved.getValue().getVacancyApplicationId()).isEqualTo(goodId);
        // Each item takes its own day lock in its own transaction; the settled one is refused before taking any.
        verify(attendances).lockAssignmentDays(CreditedDayLock.dayLockKey(creditedId));
        verify(attendances).lockAssignmentDays(CreditedDayLock.dayLockKey(goodId));
        verify(attendances, times(2)).lockAssignmentDays(anyLong());
        verify(transactionManager).commit(any());
        verify(transactionManager, times(2)).rollback(any());
        // Only the entered day moves the settled mark back and is offered to payroll.
        verify(attendanceService).reopenPayProgress(any(), any());
        verify(attendanceService).reopenPayProgress(goodId, DAY);
        verify(attendanceService).publishIfFinal(any(), any());
        verify(attendanceService).publishIfFinal(saved.getValue(), assignment(goodId, VacancyType.DAILY));
    }

    @Test
    void recordUnitsCompleted_onACreditedDay_isRefusedWithDayCredited_andKeepsTheCreditedUnits() {
        // A Piece Rate day credited with its approved 10 units: a different count needs a correction request.
        Attendance day = punchedInAndOut(DAY);
        day.recordUnitsCompleted(new BigDecimal("10"), recordedByAdminId);
        AttendanceApproval units = seed(AttendanceApproval.units(day.getId(), new BigDecimal("10"), recordedByAdminId,
                EARLIER));
        units.approve(approvingAdminId, EARLIER, null, new BigDecimal("10"));
        when(attendances.findByIdForUpdate(day.getId())).thenReturn(Optional.of(day));
        when(vacancyApplicationLookup.get(vacancyApplicationId)).thenReturn(pieceRate());
        credited(DAY);

        assertDayCredited(() -> service().recordUnitsCompleted(day.getId(), new BigDecimal("12"), recordedByAdminId),
                unitsLocked("30 Nov 2026"));

        assertThat(day.getUnitsCompleted()).isEqualByComparingTo("10");
        verify(attendances, never()).save(any());
        assertThat(savedApprovals).containsExactly(units);
        assertThat(units.isCurrent()).isTrue();
        verify(attendanceService, never()).publishIfFinal(any(), any());
    }

    @Test
    void recordUnitsCompleted_onASettledAssignment_isRefused_withoutAskingPayroll() {
        Attendance day = punchedInAndOut(DAY);
        when(attendances.findByIdForUpdate(day.getId())).thenReturn(Optional.of(day));
        when(vacancyApplicationLookup.get(vacancyApplicationId))
                .thenReturn(settled(vacancyApplicationId, VacancyType.PIECE_RATE));

        assertThatThrownBy(() -> service().recordUnitsCompleted(day.getId(), new BigDecimal("12"), recordedByAdminId))
                .isInstanceOfSatisfying(BusinessRuleException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT))
                .hasMessage(SETTLED);

        // Plan §18 AP-1: refused before payroll is asked and before anything is written.
        verifyNoInteractions(payroll);
        assertThat(day.getUnitsCompleted()).isNull();
        verify(attendances, never()).save(any());
        assertThat(savedApprovals).isEmpty();
        verify(attendanceService, never()).publishIfFinal(any(), any());
    }

    @Test
    void recordUnitsCompleted_onANonPresentOrNonPieceRateDay_keepsItsOwnRefusal_evenWhenCredited() {
        // Those two checks come first; the credited-day check follows them.
        Attendance absence = withId(new Attendance(vacancyApplicationId, DAY, AttendanceStatus.ABSENT_UNEXCUSED));
        when(attendances.findByIdForUpdate(absence.getId())).thenReturn(Optional.of(absence));
        Attendance dailyDay = punchedInAndOut(DAY);
        // The assignment is Daily (setUp).
        when(attendances.findByIdForUpdate(dailyDay.getId())).thenReturn(Optional.of(dailyDay));
        credited(DAY);

        assertThatThrownBy(() -> service().recordUnitsCompleted(absence.getId(), new BigDecimal("5"),
                recordedByAdminId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("PRESENT day");
        assertThatThrownBy(() -> service().recordUnitsCompleted(dailyDay.getId(), new BigDecimal("5"),
                recordedByAdminId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("Units-completed can only be recorded for a PIECE_RATE assignment.");
        verify(payroll, never()).hasCreditOn(any(), any());
    }

    @Test
    void recordUnitsCompleted_readsTheCreditUnderTheRowLock_takesNoDayLock_andOffersTheDayToPayroll() {
        Attendance day = punchedInAndOut(DAY);
        when(attendances.findByIdForUpdate(day.getId())).thenReturn(Optional.of(day));
        when(vacancyApplicationLookup.get(vacancyApplicationId)).thenReturn(pieceRate());

        service().recordUnitsCompleted(day.getId(), new BigDecimal("12"), recordedByAdminId);

        // Plan §18 AP-6: payroll's answer is read under the row lock, before the write; once the decision is opened the
        // day is offered to payroll (AP-4: a self-approved count can leave it final).
        AttendanceApproval units = current(ApprovalSubject.UNITS);
        InOrder order = inOrder(attendances, payroll, approvalRepository, attendanceService);
        order.verify(attendances).findByIdForUpdate(day.getId());
        order.verify(payroll).hasCreditOn(vacancyApplicationId, DAY);
        order.verify(attendances).save(day);
        order.verify(approvalRepository).save(units);
        order.verify(attendanceService).publishIfFinal(day, pieceRate());
        // A units day always has its row: no day lock (never taken while holding a row lock). Only a manual entry
        // moves the settled mark back (AP-5).
        verify(attendances, never()).lockAssignmentDays(anyLong());
        verify(attendanceService, never()).reopenPayProgress(any(), any());
    }

    @Test
    void getDetail_marksTheDayCredited_onceAPayrollCreditExists() {
        Attendance day = enteredEarlier(DAY, at(DAY, 9, 0), at(DAY, 18, 0), null);
        when(attendances.findById(day.getId())).thenReturn(Optional.of(day));

        assertThat(service().getDetail(day.getId()).row().credited()).isFalse();
        credited(DAY);
        assertThat(service().getDetail(day.getId()).row().credited()).isTrue();

        // Payroll's answer for the one day shown, read without any lock: a view only shows it (plan §18 AP-6).
        verify(payroll, times(2)).hasCreditOn(vacancyApplicationId, DAY);
        verify(attendances, never()).lockAssignmentDays(anyLong());
    }
}
