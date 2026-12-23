package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.attendance.application.PayrollSweepResult.Problem;
import in.anytimework.atwbackend.attendance.application.PayrollSweepResult.Waiting;
import in.anytimework.atwbackend.attendance.application.PayrollSweepResult.WaitingReason;
import in.anytimework.atwbackend.attendance.domain.ApprovalSubject;
import in.anytimework.atwbackend.attendance.domain.Attendance;
import in.anytimework.atwbackend.attendance.domain.AttendanceApproval;
import in.anytimework.atwbackend.attendance.domain.AttendanceApprovalRepository;
import in.anytimework.atwbackend.attendance.domain.AttendanceRepository;
import in.anytimework.atwbackend.attendance.domain.AttendanceStatus;
import in.anytimework.atwbackend.identity.application.lookup.AdminActorLookupService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCreditIngestionService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest.Day;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest.DayKind;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest.Shift;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest.Trial;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentEndingService;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentLookupService;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentSummary;
import in.anytimework.atwbackend.vacancy.domain.AssignmentEndedReason;
import in.anytimework.atwbackend.vacancy.domain.PayoutFrequency;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Pure unit tests (no Spring context, no database) for {@link PayrollCreditSweepService}: which days it hands to
 * payroll and with what facts, where it stops, and when it releases, forfeits and settles (design 1f §20.2). Payroll
 * ({@link PayrollCreditIngestionService}) is a mock: the money is tested in payroll's own tests.
 *
 * <p>A day's decisions (step 1h-2, plan §18 AL-2) are {@link AttendanceApproval} rows, read through the real
 * {@link AttendanceApprovals}. Its repository is a mock that serves the current decisions a test saved (see
 * {@code saved}), the way the real query does, so the sweep's one read per walk runs as in production.</p>
 *
 * <p>The clock is fixed in Asia/Kolkata at 09:00 (the tests of the "shift has ended" boundary sweep at other times of
 * day). "Today" is Thursday 15 October 2026, so yesterday is Wednesday the 14th; October 2026's Sundays are the 4th,
 * 11th, 18th and 25th. The default assignment is a Daily vacancy running 5-31 October (09:00-18:00, 60-minute unpaid
 * lunch, Sunday off), the worker assigned on Monday the 5th.</p>
 *
 * <p>The walk reads its days and their decisions in a read-only transaction (plan §18 AO-19), run by a
 * {@code TransactionTemplate} on a mocked {@link PlatformTransactionManager}.</p>
 */
class PayrollCreditSweepServiceTest {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final LocalDate TODAY = oct(15);
    private static final LocalDate YESTERDAY = oct(14);
    /** When the decisions were asked for and decided: the sweep never reads these times. */
    private static final Instant ASKED_AT = Instant.parse("2026-10-14T12:30:00Z");
    private static final Instant DECIDED_AT = Instant.parse("2026-10-14T13:30:00Z");

    private final AttendanceRepository attendances = mock(AttendanceRepository.class);
    private final AttendanceApprovalRepository approvalRepository = mock(AttendanceApprovalRepository.class);
    private final AttendanceApprovals approvals = new AttendanceApprovals(approvalRepository,
            mock(AdminActorLookupService.class));
    private final AttendanceService attendanceService = mock(AttendanceService.class);
    private final VacancyAssignmentLookupService assignmentLookup = mock(VacancyAssignmentLookupService.class);
    private final VacancyAssignmentEndingService assignmentEnding = mock(VacancyAssignmentEndingService.class);
    private final PayrollCreditIngestionService payroll = mock(PayrollCreditIngestionService.class);
    /** A plain mock behind the walk's snapshot read; its getTransaction hands out {@link #transactionStatus}. */
    private final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
    private final TransactionStatus transactionStatus = mock(TransactionStatus.class);

    private final UUID id = UUID.randomUUID();
    private final UUID vacancyId = UUID.randomUUID();
    private final UUID workerId = UUID.randomUUID();
    private final UUID companyId = UUID.randomUUID();
    private final UUID designationId = UUID.randomUUID();
    private final UUID companyAddressId = UUID.randomUUID();
    /** The admin who entered a day or units by hand (the maker), and another admin who decides. */
    private final UUID maker = UUID.randomUUID();
    private final UUID approver = UUID.randomUUID();

    /** The decisions table behind the mocked repository: every decision a test saved, superseded ones too. */
    private final List<AttendanceApproval> decisions = new ArrayList<>();
    /** The attendance ids each read of the current decisions asked for, in order. */
    private final List<List<UUID>> decisionReads = new ArrayList<>();

    @BeforeEach
    void eachDayGetsOneCredit() {
        when(payroll.ingestDay(any())).thenReturn(1);
        when(assignmentEnding.markPayrollSettled(any(), any())).thenReturn(true);
        // The check-out rule's overtime threshold: past a 15-minute grace (no "starts after" hours above it).
        when(attendanceService.minimumOvertimeMinutes(any(), any())).thenReturn(OptionalInt.of(16));
        // By default a worked day is a whole 9:00-18:00 shift (its minutes inside the shift, AJ-8).
        when(attendanceService.minutesInShift(any(), any())).thenReturn(540L);
        // By default the worker has come at least once, so a Salary week-off is paid; the FIRST_DAY_PENDING tests stub
        // "no row at all".
        when(attendances.findLatestAttendanceDate(any())).thenReturn(Optional.of(oct(1)));
        // The decisions table: the asked days' current (not superseded) decisions, as the real query returns them.
        when(approvalRepository.findByAttendanceIdInAndSupersededAtIsNull(any())).thenAnswer(invocation -> {
            Collection<UUID> attendanceIds = invocation.getArgument(0);
            decisionReads.add(List.copyOf(attendanceIds));
            return decisions.stream()
                    .filter(d -> d.isCurrent() && attendanceIds.contains(d.getAttendanceId()))
                    .toList();
        });
        // The walk's snapshot read (a TransactionTemplate) opens this status, reads, then commits it.
        when(transactionManager.getTransaction(any())).thenReturn(transactionStatus);
    }

    private PayrollCreditSweepService service(LocalDate today) {
        return service(today, LocalTime.of(9, 0));
    }

    /** The service with its clock at {@code timeOfDay} (IST) on {@code today}, for the "shift has ended" tests. */
    private PayrollCreditSweepService service(LocalDate today, LocalTime timeOfDay) {
        Clock clock = Clock.fixed(ist(today, timeOfDay), IST);
        return new PayrollCreditSweepService(attendances, approvals, attendanceService, assignmentLookup,
                assignmentEnding, payroll, clock, transactionManager);
    }

    private PayrollCreditSweepService service() {
        return service(TODAY);
    }

    // ---- fixtures ---------------------------------------------------------------------------------

    private static LocalDate oct(int day) {
        return LocalDate.of(2026, 10, day);
    }

    private static Instant ist(LocalDate date, LocalTime time) {
        return date.atTime(time).atZone(IST).toInstant();
    }

    /** The assignment as the vacancy module describes it; change the fields, then {@link #stub()} it. */
    private final class Fixture {
        UUID applicationId = id;
        boolean accepted = true;
        VacancyType type = VacancyType.DAILY;
        Instant assignedAt = ist(oct(5), LocalTime.of(10, 0));
        LocalDate vacancyStart = oct(5);
        LocalDate vacancyEnd = oct(31);
        LocalTime shiftStart = LocalTime.of(9, 0);
        LocalTime shiftEnd = LocalTime.of(18, 0);
        Set<DayOfWeek> weekOffDays = Set.of(DayOfWeek.SUNDAY);
        boolean overtimeAllowed;
        Integer trialDays;
        Integer trialHours;
        boolean trialPaid;
        Instant endedAt;
        AssignmentEndedReason endedReason;

        VacancyAssignmentSummary build() {
            return new VacancyAssignmentSummary(applicationId, vacancyId, workerId, companyId,
                    accepted && endedAt == null, assignedAt, type, shiftStart, shiftEnd, weekOffDays,
                    new BigDecimal("800.00"), overtimeAllowed, PayoutFrequency.MONTHLY, trialDays, trialHours,
                    trialPaid, false, vacancyEnd, designationId, companyAddressId, vacancyStart, endedAt, endedReason,
                    60, false);
        }

        /** A night shift: 22:00 to 06:00 the next morning, so a shift crosses midnight. */
        Fixture nightShift() {
            shiftStart = LocalTime.of(22, 0);
            shiftEnd = LocalTime.of(6, 0);
            return this;
        }

        Fixture stub() {
            when(assignmentLookup.get(applicationId)).thenReturn(build());
            return this;
        }
    }

    private Fixture endedBy(AssignmentEndedReason reason, Instant endedAt) {
        Fixture fixture = new Fixture();
        fixture.endedReason = reason;
        fixture.endedAt = endedAt;
        return fixture;
    }

    private static Attendance withId(Attendance row) {
        ReflectionTestUtils.setField(row, "id", UUID.randomUUID());
        return row;
    }

    /** A worked day punched online 09:00-18:00 IST without overtime: final once checked out. */
    private Attendance worked(LocalDate date) {
        return worked(date, LocalTime.of(9, 0), LocalTime.of(18, 0), null);
    }

    /** A worked day punched online between these IST times, with the overtime minutes recorded at check-out. */
    private Attendance worked(LocalDate date, LocalTime in, LocalTime out, Integer overtimeMinutes) {
        return workedBetween(date, ist(date, in), ist(date, out), overtimeMinutes);
    }

