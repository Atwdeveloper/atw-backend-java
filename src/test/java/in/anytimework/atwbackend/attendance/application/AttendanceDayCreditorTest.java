package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.attendance.application.AttendanceDayCreditor.AssignmentPayContext;
import in.anytimework.atwbackend.attendance.application.AttendanceDayCreditor.DayCredit;
import in.anytimework.atwbackend.attendance.jobs.application.PayrollSweepResult.WaitingReason;
import in.anytimework.atwbackend.attendance.domain.ApprovalSubject;
import in.anytimework.atwbackend.attendance.domain.Attendance;
import in.anytimework.atwbackend.attendance.domain.AttendanceApproval;
import in.anytimework.atwbackend.attendance.domain.AttendanceApprovalRepository;
import in.anytimework.atwbackend.attendance.domain.AttendanceRepository;
import in.anytimework.atwbackend.attendance.domain.AttendanceStatus;
import in.anytimework.atwbackend.identity.application.lookup.AdminActorLookupService;
import in.anytimework.atwbackend.payroll.application.lookup.FestivalLookup;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCreditIngestionService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest.Day;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest.DayKind;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest.Shift;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest.Trial;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentLookupService;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentSummary;
import in.anytimework.atwbackend.vacancy.domain.AssignmentEndedReason;
import in.anytimework.atwbackend.vacancy.domain.PayoutFrequency;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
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
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Pure unit tests (no Spring context, no database) for {@link AttendanceDayCreditor}, the one routine that turns an
 * attendance day into payroll credits (payroll redesign step 1h-3, plan §18 AP-4): the assignment's context (the
 * employed window, the pay type, the trial), every branch of {@code creditDay}, the row-less Salary paid day off and its
 * lock order (AP-6), the release check, and the event's routine. Payroll ({@link PayrollCreditIngestionService}) is a
 * mock: the money is tested in payroll's own tests.
 *
 * <p>The rules of a day's credit that the payroll sweep's walk used to apply itself are tested here now, adapted from
 * {@code PayrollCreditSweepServiceTest} (the employed window and leaving day, the trial window, the overtime the
 * decisions and the check-out allow, Piece Rate units, week-off work, the decisions about the day). One expectation
 * changed on purpose (plan §18 AJ-16, AP-4): a pending overtime or week-off decision no longer holds the day - the day
 * is credited without that extra and reported as still waiting for it.</p>
 *
 * <p>A day's decisions are {@link AttendanceApproval} rows read through the real {@link AttendanceApprovals}; its
 * repository is a mock that serves the current decisions a test saved (see {@code saved}), the way the real query does.
 * The day lock is the real {@link CreditedDayLock} over the mocked attendance repository, and each day's transaction
 * runs on a mocked {@link PlatformTransactionManager}.</p>
 *
 * <p>The clock is fixed in Asia/Kolkata at 09:00 on Thursday 15 October 2026; October 2026's Sundays are the 4th,
 * 11th, 18th and 25th. The default assignment is a Daily vacancy running 5-31 October (09:00-18:00, 60-minute unpaid
 * lunch, Sunday off), the worker accepted at 10:00 on Monday the 5th.</p>
 */
class AttendanceDayCreditorTest {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final LocalDate TODAY = oct(15);
    private static final LocalDate YESTERDAY = oct(14);
    /** When the decisions were asked for and decided: the creditor never reads these times. */
    private static final Instant ASKED_AT = Instant.parse("2026-10-14T12:30:00Z");
    private static final Instant DECIDED_AT = Instant.parse("2026-10-14T13:30:00Z");

    private final AttendanceRepository attendances = mock(AttendanceRepository.class);
    private final AttendanceApprovalRepository approvalRepository = mock(AttendanceApprovalRepository.class);
    private final AttendanceApprovals approvals = new AttendanceApprovals(approvalRepository,
            mock(AdminActorLookupService.class));
    private final AttendanceService attendanceService = mock(AttendanceService.class);
    private final VacancyAssignmentLookupService assignmentLookup = mock(VacancyAssignmentLookupService.class);
    private final PayrollCreditIngestionService payroll = mock(PayrollCreditIngestionService.class);
    /** The company festival calendar's lookup: no festival unless a test gives one (step 2f). */
    private final FestivalLookup festivalLookup = mock(FestivalLookup.class);
    /** The real day lock: its advisory lock is the mocked repository's {@code lockAssignmentDays} call. */
    private final CreditedDayLock creditedDayLock = new CreditedDayLock(payroll, attendances);
    /** A plain mock behind each day's transaction; its getTransaction hands out {@link #transactionStatus}. */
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

    @BeforeEach
    void eachDayGetsOneCredit() {
        when(payroll.ingestDay(any())).thenReturn(1);
        // The check-out rule's overtime threshold: past a 15-minute grace (no "starts after" hours above it).
        when(attendanceService.minimumOvertimeMinutes(any(), any())).thenReturn(OptionalInt.of(16));
        // By default a worked day is a whole 9:00-18:00 shift (its minutes inside the shift, AJ-8).
        when(attendanceService.minutesInShift(any(), any())).thenReturn(540L);
        // The decisions table: the day's current (not superseded) decisions, as the real query returns them.
        when(approvalRepository.findByAttendanceIdAndSupersededAtIsNull(any())).thenAnswer(invocation -> {
            UUID attendanceId = invocation.getArgument(0);
            return decisions.stream()
                    .filter(d -> d.isCurrent() && d.getAttendanceId().equals(attendanceId))
                    .toList();
        });
        // Each day's transaction (a TransactionTemplate) opens this status, credits, then commits or rolls it back.
        when(transactionManager.getTransaction(any())).thenReturn(transactionStatus);
    }

    private AttendanceDayCreditor creditor() {
        Clock clock = Clock.fixed(ist(TODAY, LocalTime.of(9, 0)), IST);
        return new AttendanceDayCreditor(attendances, approvals, attendanceService, assignmentLookup, payroll,
                creditedDayLock, mock(SalaryMonthPoster.class), new FestivalCalendar(festivalLookup, payroll, clock),
                clock, transactionManager);
    }

    // ---- fixtures ---------------------------------------------------------------------------------

    private static LocalDate oct(int day) {
        return LocalDate.of(2026, 10, day);
    }

    private static Instant ist(LocalDate date, LocalTime time) {
        return date.atTime(time).atZone(IST).toInstant();
    }

    /** The assignment as the vacancy module describes it; change the fields, then build, stub or take its context. */
    private final class Fixture {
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
            return new VacancyAssignmentSummary(id, vacancyId, workerId, companyId,
                    accepted && endedAt == null, assignedAt, type, shiftStart, shiftEnd, weekOffDays,
                    new BigDecimal("800.00"), overtimeAllowed, PayoutFrequency.MONTHLY, trialDays, trialHours,
                    trialPaid, false, vacancyEnd, designationId, companyAddressId, vacancyStart, endedAt, endedReason,
                    60, false, null);
        }

        /** A night shift: 22:00 to 06:00 the next morning, so a shift crosses midnight. */
        Fixture nightShift() {
            shiftStart = LocalTime.of(22, 0);
            shiftEnd = LocalTime.of(6, 0);
            return this;
        }

        /** The vacancy module's lookup returns this assignment (the event's routine reads it there). */
        Fixture stub() {
            when(assignmentLookup.get(id)).thenReturn(build());
            return this;
        }

