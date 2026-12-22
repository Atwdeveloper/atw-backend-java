package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.attendance.application.PayrollSweepResult.Problem;
import in.anytimework.atwbackend.attendance.application.PayrollSweepResult.Waiting;
import in.anytimework.atwbackend.attendance.application.PayrollSweepResult.WaitingReason;
import in.anytimework.atwbackend.attendance.domain.Attendance;
import in.anytimework.atwbackend.attendance.domain.AttendanceRepository;
import in.anytimework.atwbackend.attendance.domain.AttendanceStatus;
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
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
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
 * <p>The clock is fixed in Asia/Kolkata. "Today" is Thursday 15 October 2026, so yesterday is Wednesday the 14th;
 * October 2026's Sundays are the 4th, 11th, 18th and 25th. The default assignment is a Daily vacancy running 5-31
 * October (09:00-18:00, 60-minute unpaid lunch, Sunday off), the worker assigned on Monday the 5th.</p>
 */
class PayrollCreditSweepServiceTest {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final LocalDate TODAY = oct(15);
    private static final LocalDate YESTERDAY = oct(14);

    private final AttendanceRepository attendances = mock(AttendanceRepository.class);
    private final AttendanceService attendanceService = mock(AttendanceService.class);
    private final VacancyAssignmentLookupService assignmentLookup = mock(VacancyAssignmentLookupService.class);
    private final VacancyAssignmentEndingService assignmentEnding = mock(VacancyAssignmentEndingService.class);
    private final PayrollCreditIngestionService payroll = mock(PayrollCreditIngestionService.class);

    private final UUID id = UUID.randomUUID();
    private final UUID vacancyId = UUID.randomUUID();
    private final UUID workerId = UUID.randomUUID();
    private final UUID companyId = UUID.randomUUID();
    private final UUID designationId = UUID.randomUUID();
    private final UUID companyAddressId = UUID.randomUUID();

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
    }

    private PayrollCreditSweepService service(LocalDate today) {
        Clock clock = Clock.fixed(ist(today, LocalTime.of(9, 0)), IST);
        return new PayrollCreditSweepService(attendances, attendanceService, assignmentLookup, assignmentEnding,
                payroll, clock);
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

    private Attendance checkedInOnly(LocalDate date) {
        return withId(new Attendance(id, date, ist(date, LocalTime.of(9, 0)), null, null, false, null, true, 0.97));
    }

    /** A manual entry still waiting for another admin's approval. */
    private Attendance awaitingApproval(LocalDate date) {
        return withId(new Attendance(id, date, ist(date, LocalTime.of(9, 0)), ist(date, LocalTime.of(18, 0)),
                UUID.randomUUID(), false));
    }

    private Attendance absent(LocalDate date) {
        return withId(new Attendance(id, date, AttendanceStatus.ABSENT_UNEXCUSED));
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

    @Test
    void neverAcceptedApplication_isRefused() {
        Fixture fixture = new Fixture();
        fixture.accepted = false;
        fixture.stub();

        assertThatThrownBy(() -> service().sweepOne(id)).isInstanceOf(BusinessRuleException.class);
        verify(payroll, never()).ingestDay(any());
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
                row.getCheckOutAt(), null, null, 520));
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
        unitsAwaitingApproval.recordUnitsCompleted(new BigDecimal("40"), UUID.randomUUID());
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
        stubRows(YESTERDAY, YESTERDAY, worked(YESTERDAY));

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
        Attendance approved = worked(oct(13));
        approved.recordUnitsCompleted(new BigDecimal("40"), UUID.randomUUID());
        approved.approveUnits(UUID.randomUUID(), Instant.parse("2026-10-14T06:00:00Z"));
        Attendance selfApproved = worked(YESTERDAY);
        UUID admin = UUID.randomUUID();
        selfApproved.recordUnitsCompleted(new BigDecimal("35.5"), admin);
        selfApproved.markUnitsSelfApproved(admin, Instant.parse("2026-10-14T13:00:00Z"));
        stubRows(oct(13), YESTERDAY, approved, selfApproved);

        SweepOutcome outcome = service().sweepOne(id);

        List<PayrollIngestionRequest> requests = ingested(2);
        assertThat(requests.get(0).vacancyType()).isEqualTo(PayStructureType.PIECE_RATE);
        assertThat(requests.get(0).day().unitsCompleted()).isEqualByComparingTo("40");
        assertThat(requests.get(1).day().unitsCompleted()).isEqualByComparingTo("35.5");
        assertThat(outcome.waiting()).isNull();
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
        assertThat(requests.get(1).day().weekOff()).isFalse();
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