    private Attendance workedBetween(LocalDate date, Instant in, Instant out, Integer overtimeMinutes) {
        Attendance row = new Attendance(id, date, in, null, null, false, null, true, 0.97);
        row.recordCheckOut(out, null, null, false, null, true, 0.97, overtimeMinutes);
        return withId(row);
    }

    /** A night shift worked from 22:00 on {@code date} to 06:00 the next morning (IST), without overtime. */
    private Attendance workedNight(LocalDate date) {
        return workedBetween(date, ist(date, LocalTime.of(22, 0)), ist(date.plusDays(1), LocalTime.of(6, 0)), null);
    }

    private Attendance checkedInOnly(LocalDate date) {
        return withId(new Attendance(id, date, ist(date, LocalTime.of(9, 0)), null, null, false, null, true, 0.97));
    }

    /** A day the maker entered by hand, 09:00-18:00 IST without overtime, with no decision saved yet. */
    private Attendance manual(LocalDate date) {
        return withId(new Attendance(id, date, ist(date, LocalTime.of(9, 0)), ist(date, LocalTime.of(18, 0)), null,
                maker, false));
    }

    /** A manual entry still waiting for another admin's approval (a pending MANUAL_ENTRY decision). */
    private Attendance awaitingApproval(LocalDate date) {
        Attendance row = manual(date);
        pending(row, ApprovalSubject.MANUAL_ENTRY);
        return row;
    }

    private Attendance absent(LocalDate date) {
        return withId(new Attendance(id, date, AttendanceStatus.ABSENT_UNEXCUSED));
    }

    /** Saves a decision in the decisions table, where the sweep's read finds it, with the id JPA would give it. */
    private AttendanceApproval saved(AttendanceApproval decision) {
        ReflectionTestUtils.setField(decision, "id", UUID.randomUUID());
        decisions.add(decision);
        return decision;
    }

    /**
     * Saves a pending decision of {@code subject} on {@code row}, asked the way attendance asks it: a manual entry or
     * units by the maker, the rest by the worker's punch or the system (no maker). An overtime decision asks for the
     * row's recorded minutes (the row must have some); a units decision for 40 units.
     */
    private AttendanceApproval pending(Attendance row, ApprovalSubject subject) {
        return saved(switch (subject) {
            case MANUAL_ENTRY -> AttendanceApproval.manualEntry(row.getId(), maker, row.getCheckInAt(),
                    row.getCheckOutAt(), ASKED_AT);
            case OVERTIME -> AttendanceApproval.overtime(row.getId(), row.getOvertimeMinutes(), null, ASKED_AT);
            case UNITS -> AttendanceApproval.units(row.getId(), new BigDecimal("40"), maker, ASKED_AT);
            default -> AttendanceApproval.request(row.getId(), subject, null, ASKED_AT);
        });
    }

    /** {@link #pending}, then approved in full (the requested minutes or units) by another admin. */
    private AttendanceApproval approved(Attendance row, ApprovalSubject subject) {
        AttendanceApproval decision = pending(row, subject);
        decision.approve(approver, DECIDED_AT, decision.getRequestedMinutes(), decision.getRequestedUnits());
        return decision;
    }

    /** {@link #pending}, then rejected with a reason by another admin (never a forgotten check-out: it can't be). */
    private AttendanceApproval rejected(Attendance row, ApprovalSubject subject) {
        AttendanceApproval decision = pending(row, subject);
        decision.reject(approver, DECIDED_AT, "Not agreed with the company");
        return decision;
    }

    private void stubRows(LocalDate from, LocalDate to, Attendance... rows) {
        stubRows(id, from, to, rows);
    }

    private void stubRows(UUID applicationId, LocalDate from, LocalDate to, Attendance... rows) {
        when(attendances.findByVacancyApplicationIdInAndAttendanceDateBetweenOrderByAttendanceDateAsc(
                List.of(applicationId), from, to)).thenReturn(List.of(rows));
    }

    private void stubCreditedThrough(LocalDate date) {
        when(payroll.latestCreditDate(id)).thenReturn(Optional.of(date));
    }

    private List<PayrollIngestionRequest> ingested(int calls) {
        ArgumentCaptor<PayrollIngestionRequest> captor = ArgumentCaptor.forClass(PayrollIngestionRequest.class);
        verify(payroll, times(calls)).ingestDay(captor.capture());
        return captor.getAllValues();
    }

    private List<LocalDate> ingestedDates(int calls) {
        return ingested(calls).stream().map(r -> r.day().date()).toList();
    }

    // =================================================================================================
    // Employed window: start, end by ending reason, up to yesterday, then settle
    // =================================================================================================

    @Test
    void workerRemovedAfterTodaysShift_isNotSettledToday_andIsSettledTomorrow() {
        endedBy(AssignmentEndedReason.COMPANY_REMOVAL, ist(TODAY, LocalTime.of(18, 30))).stub();
        when(attendances.findLatestAttendanceDateOnOrBefore(id, TODAY)).thenReturn(Optional.of(TODAY));
        stubCreditedThrough(YESTERDAY);

        SweepOutcome today = service(TODAY).sweepOne(id);

        // Today's shift is the last employed day, but credits stop at yesterday: nothing to do yet.
        assertThat(today.settled()).isFalse();
        assertThat(today.waiting()).isNull();
        verify(payroll, never()).ingestDay(any());
        verify(assignmentEnding, never()).markPayrollSettled(any(), any());

        stubRows(TODAY, TODAY, worked(TODAY));

        SweepOutcome tomorrow = service(TODAY.plusDays(1)).sweepOne(id);

        assertThat(ingestedDates(1)).containsExactly(TODAY);
        assertThat(tomorrow.creditsCreated()).isEqualTo(1);
        assertThat(tomorrow.settled()).isTrue();
        verify(assignmentEnding).markPayrollSettled(eq(id), any());
    }

    @Test
    void workerRemovedBeforeTheShift_endsTheDayBefore_andIsSettledAtOnce() {
        endedBy(AssignmentEndedReason.COMPANY_REMOVAL, ist(TODAY, LocalTime.of(8, 0))).stub();
        when(attendances.findLatestAttendanceDateOnOrBefore(id, TODAY)).thenReturn(Optional.of(YESTERDAY));
        stubCreditedThrough(YESTERDAY);

        SweepOutcome outcome = service().sweepOne(id);

        assertThat(outcome.settled()).isTrue();
        verify(payroll, never()).ingestDay(any());
        verify(assignmentEnding).markPayrollSettled(eq(id), any());
    }

    @Test
    void vacancyEndDatePassed_walksToTheEndDate_thenSettles() {
        Fixture fixture = new Fixture();
        fixture.vacancyEnd = oct(10); // a Saturday, before yesterday
        fixture.stub();
        stubCreditedThrough(oct(8));
        stubRows(oct(9), oct(10), worked(oct(9)), worked(oct(10)));

        SweepOutcome outcome = service().sweepOne(id);

        assertThat(ingestedDates(2)).containsExactly(oct(9), oct(10));
        assertThat(outcome.settled()).isTrue();
        verify(assignmentEnding).markPayrollSettled(eq(id), any());
    }

    @Test
    void activeAssignment_creditedThroughYesterday_isNotSettled() {
        new Fixture().stub(); // vacancy runs to the 31st
        stubCreditedThrough(YESTERDAY);

        SweepOutcome outcome = service().sweepOne(id);

        assertThat(outcome.settled()).isFalse();
        assertThat(outcome.waiting()).isNull();
        verify(payroll, never()).ingestDay(any());
        verify(assignmentEnding, never()).markPayrollSettled(any(), any());
        verify(payroll, never()).hasHeldCredits(any());
    }

    @Test
    void day1NoShow_creditsNothingAtAll_andSettles() {
        Fixture fixture = endedBy(AssignmentEndedReason.DAY1_NO_SHOW, ist(oct(6), LocalTime.of(0, 5)));
        fixture.type = VacancyType.SALARY; // not even a Salary week-off is paid
        fixture.stub();

        SweepOutcome outcome = service().sweepOne(id);

        assertThat(outcome.daysProcessed()).isZero();
        assertThat(outcome.settled()).isTrue();
        verify(payroll, never()).ingestDay(any());
        verify(attendances, never()).findByVacancyApplicationIdInAndAttendanceDateBetweenOrderByAttendanceDateAsc(
                any(), any(), any());
        verify(assignmentEnding).markPayrollSettled(eq(id), any());
    }

    @Test
    void autoExit_endsOnTheTriggeringAbsence_soNoWeekOffIsPaidAfterIt() {
        // Absent Thu 8th, Fri 9th, Sat 10th: Monday's close-out recorded the third absence and ended the assignment.
        Fixture fixture = endedBy(AssignmentEndedReason.AUTO_EXIT_ABSENCE, ist(oct(12), LocalTime.of(0, 5)));
        fixture.type = VacancyType.SALARY;
        fixture.stub();
        when(attendances.findLatestAttendanceDateOnOrBefore(id, oct(12))).thenReturn(Optional.of(oct(10)));
        stubCreditedThrough(oct(7));
        stubRows(oct(8), oct(10), absent(oct(8)), absent(oct(9)), absent(oct(10)));

        SweepOutcome outcome = service().sweepOne(id);

        verify(payroll, never()).ingestDay(any()); // Sunday the 11th is after the leaving day
        assertThat(outcome.waiting()).isNull();
        assertThat(outcome.settled()).isTrue();
        verify(assignmentEnding).markPayrollSettled(eq(id), any());
    }