        /** The creditor's context for this assignment, worked out the way every caller does it. */
        AssignmentPayContext context() {
            return creditor().contextFor(build());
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

    /** A day the maker entered by hand, 09:00-18:00 IST without overtime, with no decision saved yet. */
    private Attendance manual(LocalDate date) {
        return withId(new Attendance(id, date, ist(date, LocalTime.of(9, 0)), ist(date, LocalTime.of(18, 0)), null,
                maker, false));
    }

    /** A manual entry rejected on {@code date}, a week-off (plan §18 AP-3): an unworked {@code WEEK_OFF} row. */
    private Attendance unworkedWeekOff(LocalDate date) {
        Attendance row = manual(date);
        rejected(row, ApprovalSubject.MANUAL_ENTRY);
        row.rejectManualEntry(AttendanceStatus.WEEK_OFF);
        return row;
    }

    /** Saves a decision in the decisions table, where the creditor's read finds it, with the id JPA would give it. */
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

    /** Credits {@code row} the way the event and the walk do: its locked read serves it to {@code creditDay}. */
    private DayCredit credit(AssignmentPayContext ctx, Attendance row) {
        when(attendances.findByIdForUpdate(row.getId())).thenReturn(Optional.of(row));
        return creditor().creditDay(row.getId(), ctx);
    }

    /** The requests handed to payroll, in order: exactly {@code calls}. */
    private List<PayrollIngestionRequest> ingested(int calls) {
        ArgumentCaptor<PayrollIngestionRequest> captor = ArgumentCaptor.forClass(PayrollIngestionRequest.class);
        verify(payroll, times(calls)).ingestDay(captor.capture());
        return captor.getAllValues();
    }

    private List<Integer> paidOvertime(int calls) {
        return ingested(calls).stream().map(r -> r.day().overtimeMinutes()).toList();
    }

    /** Each day's own transaction: a new one (REQUIRES_NEW) at the default isolation, READ COMMITTED. */
    private static boolean aNewReadCommittedTransaction(TransactionDefinition definition) {
        return definition != null && definition.getPropagationBehavior() == TransactionDefinition.PROPAGATION_REQUIRES_NEW
                && definition.getIsolationLevel() == TransactionDefinition.ISOLATION_DEFAULT;
    }

    // =================================================================================================
    // contextFor: the employed window (day 1 to the leaving day), the pay type and the trial
    // =================================================================================================

    @Test
    void contextFor_aRunningAssignment_employsDayOneToTheVacancyEndDate_andHasNoTrial() {
        AssignmentPayContext ctx = new Fixture().context();

        assertThat(ctx.vacancyApplicationId()).isEqualTo(id);
        assertThat(ctx.type()).isEqualTo(PayStructureType.DAILY);
        assertThat(ctx.shift()).isEqualTo(new Shift(LocalTime.of(9, 0), LocalTime.of(18, 0), 60, false));
        assertThat(ctx.firstEmployedDay()).isEqualTo(oct(5));
        assertThat(ctx.lastEmployedDay()).isEqualTo(oct(31));
        assertThat(ctx.ended()).isFalse();
        assertThat(ctx.employs(oct(4))).isFalse();
        assertThat(ctx.employs(oct(5))).isTrue();
        assertThat(ctx.employs(oct(31))).isTrue();
        assertThat(ctx.employs(LocalDate.of(2026, 11, 1))).isFalse();
        assertThat(ctx.trialOn()).isFalse();
        assertThat(ctx.trialPassed()).isTrue();
        assertThat(ctx.trialWindowEnd()).isNull();
        assertThat(ctx.request(Day.paidDayOff(oct(11))).trial()).isEqualTo(Trial.NONE);
        // Without a trial the trial clock is never read; a running assignment has no leaving day to look up.
        verify(attendanceService, never()).isTrialPassed(any());
        verify(attendances, never()).findLatestAttendanceDateOnOrBefore(any(), any());
    }

    @Test
    void contextFor_aVacancyWithoutAnEndDate_hasNoLastEmployedDay() {
        Fixture fixture = new Fixture();
        fixture.vacancyEnd = null;

        AssignmentPayContext ctx = fixture.context();

        assertThat(ctx.lastEmployedDay()).isNull();
        assertThat(ctx.employs(oct(4))).isFalse();
        assertThat(ctx.employs(LocalDate.of(2030, 1, 1))).isTrue();
    }

    @Test
    void contextFor_payStructureTypeAndItsHelpers_followTheVacancyType() {
        Fixture fixture = new Fixture();
        for (VacancyType type : VacancyType.values()) {
            fixture.type = type;

            AssignmentPayContext ctx = fixture.context();

            assertThat(ctx.type()).isEqualTo(PayStructureType.valueOf(type.name()));
            assertThat(ctx.pieceRate()).isEqualTo(type == VacancyType.PIECE_RATE);
            assertThat(ctx.salary()).isEqualTo(type == VacancyType.SALARY);
        }
    }

    /** The worker was removed after today's shift and has a row today: today is their last employed day. */
    @Test
    void contextFor_workerRemovedAfterTheShift_isEmployedThroughTheRemovalDay() {
        Fixture fixture = endedBy(AssignmentEndedReason.COMPANY_REMOVAL, ist(TODAY, LocalTime.of(18, 30)));
        when(attendances.findLatestAttendanceDateOnOrBefore(id, TODAY)).thenReturn(Optional.of(TODAY));

        AssignmentPayContext ctx = fixture.context();

        assertThat(ctx.ended()).isTrue();
        assertThat(ctx.lastEmployedDay()).isEqualTo(TODAY);
    }

    /** Removed at 08:00, before the shift, with no row that day: employed through the day before. */
    @Test
    void contextFor_workerRemovedBeforeTheShift_isEmployedThroughTheDayBefore() {
        Fixture fixture = endedBy(AssignmentEndedReason.COMPANY_REMOVAL, ist(TODAY, LocalTime.of(8, 0)));
        when(attendances.findLatestAttendanceDateOnOrBefore(id, TODAY)).thenReturn(Optional.of(YESTERDAY));

        assertThat(fixture.context().lastEmployedDay()).isEqualTo(YESTERDAY);
    }

    /** The vacancy's end date comes first when the leaving day is later. */
    @Test
    void contextFor_aVacancyEndingBeforeTheLeavingDay_endsOnItsEndDate() {
        Fixture fixture = endedBy(AssignmentEndedReason.COMPANY_REMOVAL, ist(oct(12), LocalTime.of(18, 30)));
        fixture.vacancyEnd = oct(10);
        when(attendances.findLatestAttendanceDateOnOrBefore(id, oct(12))).thenReturn(Optional.of(oct(12)));

        assertThat(fixture.context().lastEmployedDay()).isEqualTo(oct(10));
    }

    /** Absent Thu 8th, Fri 9th, Sat 10th: Monday's close-out recorded the third absence and ended the assignment. */
    @Test
    void contextFor_autoExit_endsOnTheTriggeringAbsence() {
        Fixture fixture = endedBy(AssignmentEndedReason.AUTO_EXIT_ABSENCE, ist(oct(12), LocalTime.of(0, 5)));
        fixture.type = VacancyType.SALARY;
        when(attendances.findLatestAttendanceDateOnOrBefore(id, oct(12))).thenReturn(Optional.of(oct(10)));

        AssignmentPayContext ctx = fixture.context();

        assertThat(ctx.lastEmployedDay()).isEqualTo(oct(10));
        assertThat(ctx.employs(oct(11))).as("Sunday the 11th is after the leaving day").isFalse();
    }

    /** A day-1 no-show gets nothing at all (AI-4): not even a Salary week-off is an employed day. */
    @Test
    void contextFor_aDay1NoShow_employsNoDayAtAll() {
        Fixture fixture = endedBy(AssignmentEndedReason.DAY1_NO_SHOW, ist(oct(6), LocalTime.of(0, 5)));
        fixture.type = VacancyType.SALARY;

        AssignmentPayContext ctx = fixture.context();

        assertThat(ctx.lastEmployedDay()).isEqualTo(oct(4));
        assertThat(ctx.employs(oct(4))).isFalse();
        assertThat(ctx.employs(oct(5))).isFalse();
        verify(attendances, never()).findLatestAttendanceDateOnOrBefore(any(), any());
    }

    @Test
    void contextFor_workerAssignedBeforeTheVacancyStarts_dayOneIsTheVacancyStartDate() {
        Fixture fixture = new Fixture();
        fixture.assignedAt = ist(oct(1), LocalTime.of(10, 0));
        fixture.vacancyStart = oct(5);

        assertThat(fixture.context().firstEmployedDay()).isEqualTo(oct(5));
    }

    @Test
    void contextFor_workerAssignedAfterTheVacancyStarted_dayOneIsTheAssignmentDate_inIndianTime() {
        Fixture fixture = new Fixture();
        fixture.vacancyStart = oct(1);
        fixture.assignedAt = Instant.parse("2026-10-06T20:00:00Z"); // 01:30 on the 7th in IST

        assertThat(fixture.context().firstEmployedDay()).isEqualTo(oct(7));
    }

    /** Plan §18 AO-Q4: accepted at 20:00 on Mon 5 Oct, after that day's shift ended, the worker's day 1 is the 6th. */
    @Test
    void contextFor_workerAcceptedAfterThatDaysShiftEnded_dayOneIsTheNextDay() {
        Fixture fixture = new Fixture();
        fixture.assignedAt = ist(oct(5), LocalTime.of(20, 0));

        AssignmentPayContext ctx = fixture.context();

        assertThat(ctx.firstEmployedDay()).isEqualTo(oct(6));
        assertThat(ctx.employs(oct(5))).isFalse();
    }

    /** Accepted at 19:00 on the vacancy's last day, after its last shift ended: no employed day at all (AO-Q4). */
    @Test
    void contextFor_workerAcceptedAfterTheVacancysLastShift_employsNoDay() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.SALARY;
        fixture.vacancyEnd = oct(5);
        fixture.assignedAt = ist(oct(5), LocalTime.of(19, 0));

        AssignmentPayContext ctx = fixture.context();

        assertThat(ctx.firstEmployedDay()).isEqualTo(oct(6));
        assertThat(ctx.employs(oct(5))).isFalse();
        assertThat(ctx.employs(oct(6))).isFalse();
    }

    @Test
    void contextFor_anUnpaidTrialNotPassed_sendsDaysForHolding_withTheTrialWindowLabel() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.HOURLY;
        fixture.trialHours = 10; // 8 paid hours a shift (9:00-18:00 less the unpaid lunch) -> a 2-day window: the 5th and 6th
        when(attendanceService.isTrialPassed(id)).thenReturn(false);