    @Test
    void endedAssignment_missingWorkingDay_isAnUnpaidAbsence_andTheWalkGoesOn() {
        endedBy(AssignmentEndedReason.COMPANY_REMOVAL, ist(oct(12), LocalTime.of(8, 0))).stub();
        when(attendances.findLatestAttendanceDateOnOrBefore(id, oct(12))).thenReturn(Optional.of(oct(10)));
        stubCreditedThrough(oct(7));
        // Fri 9th has no row (the close-out never visits ended assignments); Sun 11th is a week-off.
        stubRows(oct(8), oct(11), worked(oct(8)), worked(oct(10)));

        SweepOutcome outcome = service().sweepOne(id);

        assertThat(ingestedDates(2)).containsExactly(oct(8), oct(10));
        assertThat(outcome.waiting()).isNull();
        assertThat(outcome.settled()).isTrue();
    }

    @Test
    void workerAssignedBeforeTheVacancyStarts_theWalkBeginsOnTheVacancyStartDate() {
        Fixture fixture = new Fixture();
        fixture.assignedAt = ist(oct(1), LocalTime.of(10, 0));
        fixture.vacancyStart = oct(5);
        fixture.stub();
        stubRows(oct(5), YESTERDAY, awaitingApproval(oct(5)));

        SweepOutcome outcome = service().sweepOne(id);

        assertThat(outcome.waiting()).isEqualTo(new Waiting(id, oct(5), WaitingReason.APPROVAL_PENDING));
    }

    @Test
    void workerAssignedAfterTheVacancyStarted_theWalkBeginsOnTheAssignmentDate_inIndianTime() {
        Fixture fixture = new Fixture();
        fixture.vacancyStart = oct(1);
        fixture.assignedAt = Instant.parse("2026-10-06T20:00:00Z"); // 01:30 on the 7th in IST
        fixture.stub();
        stubRows(oct(7), YESTERDAY, awaitingApproval(oct(7)));

        SweepOutcome outcome = service().sweepOne(id);

        assertThat(outcome.waiting()).isEqualTo(new Waiting(id, oct(7), WaitingReason.APPROVAL_PENDING));
    }

    /**
     * Plan §18 AO-Q4: accepted at 20:00 on Mon 5 Oct, after that day's 09:00-18:00 shift ended, the worker's day 1 is
     * Tue 6 Oct, so the walk starts there (the 5th is no missing day of theirs).
     */
    @Test
    void workerAcceptedAfterThatDaysShiftEnded_theWalkBeginsTheNextDay() {
        Fixture fixture = new Fixture();
        fixture.assignedAt = ist(oct(5), LocalTime.of(20, 0));
        fixture.stub();
        stubRows(oct(6), YESTERDAY, awaitingApproval(oct(6)));

        SweepOutcome outcome = service().sweepOne(id);

        assertThat(outcome.waiting()).isEqualTo(new Waiting(id, oct(6), WaitingReason.APPROVAL_PENDING));
    }

    /**
     * ... so on a Salary vacancy, a worker accepted at 19:00 on Sat 10 Oct has day 1 on Sun 11 Oct, a week-off: a paid
     * day off once they have come, while Saturday is no day of theirs at all.
     */
    @Test
    void salaryWorkerAcceptedOnASaturdayEvening_dayOneIsTheSundayOff_andTheSaturdayIsNotHis() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.SALARY;
        fixture.assignedAt = ist(oct(10), LocalTime.of(19, 0));
        fixture.stub();
        when(attendances.findLatestAttendanceDate(id)).thenReturn(Optional.of(oct(12)));
        stubRows(oct(11), oct(12), worked(oct(12)));

        SweepOutcome outcome = service(oct(13)).sweepOne(id);