        AssignmentPayContext ctx = fixture.context();

        assertThat(ctx.trialOn()).isTrue();
        assertThat(ctx.trialPassed()).isFalse();
        assertThat(ctx.trialWindowEnd()).isEqualTo(oct(6));
        List<Trial> trials = List.of(oct(5), oct(6), oct(7)).stream()
                .map(date -> ctx.request(Day.paidDayOff(date)).trial()).toList();
        assertThat(trials).containsExactly(new Trial(true, false, false), new Trial(true, false, false),
                new Trial(false, false, false));
        assertThat(trials).allMatch(Trial::holdCredits);
    }

    @Test
    void contextFor_hourTrialWindow_countsThePaidHoursStrictly_soAnEightHourTrialOnEightPaidHoursRunsTwoDays() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.HOURLY;
        fixture.trialHours = 8; // 9:00-18:00 less the 1-hour unpaid lunch = 8 paid hours; passing needs more than 8
        fixture.trialPaid = true;
        when(attendanceService.isTrialPassed(id)).thenReturn(false);

        AssignmentPayContext ctx = fixture.context();

        assertThat(ctx.trialWindowEnd()).isEqualTo(oct(6));
        assertThat(ctx.request(Day.paidDayOff(oct(6))).trial().inTrialWindow()).isTrue();
        assertThat(ctx.request(Day.paidDayOff(oct(7))).trial().inTrialWindow()).isFalse();
        assertThat(ctx.request(Day.paidDayOff(oct(6))).trial().holdCredits()).isFalse(); // a paid trial is never held
    }

    @Test
    void contextFor_salaryTrialWindow_isTheTrialsDaysFromTheFirstEmployedDay() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.SALARY;
        fixture.trialDays = 3; // the 5th, 6th and 7th
        fixture.trialPaid = true;
        when(attendanceService.isTrialPassed(id)).thenReturn(false);

        assertThat(fixture.context().trialWindowEnd()).isEqualTo(oct(7));
    }

    /** The Salary trial counts from day 1: accepted at 20:00 on Mon 5 Oct, a 2-day trial covers the 6th and 7th. */
    @Test
    void contextFor_salaryTrialWindow_countsFromDayOne_theDayAfterAnEveningAcceptance() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.SALARY;
        fixture.trialDays = 2;
        fixture.trialPaid = true;
        fixture.assignedAt = ist(oct(5), LocalTime.of(20, 0));
        when(attendanceService.isTrialPassed(id)).thenReturn(false);

        assertThat(fixture.context().trialWindowEnd()).isEqualTo(oct(7));
    }

    @Test
    void contextFor_aTrialOfZeroHours_isNoTrial() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.HOURLY;
        fixture.trialHours = 0;

        AssignmentPayContext ctx = fixture.context();

        assertThat(ctx.trialOn()).isFalse();
        assertThat(ctx.trialPassed()).isTrue();
        verify(attendanceService, never()).isTrialPassed(any());
    }

    @Test
    void assignmentPayContext_aTrialWithoutTheLastDayOfItsWindow_isRefused() {
        VacancyAssignmentSummary assignment = new Fixture().build();
        Shift shift = AttendanceService.shiftOf(assignment);

        assertThatThrownBy(() -> new AssignmentPayContext(assignment, PayStructureType.DAILY, shift, oct(5), null,
                false, true, false, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void dayCredit_isSettledOnlyWhenNothingWaits() {
        assertThat(new DayCredit(0, null).settled()).isTrue();
        assertThat(new DayCredit(1, null).settled()).isTrue();
        assertThat(new DayCredit(1, WaitingReason.APPROVAL_PENDING).settled()).isFalse();
        assertThat(new DayCredit(0, WaitingReason.CHECKOUT_MISSING).settled()).isFalse();
        assertThat(DayCredit.NOTHING).isEqualTo(new DayCredit(0, null));
        assertThatThrownBy(() -> new DayCredit(-1, null)).isInstanceOf(IllegalArgumentException.class);
    }

    /**
     * Review MONEY-1: a day credited while only its overtime or week-off work waits doesn't hold the day (it is locked,
     * plan §18 AP-6); every other wait does, since it may still change what the day is.
     */
    @Test
    void dayCredit_holdsTheDay_unlessOnlyAnExtraWaits() {
        assertThat(DayCredit.extraPending(1).holdsTheDay()).isFalse();
        assertThat(DayCredit.extraPending(0).settled()).isFalse();
        assertThat(DayCredit.extraPending(1).waiting()).isEqualTo(WaitingReason.APPROVAL_PENDING);
        assertThat(new DayCredit(0, WaitingReason.APPROVAL_PENDING).holdsTheDay()).isTrue();
        assertThat(new DayCredit(0, WaitingReason.CHECKOUT_MISSING).holdsTheDay()).isTrue();
        assertThat(new DayCredit(0, WaitingReason.ATTENDANCE_MISSING).holdsTheDay()).isTrue();
        assertThat(DayCredit.NOTHING.holdsTheDay()).isFalse();
        assertThat(new DayCredit(1, null).holdsTheDay()).isFalse();
        assertThatThrownBy(() -> new DayCredit(1, WaitingReason.CHECKOUT_MISSING, true))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new DayCredit(1, null, true)).isInstanceOf(IllegalArgumentException.class);
    }

    // =================================================================================================
    // creditDay: the row lock first, then DayPayStatus, then payroll - in the day's own transaction
    // =================================================================================================

    @Test
    void creditDay_aWorkedDay_handsPayrollTheAssignmentAndTheDaysFacts() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.HOURLY;
        Attendance row = worked(YESTERDAY, LocalTime.of(9, 5), LocalTime.of(17, 40), null);
        // Attendance's figure for the day (9:05 is within the grace, so 9:00 to 17:40) goes to payroll as it is.
        when(attendanceService.minutesInShift(any(), eq(row))).thenReturn(520L);

        DayCredit credit = credit(fixture.context(), row);

        assertThat(credit).isEqualTo(new DayCredit(1, null));
        assertThat(credit.settled()).isTrue();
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
    }

    /**
     * Contract C2 (plan §18 AP-6): the row is locked by the first read of the day's own new READ COMMITTED transaction,
     * its decisions are read under that lock, and payroll credits it in the same transaction (the row stays locked
     * until the credits commit). No day lock: the row exists.
     */
    @Test
    void creditDay_locksTheRowFirst_thenReadsItsDecisions_andCreditsInTheSameNewTransaction() {
        AssignmentPayContext ctx = new Fixture().context();
        Attendance row = worked(YESTERDAY);

        credit(ctx, row);

        InOrder order = inOrder(transactionManager, attendances, approvalRepository, payroll);
        order.verify(transactionManager).getTransaction(argThat(AttendanceDayCreditorTest::aNewReadCommittedTransaction));
        order.verify(attendances).findByIdForUpdate(row.getId());
        order.verify(approvalRepository).findByAttendanceIdAndSupersededAtIsNull(row.getId());
        order.verify(payroll).ingestDay(any());
        order.verify(transactionManager).commit(transactionStatus);
        verify(attendances, never()).lockAssignmentDays(anyLong());
    }

    /** A row no longer there (removed meanwhile) has nothing to credit: settled, nothing made. */
    @Test
    void creditDay_aRowNoLongerThere_isSettledWithNothingMade() {
        AssignmentPayContext ctx = new Fixture().context();
        UUID gone = UUID.randomUUID();
        when(attendances.findByIdForUpdate(gone)).thenReturn(Optional.empty());

        assertThat(creditor().creditDay(gone, ctx)).isEqualTo(new DayCredit(0, null));
        verify(payroll, never()).ingestDay(any());
        verify(transactionManager).commit(transactionStatus);
    }

    @Test
    void creditDay_aRowOfAnotherAssignment_isRefused_andItsTransactionRolledBack() {
        AssignmentPayContext ctx = new Fixture().context();
        UUID otherAssignment = UUID.randomUUID();
        Attendance foreign = withId(new Attendance(otherAssignment, YESTERDAY, AttendanceStatus.ABSENT_UNEXCUSED));
        when(attendances.findByIdForUpdate(foreign.getId())).thenReturn(Optional.of(foreign));

        assertThatThrownBy(() -> creditor().creditDay(foreign.getId(), ctx))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Attendance " + foreign.getId() + " belongs to assignment " + otherAssignment + ", not "
                        + id);
        verify(transactionManager).rollback(transactionStatus);
        verify(transactionManager, never()).commit(any());
        verify(payroll, never()).ingestDay(any());
    }

    /** Before day 1 or after the leaving day nothing is paid (AI-4), and the day's decisions aren't even read. */
    @Test
    void creditDay_aDayOutsideTheEmployedWindow_isSettledWithNothingMade() {
        // Removed at 08:00 on Mon 12th with the last row on Sat 10th: the leaving day is Sunday the 11th.
        Fixture fixture = endedBy(AssignmentEndedReason.COMPANY_REMOVAL, ist(oct(12), LocalTime.of(8, 0)));
        when(attendances.findLatestAttendanceDateOnOrBefore(id, oct(12))).thenReturn(Optional.of(oct(10)));
        AssignmentPayContext ctx = fixture.context();

        assertThat(credit(ctx, worked(oct(2)))).isEqualTo(new DayCredit(0, null));
        assertThat(credit(ctx, worked(oct(12)))).isEqualTo(new DayCredit(0, null));
        verify(payroll, never()).ingestDay(any());
        verify(approvalRepository, never()).findByAttendanceIdAndSupersededAtIsNull(any());
    }

    /** A pending decision about the day itself holds the whole day: nothing is made yet. */
    @ParameterizedTest
    @EnumSource(value = ApprovalSubject.class, names = {"MANUAL_ENTRY", "FORGOTTEN_CHECKOUT", "LATE_ARRIVAL",
            "NORMAL_DAY"})
    void creditDay_aPendingDecisionAboutTheDayItself_holdsTheDay_withNothingMade(ApprovalSubject subject) {
        assertThat(subject.holdsDay()).isTrue();
        AssignmentPayContext ctx = new Fixture().context();
        Attendance held = subject == ApprovalSubject.MANUAL_ENTRY ? manual(YESTERDAY) : worked(YESTERDAY);
        pending(held, subject);

        assertThat(credit(ctx, held)).isEqualTo(new DayCredit(0, WaitingReason.APPROVAL_PENDING));
        verify(payroll, never()).ingestDay(any());
    }

    @Test
    void creditDay_withoutACheckOut_waitsCheckoutMissing() {
        AssignmentPayContext ctx = new Fixture().context();

        assertThat(credit(ctx, checkedInOnly(YESTERDAY))).isEqualTo(new DayCredit(0, WaitingReason.CHECKOUT_MISSING));
        verify(payroll, never()).ingestDay(any());
    }

    /** Absences and paid leave earn no credit, even on Salary (the EL fund pays leave in Phase 2). */
    @Test
    void creditDay_anAbsenceOrALeaveDay_isSettledWithNothingMade() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.SALARY;
        AssignmentPayContext ctx = fixture.context();

        for (AttendanceStatus status : List.of(AttendanceStatus.ABSENT_UNEXCUSED, AttendanceStatus.ABSENT_EXCUSED,
                AttendanceStatus.ON_LEAVE_PAID)) {
            assertThat(credit(ctx, withId(new Attendance(id, YESTERDAY, status)))).isEqualTo(new DayCredit(0, null));
        }
        verify(payroll, never()).ingestDay(any());
    }

    /** Plan §18 AN-2: a manual entry rejected on a working day is an absence, so it earns nothing. */
    @Test
    void creditDay_aRejectedManualEntry_isAnAbsence_soItEarnsNothing() {
        AssignmentPayContext ctx = new Fixture().context();
        Attendance entry = manual(oct(13));
        rejected(entry, ApprovalSubject.MANUAL_ENTRY);
        entry.rejectManualEntry(AttendanceStatus.ABSENT_UNEXCUSED);

        assertThat(credit(ctx, entry)).isEqualTo(new DayCredit(0, null));
        verify(payroll, never()).ingestDay(any());
    }

    /** Plan §18 AP-3: a manual entry rejected on a Salary week-off is a paid day off, credited with its row's id. */
    @Test
    void creditDay_aSalaryWeekOffRow_isAPaidDayOffThatKeepsTheRow() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.SALARY;
        Attendance weekOff = unworkedWeekOff(oct(11));

        DayCredit credit = credit(fixture.context(), weekOff);

        assertThat(credit).isEqualTo(new DayCredit(1, null));
        PayrollIngestionRequest request = ingested(1).get(0);
        assertThat(request.day()).isEqualTo(Day.paidDayOff(oct(11), weekOff.getId()));
        assertThat(request.vacancyType()).isEqualTo(PayStructureType.SALARY);
    }

    // ---- festivals (step 2f, plan §18 AY) ----------------------------------------------------------------------

    private static final UUID FESTIVAL = UUID.nameUUIDFromBytes("festival".getBytes());

    private void festivalOn(LocalDate date) {
        when(festivalLookup.festivals(any(), any(), any(), any(), any())).thenReturn(Map.of(date,
                new FestivalLookup.FestivalDay(FESTIVAL, companyId, date, "Diwali", new BigDecimal("2"))));
    }

    /** AY-5: a Salary worker is paid a festival they didn't come on, like a week-off: a paid day off naming it. */
    @Test
    void creditPaidDayOff_aSalaryFestivalWithNoRow_isAPaidDayOffNamingTheFestival() {
        festivalOn(oct(13));
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.SALARY;
        AssignmentPayContext ctx = fixture.context();
        when(attendances.findByVacancyApplicationIdAndAttendanceDateForUpdate(id, oct(13))).thenReturn(Optional.empty());

        assertThat(creditor().creditPaidDayOff(oct(13), ctx)).isEqualTo(new DayCredit(1, null));

        assertThat(ingested(1).get(0).day()).isEqualTo(Day.paidDayOff(oct(13), null, false, FESTIVAL));
        assertThat(ctx.dayOff(oct(13))).isTrue();
        assertThat(ctx.dayOff(oct(12))).isFalse();
    }

    /** AY-7: any other worker who skips a festival has an unpaid day off, so there is nothing to credit. */
    @Test
    void creditPaidDayOff_aDailyFestival_isRefused_asNoPaidDayOff() {
        festivalOn(oct(13));
        AssignmentPayContext daily = new Fixture().context();

        assertThatThrownBy(() -> creditor().creditPaidDayOff(oct(13), daily))
                .isInstanceOf(IllegalArgumentException.class);
        verify(payroll, never()).ingestDay(any());
    }

    /** A worked festival is sent with its festival, Festival Work payable (AY-3). */
    @Test
    void creditDay_aWorkedFestival_isSentWithItsFestival_andFestivalWorkPayable() {
        festivalOn(oct(13));
        Attendance tuesday = worked(oct(13));

        assertThat(credit(new Fixture().context(), tuesday)).isEqualTo(new DayCredit(1, null));

        Day day = ingested(1).get(0).day();
        assertThat(day.festivalId()).isEqualTo(FESTIVAL);
        assertThat(day.festivalWorkPayable()).isTrue();
        assertThat(day.weekOff()).isFalse();
    }

    /**
     * A worked festival on a week-off whose Week-off Work decision waits (AY-8: the week-off extra pays more): no extra
     * is payable until the decision; then payroll pays the higher one, or Festival Work when it is rejected.
     */
    @Test
    void creditDay_aWorkedFestivalOnAWeekOffWhileItsDecisionWaits_sendsNoExtraPayable_untilDecided() {
        festivalOn(oct(11));
        AssignmentPayContext ctx = new Fixture().context();
        Attendance sunday = worked(oct(11));
        AttendanceApproval weekOffWork = pending(sunday, ApprovalSubject.WEEK_OFF_WORK);

        assertThat(credit(ctx, sunday)).isEqualTo(DayCredit.extraPending(1));
        weekOffWork.reject(approver, DECIDED_AT, "Festival Pay is enough");
        assertThat(credit(ctx, sunday)).isEqualTo(new DayCredit(1, null));

        List<PayrollIngestionRequest> requests = ingested(2);
        assertThat(requests.get(0).day().festivalWorkPayable()).isFalse();
        assertThat(requests.get(0).day().weekOffWorkPayable()).isFalse();
        assertThat(requests.get(1).day().festivalWorkPayable()).isTrue();
        assertThat(requests.get(1).day().weekOffWorkPayable()).isFalse();
    }

    /**
     * Review finding M1 (plan §18 AY-26): in the Manual week-off mode, a worked festival on a week-off with no Week-off
     * Work decision had none opened because Festival Work pays at least as much on a whole shift, so only Festival Work
     * is payable, whatever share is worked (a flat Week-off Pay doesn't shrink with the share, Festival Pay does).
     */
    @Test
    void creditDay_manualWeekOffMode_aWorkedFestivalOnAWeekOffWithNoDecision_paysOnlyFestivalWork() {
        festivalOn(oct(11));
        when(attendanceService.weekOffWorkManual(companyId, oct(11))).thenReturn(true);
        Attendance sunday = worked(oct(11));

        assertThat(credit(new Fixture().context(), sunday)).isEqualTo(new DayCredit(1, null));

        Day day = ingested(1).get(0).day();
        assertThat(day.festivalWorkPayable()).isTrue();
        assertThat(day.weekOffWorkPayable()).isFalse();
    }

    /** Manual mode with the week-off decision approved: both extras are payable, and payroll pays the higher (AY-8). */
    @Test
    void creditDay_manualWeekOffMode_aWorkedFestivalOnAWeekOffWithItsDecisionApproved_sendsBothExtrasPayable() {
        festivalOn(oct(11));
        when(attendanceService.weekOffWorkManual(companyId, oct(11))).thenReturn(true);
        Attendance sunday = worked(oct(11));
        pending(sunday, ApprovalSubject.WEEK_OFF_WORK).approve(approver, DECIDED_AT, null, null);

        assertThat(credit(new Fixture().context(), sunday)).isEqualTo(new DayCredit(1, null));

        Day day = ingested(1).get(0).day();
        assertThat(day.festivalWorkPayable()).isTrue();
        assertThat(day.weekOffWorkPayable()).isTrue();
    }

    /** The Auto week-off mode has no decisions: both extras are payable and payroll pays the higher (AY-20). */
    @Test
    void creditDay_autoWeekOffMode_aWorkedFestivalOnAWeekOff_sendsBothExtrasPayable() {
        festivalOn(oct(11));
        Attendance sunday = worked(oct(11));

        assertThat(credit(new Fixture().context(), sunday)).isEqualTo(new DayCredit(1, null));

        Day day = ingested(1).get(0).day();
        assertThat(day.festivalWorkPayable()).isTrue();
        assertThat(day.weekOffWorkPayable()).isTrue();
    }

    /** Every other type pays an unworked week-off nothing, with a row or without (AP-3). */
    @Test
    void creditDay_anotherTypesWeekOffRow_isSettledWithNothingMade() {
        Attendance weekOff = unworkedWeekOff(oct(11));
        for (VacancyType type : List.of(VacancyType.DAILY, VacancyType.HOURLY, VacancyType.PIECE_RATE)) {
            Fixture fixture = new Fixture();
            fixture.type = type;

            assertThat(credit(fixture.context(), weekOff)).isEqualTo(new DayCredit(0, null));
        }
        verify(payroll, never()).ingestDay(any());
    }

    /**
     * Plan §18 AJ-16, AP-4 (a deliberate change from the sweep's walk, which held the whole day): pending overtime holds
     * only the overtime pay. The day is credited without it and still waits; once the decision is made, the day is sent
     * again with what it allows, and payroll adds only the overtime credit.
     */
    @Test
    void creditDay_overtimePending_sendsTheDayWithoutOvertime_andWaits_thenTheApprovedMinutesFollow() {
        Fixture fixture = new Fixture();
        fixture.overtimeAllowed = true;
        AssignmentPayContext ctx = fixture.context();
        Attendance row = worked(YESTERDAY, LocalTime.of(9, 0), LocalTime.of(20, 0), 120);
        AttendanceApproval overtime = pending(row, ApprovalSubject.OVERTIME);

        DayCredit whilePending = credit(ctx, row);

        assertThat(whilePending).isEqualTo(DayCredit.extraPending(1));
        assertThat(whilePending.settled()).isFalse();
        verify(attendanceService, never()).minimumOvertimeMinutes(any(), any());

        overtime.approve(approver, DECIDED_AT, 45, null);
        assertThat(credit(ctx, row)).isEqualTo(new DayCredit(1, null));

        List<PayrollIngestionRequest> requests = ingested(2);
        assertThat(requests.get(0).day().kind()).isEqualTo(DayKind.WORKED);
        assertThat(requests.get(0).day().overtimeMinutes()).isNull();
        assertThat(requests.get(1).day().overtimeMinutes()).isEqualTo(45);
    }

    /** A pending week-off decision holds only the Week-off Work pay: the hours go, flagged not payable yet. */
    @Test
    void creditDay_weekOffWorkPending_sendsTheWorkedWeekOffNotPayable_andWaits_thenApprovedItIsPayable() {
        AssignmentPayContext ctx = new Fixture().context();
        Attendance sunday = worked(oct(11));
        AttendanceApproval weekOffWork = pending(sunday, ApprovalSubject.WEEK_OFF_WORK);

        assertThat(credit(ctx, sunday)).isEqualTo(DayCredit.extraPending(1));
        weekOffWork.approve(approver, DECIDED_AT, null, null);
        assertThat(credit(ctx, sunday)).isEqualTo(new DayCredit(1, null));

        List<PayrollIngestionRequest> requests = ingested(2);
        assertThat(requests.get(0).day()).isEqualTo(new Day(oct(11), DayKind.WORKED, true, sunday.getId(),
                sunday.getCheckInAt(), sunday.getCheckOutAt(), null, null, 540, false));
        assertThat(requests.get(1).day().weekOff()).isTrue();
        assertThat(requests.get(1).day().weekOffWorkPayable()).isTrue();
    }

    /**
     * A worked week-off whose week-off extra pay an approver rejected goes to payroll with its Week-off Work not
     * payable: its hours are still paid, only the Week-off Work credit isn't (plan §18 AJ-14, AL-3).
     */
    @Test
    void creditDay_aWorkedWeekOffWhoseWeekOffPayWasRejected_isSentNotPayable_andItsHoursStillGo() {
        Attendance sunday = worked(oct(11));
        rejected(sunday, ApprovalSubject.WEEK_OFF_WORK);

        assertThat(credit(new Fixture().context(), sunday)).isEqualTo(new DayCredit(1, null));
        assertThat(ingested(1).get(0).day()).isEqualTo(new Day(oct(11), DayKind.WORKED, true, sunday.getId(),
                sunday.getCheckInAt(), sunday.getCheckOutAt(), null, null, 540, false));
    }

    /** No week-off decision (the company's week-off mode is Auto): the extra is paid; a weekday never has it. */
    @Test
    void creditDay_aWorkedWeekOffWithoutAWeekOffDecision_isPayable_andAWeekdayNeverIs() {
        AssignmentPayContext ctx = new Fixture().context();

        credit(ctx, worked(oct(11)));
        credit(ctx, worked(oct(12)));

        List<PayrollIngestionRequest> requests = ingested(2);
        assertThat(requests.get(0).day().weekOff()).isTrue();
        assertThat(requests.get(0).day().kind()).isEqualTo(DayKind.WORKED);
        assertThat(requests.get(0).day().weekOffWorkPayable()).isTrue();
        assertThat(requests.get(1).day().weekOff()).isFalse();
        assertThat(requests.get(1).day().weekOffWorkPayable()).isFalse();
    }

    /**
     * A decided decision doesn't hold the day: an approved manual entry or forgotten check-out, and even a rejected
     * late arrival or normal day, which are still paid for the time worked (plan §18 AJ-14, AN-3).
     */
    @Test
    void creditDay_decidedDecisionsAboutTheDay_letItBeCredited_evenARejectedLateArrivalOrNormalDay() {
        AssignmentPayContext ctx = new Fixture().context();
        Attendance manualEntry = manual(oct(10));
        approved(manualEntry, ApprovalSubject.MANUAL_ENTRY);
        Attendance forgotten = checkedInOnly(oct(12));
        forgotten.markForgottenCheckout(ist(oct(12), LocalTime.of(18, 0)));
        approved(forgotten, ApprovalSubject.FORGOTTEN_CHECKOUT);
        Attendance late = worked(oct(13), LocalTime.of(9, 40), LocalTime.of(18, 0), null);
        rejected(late, ApprovalSubject.LATE_ARRIVAL);
        Attendance normalDay = worked(YESTERDAY);
        rejected(normalDay, ApprovalSubject.NORMAL_DAY);

        for (Attendance row : List.of(manualEntry, forgotten, late, normalDay)) {
            assertThat(credit(ctx, row)).isEqualTo(new DayCredit(1, null));
        }
        assertThat(ingested(4).stream().map(r -> r.day().date()).toList())
                .containsExactly(oct(10), oct(12), oct(13), YESTERDAY);
    }

    /**
     * The 22 Dec bug (fixed by plan §18 AL-2): an approved late arrival let that day's overtime through unapproved.
     * Rejected overtime is not paid; pending overtime is not paid yet (since step 1h-3 the day is credited without it
     * and waits for that decision, instead of the whole day waiting).
     */
    @Test
    void creditDay_anApprovedLateArrival_neverLetsOvertimeThroughWithoutItsOwnApproval() {
        Fixture fixture = new Fixture();
        fixture.overtimeAllowed = true;
        AssignmentPayContext ctx = fixture.context();
        Attendance overtimeRejected = worked(oct(13), LocalTime.of(9, 40), LocalTime.of(20, 0), 120);
        approved(overtimeRejected, ApprovalSubject.LATE_ARRIVAL);
        rejected(overtimeRejected, ApprovalSubject.OVERTIME);
        Attendance overtimePending = worked(YESTERDAY, LocalTime.of(9, 40), LocalTime.of(20, 0), 120);
        approved(overtimePending, ApprovalSubject.LATE_ARRIVAL);
        pending(overtimePending, ApprovalSubject.OVERTIME);

        assertThat(credit(ctx, overtimeRejected)).isEqualTo(new DayCredit(1, null));
        assertThat(credit(ctx, overtimePending)).isEqualTo(DayCredit.extraPending(1));
        assertThat(paidOvertime(2)).hasSize(2).containsOnlyNulls();
    }

    @Test
    void creditDay_pieceRate_unitsNotRecordedOrNotDecided_waitUnitsPending() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.PIECE_RATE;
        AssignmentPayContext ctx = fixture.context();
        Attendance unitsAwaitingApproval = worked(oct(13));
        unitsAwaitingApproval.recordUnitsCompleted(new BigDecimal("40"), maker);
        pending(unitsAwaitingApproval, ApprovalSubject.UNITS);

        // Pending units wait in their own lane: UNITS_PENDING, not APPROVAL_PENDING.
        assertThat(credit(ctx, unitsAwaitingApproval)).isEqualTo(new DayCredit(0, WaitingReason.UNITS_PENDING));
        assertThat(credit(ctx, worked(YESTERDAY))).isEqualTo(new DayCredit(0, WaitingReason.UNITS_PENDING));
        verify(payroll, never()).ingestDay(any());
    }

    @Test
    void creditDay_pieceRate_handsPayrollTheUnitsAllowed_approvedFewer_orSelfApproved() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.PIECE_RATE;
        AssignmentPayContext ctx = fixture.context();
        Attendance fewerApproved = worked(oct(13));
        fewerApproved.recordUnitsCompleted(new BigDecimal("40"), maker);
        // The approver may approve fewer units than recorded (plan §18 AN-4): 35 of the 40 are paid.
        pending(fewerApproved, ApprovalSubject.UNITS).approve(approver, DECIDED_AT, null, new BigDecimal("35"));
        Attendance selfApproved = worked(YESTERDAY);
        selfApproved.recordUnitsCompleted(new BigDecimal("35.5"), maker);
        // No other admin could approve, so the maker's count stood at entry.
        saved(AttendanceApproval.units(selfApproved.getId(), new BigDecimal("35.5"), maker, ASKED_AT))
                .selfApprove(DECIDED_AT);

        assertThat(credit(ctx, fewerApproved)).isEqualTo(new DayCredit(1, null));
        assertThat(credit(ctx, selfApproved)).isEqualTo(new DayCredit(1, null));

        List<PayrollIngestionRequest> requests = ingested(2);
        assertThat(requests.get(0).vacancyType()).isEqualTo(PayStructureType.PIECE_RATE);
        assertThat(requests.get(0).day().unitsCompleted()).isEqualByComparingTo("35");
        assertThat(requests.get(1).day().unitsCompleted()).isEqualByComparingTo("35.5");
    }

    /** Rejected units are paid as 0 units, and the day is still credited (plan §18 AN-4). */
    @Test
    void creditDay_pieceRate_unitsRejected_isCreditedWithZeroUnits() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.PIECE_RATE;
        Attendance row = worked(YESTERDAY);
        row.recordUnitsCompleted(new BigDecimal("40"), maker);
        rejected(row, ApprovalSubject.UNITS);

        assertThat(credit(fixture.context(), row)).isEqualTo(new DayCredit(1, null));
        assertThat(ingested(1).get(0).day().unitsCompleted()).isEqualByComparingTo("0");
    }

    /** A day waiting for a decision about the day and for its units is reported as waiting for the first. */
    @Test
    void creditDay_pieceRate_aPendingDecisionAboutTheDay_isReportedBeforeItsUnits() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.PIECE_RATE;
        Attendance row = worked(YESTERDAY);
        row.recordUnitsCompleted(new BigDecimal("40"), maker);
        pending(row, ApprovalSubject.NORMAL_DAY);
        pending(row, ApprovalSubject.UNITS);

        assertThat(credit(fixture.context(), row)).isEqualTo(new DayCredit(0, WaitingReason.APPROVAL_PENDING));
        verify(payroll, never()).ingestDay(any());
    }

    @Test
    void creditDay_withAnUnpaidTrialNotPassed_sendsTheDaysForHolding_withTheTrialWindowLabel() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.HOURLY;
        fixture.trialHours = 10; // a 2-day window: the 5th and 6th
        when(attendanceService.isTrialPassed(id)).thenReturn(false);
        AssignmentPayContext ctx = fixture.context();

        credit(ctx, worked(oct(5)));
        credit(ctx, worked(oct(7)));

        assertThat(ingested(2).stream().map(PayrollIngestionRequest::trial).toList())
                .containsExactly(new Trial(true, false, false), new Trial(false, false, false));
        verify(payroll, never()).releaseHeldCredits(any());
    }

    /** A day payroll can't credit as set up rolls back alone, and the refusal goes to the caller as it is. */
    @Test
    void creditDay_aDayPayrollRefuses_rollsItsTransactionBack_andPropagatesTheRefusal() {
        AssignmentPayContext ctx = new Fixture().context();
        Attendance row = worked(YESTERDAY);
        BusinessRuleException refusal = new BusinessRuleException("No Payroll Setting is set for 14 Oct 2026.");
        when(payroll.ingestDay(any())).thenThrow(refusal);

        assertThatThrownBy(() -> credit(ctx, row)).isSameAs(refusal);
        verify(transactionManager).rollback(transactionStatus);
        verify(transactionManager, never()).commit(any());
    }

    // =================================================================================================
    // The overtime a worked day pays (copied from the sweep's walk, plan §18 AI-29, AJ-11, AJ-14)
    // =================================================================================================

    @Test
    void overtime_isCappedAtTheTimeFromTheScheduledShiftEndToTheCheckOut() {
        Fixture fixture = new Fixture();
        fixture.overtimeAllowed = true;
        AssignmentPayContext ctx = fixture.context();

        // 12th: 120 minutes recorded, then the check-out was edited to 19:00 -> 60. 13th: 45 recorded, out at
        // 19:30 -> 45 (within the cap). 14th: 30 recorded but out at 17:30, before the shift end -> nothing.
        credit(ctx, worked(oct(12), LocalTime.of(9, 0), LocalTime.of(19, 0), 120));
        credit(ctx, worked(oct(13), LocalTime.of(9, 0), LocalTime.of(19, 30), 45));
        credit(ctx, worked(YESTERDAY, LocalTime.of(9, 0), LocalTime.of(17, 30), 30));

        assertThat(paidOvertime(3)).containsExactly(60, 45, null);
    }

    @Test
    void overtime_afterACheckInLaterThanTheShiftEnd_countsOnlyFromTheCheckIn() {
        Fixture fixture = new Fixture();
        fixture.overtimeAllowed = true;

        // In at 19:00, after the 18:00 shift end, out at 21:00: 180 minutes counted from the shift end were recorded,
        // but only the 120 minutes after the check-in were worked.
        credit(fixture.context(), worked(YESTERDAY, LocalTime.of(19, 0), LocalTime.of(21, 0), 180));

        assertThat(paidOvertime(1)).containsExactly(120);
    }

    @Test
    void overtime_anEditedCheckOutBelowTheThreshold_paysNothing_andAtTheThreshold_paysTheTimeAfterTheShiftEnd() {
        Fixture fixture = new Fixture();
        fixture.overtimeAllowed = true;
        // Overtime Pay starts after 1 hour: the fewest minutes past the shift end that earn overtime is 60.
        when(attendanceService.minimumOvertimeMinutes(any(), any())).thenReturn(OptionalInt.of(60));
        AssignmentPayContext ctx = fixture.context();

        // 120 minutes recorded both days, then the check-out was edited: 18:30 (30 minutes, below the hour) earns
        // nothing; 19:00 (exactly 60) earns 60.
        credit(ctx, worked(oct(13), LocalTime.of(9, 0), LocalTime.of(18, 30), 120));
        credit(ctx, worked(YESTERDAY, LocalTime.of(9, 0), LocalTime.of(19, 0), 120));

        assertThat(paidOvertime(2)).containsExactly(null, 60);
    }

    @Test
    void overtime_withoutAStartsAfterValueInTheLockedTerms_paysNothing() {
        Fixture fixture = new Fixture();
        fixture.overtimeAllowed = true;
        when(attendanceService.minimumOvertimeMinutes(any(), any())).thenReturn(OptionalInt.empty());

        credit(fixture.context(), worked(YESTERDAY, LocalTime.of(9, 0), LocalTime.of(20, 0), 120));

        assertThat(ingested(1).get(0).day().overtimeMinutes()).isNull();
    }

    @Test
    void overtime_onANightShift_isMeasuredFromTheShiftEndOnTheNextDay() {
        Fixture fixture = new Fixture().nightShift();
        fixture.overtimeAllowed = true;

        // The shift that starts on the 14th ends at 06:00 on the 15th; out at 07:30 -> 90 minutes (120 recorded).
        credit(fixture.context(),
                workedBetween(YESTERDAY, ist(YESTERDAY, LocalTime.of(22, 0)), ist(TODAY, LocalTime.of(7, 30)), 120));

        assertThat(paidOvertime(1)).containsExactly(90);
    }

    @Test
    void overtime_notAllowedByTheVacancy_isNull() {
        credit(new Fixture().context(), worked(YESTERDAY, LocalTime.of(9, 0), LocalTime.of(20, 0), 90));

        assertThat(ingested(1).get(0).day().overtimeMinutes()).isNull();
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
        AssignmentPayContext ctx = fixture.context();
        // Each day: out at 20:00, 120 minutes after the 18:00 shift end, and 120 minutes recorded.
        Attendance cut = worked(oct(12), LocalTime.of(9, 0), LocalTime.of(20, 0), 120);
        Attendance refused = worked(oct(13), LocalTime.of(9, 0), LocalTime.of(20, 0), 120);
        Attendance auto = worked(YESTERDAY, LocalTime.of(9, 0), LocalTime.of(20, 0), 120);
        pending(cut, ApprovalSubject.OVERTIME).approve(approver, DECIDED_AT, 45, null);
        rejected(refused, ApprovalSubject.OVERTIME);

        credit(ctx, cut);
        credit(ctx, refused);
        credit(ctx, auto);

        assertThat(paidOvertime(3)).containsExactly(45, null, 120);
    }

    /** Approved minutes are still capped at the time after the shift end on file (plan §18 AI-29). */
    @Test
    void overtime_approvedMinutes_areStillCappedAtTheTimeAfterTheShiftEnd() {
        Fixture fixture = new Fixture();
        fixture.overtimeAllowed = true;
        // 120 minutes recorded and approved in full, then the check-out was edited to 19:00: 60 minutes after the end.
        Attendance edited = worked(YESTERDAY, LocalTime.of(9, 0), LocalTime.of(19, 0), 120);
        approved(edited, ApprovalSubject.OVERTIME);

        credit(fixture.context(), edited);

        assertThat(paidOvertime(1)).containsExactly(60);
    }

    /**
     * {@code paidOvertimeMinutes} reads only the day's OVERTIME decision: no other decision changes what is paid. A
     * pending one pays nothing (creditDay never asks then: it sends the day without overtime).
     */
    @Test
    void paidOvertimeMinutes_readsOnlyTheDaysOvertimeDecision_andAPendingOnePaysNothing() {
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
        AttendanceApproval stillPending = AttendanceApproval.overtime(row.getId(), 120, null, ASKED_AT);
        AttendanceDayCreditor creditor = creditor();

        assertThat(creditor.paidOvertimeMinutes(assignment, row, List.of())).as("no decision: Auto mode").isEqualTo(120);
        assertThat(creditor.paidOvertimeMinutes(assignment, row, List.of(lateArrival))).isEqualTo(120);
        assertThat(creditor.paidOvertimeMinutes(assignment, row, List.of(lateArrival, selfApproved))).isEqualTo(120);
        assertThat(creditor.paidOvertimeMinutes(assignment, row, List.of(lateArrival, cutTo45))).isEqualTo(45);
        assertThat(creditor.paidOvertimeMinutes(assignment, row, List.of(lateArrival, refused))).isNull();
        assertThat(creditor.paidOvertimeMinutes(assignment, row, List.of(lateArrival, stillPending))).isNull();
    }

    // =================================================================================================
    // creditPaidDayOff: a Salary week-off that may have no row - the day lock first, then a fresh locked read
    // =================================================================================================

    /** Contract C5 (plan §18 AP-6): the day lock, then the date's row read under its lock, then payroll. */
    @Test
    void creditPaidDayOff_aSalaryWeekOffWithNoRow_isAPaidDayOff_underTheDayLockTakenFirst() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.SALARY;
        AssignmentPayContext ctx = fixture.context();
        when(attendances.findByVacancyApplicationIdAndAttendanceDateForUpdate(id, oct(11))).thenReturn(Optional.empty());

        DayCredit credit = creditor().creditPaidDayOff(oct(11), ctx);

        assertThat(credit).isEqualTo(new DayCredit(1, null));
        PayrollIngestionRequest request = ingested(1).get(0);
        assertThat(request.day()).isEqualTo(Day.paidDayOff(oct(11)));
        assertThat(request.vacancyType()).isEqualTo(PayStructureType.SALARY);
        InOrder order = inOrder(transactionManager, attendances, payroll);
        order.verify(transactionManager).getTransaction(argThat(AttendanceDayCreditorTest::aNewReadCommittedTransaction));
        order.verify(attendances).lockAssignmentDays(CreditedDayLock.dayLockKey(id));
        order.verify(attendances).findByVacancyApplicationIdAndAttendanceDateForUpdate(id, oct(11));
        order.verify(payroll).ingestDay(any());
        order.verify(transactionManager).commit(transactionStatus);
    }

    /** A manual entry made the week-off a worked day meanwhile: it is credited as worked, never as a row-less day off. */
    @Test
    void creditPaidDayOff_aWorkedRowThatAppeared_isCreditedForWhatItSays() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.SALARY;
        AssignmentPayContext ctx = fixture.context();
        Attendance entered = manual(oct(11));
        approved(entered, ApprovalSubject.MANUAL_ENTRY);
        when(attendances.findByVacancyApplicationIdAndAttendanceDateForUpdate(id, oct(11)))
                .thenReturn(Optional.of(entered));

        DayCredit credit = creditor().creditPaidDayOff(oct(11), ctx);

        assertThat(credit).isEqualTo(new DayCredit(1, null));
        assertThat(ingested(1).get(0).day()).isEqualTo(new Day(oct(11), DayKind.WORKED, true, entered.getId(),
                entered.getCheckInAt(), entered.getCheckOutAt(), null, null, 540, true));
        verify(attendances).lockAssignmentDays(CreditedDayLock.dayLockKey(id));
    }

    /** A row that appeared and still waits for its decision makes nothing yet, and says why. */
    @Test
    void creditPaidDayOff_aRowThatAppearedStillWaiting_waitsWithNothingMade() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.SALARY;
        AssignmentPayContext ctx = fixture.context();
        Attendance entered = manual(oct(11));
        pending(entered, ApprovalSubject.MANUAL_ENTRY);
        when(attendances.findByVacancyApplicationIdAndAttendanceDateForUpdate(id, oct(11)))
                .thenReturn(Optional.of(entered));

        assertThat(creditor().creditPaidDayOff(oct(11), ctx))
                .isEqualTo(new DayCredit(0, WaitingReason.APPROVAL_PENDING));
        verify(payroll, never()).ingestDay(any());
    }

    /** An unworked week-off row that appeared (AP-3) is the paid day off, credited with its row's id. */
    @Test
    void creditPaidDayOff_anUnworkedWeekOffRowThatAppeared_isThePaidDayOffKeepingItsRow() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.SALARY;
        AssignmentPayContext ctx = fixture.context();
        Attendance weekOff = unworkedWeekOff(oct(11));
        when(attendances.findByVacancyApplicationIdAndAttendanceDateForUpdate(id, oct(11)))
                .thenReturn(Optional.of(weekOff));

        assertThat(creditor().creditPaidDayOff(oct(11), ctx)).isEqualTo(new DayCredit(1, null));
        assertThat(ingested(1).get(0).day()).isEqualTo(Day.paidDayOff(oct(11), weekOff.getId()));
    }

    /** Before day 1 or after the leaving day a week-off isn't an employed day: nothing, under the lock all the same. */
    @Test
    void creditPaidDayOff_outsideTheEmployedWindow_isSettledWithNothingMade() {
        // Removed at 08:00 on Fri 9th with the last row on Thu 8th: the leaving day is the 8th.
        Fixture fixture = endedBy(AssignmentEndedReason.COMPANY_REMOVAL, ist(oct(9), LocalTime.of(8, 0)));
        fixture.type = VacancyType.SALARY;
        when(attendances.findLatestAttendanceDateOnOrBefore(id, oct(9))).thenReturn(Optional.of(oct(8)));
        AssignmentPayContext ctx = fixture.context();

        assertThat(creditor().creditPaidDayOff(oct(4), ctx)).isEqualTo(new DayCredit(0, null)); // before day 1
        assertThat(creditor().creditPaidDayOff(oct(11), ctx)).isEqualTo(new DayCredit(0, null)); // after leaving
        verify(payroll, never()).ingestDay(any());
        verify(attendances, times(2)).lockAssignmentDays(CreditedDayLock.dayLockKey(id));
    }

    /** Only a Salary assignment's week-off is a paid day off: anything else is a caller's mistake, refused at once. */
    @Test
    void creditPaidDayOff_anythingButASalaryWeekOff_isRefused_beforeAnyTransaction() {
        AssignmentPayContext daily = new Fixture().context();
        Fixture salaryFixture = new Fixture();
        salaryFixture.type = VacancyType.SALARY;
        AssignmentPayContext salary = salaryFixture.context();

        assertThatThrownBy(() -> creditor().creditPaidDayOff(oct(11), daily))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> creditor().creditPaidDayOff(oct(12), salary)) // a Monday, a working day
                .isInstanceOf(IllegalArgumentException.class);
        verify(transactionManager, never()).getTransaction(any());
        verify(attendances, never()).lockAssignmentDays(anyLong());
        verify(payroll, never()).ingestDay(any());
    }

    // =================================================================================================
    // releaseHeldCreditsIfTrialPassed: after a day commits, with the trial clock read afresh
    // =================================================================================================

    /** An unpaid trial passed by the day just credited: its HELD credits are released (the clock is read again). */
    @Test
    void releaseHeldCreditsIfTrialPassed_anUnpaidTrialPassedNow_withHeldCredits_releasesThem() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.HOURLY;
        fixture.trialHours = 16;
        when(attendanceService.isTrialPassed(id)).thenReturn(false, true); // not passed when the context was made
        AssignmentPayContext ctx = fixture.context();
        when(payroll.hasHeldCredits(id)).thenReturn(true);

        creditor().releaseHeldCreditsIfTrialPassed(ctx);

        InOrder order = inOrder(payroll, attendanceService);
        order.verify(payroll).hasHeldCredits(id);
        order.verify(attendanceService).isTrialPassed(id);
        order.verify(payroll).releaseHeldCredits(id);
        verify(payroll, never()).forfeitHeldCredits(any());
    }

    @Test
    void releaseHeldCreditsIfTrialPassed_nothingHeld_neverReadsTheTrialClockAgain() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.HOURLY;
        fixture.trialHours = 16;
        when(attendanceService.isTrialPassed(id)).thenReturn(false);
        AssignmentPayContext ctx = fixture.context();

        creditor().releaseHeldCreditsIfTrialPassed(ctx);

        verify(payroll).hasHeldCredits(id);
        verify(attendanceService, times(1)).isTrialPassed(id); // the context's read only
        verify(payroll, never()).releaseHeldCredits(any());
    }

    @Test
    void releaseHeldCreditsIfTrialPassed_aTrialStillNotPassed_releasesNothing() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.HOURLY;
        fixture.trialHours = 16;
        when(attendanceService.isTrialPassed(id)).thenReturn(false);
        AssignmentPayContext ctx = fixture.context();
        when(payroll.hasHeldCredits(id)).thenReturn(true);

        creditor().releaseHeldCreditsIfTrialPassed(ctx);

        verify(attendanceService, times(2)).isTrialPassed(id);
        verify(payroll, never()).releaseHeldCredits(any());
        verify(payroll, never()).forfeitHeldCredits(any());
    }

    /** Only an unpaid trial ever holds a credit: without a trial, or with a paid one, nothing is asked. */
    @Test
    void releaseHeldCreditsIfTrialPassed_withoutATrial_orWithAPaidOne_asksNothing() {
        creditor().releaseHeldCreditsIfTrialPassed(new Fixture().context());
        Fixture paidTrial = new Fixture();
        paidTrial.type = VacancyType.HOURLY;
        paidTrial.trialHours = 16;
        paidTrial.trialPaid = true;
        when(attendanceService.isTrialPassed(id)).thenReturn(false);

        creditor().releaseHeldCreditsIfTrialPassed(paidTrial.context());

        verifyNoInteractions(payroll);
        verify(attendanceService, times(1)).isTrialPassed(id); // the paid trial's context only
    }

    // =================================================================================================
    // creditFromEvent: the listener's routine - lookup, context, the day, then the release check
    // =================================================================================================

    @Test
    void creditFromEvent_creditsTheDay_thenReleasesTheHeldCreditsOfAnUnpaidTrialItPassed() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.HOURLY;
        fixture.trialHours = 16;
        fixture.stub();
        Attendance row = worked(YESTERDAY);
        when(attendances.findByIdForUpdate(row.getId())).thenReturn(Optional.of(row));
        // Not passed when the day was worked out (its credit is saved HELD); passed once that credit has committed.
        when(attendanceService.isTrialPassed(id)).thenReturn(false, true);
        when(payroll.hasHeldCredits(id)).thenReturn(true);

        creditor().creditFromEvent(AttendanceDayFinalizedEvent.of(row));

        assertThat(ingested(1).get(0).trial()).isEqualTo(new Trial(false, false, false));
        InOrder order = inOrder(assignmentLookup, transactionManager, payroll);
        order.verify(assignmentLookup).get(id);
        order.verify(payroll).ingestDay(any());
        order.verify(transactionManager).commit(transactionStatus);
        order.verify(payroll).releaseHeldCredits(id);
    }

    /**
     * Review MONTH-1: when the context already says the unpaid trial is passed, its held credits are released BEFORE the
     * day is credited, as the walk does: the day's PF is then capped against a running total that holds them (plan §18
     * AI-14, AP-2). Nothing is left held afterwards, so the check after the day releases nothing more.
     */
    @Test
    void creditFromEvent_aTrialAlreadyPassed_releasesTheHeldCreditsBeforeTheDayIsCredited() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.HOURLY;
        fixture.trialHours = 16;
        fixture.stub();
        Attendance row = worked(YESTERDAY);
        when(attendances.findByIdForUpdate(row.getId())).thenReturn(Optional.of(row));
        when(attendanceService.isTrialPassed(id)).thenReturn(true);
        when(payroll.hasHeldCredits(id)).thenReturn(true, false);

        creditor().creditFromEvent(AttendanceDayFinalizedEvent.of(row));

        assertThat(ingested(1).get(0).trial()).isEqualTo(new Trial(false, false, true));
        InOrder order = inOrder(payroll);
        order.verify(payroll).releaseHeldCredits(id);
        order.verify(payroll).ingestDay(any());
        verify(payroll).releaseHeldCredits(id);
    }

    /** A day of an assignment that has ended is still credited when its event comes (the day was employed). */
    @Test
    void creditFromEvent_aDayOfAnEndedAssignment_isStillCredited() {
        endedBy(AssignmentEndedReason.COMPANY_REMOVAL, ist(oct(12), LocalTime.of(8, 0))).stub();
        when(attendances.findLatestAttendanceDateOnOrBefore(id, oct(12))).thenReturn(Optional.of(oct(10)));
        Attendance friday = worked(oct(9));
        when(attendances.findByIdForUpdate(friday.getId())).thenReturn(Optional.of(friday));

        creditor().creditFromEvent(AttendanceDayFinalizedEvent.of(friday));

        assertThat(ingested(1).get(0).day().date()).isEqualTo(oct(9));
    }

    /**
     * Plan §18 AP-3: the event never pays an unworked week-off row, even a Salary one. A stale event can meet one: a
     * worked week-off entered again and rejected before its event came. The payroll walk pays it, like a week-off with
     * no row, after that walk's waits.
     */
    @Test
    void creditFromEvent_anUnworkedWeekOffRow_isLeftToTheWalk_evenOnASalaryAssignment() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.SALARY;
        fixture.stub();
        Attendance weekOff = unworkedWeekOff(oct(11));
        when(attendances.findByIdForUpdate(weekOff.getId())).thenReturn(Optional.of(weekOff));
        assertThat(fixture.context().employs(oct(11))).as("an employed Salary week-off").isTrue();

        creditor().creditFromEvent(AttendanceDayFinalizedEvent.of(weekOff));

        verify(payroll, never()).ingestDay(any());
        verify(attendances).findByIdForUpdate(weekOff.getId());
        verify(transactionManager).commit(transactionStatus);
    }

    @Test
    void creditFromEvent_anApplicationThatNoLongerExists_isDone_withNothingMade() {
        when(assignmentLookup.get(id)).thenThrow(new ResourceNotFoundException("Vacancy application not found"));

        creditor().creditFromEvent(AttendanceDayFinalizedEvent.of(worked(YESTERDAY)));

        verifyNoInteractions(payroll, transactionManager);
        verify(attendances, never()).findByIdForUpdate(any());
    }

    @Test
    void creditFromEvent_aNeverAcceptedApplication_isDone_withNothingMade() {
        Fixture fixture = new Fixture();
        fixture.accepted = false;
        fixture.stub();

        creditor().creditFromEvent(AttendanceDayFinalizedEvent.of(worked(YESTERDAY)));

        verifyNoInteractions(payroll, transactionManager);
        verify(attendanceService, never()).isTrialPassed(any());
    }

    /** A day payroll refuses fails the event (the listener rethrows it for a retry), and nothing is released. */
    @Test
    void creditFromEvent_aDayPayrollRefuses_propagates_andReleasesNothing() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.HOURLY;
        fixture.trialHours = 16;
        fixture.stub();
        Attendance row = worked(YESTERDAY);
        when(attendances.findByIdForUpdate(row.getId())).thenReturn(Optional.of(row));
        when(attendanceService.isTrialPassed(id)).thenReturn(false, true);
        when(payroll.hasHeldCredits(id)).thenReturn(true);
        when(payroll.ingestDay(any())).thenThrow(new BusinessRuleException("No Payroll Setting is set for 14 Oct 2026."));
        AttendanceDayFinalizedEvent event = AttendanceDayFinalizedEvent.of(row);

        assertThatThrownBy(() -> creditor().creditFromEvent(event)).isInstanceOf(BusinessRuleException.class);
        verify(transactionManager).rollback(transactionStatus);
        verify(payroll, never()).releaseHeldCredits(any());
    }
}