        List<PayrollIngestionRequest> requests = ingested(2);
        assertThat(requests.get(0).day()).isEqualTo(Day.paidDayOff(oct(11)));
        assertThat(requests.get(1).day().date()).isEqualTo(oct(12));
        assertThat(requests.get(1).day().kind()).isEqualTo(DayKind.WORKED);
        assertThat(outcome.waiting()).isNull();
    }

    /**
     * Accepted at 19:00 on Mon 5 Oct, the vacancy's last day, after its last shift ended (plan §18 AO-Q4): day 1 is after
     * the end date, so the employed window is empty - nothing is credited, nothing waits, and the assignment settles.
     */
    @Test
    void workerAcceptedAfterTheVacancysLastShift_hasNoEmployedDay_andSettlesWithoutACredit() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.SALARY;
        fixture.vacancyEnd = oct(5);
        fixture.assignedAt = ist(oct(5), LocalTime.of(19, 0));
        fixture.stub();
        when(attendances.findLatestAttendanceDate(id)).thenReturn(Optional.empty());

        SweepOutcome outcome = service(oct(7)).sweepOne(id);

        assertThat(outcome.daysProcessed()).isZero();
        assertThat(outcome.waiting()).isNull();
        assertThat(outcome.settled()).isTrue();
        verify(payroll, never()).ingestDay(any());
        verify(attendances, never()).findByVacancyApplicationIdInAndAttendanceDateBetweenOrderByAttendanceDateAsc(
                any(), any(), any());
        verify(assignmentEnding).markPayrollSettled(id, oct(5));
    }

    @Test
    void neverAcceptedApplication_isRefused() {
        Fixture fixture = new Fixture();
        fixture.accepted = false;
        fixture.stub();

        assertThatThrownBy(() -> service().sweepOne(id)).isInstanceOf(BusinessRuleException.class);
        verify(payroll, never()).ingestDay(any());
    }

    // =================================================================================================
    // A day is walked once its shift has ended (the close-out's boundary, plan §18 AO-19): night shifts
    // =================================================================================================

    /**
     * Swept at 00:15 on Monday the 12th, Sunday's 22:00-06:00 shift still takes check-ins until 06:00, so the walk
     * stops at Saturday the 10th, and Sunday's Salary week-off (no row: the worker may still come and work it) isn't
     * paid yet. Swept at 06:00, when that shift has ended, Sunday is walked and paid as a day off.
     */
    @Test
    void nightShift_yesterdayIsWalkedOnlyOnceItsShiftHasEnded_soASalaryWeekOffWaitsUntil0600() {
        Fixture fixture = new Fixture().nightShift();
        fixture.type = VacancyType.SALARY;
        fixture.stub();
        stubCreditedThrough(oct(9));
        stubRows(oct(10), oct(10), workedNight(oct(10))); // Saturday's shift ended at 06:00 on Sunday

        SweepOutcome justAfterMidnight = service(oct(12), LocalTime.of(0, 15)).sweepOne(id);

        verify(attendances).findByVacancyApplicationIdInAndAttendanceDateBetweenOrderByAttendanceDateAsc(
                List.of(id), oct(10), oct(10));
        assertThat(ingestedDates(1)).containsExactly(oct(10));
        assertThat(justAfterMidnight.waiting()).isNull();
        assertThat(justAfterMidnight.settled()).isFalse();

        stubCreditedThrough(oct(10));
        stubRows(oct(11), oct(11)); // still no row for Sunday

        SweepOutcome atTheShiftEnd = service(oct(12), LocalTime.of(6, 0)).sweepOne(id);

        List<PayrollIngestionRequest> requests = ingested(2);
        assertThat(requests.get(1).day()).isEqualTo(Day.paidDayOff(oct(11)));
        assertThat(atTheShiftEnd.daysProcessed()).isEqualTo(1);
        assertThat(atTheShiftEnd.waiting()).isNull();
    }

    /**
     * The same Sunday on the default day shift: its shift ended at 18:00, so a sweep at 00:15 on Monday walks it and
     * pays the week-off at once, as before AO-19 (the boundary follows the shift, not the time of day).
     */
    @Test
    void dayShift_sweptJustAfterMidnight_walksYesterday() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.SALARY;
        fixture.stub();
        stubCreditedThrough(oct(10));
        stubRows(oct(11), oct(11)); // no row for Sunday the 11th

        SweepOutcome outcome = service(oct(12), LocalTime.of(0, 15)).sweepOne(id);

        assertThat(ingested(1).get(0).day()).isEqualTo(Day.paidDayOff(oct(11)));
        assertThat(outcome.waiting()).isNull();
    }

    /**
     * An assignment ended on yesterday's night shift (see {@link #endedYesterdayOnANightShift}) isn't settled while
     * that shift is still scheduled (until 06:00 today): its last employed day isn't walked yet, though its row is
     * already checked out. Nothing is read either.
     */
    @ParameterizedTest
    @ValueSource(strings = {"00:15", "05:59"})
    void nightShift_anAssignmentEndingYesterday_isNotSettledWhileYesterdaysShiftRuns(LocalTime sweptAt) {
        endedYesterdayOnANightShift();

        SweepOutcome outcome = service(TODAY, sweptAt).sweepOne(id);

        assertThat(outcome.settled()).isFalse();
        assertThat(outcome.waiting()).isNull();
        verify(payroll, never()).ingestDay(any());
        verify(assignmentEnding, never()).markPayrollSettled(any(), any());
        verify(attendances, never()).findByVacancyApplicationIdInAndAttendanceDateBetweenOrderByAttendanceDateAsc(
                any(), any(), any());
        verify(transactionManager, never()).getTransaction(any());
    }

    /** From 06:00 today, when yesterday's night shift has ended, its last employed day is walked and it is settled. */
    @ParameterizedTest
    @ValueSource(strings = {"06:00", "23:59"})
    void nightShift_anAssignmentEndingYesterday_isSettledOnceYesterdaysShiftHasEnded(LocalTime sweptAt) {
        endedYesterdayOnANightShift();

        SweepOutcome outcome = service(TODAY, sweptAt).sweepOne(id);

        assertThat(ingestedDates(1)).containsExactly(YESTERDAY);
        assertThat(outcome.waiting()).isNull();
        assertThat(outcome.settled()).isTrue();
        verify(assignmentEnding).markPayrollSettled(id, oct(31));
    }

    /**
     * A night-shift assignment credited through the 13th, whose worker left Wednesday the 14th's shift at 23:30 and
     * was removed by the company at 23:45: the 14th has a row, so it is the last employed day.
     */
    private void endedYesterdayOnANightShift() {
        endedBy(AssignmentEndedReason.COMPANY_REMOVAL, ist(YESTERDAY, LocalTime.of(23, 45))).nightShift().stub();
        when(attendances.findLatestAttendanceDateOnOrBefore(id, YESTERDAY)).thenReturn(Optional.of(YESTERDAY));
        stubCreditedThrough(oct(13));
        Attendance leftEarly = workedBetween(YESTERDAY, ist(YESTERDAY, LocalTime.of(22, 0)),
                ist(YESTERDAY, LocalTime.of(23, 30)), null);
        stubRows(YESTERDAY, YESTERDAY, leftEarly);
    }

    // =================================================================================================
    // The walk: what each day hands to payroll, and where it stops
    // =================================================================================================

    @Test
    void workedDay_handsPayrollTheAssignmentAndTheDaysFacts() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.HOURLY;
        fixture.stub();
        stubCreditedThrough(oct(13));
        Attendance row = worked(YESTERDAY, LocalTime.of(9, 5), LocalTime.of(17, 40), null);
        stubRows(YESTERDAY, YESTERDAY, row);
        // Attendance's figure for the day (9:05 is within the grace, so 9:00 to 17:40) goes to payroll as it is.
        when(attendanceService.minutesInShift(any(), eq(row))).thenReturn(520L);

        SweepOutcome outcome = service().sweepOne(id);

        PayrollIngestionRequest request = ingested(1).get(0);
        assertThat(request.vacancyApplicationId()).isEqualTo(id);
        assertThat(request.vacancyId()).isEqualTo(vacancyId);
        assertThat(request.workerId()).isEqualTo(workerId);
        assertThat(request.companyId()).isEqualTo(companyId);
        assertThat(request.designationId()).isEqualTo(designationId);
        assertThat(request.companyAddressId()).isEqualTo(companyAddressId);
        assertThat(request.vacancyType()).isEqualTo(PayStructureType.HOURLY);
        assertThat(request.payRate()).isEqualByComparingTo("800.00");
        assertThat(request.shift()).isEqualTo(new Shift(LocalTime.of(9, 0), LocalTime.of(18, 0), 60, false));
        assertThat(request.overtimeAllowed()).isFalse();
        assertThat(request.trial()).isEqualTo(Trial.NONE);
        assertThat(request.day()).isEqualTo(new Day(YESTERDAY, DayKind.WORKED, false, row.getId(), row.getCheckInAt(),
                row.getCheckOutAt(), null, null, 520, false));
        assertThat(outcome.daysProcessed()).isEqualTo(1);
        assertThat(outcome.creditsCreated()).isEqualTo(1);
    }

    @Test
    void activeAssignment_missingRow_waitsForAttendance_andStopsThere() {
        new Fixture().stub();
        stubCreditedThrough(oct(11));
        stubRows(oct(12), YESTERDAY, worked(oct(12)), worked(YESTERDAY)); // Tue 13th has no row

        SweepOutcome outcome = service().sweepOne(id);

        assertThat(ingestedDates(1)).containsExactly(oct(12));
        assertThat(outcome.waiting()).isEqualTo(new Waiting(id, oct(13), WaitingReason.ATTENDANCE_MISSING));
        assertThat(outcome.settled()).isFalse();
        verify(assignmentEnding, never()).markPayrollSettled(any(), any());
    }

    @Test
    void dayAwaitingApproval_waitsApprovalPending() {
        new Fixture().stub();
        stubCreditedThrough(oct(13));
        stubRows(YESTERDAY, YESTERDAY, awaitingApproval(YESTERDAY));

        SweepOutcome outcome = service().sweepOne(id);

        assertThat(outcome.waiting()).isEqualTo(new Waiting(id, YESTERDAY, WaitingReason.APPROVAL_PENDING));
        verify(payroll, never()).ingestDay(any());
    }

    @Test
    void dayWithoutCheckOut_waitsCheckoutMissing() {
        new Fixture().stub();
        stubCreditedThrough(oct(13));
        stubRows(YESTERDAY, YESTERDAY, checkedInOnly(YESTERDAY));

        SweepOutcome outcome = service().sweepOne(id);

        assertThat(outcome.waiting()).isEqualTo(new Waiting(id, YESTERDAY, WaitingReason.CHECKOUT_MISSING));
        verify(payroll, never()).ingestDay(any());
    }

    @Test
    void pieceRateDay_unitsNotApproved_waitsUnitsPending() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.PIECE_RATE;
        fixture.stub();
        stubCreditedThrough(oct(12));
        Attendance unitsAwaitingApproval = worked(oct(13));
        unitsAwaitingApproval.recordUnitsCompleted(new BigDecimal("40"), maker);
        // Pending units wait in their own lane: UNITS_PENDING, not APPROVAL_PENDING.
        pending(unitsAwaitingApproval, ApprovalSubject.UNITS);
        stubRows(oct(13), YESTERDAY, unitsAwaitingApproval, worked(YESTERDAY));

        SweepOutcome outcome = service().sweepOne(id);

        assertThat(outcome.waiting()).isEqualTo(new Waiting(id, oct(13), WaitingReason.UNITS_PENDING));
        verify(payroll, never()).ingestDay(any());
    }

    @Test
    void pieceRateDay_noUnitsRecorded_waitsUnitsPending() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.PIECE_RATE;
        fixture.stub();
        stubCreditedThrough(oct(13));
        stubRows(YESTERDAY, YESTERDAY, worked(YESTERDAY)); // no UNITS decision at all

        SweepOutcome outcome = service().sweepOne(id);

        assertThat(outcome.waiting()).isEqualTo(new Waiting(id, YESTERDAY, WaitingReason.UNITS_PENDING));
        verify(payroll, never()).ingestDay(any());
    }

    @Test
    void pieceRateDay_unitsApproved_areHandedToPayroll() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.PIECE_RATE;
        fixture.stub();
        stubCreditedThrough(oct(12));
        Attendance fewerApproved = worked(oct(13));
        fewerApproved.recordUnitsCompleted(new BigDecimal("40"), maker);
        // The approver may approve fewer units than recorded (plan §18 AN-4): 35 of the 40 are paid.
        pending(fewerApproved, ApprovalSubject.UNITS).approve(approver, DECIDED_AT, null, new BigDecimal("35"));
        Attendance selfApproved = worked(YESTERDAY);
        selfApproved.recordUnitsCompleted(new BigDecimal("35.5"), maker);
        // No other admin could approve, so the maker's count stood at entry.
        saved(AttendanceApproval.units(selfApproved.getId(), new BigDecimal("35.5"), maker, ASKED_AT))
                .selfApprove(DECIDED_AT);
        stubRows(oct(13), YESTERDAY, fewerApproved, selfApproved);

        SweepOutcome outcome = service().sweepOne(id);

        List<PayrollIngestionRequest> requests = ingested(2);
        assertThat(requests.get(0).vacancyType()).isEqualTo(PayStructureType.PIECE_RATE);
        assertThat(requests.get(0).day().unitsCompleted()).isEqualByComparingTo("35");
        assertThat(requests.get(1).day().unitsCompleted()).isEqualByComparingTo("35.5");
        assertThat(outcome.waiting()).isNull();
    }

    /**
     * Rejected units are paid as 0 units, and the day is still credited (plan §18 AN-4: payroll still applies the
     * minimum-wage top-up when it is On).
     */
    @Test
    void pieceRateDay_unitsRejected_isCreditedWithZeroUnits() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.PIECE_RATE;
        fixture.stub();
        stubCreditedThrough(oct(13));
        Attendance row = worked(YESTERDAY);
        row.recordUnitsCompleted(new BigDecimal("40"), maker);
        rejected(row, ApprovalSubject.UNITS);
        stubRows(YESTERDAY, YESTERDAY, row);

        SweepOutcome outcome = service().sweepOne(id);

        assertThat(ingested(1).get(0).day().unitsCompleted()).isEqualByComparingTo("0");
        assertThat(outcome.waiting()).isNull();
    }

    /** A day waiting for a decision about the day and for its units is reported as waiting for the first. */
    @Test
    void pieceRateDay_aPendingDecisionAboutTheDay_isReportedBeforeItsUnits() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.PIECE_RATE;
        fixture.stub();
        stubCreditedThrough(oct(13));
        Attendance row = worked(YESTERDAY);
        row.recordUnitsCompleted(new BigDecimal("40"), maker);
        pending(row, ApprovalSubject.NORMAL_DAY);
        pending(row, ApprovalSubject.UNITS);
        stubRows(YESTERDAY, YESTERDAY, row);

        SweepOutcome outcome = service().sweepOne(id);

        assertThat(outcome.waiting()).isEqualTo(new Waiting(id, YESTERDAY, WaitingReason.APPROVAL_PENDING));
        verify(payroll, never()).ingestDay(any());
    }

    @Test
    void absencesEarnNothing_andTheWalkGoesOnPastThem() {
        new Fixture().stub();
        stubCreditedThrough(oct(11));
        Attendance excused = withId(new Attendance(id, oct(13), AttendanceStatus.ABSENT_EXCUSED));
        stubRows(oct(12), YESTERDAY, absent(oct(12)), excused, worked(YESTERDAY));

        SweepOutcome outcome = service().sweepOne(id);

        assertThat(ingestedDates(1)).containsExactly(YESTERDAY);
        assertThat(outcome.waiting()).isNull();
    }

    @Test
    void overtime_isCappedAtTheTimeFromTheScheduledShiftEndToTheCheckOut() {
        Fixture fixture = new Fixture();
        fixture.overtimeAllowed = true;
        fixture.stub();
        stubCreditedThrough(oct(11));
        // 12th: 120 minutes recorded, then the check-out was edited to 19:00 -> 60. 13th: 45 recorded, out at
        // 19:30 -> 45 (within the cap). 14th: 30 recorded but out at 17:30, before the shift end -> nothing.
        stubRows(oct(12), YESTERDAY,
                worked(oct(12), LocalTime.of(9, 0), LocalTime.of(19, 0), 120),
                worked(oct(13), LocalTime.of(9, 0), LocalTime.of(19, 30), 45),
                worked(YESTERDAY, LocalTime.of(9, 0), LocalTime.of(17, 30), 30));

        service().sweepOne(id);

        List<Integer> paid = ingested(3).stream().map(r -> r.day().overtimeMinutes()).toList();
        assertThat(paid).containsExactly(60, 45, null);
    }

    @Test
    void overtime_afterACheckInLaterThanTheShiftEnd_countsOnlyFromTheCheckIn() {
        Fixture fixture = new Fixture();
        fixture.overtimeAllowed = true;
        fixture.stub();
        stubCreditedThrough(oct(13));
        // In at 19:00, after the 18:00 shift end, out at 21:00: 180 minutes counted from the shift end were recorded,
        // but only the 120 minutes after the check-in were worked.
        stubRows(YESTERDAY, YESTERDAY, worked(YESTERDAY, LocalTime.of(19, 0), LocalTime.of(21, 0), 180));

        service().sweepOne(id);

        assertThat(ingested(1).get(0).day().overtimeMinutes()).isEqualTo(120);
    }

    @Test
    void overtime_anEditedCheckOutBelowTheThreshold_paysNothing_andAtTheThreshold_paysTheTimeAfterTheShiftEnd() {
        Fixture fixture = new Fixture();
        fixture.overtimeAllowed = true;
        fixture.stub();
        // Overtime Pay starts after 1 hour: the fewest minutes past the shift end that earn overtime is 60.
        when(attendanceService.minimumOvertimeMinutes(any(), any())).thenReturn(OptionalInt.of(60));
        stubCreditedThrough(oct(12));
        // 120 minutes recorded both days, then the check-out was edited: 18:30 (30 minutes, below the hour) earns
        // nothing; 19:00 (exactly 60) earns 60.
        stubRows(oct(13), YESTERDAY,
                worked(oct(13), LocalTime.of(9, 0), LocalTime.of(18, 30), 120),
                worked(YESTERDAY, LocalTime.of(9, 0), LocalTime.of(19, 0), 120));

        service().sweepOne(id);

        List<Integer> paid = ingested(2).stream().map(r -> r.day().overtimeMinutes()).toList();
        assertThat(paid).containsExactly(null, 60);
    }

    @Test
    void overtime_withoutAStartsAfterValueInTheLockedTerms_paysNothing() {
        Fixture fixture = new Fixture();
        fixture.overtimeAllowed = true;
        fixture.stub();
        when(attendanceService.minimumOvertimeMinutes(any(), any())).thenReturn(OptionalInt.empty());
        stubCreditedThrough(oct(13));
        stubRows(YESTERDAY, YESTERDAY, worked(YESTERDAY, LocalTime.of(9, 0), LocalTime.of(20, 0), 120));

        service().sweepOne(id);

        assertThat(ingested(1).get(0).day().overtimeMinutes()).isNull();
    }

    @Test
    void overtime_onANightShift_isMeasuredFromTheShiftEndOnTheNextDay() {
        Fixture fixture = new Fixture();
        fixture.overtimeAllowed = true;
        fixture.shiftStart = LocalTime.of(22, 0);
        fixture.shiftEnd = LocalTime.of(6, 0);
        fixture.stub();
        stubCreditedThrough(oct(13));
        // The shift that starts on the 14th ends at 06:00 on the 15th; out at 07:30 -> 90 minutes (120 recorded).
        stubRows(YESTERDAY, YESTERDAY,
                workedBetween(YESTERDAY, ist(YESTERDAY, LocalTime.of(22, 0)), ist(TODAY, LocalTime.of(7, 30)), 120));

        service().sweepOne(id);

        assertThat(ingested(1).get(0).day().overtimeMinutes()).isEqualTo(90);
    }

    @Test
    void overtime_notAllowedByTheVacancy_isNull() {
        new Fixture().stub(); // overtime not allowed
        stubCreditedThrough(oct(13));
        stubRows(YESTERDAY, YESTERDAY, worked(YESTERDAY, LocalTime.of(9, 0), LocalTime.of(20, 0), 90));

        service().sweepOne(id);

        assertThat(ingested(1).get(0).day().overtimeMinutes()).isNull();
    }

    /**
     * Step 1f review: a Salary vacancy starting on a week-off. While the worker has no attendance row at all, the
     * week-off waits for day 1 (FIRST_DAY_PENDING) instead of being paid: day 1 may still be a no-show, and a no-show
     * gets nothing (AI-4).
     */
    @Test
    void salaryWeekOffBeforeTheWorkersFirstAttendance_waitsForDayOne_andCreditsNothing() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.SALARY;
        fixture.vacancyStart = oct(11); // a Sunday, the week-off
        fixture.stub();
        when(attendances.findLatestAttendanceDate(id)).thenReturn(Optional.empty());
        stubRows(oct(11), oct(11));

        SweepOutcome outcome = service(oct(12)).sweepOne(id);

        assertThat(outcome.waiting()).isEqualTo(new Waiting(id, oct(11), WaitingReason.FIRST_DAY_PENDING));
        assertThat(outcome.daysProcessed()).isZero();
        verify(payroll, never()).ingestDay(any());
        verify(assignmentEnding, never()).markPayrollSettled(any(), any());
    }

    /** Once the worker has come (a row on day 1), the week-off before day 1 is an ordinary Salary paid day off. */
    @Test
    void salaryWeekOffBeforeDayOne_isPaidOnceTheWorkerHasCome() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.SALARY;
        fixture.vacancyStart = oct(11);
        fixture.stub();
        when(attendances.findLatestAttendanceDate(id)).thenReturn(Optional.of(oct(12)));
        stubRows(oct(11), oct(12), worked(oct(12)));

        SweepOutcome outcome = service(oct(13)).sweepOne(id);

        List<PayrollIngestionRequest> requests = ingested(2);
        assertThat(requests.get(0).day()).isEqualTo(Day.paidDayOff(oct(11)));
        assertThat(requests.get(1).day().kind()).isEqualTo(DayKind.WORKED);
        assertThat(outcome.waiting()).isNull();
    }

    /** A Salary window of nothing but week-offs has no day 1 to wait for: its week-offs are paid. */
    @Test
    void salaryWindowOfOnlyWeekOffs_isPaid_insteadOfWaitingForADayOneThatNeverComes() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.SALARY;
        fixture.vacancyStart = oct(11);
        fixture.vacancyEnd = oct(11);
        fixture.stub();
        when(attendances.findLatestAttendanceDate(id)).thenReturn(Optional.empty());
        stubRows(oct(11), oct(11));

        SweepOutcome outcome = service(oct(12)).sweepOne(id);

        assertThat(ingested(1).get(0).day()).isEqualTo(Day.paidDayOff(oct(11)));
        assertThat(outcome.waiting()).isNull();
        assertThat(outcome.settled()).isTrue();
    }

    @Test
    void salaryWeekOffWithoutARow_isAPaidDayOff() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.SALARY;
        fixture.stub();
        stubCreditedThrough(oct(9));
        stubRows(oct(10), YESTERDAY, worked(oct(10)), worked(oct(12)), worked(oct(13)), worked(YESTERDAY));

        SweepOutcome outcome = service().sweepOne(id);

        List<PayrollIngestionRequest> requests = ingested(5);
        assertThat(requests.stream().map(r -> r.day().date()).toList())
                .containsExactly(oct(10), oct(11), oct(12), oct(13), YESTERDAY);
        assertThat(requests.get(1).day()).isEqualTo(Day.paidDayOff(oct(11)));
        assertThat(requests.get(1).vacancyType()).isEqualTo(PayStructureType.SALARY);
        assertThat(requests.get(0).day().kind()).isEqualTo(DayKind.WORKED);
        assertThat(outcome.daysProcessed()).isEqualTo(5);
        assertThat(outcome.creditsCreated()).isEqualTo(5);
    }

    @Test
    void dailyWeekOffWithoutARow_earnsNothing_andTheWalkGoesOn() {
        new Fixture().stub();
        stubCreditedThrough(oct(9));
        stubRows(oct(10), YESTERDAY, worked(oct(10)), worked(oct(12)), worked(oct(13)), worked(YESTERDAY));

        SweepOutcome outcome = service().sweepOne(id);

        assertThat(ingestedDates(4)).containsExactly(oct(10), oct(12), oct(13), YESTERDAY);
        assertThat(outcome.waiting()).isNull();
    }

    @Test
    void workedWeekOff_isHandedOverAsAWorkedWeekOff() {
        new Fixture().stub();
        stubCreditedThrough(oct(10));
        stubRows(oct(11), oct(12), worked(oct(11)), worked(oct(12)));

        service(oct(13)).sweepOne(id);

        List<PayrollIngestionRequest> requests = ingested(2);
        assertThat(requests.get(0).day().weekOff()).isTrue();
        assertThat(requests.get(0).day().kind()).isEqualTo(DayKind.WORKED);
        // No week-off decision (the company's week-off mode is Auto): its week-off extra is paid.
        assertThat(requests.get(0).day().weekOffWorkRejected()).isFalse();
        assertThat(requests.get(1).day().weekOff()).isFalse();
    }

    // =================================================================================================
    // Decisions (step 1h-2): what holds a day, and what each decision lets payroll pay
    // =================================================================================================

    /**
     * Any pending decision holds the day, a pending overtime or week-off one too, so a day's credits are made once,
     * when every decision on it is made (plan §18 AL-2). Units wait in their own lane (UNITS_PENDING, above).
     */
    @ParameterizedTest
    @EnumSource(value = ApprovalSubject.class, names = "UNITS", mode = EnumSource.Mode.EXCLUDE)
    void aPendingDecision_holdsTheDay_whateverItIsAbout(ApprovalSubject subject) {
        Fixture fixture = new Fixture();
        fixture.overtimeAllowed = true;
        fixture.stub();
        stubCreditedThrough(oct(9));
        // Sunday the 11th, the week-off, worked 09:00-19:00 with 60 overtime minutes: it can need any decision.
        Attendance held = worked(oct(11), LocalTime.of(9, 0), LocalTime.of(19, 0), 60);
        stubRows(oct(10), YESTERDAY, worked(oct(10)), held, worked(oct(12)), worked(oct(13)), worked(YESTERDAY));
        pending(held, subject);

        SweepOutcome outcome = service().sweepOne(id);

        assertThat(ingestedDates(1)).containsExactly(oct(10));
        assertThat(outcome.waiting()).isEqualTo(new Waiting(id, oct(11), WaitingReason.APPROVAL_PENDING));
        assertThat(outcome.settled()).isFalse();
    }

    /**
     * A decided decision doesn't hold the day: an approved manual entry or forgotten check-out, and even a rejected
     * late arrival or normal day, which are still paid for the time worked, the rejection being a flag for ATW (plan
     * §18 AJ-14, AN-3).
     */
    @Test
    void decidedDecisionsAboutTheDay_letItBeCredited_evenARejectedLateArrivalOrNormalDay() {
        new Fixture().stub();
        stubCreditedThrough(oct(9));
        Attendance manualEntry = manual(oct(10));
        approved(manualEntry, ApprovalSubject.MANUAL_ENTRY);
        Attendance forgotten = checkedInOnly(oct(12));
        forgotten.markForgottenCheckout(ist(oct(12), LocalTime.of(18, 0)));
        approved(forgotten, ApprovalSubject.FORGOTTEN_CHECKOUT);
        Attendance late = worked(oct(13), LocalTime.of(9, 40), LocalTime.of(18, 0), null);
        rejected(late, ApprovalSubject.LATE_ARRIVAL);
        Attendance normalDay = worked(YESTERDAY);
        rejected(normalDay, ApprovalSubject.NORMAL_DAY);
        stubRows(oct(10), YESTERDAY, manualEntry, forgotten, late, normalDay); // Sunday the 11th: a Daily week-off

        SweepOutcome outcome = service().sweepOne(id);

        assertThat(ingestedDates(4)).containsExactly(oct(10), oct(12), oct(13), YESTERDAY);
        assertThat(outcome.waiting()).isNull();
    }

    /** Plan §18 AN-2: a rejected manual entry is an absence, so it earns nothing and the walk goes past it. */
    @Test
    void aRejectedManualEntry_isAnAbsence_soItEarnsNothing() {
        new Fixture().stub();
        stubCreditedThrough(oct(12));
        Attendance entry = manual(oct(13));
        rejected(entry, ApprovalSubject.MANUAL_ENTRY);
        entry.rejectManualEntry(AttendanceStatus.ABSENT_UNEXCUSED);
        stubRows(oct(13), YESTERDAY, entry, worked(YESTERDAY));

        SweepOutcome outcome = service().sweepOne(id);

        assertThat(ingestedDates(1)).containsExactly(YESTERDAY);
        assertThat(outcome.waiting()).isNull();
    }

    /**
     * Overtime pays what the day's OVERTIME decision allows (plan §18 AJ-11, AJ-14): the minutes approved, perhaps
     * fewer than recorded; nothing when rejected; and the recorded minutes when no decision was asked for (the
     * company's overtime mode was Auto).
     */
    @Test
    void overtime_paysTheApprovedMinutes_nothingWhenRejected_andTheRecordedOnesWithoutADecision() {
        Fixture fixture = new Fixture();
        fixture.overtimeAllowed = true;
        fixture.stub();
        stubCreditedThrough(oct(11));
        // Each day: out at 20:00, 120 minutes after the 18:00 shift end, and 120 minutes recorded.
        Attendance cut = worked(oct(12), LocalTime.of(9, 0), LocalTime.of(20, 0), 120);
        Attendance refused = worked(oct(13), LocalTime.of(9, 0), LocalTime.of(20, 0), 120);
        Attendance auto = worked(YESTERDAY, LocalTime.of(9, 0), LocalTime.of(20, 0), 120);
        stubRows(oct(12), YESTERDAY, cut, refused, auto);
        pending(cut, ApprovalSubject.OVERTIME).approve(approver, DECIDED_AT, 45, null);
        rejected(refused, ApprovalSubject.OVERTIME);

        service().sweepOne(id);

        List<Integer> paid = ingested(3).stream().map(r -> r.day().overtimeMinutes()).toList();
        assertThat(paid).containsExactly(45, null, 120);
    }

    /** Approved minutes are still capped at the time after the shift end on file (plan §18 AI-29). */
    @Test
    void overtime_approvedMinutes_areStillCappedAtTheTimeAfterTheShiftEnd() {
        Fixture fixture = new Fixture();
        fixture.overtimeAllowed = true;
        fixture.stub();
        stubCreditedThrough(oct(13));
        // 120 minutes recorded and approved in full, then the check-out was edited to 19:00: 60 minutes after the end.
        Attendance edited = worked(YESTERDAY, LocalTime.of(9, 0), LocalTime.of(19, 0), 120);
        approved(edited, ApprovalSubject.OVERTIME);
        stubRows(YESTERDAY, YESTERDAY, edited);

        service().sweepOne(id);

        assertThat(ingested(1).get(0).day().overtimeMinutes()).isEqualTo(60);
    }

    /**
     * The 22 Dec bug (fixed by plan §18 AL-2): an approved late arrival let that day's overtime through unapproved.
     * Each decision is its own row now, so the late arrival's approval says nothing about the overtime: rejected
     * overtime is not paid, and pending overtime holds the day.
     */
    @Test
    void anApprovedLateArrival_neverLetsOvertimeThroughWithoutItsOwnApproval() {
        Fixture fixture = new Fixture();
        fixture.overtimeAllowed = true;
        fixture.stub();
        stubCreditedThrough(oct(12));
        Attendance overtimeRejected = worked(oct(13), LocalTime.of(9, 40), LocalTime.of(20, 0), 120);
        approved(overtimeRejected, ApprovalSubject.LATE_ARRIVAL);
        rejected(overtimeRejected, ApprovalSubject.OVERTIME);
        Attendance overtimePending = worked(YESTERDAY, LocalTime.of(9, 40), LocalTime.of(20, 0), 120);
        approved(overtimePending, ApprovalSubject.LATE_ARRIVAL);
        pending(overtimePending, ApprovalSubject.OVERTIME);
        stubRows(oct(13), YESTERDAY, overtimeRejected, overtimePending);

        SweepOutcome outcome = service().sweepOne(id);

        assertThat(ingested(1).get(0).day().overtimeMinutes()).isNull();
        assertThat(outcome.waiting()).isEqualTo(new Waiting(id, YESTERDAY, WaitingReason.APPROVAL_PENDING));
    }

    /** {@code paidOvertimeMinutes} reads only the day's OVERTIME decision: no other decision changes what is paid. */
    @Test
    void paidOvertimeMinutes_readsOnlyTheDaysOvertimeDecision() {
        Fixture fixture = new Fixture();
        fixture.overtimeAllowed = true;
        VacancyAssignmentSummary assignment = fixture.build();
        // Out at 20:00: 120 minutes after the 18:00 shift end, all 120 recorded.
        Attendance row = worked(YESTERDAY, LocalTime.of(9, 0), LocalTime.of(20, 0), 120);
        AttendanceApproval lateArrival = AttendanceApproval.request(row.getId(), ApprovalSubject.LATE_ARRIVAL, null,
                ASKED_AT);
        lateArrival.approve(approver, DECIDED_AT, null, null);
        AttendanceApproval selfApproved = AttendanceApproval.overtime(row.getId(), 120, maker, ASKED_AT);
        selfApproved.selfApprove(DECIDED_AT);
        AttendanceApproval cutTo45 = AttendanceApproval.overtime(row.getId(), 120, null, ASKED_AT);
        cutTo45.approve(approver, DECIDED_AT, 45, null);
        AttendanceApproval refused = AttendanceApproval.overtime(row.getId(), 120, null, ASKED_AT);
        refused.reject(approver, DECIDED_AT, "Not agreed with the company");
        PayrollCreditSweepService service = service();

        assertThat(service.paidOvertimeMinutes(assignment, row, List.of())).as("no decision: Auto mode").isEqualTo(120);
        assertThat(service.paidOvertimeMinutes(assignment, row, List.of(lateArrival))).isEqualTo(120);
        assertThat(service.paidOvertimeMinutes(assignment, row, List.of(lateArrival, selfApproved))).isEqualTo(120);
        assertThat(service.paidOvertimeMinutes(assignment, row, List.of(lateArrival, cutTo45))).isEqualTo(45);
        assertThat(service.paidOvertimeMinutes(assignment, row, List.of(lateArrival, refused))).isNull();
    }

    /**
     * A worked week-off whose week-off extra pay an approver rejected goes to payroll flagged: its hours are still
     * paid, only the Week-off Work credit isn't (plan §18 AJ-14, AL-3). The next working day carries no flag.
     */
    @Test
    void aWorkedWeekOffWhoseWeekOffPayWasRejected_isSentFlagged_andItsHoursStillGo() {
        new Fixture().stub();
        stubCreditedThrough(oct(10));
        Attendance sunday = worked(oct(11));
        rejected(sunday, ApprovalSubject.WEEK_OFF_WORK);
        stubRows(oct(11), oct(12), sunday, worked(oct(12)));

        service(oct(13)).sweepOne(id);

        List<PayrollIngestionRequest> requests = ingested(2);
        assertThat(requests.get(0).day()).isEqualTo(new Day(oct(11), DayKind.WORKED, true, sunday.getId(),
                sunday.getCheckInAt(), sunday.getCheckOutAt(), null, null, 540, true));
        assertThat(requests.get(1).day().weekOff()).isFalse();
        assertThat(requests.get(1).day().weekOffWorkRejected()).isFalse();
    }

    /** An approved week-off extra is paid as usual: no flag. */
    @Test
    void aWorkedWeekOffWhoseWeekOffPayWasApproved_isSentUnflagged() {
        new Fixture().stub();
        stubCreditedThrough(oct(10));
        Attendance sunday = worked(oct(11));
        approved(sunday, ApprovalSubject.WEEK_OFF_WORK);
        stubRows(oct(11), oct(11), sunday);

        service(oct(12)).sweepOne(id);

        Day day = ingested(1).get(0).day();
        assertThat(day.weekOff()).isTrue();
        assertThat(day.weekOffWorkRejected()).isFalse();
    }

    /** The walked days' decisions are read with one query, never one per day. */
    @Test
    void theDecisionsOfTheWalkedDays_areReadOnce() {
        new Fixture().stub();
        stubCreditedThrough(oct(11));
        Attendance monday = worked(oct(12));
        Attendance tuesday = worked(oct(13));
        Attendance wednesday = worked(YESTERDAY);
        approved(tuesday, ApprovalSubject.LATE_ARRIVAL);
        stubRows(oct(12), YESTERDAY, monday, tuesday, wednesday);

        service().sweepOne(id);

        assertThat(ingestedDates(3)).containsExactly(oct(12), oct(13), YESTERDAY);
        assertThat(decisionReads).hasSize(1);
        assertThat(decisionReads.get(0)).containsExactlyInAnyOrder(monday.getId(), tuesday.getId(), wednesday.getId());
    }

    /**
     * The walked days and their decisions are read from ONE snapshot (plan §18 AO-19): a single read-only REPEATABLE
     * READ transaction (default propagation) is opened before the rows are read and committed after their decisions,
     * so an approve or reject committed in between can't pair a day with a decision from another moment. Payroll is
     * called only after that commit, so its writes never run inside the read-only transaction.
     */
    @Test
    void theWalkedDaysAndTheirDecisions_areReadInOneReadOnlyRepeatableReadTransaction() {
        new Fixture().stub();
        stubCreditedThrough(oct(12));
        Attendance tuesday = worked(oct(13));
        Attendance wednesday = worked(YESTERDAY);
        approved(wednesday, ApprovalSubject.LATE_ARRIVAL);
        stubRows(oct(13), YESTERDAY, tuesday, wednesday);

        service().sweepOne(id);

        ArgumentCaptor<TransactionDefinition> definitions = ArgumentCaptor.forClass(TransactionDefinition.class);
        InOrder order = inOrder(transactionManager, attendances, approvalRepository, payroll);
        order.verify(transactionManager).getTransaction(definitions.capture());
        order.verify(attendances).findByVacancyApplicationIdInAndAttendanceDateBetweenOrderByAttendanceDateAsc(
                List.of(id), oct(13), YESTERDAY);
        order.verify(approvalRepository).findByAttendanceIdInAndSupersededAtIsNull(any());
        order.verify(transactionManager).commit(transactionStatus);
        order.verify(payroll, times(2)).ingestDay(any());
        TransactionDefinition snapshot = definitions.getValue();
        assertThat(snapshot.isReadOnly()).isTrue();
        assertThat(snapshot.getIsolationLevel()).isEqualTo(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        assertThat(snapshot.getPropagationBehavior()).isEqualTo(TransactionDefinition.PROPAGATION_REQUIRED);
        // One transaction for the whole walk, committed once and never rolled back.
        verify(transactionManager).getTransaction(any());
        verify(transactionManager).commit(any());
        verify(transactionManager, never()).rollback(any());
        assertThat(ingestedDates(2)).containsExactly(oct(13), YESTERDAY);
    }

    // =================================================================================================
    // Trial: label, hold, release before the walk, re-check and forfeit at the finish
    // =================================================================================================

    @Test
    void unpaidTrialNotPassed_daysAreSentForHolding_withTheTrialWindowLabel() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.HOURLY;
        fixture.trialHours = 10; // 8 paid hours a shift (9:00-18:00 less the unpaid lunch) -> a 2-day window: the 5th and 6th
        fixture.stub();
        when(attendanceService.isTrialPassed(id)).thenReturn(false);
        stubRows(oct(5), oct(7), worked(oct(5)), worked(oct(6)), worked(oct(7)));

        service(oct(8)).sweepOne(id);

        List<Trial> trials = ingested(3).stream().map(PayrollIngestionRequest::trial).toList();
        assertThat(trials).containsExactly(new Trial(true, false, false), new Trial(true, false, false),
                new Trial(false, false, false));
        assertThat(trials).allMatch(Trial::holdCredits);
        verify(payroll, never()).releaseHeldCredits(any());
        verify(payroll, never()).forfeitHeldCredits(any());
    }

    @Test
    void hourTrialWindow_countsThePaidHoursStrictly_soAnEightHourTrialOnEightPaidHoursRunsTwoDays() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.HOURLY;
        fixture.trialHours = 8; // 9:00-18:00 less the 1-hour unpaid lunch = 8 paid hours; passing needs more than 8
        fixture.trialPaid = true;
        fixture.stub();
        when(attendanceService.isTrialPassed(id)).thenReturn(false);
        stubRows(oct(5), oct(7), worked(oct(5)), worked(oct(6)), worked(oct(7)));

        service(oct(8)).sweepOne(id);

        assertThat(ingested(3).stream().map(r -> r.trial().inTrialWindow()).toList()).containsExactly(true, true, false);
    }

    @Test
    void salaryTrialWindow_isTheTrialsDaysFromTheFirstEmployedDay() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.SALARY;
        fixture.trialDays = 3; // the 5th, 6th and 7th
        fixture.trialPaid = true;
        fixture.stub();
        when(attendanceService.isTrialPassed(id)).thenReturn(false);
        stubRows(oct(5), oct(9), worked(oct(5)), worked(oct(6)), worked(oct(7)), worked(oct(8)), worked(oct(9)));

        service(oct(10)).sweepOne(id);

        List<Boolean> inWindow = ingested(5).stream().map(r -> r.trial().inTrialWindow()).toList();
        assertThat(inWindow).containsExactly(true, true, true, false, false);
        assertThat(ingested(5).get(0).trial().holdCredits()).isFalse(); // a paid trial is never held
    }

    /** The Salary trial counts from day 1: accepted at 20:00 on Mon 5 Oct, a 2-day trial covers the 6th and 7th. */
    @Test
    void salaryTrialWindow_countsFromDayOne_theDayAfterAnEveningAcceptance() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.SALARY;
        fixture.trialDays = 2;
        fixture.trialPaid = true;
        fixture.assignedAt = ist(oct(5), LocalTime.of(20, 0));
        fixture.stub();
        when(attendanceService.isTrialPassed(id)).thenReturn(false);
        stubRows(oct(6), oct(9), worked(oct(6)), worked(oct(7)), worked(oct(8)), worked(oct(9)));

        service(oct(10)).sweepOne(id);

        List<PayrollIngestionRequest> requests = ingested(4);
        assertThat(requests.stream().map(r -> r.day().date()).toList()).containsExactly(oct(6), oct(7), oct(8), oct(9));
        assertThat(requests.stream().map(r -> r.trial().inTrialWindow()).toList()).containsExactly(true, true, false, false);
    }

    @Test
    void trialPassed_releasesHeldCreditsBeforeTheWalk() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.HOURLY;
        fixture.trialHours = 16;
        fixture.stub();
        when(attendanceService.isTrialPassed(id)).thenReturn(true);
        when(payroll.hasHeldCredits(id)).thenReturn(true);
        stubCreditedThrough(oct(13));
        stubRows(YESTERDAY, YESTERDAY, worked(YESTERDAY));

        service().sweepOne(id);

        InOrder order = inOrder(payroll);
        order.verify(payroll).releaseHeldCredits(id);
        order.verify(payroll).ingestDay(any());
        assertThat(ingested(1).get(0).trial()).isEqualTo(new Trial(false, false, true));
        verify(payroll, never()).forfeitHeldCredits(any());
    }

    @Test
    void trialPassed_nothingHeld_releasesNothing() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.HOURLY;
        fixture.trialHours = 16;
        fixture.stub();
        when(attendanceService.isTrialPassed(id)).thenReturn(true);
        stubCreditedThrough(YESTERDAY);

        service().sweepOne(id);

        verify(payroll, never()).releaseHeldCredits(any());
    }

    @Test
    void finishedWithoutPassingTheTrial_forfeitsTheHeldCredits_thenSettles() {
        Fixture fixture = endedBy(AssignmentEndedReason.COMPANY_REMOVAL, ist(oct(12), LocalTime.of(8, 0)));
        fixture.type = VacancyType.HOURLY;
        fixture.trialHours = 16;
        fixture.stub();
        when(attendances.findLatestAttendanceDateOnOrBefore(id, oct(12))).thenReturn(Optional.of(oct(10)));
        stubCreditedThrough(oct(11));
        when(attendanceService.isTrialPassed(id)).thenReturn(false);

        SweepOutcome outcome = service().sweepOne(id);

        InOrder order = inOrder(payroll, assignmentEnding);
        order.verify(payroll).forfeitHeldCredits(id);
        order.verify(payroll).hasHeldCredits(id);
        order.verify(assignmentEnding).markPayrollSettled(eq(id), any());
        verify(payroll, never()).releaseHeldCredits(any());
        assertThat(outcome.settled()).isTrue();
    }

    @Test
    void finished_trialCheckedAgainFirst_passedSinceTheStart_releasesInsteadOfForfeiting() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.HOURLY;
        fixture.trialHours = 16;
        fixture.vacancyEnd = oct(12);
        fixture.stub();
        stubCreditedThrough(oct(11));
        stubRows(oct(12), oct(12), worked(oct(12)));
        when(attendanceService.isTrialPassed(id)).thenReturn(false, true);

        SweepOutcome outcome = service().sweepOne(id);

        verify(attendanceService, times(2)).isTrialPassed(id);
        verify(payroll).releaseHeldCredits(id);
        verify(payroll, never()).forfeitHeldCredits(any());
        assertThat(ingested(1).get(0).trial().passed()).isFalse(); // the day was worked out before the re-check
        assertThat(outcome.settled()).isTrue();
    }

    @Test
    void finished_heldCreditsStillLeft_isNotSettled() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.HOURLY;
        fixture.trialHours = 16;
        fixture.vacancyEnd = oct(12);
        fixture.stub();
        stubCreditedThrough(oct(12));
        when(attendanceService.isTrialPassed(id)).thenReturn(true);
        when(payroll.hasHeldCredits(id)).thenReturn(true);

        SweepOutcome outcome = service().sweepOne(id);

        assertThat(outcome.settled()).isFalse();
        verify(assignmentEnding, never()).markPayrollSettled(any(), any());
    }

    @Test
    void finished_noTrial_neverAsksForTheTrialOutcome_norReleasesOrForfeits() {
        Fixture fixture = new Fixture();
        fixture.vacancyEnd = oct(12);
        fixture.stub();
        stubCreditedThrough(oct(12));

        SweepOutcome outcome = service().sweepOne(id);

        assertThat(outcome.settled()).isTrue();
        verify(attendanceService, never()).isTrialPassed(any());
        verify(payroll, never()).releaseHeldCredits(any());
        verify(payroll, never()).forfeitHeldCredits(any());
    }

    // =================================================================================================
    // runSweep: close-out first, problems, waiting, caps, totals
    // =================================================================================================

    @Test
    void runSweep_closesOutFirst_thenSweepsEachAssignment_andAddsUpTheOutcomes() {
        UUID waitingId = UUID.randomUUID();
        when(attendanceService.closeOutMissedDays()).thenReturn(3);
        when(assignmentLookup.findAssignmentIdsToSweep()).thenReturn(List.of(id, waitingId));
        when(payroll.ingestDay(any())).thenReturn(2);

        Fixture finished = new Fixture();
        finished.vacancyEnd = oct(10);
        finished.stub();
        stubCreditedThrough(oct(8));
        stubRows(oct(9), oct(10), worked(oct(9)), worked(oct(10)));

        Fixture active = new Fixture();
        active.applicationId = waitingId;
        active.stub();
        when(payroll.latestCreditDate(waitingId)).thenReturn(Optional.of(oct(13)));
        stubRows(waitingId, YESTERDAY, YESTERDAY, awaitingApproval(YESTERDAY));

        PayrollSweepResult result = service().runSweep();

        InOrder order = inOrder(attendanceService, assignmentLookup);
        order.verify(attendanceService).closeOutMissedDays();
        order.verify(assignmentLookup).findAssignmentIdsToSweep();
        assertThat(result.absencesRecorded()).isEqualTo(3);
        assertThat(result.assignmentsVisited()).isEqualTo(2);
        assertThat(result.daysProcessed()).isEqualTo(2);
        assertThat(result.creditsCreated()).isEqualTo(4);
        assertThat(result.assignmentsSettled()).isEqualTo(1);
        assertThat(result.problemCount()).isZero();
        assertThat(result.problems()).isEmpty();
        assertThat(result.waitingCount()).isEqualTo(1);
        assertThat(result.waiting()).containsExactly(new Waiting(waitingId, YESTERDAY, WaitingReason.APPROVAL_PENDING));
        verify(assignmentEnding).markPayrollSettled(eq(id), any());
        verify(assignmentEnding, never()).markPayrollSettled(eq(waitingId), any());
    }

    @Test
    void runSweep_keepsABusinessFailuresMessage_hidesAnUnexpectedOnesDetails_andGoesOn() {
        UUID missing = UUID.randomUUID();
        UUID broken = UUID.randomUUID();
        when(assignmentLookup.findAssignmentIdsToSweep()).thenReturn(List.of(missing, broken, id));
        when(assignmentLookup.get(missing)).thenThrow(new ResourceNotFoundException("Vacancy application not found"));
        when(assignmentLookup.get(broken)).thenThrow(
                new IllegalStateException("duplicate key value violates unique constraint \"uq_payroll_credit\""));
        Fixture finished = new Fixture();
        finished.vacancyEnd = oct(10);
        finished.stub();
        stubCreditedThrough(oct(10));

        PayrollSweepResult result = service().runSweep();

        assertThat(result.assignmentsVisited()).isEqualTo(3);
        assertThat(result.problemCount()).isEqualTo(2);
        assertThat(result.problems()).containsExactly(
                new Problem(missing, "Vacancy application not found"),
                new Problem(broken, "Unexpected error; see the server logs."));
        assertThat(result.assignmentsSettled()).isEqualTo(1);
    }

    @Test
    void runSweep_aDayPayrollRefuses_isAProblem_andTheCreditsBeforeItStillCount() {
        when(assignmentLookup.findAssignmentIdsToSweep()).thenReturn(List.of(id));
        new Fixture().stub();
        stubCreditedThrough(oct(11));
        stubRows(oct(12), YESTERDAY, worked(oct(12)), worked(oct(13)), worked(YESTERDAY));
        String refusal = "Payroll Settings are incomplete on 13 Oct 2026: set Monthly hours.";
        when(payroll.ingestDay(any())).thenReturn(1).thenThrow(new BusinessRuleException(refusal));

        PayrollSweepResult result = service().runSweep();

        assertThat(result.problems()).containsExactly(new Problem(id, refusal));
        assertThat(result.daysProcessed()).isEqualTo(1);
        assertThat(result.creditsCreated()).isEqualTo(1);
        assertThat(ingestedDates(2)).containsExactly(oct(12), oct(13)); // the 14th is not tried
    }

    @Test
    void runSweep_listsTheFirst100Problems_andCountsThemAll() {
        List<UUID> ids = IntStream.range(0, 105).mapToObj(i -> UUID.randomUUID()).toList();
        when(assignmentLookup.findAssignmentIdsToSweep()).thenReturn(ids);
        when(assignmentLookup.get(any())).thenThrow(new ResourceNotFoundException("Vacancy application not found"));

        PayrollSweepResult result = service().runSweep();

        assertThat(result.assignmentsVisited()).isEqualTo(105);
        assertThat(result.problemCount()).isEqualTo(105);
        assertThat(result.problems()).hasSize(PayrollSweepResult.MAX_LISTED);
        assertThat(result.problems().get(0).vacancyApplicationId()).isEqualTo(ids.get(0));
        assertThat(result.problems().get(99).vacancyApplicationId()).isEqualTo(ids.get(99));
    }

    @Test
    void runSweep_listsTheFirst100Waiting_andCountsThemAll() {
        List<UUID> ids = IntStream.range(0, 103).mapToObj(i -> UUID.randomUUID()).toList();
        when(assignmentLookup.findAssignmentIdsToSweep()).thenReturn(ids);
        when(assignmentLookup.get(any())).thenReturn(new Fixture().build());
        when(payroll.latestCreditDate(any())).thenReturn(Optional.of(oct(13)));
        when(attendances.findByVacancyApplicationIdInAndAttendanceDateBetweenOrderByAttendanceDateAsc(
                any(), any(), any())).thenReturn(List.of(awaitingApproval(YESTERDAY)));

        PayrollSweepResult result = service().runSweep();

        assertThat(result.waitingCount()).isEqualTo(103);
        assertThat(result.waiting()).hasSize(PayrollSweepResult.MAX_LISTED);
        assertThat(result.waiting().get(0).vacancyApplicationId()).isEqualTo(ids.get(0));
        assertThat(result.waiting().stream().map(Waiting::reason).distinct().toList())
                .containsExactly(WaitingReason.APPROVAL_PENDING);
        assertThat(result.problemCount()).isZero();
    }
}
