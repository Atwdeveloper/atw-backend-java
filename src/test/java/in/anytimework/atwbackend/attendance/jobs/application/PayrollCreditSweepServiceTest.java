package in.anytimework.atwbackend.attendance.jobs.application;

import in.anytimework.atwbackend.attendance.application.AttendanceDayCreditor.DayCredit;
import in.anytimework.atwbackend.attendance.jobs.application.PayrollSweepResult.Problem;
import in.anytimework.atwbackend.attendance.jobs.application.PayrollSweepResult.Waiting;
import in.anytimework.atwbackend.attendance.jobs.application.PayrollSweepResult.WaitingReason;
import in.anytimework.atwbackend.attendance.domain.ApprovalSubject;
import in.anytimework.atwbackend.attendance.domain.Attendance;
import in.anytimework.atwbackend.attendance.domain.AttendanceApproval;
import in.anytimework.atwbackend.attendance.domain.AttendanceApprovalRepository;
import in.anytimework.atwbackend.attendance.domain.AttendancePayProgressRepository;
import in.anytimework.atwbackend.attendance.domain.AttendanceRepository;
import in.anytimework.atwbackend.attendance.domain.AttendanceStatus;
import in.anytimework.atwbackend.identity.application.lookup.AdminActorLookupService;
import in.anytimework.atwbackend.payroll.application.lookup.CancellationCompensationService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCreditIngestionService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest.Day;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest.DayKind;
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
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import in.anytimework.atwbackend.attendance.application.AttendanceApprovals;
import in.anytimework.atwbackend.attendance.application.AttendanceDayCreditor;
import in.anytimework.atwbackend.attendance.application.AttendanceService;
import in.anytimework.atwbackend.attendance.application.CreditedDayLock;
import in.anytimework.atwbackend.attendance.application.FestivalCalendarFixtures;
import in.anytimework.atwbackend.attendance.application.SalaryMonthPoster;

/**
 * Pure unit tests (no Spring context, no database) for {@link PayrollCreditSweepService}, the payroll walk that is the
 * "retry now" behind the days credited on events (payroll redesign step 1h-3, plan §18 AP-4, AP-8): which days it hands
 * to the crediting routine, what it reports as waiting while it carries on past it, how it moves the settled mark
 * (AP-5), the check before settling, and when it releases, forfeits and settles (design 1f §20.2).
 *
 * <p>The crediting routine is the real {@link AttendanceDayCreditor}, spied, so a test can see which days reach it or
 * stand in for its answer. What a day's credit holds (the employed window and leaving day, the trial window, overtime,
 * units, week-off work, the decisions about the day) is tested in {@code AttendanceDayCreditorTest}, which took those
 * tests over from this class. Payroll ({@link PayrollCreditIngestionService}) is a mock that makes a day's credits
 * once, like the real one: a day handed over again makes none. The money is tested in payroll's own tests.</p>
 *
 * <p>The repositories are mocks over small tables a test fills: the attendance rows ({@code recorded}), the decisions
 * ({@code saved}, read through the real {@link AttendanceApprovals}) and the settled marks ({@code marks}: as with the
 * real statements, {@code advance} only moves a mark forward and {@code moveBack} only back).
 * {@code markSettledThrough} puts a mark down the way an earlier run left it: every day up to it already has its
 * credits.</p>
 *
 * <p>The clock is fixed in Asia/Kolkata at 09:00 (the tests of the "shift has ended" boundary sweep at other times of
 * day). "Today" is Thursday 15 October 2026, so yesterday is Wednesday the 14th; October 2026's Sundays are the 4th,
 * 11th, 18th and 25th. The default assignment is a Daily vacancy running 5-31 October (09:00-18:00, 60-minute unpaid
 * lunch, Sunday off), the worker assigned on Monday the 5th.</p>
 *
 * <p>The walk reads its days and their decisions a page at a time, each page in a read-only snapshot (plan §18 AO-19),
 * and the creditor credits each day in a new transaction of its own: both are {@code TransactionTemplate}s on one
 * mocked {@link PlatformTransactionManager}.</p>
 */
class PayrollCreditSweepServiceTest {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final LocalDate TODAY = oct(15);
    private static final LocalDate YESTERDAY = oct(14);
    /** When the decisions were asked for and decided: the walk never reads these times. */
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
    /** No vacancy here was cut short by a cancel (Mockito answers false). */
    private final CancellationCompensationService cancellations = mock(CancellationCompensationService.class);
    private final AttendancePayProgressRepository payProgress = mock(AttendancePayProgressRepository.class);
    /** A plain mock behind the page reads and the creditor's days; its getTransaction hands out the one status. */
    private final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
    private final TransactionStatus transactionStatus = mock(TransactionStatus.class);
    /**
     * The real crediting routine over the same mocks (the real day lock included), spied: a test can see which days
     * reach it, or stand in for its answer. Its clock only gives it the zone (IST).
     */
    private final AttendanceDayCreditor creditor = spy(new AttendanceDayCreditor(attendances, approvals,
            attendanceService, assignmentLookup, payroll, new CreditedDayLock(payroll, attendances),
            mock(SalaryMonthPoster.class), FestivalCalendarFixtures.none(Clock.fixed(ist(TODAY, LocalTime.of(9, 0)), IST)),
            Clock.fixed(ist(TODAY, LocalTime.of(9, 0)), IST), transactionManager));

    private final UUID id = UUID.randomUUID();
    private final UUID vacancyId = UUID.randomUUID();
    private final UUID workerId = UUID.randomUUID();
    private final UUID companyId = UUID.randomUUID();
    private final UUID designationId = UUID.randomUUID();
    private final UUID companyAddressId = UUID.randomUUID();
    /** The admin who entered a day or units by hand (the maker), and another admin who decides. */
    private final UUID maker = UUID.randomUUID();
    private final UUID approver = UUID.randomUUID();

    /** The attendance table behind the mocked repository: every row a test recorded. */
    private final List<Attendance> rows = new ArrayList<>();
    /** The decisions table behind the mocked repository: every decision a test saved, superseded ones too. */
    private final List<AttendanceApproval> decisions = new ArrayList<>();
    /** The attendance ids each page's read of the current decisions asked for, in order. */
    private final List<List<UUID>> decisionReads = new ArrayList<>();
    /** The settled marks behind the mocked repository, by assignment. */
    private final Map<UUID, LocalDate> marks = new HashMap<>();
    /** The days payroll has made credits for: it makes a day's credits once. */
    private final Set<CreditedDay> creditedDays = new HashSet<>();
    /** How many credits payroll makes for a day it hasn't credited yet. */
    private int creditsPerDay = 1;

    @BeforeEach
    void eachDayGetsOneCredit() {
        // Payroll makes a day's credits once, like the real one: a day handed over again makes none. (Tests change it
        // with doReturn/doAnswer: a when(...) call would run this answer without a request.)
        when(payroll.ingestDay(any())).thenAnswer(invocation -> {
            PayrollIngestionRequest request = invocation.getArgument(0);
            boolean first = creditedDays.add(new CreditedDay(request.vacancyApplicationId(), request.day().date()));
            return first ? creditsPerDay : 0;
        });
        when(assignmentEnding.markPayrollSettled(any(), any())).thenReturn(true);
        // The check-out rule's overtime threshold: past a 15-minute grace (no "starts after" hours above it).
        when(attendanceService.minimumOvertimeMinutes(any(), any())).thenReturn(OptionalInt.of(16));
        // By default a worked day is a whole 9:00-18:00 shift (its minutes inside the shift, AJ-8).
        when(attendanceService.minutesInShift(any(), any())).thenReturn(540L);
        // By default the worker has come at least once, so a Salary week-off is paid; the FIRST_DAY_PENDING tests stub
        // "no row at all".
        when(attendances.findLatestAttendanceDate(any())).thenReturn(Optional.of(oct(1)));
        // The attendance table: the walk's page reads, and the creditor's locked reads of one row.
        when(attendances.findByVacancyApplicationIdInAndAttendanceDateBetweenOrderByAttendanceDateAsc(any(), any(),
                any())).thenAnswer(invocation -> {
                    Collection<UUID> applicationIds = invocation.getArgument(0);
                    LocalDate from = invocation.getArgument(1);
                    LocalDate to = invocation.getArgument(2);
                    return rows.stream()
                            .filter(r -> applicationIds.contains(r.getVacancyApplicationId())
                                    && !r.getAttendanceDate().isBefore(from) && !r.getAttendanceDate().isAfter(to))
                            .sorted(Comparator.comparing(Attendance::getAttendanceDate))
                            .toList();
                });
        when(attendances.findByIdForUpdate(any())).thenAnswer(invocation -> rows.stream()
                .filter(r -> r.getId().equals(invocation.getArgument(0)))
                .findFirst());
        when(attendances.findByVacancyApplicationIdAndAttendanceDateForUpdate(any(), any())).thenAnswer(invocation ->
                rows.stream()
                        .filter(r -> r.getVacancyApplicationId().equals(invocation.getArgument(0))
                                && r.getAttendanceDate().equals(invocation.getArgument(1)))
                        .findFirst());
        // The decisions table: a page's read asks for its days at once, the creditor for one day under its lock.
        when(approvalRepository.findByAttendanceIdInAndSupersededAtIsNull(any())).thenAnswer(invocation -> {
            Collection<UUID> attendanceIds = invocation.getArgument(0);
            decisionReads.add(List.copyOf(attendanceIds));
            return decisions.stream()
                    .filter(d -> d.isCurrent() && attendanceIds.contains(d.getAttendanceId()))
                    .toList();
        });
        when(approvalRepository.findByAttendanceIdAndSupersededAtIsNull(any())).thenAnswer(invocation ->
                decisions.stream()
                        .filter(d -> d.isCurrent() && d.getAttendanceId().equals(invocation.getArgument(0)))
                        .toList());
        // The settled marks: advance creates a mark or moves it forward, moveBack moves an existing one back.
        when(payProgress.findSettledThrough(any())).thenAnswer(invocation ->
                Optional.ofNullable(marks.get(invocation.getArgument(0))));
        when(payProgress.advance(any(), any())).thenAnswer(invocation -> {
            UUID applicationId = invocation.getArgument(0);
            LocalDate settledThrough = invocation.getArgument(1);
            LocalDate mark = marks.get(applicationId);
            if (mark != null && !mark.isBefore(settledThrough)) {
                return 0;
            }
            marks.put(applicationId, settledThrough);
            return 1;
        });
        when(payProgress.moveBack(any(), any())).thenAnswer(invocation -> {
            UUID applicationId = invocation.getArgument(0);
            LocalDate settledThrough = invocation.getArgument(1);
            LocalDate mark = marks.get(applicationId);
            if (mark == null || !mark.isAfter(settledThrough)) {
                return 0;
            }
            marks.put(applicationId, settledThrough);
            return 1;
        });
        // The page reads and the creditor's days (TransactionTemplates) open this status, then commit or roll it back.
        when(transactionManager.getTransaction(any())).thenReturn(transactionStatus);
    }

    private PayrollCreditSweepService service(LocalDate today) {
        return service(today, LocalTime.of(9, 0));
    }

    /** The service with its clock at {@code timeOfDay} (IST) on {@code today}, for the "shift has ended" tests. */
    private PayrollCreditSweepService service(LocalDate today, LocalTime timeOfDay) {
        Clock clock = Clock.fixed(ist(today, timeOfDay), IST);
        return new PayrollCreditSweepService(attendances, approvals, attendanceService, assignmentLookup,
                assignmentEnding, payroll, creditor, mock(SalaryMonthPoster.class), payProgress,
                FestivalCalendarFixtures.none(clock), cancellations, clock, transactionManager);
    }

    private PayrollCreditSweepService service() {
        return service(TODAY);
    }

    // ---- fixtures ---------------------------------------------------------------------------------

    private static LocalDate oct(int day) {
        return LocalDate.of(2026, 10, day);
    }

    private static LocalDate nov(int day) {
        return LocalDate.of(2026, 11, day);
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
                    60, false, null);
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

    /** Adds rows to the attendance table, where the walk's page reads and the creditor's locked reads find them. */
    private void recorded(Attendance... recordedRows) {
        rows.addAll(List.of(recordedRows));
    }

    /** Records a whole worked day (09:00-18:00) on every working day from {@code from} to {@code to}: Sunday is off. */
    private void recordedEveryWorkingDay(LocalDate from, LocalDate to) {
        for (LocalDate date = from; !date.isAfter(to); date = date.plusDays(1)) {
            if (date.getDayOfWeek() != DayOfWeek.SUNDAY) {
                recorded(worked(date));
            }
        }
    }

    /** {@link #markSettledThrough(UUID, LocalDate)} for the default assignment. */
    private void markSettledThrough(LocalDate date) {
        markSettledThrough(id, date);
    }

    /**
     * Puts the assignment's settled mark on {@code date} as an earlier run left it: every day up to it is settled, so
     * payroll already has the credits of every day up to it.
     */
    private void markSettledThrough(UUID applicationId, LocalDate date) {
        marks.put(applicationId, date);
        for (LocalDate day = date.minusDays(60); !day.isAfter(date); day = day.plusDays(1)) {
            creditedDays.add(new CreditedDay(applicationId, day));
        }
    }

    private static Attendance withId(Attendance row) {
        ReflectionTestUtils.setField(row, "id", UUID.randomUUID());
        return row;
    }

    /** A worked day punched online 09:00-18:00 IST without overtime: final once checked out. */
    private Attendance worked(LocalDate date) {
        return worked(id, date);
    }

    private Attendance worked(UUID applicationId, LocalDate date) {
        return workedBetween(applicationId, date, ist(date, LocalTime.of(9, 0)), ist(date, LocalTime.of(18, 0)), null);
    }

    /** A worked day punched online between these IST times, with the overtime minutes recorded at check-out. */
    private Attendance worked(LocalDate date, LocalTime in, LocalTime out, Integer overtimeMinutes) {
        return workedBetween(id, date, ist(date, in), ist(date, out), overtimeMinutes);
    }

    private Attendance workedBetween(UUID applicationId, LocalDate date, Instant in, Instant out,
                                     Integer overtimeMinutes) {
        Attendance row = new Attendance(applicationId, date, in, null, null, false, null, true, 0.97);
        row.recordCheckOut(out, null, null, false, null, true, 0.97, overtimeMinutes);
        return withId(row);
    }

    /** A night shift worked from 22:00 on {@code date} to 06:00 the next morning (IST), without overtime. */
    private Attendance workedNight(LocalDate date) {
        return workedBetween(id, date, ist(date, LocalTime.of(22, 0)), ist(date.plusDays(1), LocalTime.of(6, 0)),
                null);
    }

    private Attendance checkedInOnly(LocalDate date) {
        return withId(new Attendance(id, date, ist(date, LocalTime.of(9, 0)), null, null, false, null, true, 0.97));
    }

    /** A day the maker entered by hand, 09:00-18:00 IST without overtime, with no decision saved yet. */
    private Attendance manual(UUID applicationId, LocalDate date) {
        return withId(new Attendance(applicationId, date, ist(date, LocalTime.of(9, 0)),
                ist(date, LocalTime.of(18, 0)), null, maker, false));
    }

    /** A manual entry still waiting for another admin's approval (a pending MANUAL_ENTRY decision). */
    private Attendance awaitingApproval(LocalDate date) {
        return awaitingApproval(id, date);
    }

    private Attendance awaitingApproval(UUID applicationId, LocalDate date) {
        Attendance row = manual(applicationId, date);
        pending(row, ApprovalSubject.MANUAL_ENTRY);
        return row;
    }

    private Attendance absent(LocalDate date) {
        return withId(new Attendance(id, date, AttendanceStatus.ABSENT_UNEXCUSED));
    }

    /** A manual entry rejected on {@code date}, a week-off (plan §18 AP-3): an unworked {@code WEEK_OFF} row. */
    private Attendance unworkedWeekOff(LocalDate date) {
        Attendance row = manual(id, date);
        pending(row, ApprovalSubject.MANUAL_ENTRY).reject(approver, DECIDED_AT, "Not agreed with the company");
        row.rejectManualEntry(AttendanceStatus.WEEK_OFF);
        return row;
    }

    /** Saves a decision in the decisions table, where the reads find it, with the id JPA would give it. */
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

    /** The requests handed to payroll, in order: exactly {@code calls}. */
    private List<PayrollIngestionRequest> ingested(int calls) {
        ArgumentCaptor<PayrollIngestionRequest> captor = ArgumentCaptor.forClass(PayrollIngestionRequest.class);
        verify(payroll, times(calls)).ingestDay(captor.capture());
        return captor.getAllValues();
    }

    private List<LocalDate> ingestedDates(int calls) {
        return ingested(calls).stream().map(r -> r.day().date()).toList();
    }

    /** A page read: one read-only REPEATABLE READ snapshot that joins a caller's transaction (default propagation). */
    private static boolean aSnapshot(TransactionDefinition definition) {
        return definition != null && definition.isReadOnly()
                && definition.getIsolationLevel() == TransactionDefinition.ISOLATION_REPEATABLE_READ
                && definition.getPropagationBehavior() == TransactionDefinition.PROPAGATION_REQUIRED;
    }

    /** A credited day: a new transaction of its own (REQUIRES_NEW) that writes. */
    private static boolean aDayTransaction(TransactionDefinition definition) {
        return definition != null && !definition.isReadOnly()
                && definition.getPropagationBehavior() == TransactionDefinition.PROPAGATION_REQUIRES_NEW;
    }

    // =================================================================================================
    // Employed window: start, end by ending reason, up to yesterday, then settle
    // =================================================================================================

    @Test
    void workerRemovedAfterTodaysShift_isNotSettledToday_andIsSettledTomorrow() {
        endedBy(AssignmentEndedReason.COMPANY_REMOVAL, ist(TODAY, LocalTime.of(18, 30))).stub();
        when(attendances.findLatestAttendanceDateOnOrBefore(id, TODAY)).thenReturn(Optional.of(TODAY));
        markSettledThrough(YESTERDAY);

        SweepOutcome today = service(TODAY).sweepOne(id);

        // Today's shift is the last employed day, but the walk stops at yesterday: nothing to do yet.
        assertThat(today.settled()).isFalse();
        assertThat(today.waiting()).isNull();
        verify(payroll, never()).ingestDay(any());
        verify(assignmentEnding, never()).markPayrollSettled(any(), any());

        recorded(worked(TODAY));

        SweepOutcome tomorrow = service(TODAY.plusDays(1)).sweepOne(id);

        // The 15th is credited; the check before settling walks again from day 1 and hands the 15th over once more,
        // for which payroll makes nothing.
        assertThat(ingestedDates(2)).containsExactly(TODAY, TODAY);
        assertThat(tomorrow.daysProcessed()).isEqualTo(1);
        assertThat(tomorrow.creditsCreated()).isEqualTo(1);
        assertThat(tomorrow.settled()).isTrue();
        verify(assignmentEnding).markPayrollSettled(eq(id), any());
    }

    @Test
    void workerRemovedBeforeTheShift_endsTheDayBefore_andIsSettledAtOnce() {
        endedBy(AssignmentEndedReason.COMPANY_REMOVAL, ist(TODAY, LocalTime.of(8, 0))).stub();
        when(attendances.findLatestAttendanceDateOnOrBefore(id, TODAY)).thenReturn(Optional.of(YESTERDAY));
        markSettledThrough(YESTERDAY);

        SweepOutcome outcome = service().sweepOne(id);

        // The check before settling walks the 5th to the 14th again: no row, all unpaid days of an ended assignment.
        assertThat(outcome.settled()).isTrue();
        verify(payroll, never()).ingestDay(any());
        verify(payProgress, never()).moveBack(any(), any());
        verify(assignmentEnding).markPayrollSettled(eq(id), any());
    }

    @Test
    void vacancyEndDatePassed_walksToTheEndDate_thenSettles() {
        Fixture fixture = new Fixture();
        fixture.vacancyEnd = oct(10); // a Saturday, before yesterday
        fixture.stub();
        recordedEveryWorkingDay(oct(5), oct(10));

        SweepOutcome outcome = service().sweepOne(id);

        assertThat(ingestedDates(6)).containsExactly(oct(5), oct(6), oct(7), oct(8), oct(9), oct(10));
        assertThat(outcome.settled()).isTrue();
        // One page, from day 1 to the end date: a walk that began on day 1 needs no check before settling.
        verify(attendances, times(1)).findByVacancyApplicationIdInAndAttendanceDateBetweenOrderByAttendanceDateAsc(
                any(), any(), any());
        verify(attendances).findByVacancyApplicationIdInAndAttendanceDateBetweenOrderByAttendanceDateAsc(
                List.of(id), oct(5), oct(10));
        verify(assignmentEnding).markPayrollSettled(id, oct(10));
    }

    @Test
    void activeAssignment_settledThroughYesterday_isNotSettled() {
        new Fixture().stub(); // vacancy runs to the 31st
        markSettledThrough(YESTERDAY);

        SweepOutcome outcome = service().sweepOne(id);

        assertThat(outcome.settled()).isFalse();
        assertThat(outcome.waiting()).isNull();
        verify(payroll, never()).ingestDay(any());
        verify(assignmentEnding, never()).markPayrollSettled(any(), any());
        verify(payroll, never()).hasHeldCredits(any());
        verify(attendances, never()).findByVacancyApplicationIdInAndAttendanceDateBetweenOrderByAttendanceDateAsc(
                any(), any(), any());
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
        markSettledThrough(oct(7));
        recorded(absent(oct(8)), absent(oct(9)), absent(oct(10)));

        SweepOutcome outcome = service().sweepOne(id);

        verify(payroll, never()).ingestDay(any()); // Sunday the 11th is after the leaving day
        verify(creditor, never()).creditPaidDayOff(any(), any());
        assertThat(outcome.waiting()).isNull();
        assertThat(outcome.settled()).isTrue();
        verify(assignmentEnding).markPayrollSettled(eq(id), any());
    }

    @Test
    void endedAssignment_missingWorkingDay_isAnUnpaidAbsence_andTheWalkGoesOn() {
        endedBy(AssignmentEndedReason.COMPANY_REMOVAL, ist(oct(12), LocalTime.of(8, 0))).stub();
        when(attendances.findLatestAttendanceDateOnOrBefore(id, oct(12))).thenReturn(Optional.of(oct(10)));
        // Fri 9th has no row (the close-out never visits ended assignments); Sun 11th is a week-off.
        recorded(worked(oct(5)), worked(oct(6)), worked(oct(7)), worked(oct(8)), worked(oct(10)));

        SweepOutcome outcome = service().sweepOne(id);

        assertThat(ingestedDates(5)).containsExactly(oct(5), oct(6), oct(7), oct(8), oct(10));
        assertThat(outcome.waiting()).isNull();
        assertThat(outcome.settled()).isTrue();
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
        recorded(awaitingApproval(oct(6)));

        SweepOutcome outcome = service().sweepOne(id);

        verify(attendances).findByVacancyApplicationIdInAndAttendanceDateBetweenOrderByAttendanceDateAsc(
                List.of(id), oct(6), YESTERDAY);
        assertThat(outcome.waiting()).isEqualTo(new Waiting(id, oct(6), WaitingReason.APPROVAL_PENDING));
    }

    /**
     * ... so on a Salary vacancy, a worker accepted at 19:00 on Sat 10 Oct has day 1 on Sun 11 Oct, a week-off: a paid
     * day off once they have come, while Saturday is no day of theirs at all.
     */
    @Test
    void salaryWorkerAcceptedOnASaturdayEvening_dayOneIsTheSundayOff_andTheSaturdayIsNotTheirs() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.SALARY;
        fixture.assignedAt = ist(oct(10), LocalTime.of(19, 0));
        fixture.stub();
        when(attendances.findLatestAttendanceDate(id)).thenReturn(Optional.of(oct(12)));
        recorded(worked(oct(12)));

        SweepOutcome outcome = service(oct(13)).sweepOne(id);

        List<PayrollIngestionRequest> requests = ingested(2);
        assertThat(requests.get(0).day()).isEqualTo(Day.paidDayOff(oct(11)));
        assertThat(requests.get(1).day().date()).isEqualTo(oct(12));
        assertThat(requests.get(1).day().kind()).isEqualTo(DayKind.WORKED);
        assertThat(outcome.waiting()).isNull();
        verify(creditor).creditPaidDayOff(eq(oct(11)), any());
    }

    /**
     * Accepted at 19:00 on Mon 5 Oct, the vacancy's last day, after its last shift ended (plan §18 AO-Q4): day 1 is
     * after the end date, so the employed window is empty - nothing is credited, nothing waits, and the assignment
     * settles.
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
        verify(creditor, never()).contextFor(any());
        verify(payProgress, never()).advance(any(), any());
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
        markSettledThrough(oct(9));
        recorded(workedNight(oct(10))); // Saturday's shift ended at 06:00 on Sunday; Sunday has no row

        SweepOutcome justAfterMidnight = service(oct(12), LocalTime.of(0, 15)).sweepOne(id);

        verify(attendances).findByVacancyApplicationIdInAndAttendanceDateBetweenOrderByAttendanceDateAsc(
                List.of(id), oct(10), oct(10));
        assertThat(ingestedDates(1)).containsExactly(oct(10));
        assertThat(justAfterMidnight.waiting()).isNull();
        assertThat(justAfterMidnight.settled()).isFalse();
        assertThat(marks.get(id)).isEqualTo(oct(10));

        SweepOutcome atTheShiftEnd = service(oct(12), LocalTime.of(6, 0)).sweepOne(id);

        List<PayrollIngestionRequest> requests = ingested(2);
        assertThat(requests.get(1).day()).isEqualTo(Day.paidDayOff(oct(11)));
        assertThat(atTheShiftEnd.daysProcessed()).isEqualTo(1);
        assertThat(atTheShiftEnd.waiting()).isNull();
        assertThat(marks.get(id)).isEqualTo(oct(11));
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
        markSettledThrough(oct(10)); // no row for Sunday the 11th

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

        // Yesterday is credited; the check before settling hands it over once more, for which payroll makes nothing.
        assertThat(ingestedDates(2)).containsExactly(YESTERDAY, YESTERDAY);
        assertThat(outcome.creditsCreated()).isEqualTo(1);
        assertThat(outcome.waiting()).isNull();
        assertThat(outcome.settled()).isTrue();
        verify(assignmentEnding).markPayrollSettled(id, oct(31));
    }

    /**
     * A night-shift assignment settled through the 13th, whose worker left Wednesday the 14th's shift at 23:30 and was
     * removed by the company at 23:45: the 14th has a row, so it is the last employed day.
     */
    private void endedYesterdayOnANightShift() {
        endedBy(AssignmentEndedReason.COMPANY_REMOVAL, ist(YESTERDAY, LocalTime.of(23, 45))).nightShift().stub();
        when(attendances.findLatestAttendanceDateOnOrBefore(id, YESTERDAY)).thenReturn(Optional.of(YESTERDAY));
        markSettledThrough(oct(13));
        recorded(workedBetween(id, YESTERDAY, ist(YESTERDAY, LocalTime.of(22, 0)), ist(YESTERDAY, LocalTime.of(23, 30)),
                null));
    }

    // =================================================================================================
    // The walk: which days reach the creditor, what waits, and the walk carries on past it (AP-8)
    // =================================================================================================

    @Test
    void activeAssignment_aMissingRow_isReported_andTheWalkCarriesOnPastIt() {
        new Fixture().stub();
        markSettledThrough(oct(11));
        recorded(worked(oct(12)), worked(YESTERDAY)); // Tue 13th has no row

        SweepOutcome outcome = service().sweepOne(id);

        assertThat(ingestedDates(2)).containsExactly(oct(12), YESTERDAY);
        assertThat(outcome.waiting()).isEqualTo(new Waiting(id, oct(13), WaitingReason.ATTENDANCE_MISSING));
        assertThat(outcome.daysProcessed()).isEqualTo(2);
        assertThat(outcome.creditsCreated()).isEqualTo(2);
        assertThat(outcome.settled()).isFalse();
        verify(assignmentEnding, never()).markPayrollSettled(any(), any());
        // The mark covers the 12th and stops before the 13th, so the next walk starts there.
        verify(payProgress).advance(id, oct(12));
        assertThat(marks.get(id)).isEqualTo(oct(12));
    }

    @Test
    void dayAwaitingApproval_waitsApprovalPending() {
        new Fixture().stub();
        markSettledThrough(oct(13));
        recorded(awaitingApproval(YESTERDAY));

        SweepOutcome outcome = service().sweepOne(id);

        assertThat(outcome.waiting()).isEqualTo(new Waiting(id, YESTERDAY, WaitingReason.APPROVAL_PENDING));
        verify(payroll, never()).ingestDay(any());
        verify(creditor, never()).creditDay(any(), any());
        verify(payProgress, never()).advance(any(), any()); // the walk's first day isn't settled
    }

    @Test
    void dayWithoutCheckOut_waitsCheckoutMissing() {
        new Fixture().stub();
        markSettledThrough(oct(13));
        recorded(checkedInOnly(YESTERDAY));

        SweepOutcome outcome = service().sweepOne(id);

        assertThat(outcome.waiting()).isEqualTo(new Waiting(id, YESTERDAY, WaitingReason.CHECKOUT_MISSING));
        verify(payroll, never()).ingestDay(any());
        verify(creditor, never()).creditDay(any(), any());
    }

    @Test
    void pieceRateDay_unitsNotApproved_waitsUnitsPending() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.PIECE_RATE;
        fixture.stub();
        markSettledThrough(oct(12));
        Attendance unitsAwaitingApproval = worked(oct(13));
        unitsAwaitingApproval.recordUnitsCompleted(new BigDecimal("40"), maker);
        // Pending units wait in their own lane: UNITS_PENDING, not APPROVAL_PENDING.
        pending(unitsAwaitingApproval, ApprovalSubject.UNITS);
        recorded(unitsAwaitingApproval, worked(YESTERDAY)); // the 14th has no units at all: it waits too

        SweepOutcome outcome = service().sweepOne(id);

        assertThat(outcome.waiting()).isEqualTo(new Waiting(id, oct(13), WaitingReason.UNITS_PENDING));
        verify(payroll, never()).ingestDay(any());
    }

    @Test
    void pieceRateDay_noUnitsRecorded_waitsUnitsPending() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.PIECE_RATE;
        fixture.stub();
        markSettledThrough(oct(13));
        recorded(worked(YESTERDAY)); // no UNITS decision at all

        SweepOutcome outcome = service().sweepOne(id);

        assertThat(outcome.waiting()).isEqualTo(new Waiting(id, YESTERDAY, WaitingReason.UNITS_PENDING));
        verify(payroll, never()).ingestDay(any());
    }

    @Test
    void absencesEarnNothing_andTheWalkGoesOnPastThem() {
        new Fixture().stub();
        markSettledThrough(oct(11));
        Attendance excused = withId(new Attendance(id, oct(13), AttendanceStatus.ABSENT_EXCUSED));
        recorded(absent(oct(12)), excused, worked(YESTERDAY));

        SweepOutcome outcome = service().sweepOne(id);

        assertThat(ingestedDates(1)).containsExactly(YESTERDAY);
        assertThat(outcome.waiting()).isNull();
        verify(creditor, times(1)).creditDay(any(), any()); // the absences never reach the creditor
        assertThat(marks.get(id)).isEqualTo(YESTERDAY);
    }

    /**
     * The creditor reads a day again under its lock, so its answer counts, not the walk's snapshot: here it finds the
     * 13th still waiting (say, a decision opened after the page was read), so the 13th is reported and the mark stops
     * before it, while the 14th is still credited.
     */
    @Test
    void theCreditorsAnswer_decidesWhatADayWaitsFor_notTheWalksSnapshot() {
        new Fixture().stub();
        markSettledThrough(oct(12));
        Attendance tuesday = worked(oct(13));
        recorded(tuesday, worked(YESTERDAY));
        doReturn(new DayCredit(0, WaitingReason.APPROVAL_PENDING)).when(creditor).creditDay(eq(tuesday.getId()), any());

        SweepOutcome outcome = service().sweepOne(id);

        assertThat(outcome.waiting()).isEqualTo(new Waiting(id, oct(13), WaitingReason.APPROVAL_PENDING));
        assertThat(outcome.daysProcessed()).as("both days were handed to the creditor").isEqualTo(2);
        assertThat(outcome.creditsCreated()).isEqualTo(1);
        assertThat(ingestedDates(1)).containsExactly(YESTERDAY);
        verify(payProgress, never()).advance(any(), any());
        assertThat(marks.get(id)).isEqualTo(oct(12));
    }

    /** A day its event credited already is handed over again: counted as processed, but payroll makes nothing. */
    @Test
    void aDayCreditedAlreadyByItsEvent_isCountedAsProcessed_butMakesNoCredit() {
        new Fixture().stub();
        markSettledThrough(oct(13));
        recorded(worked(YESTERDAY));
        creditedDays.add(new CreditedDay(id, YESTERDAY)); // its day-final event credited it

        SweepOutcome outcome = service().sweepOne(id);

        assertThat(ingestedDates(1)).containsExactly(YESTERDAY);
        assertThat(outcome.daysProcessed()).isEqualTo(1);
        assertThat(outcome.creditsCreated()).isZero();
        assertThat(outcome.waiting()).isNull();
        assertThat(marks.get(id)).isEqualTo(YESTERDAY);
    }

    // =================================================================================================
    // Week-offs with no row: Salary paid days off through the creditor's day lock, and day 1
    // =================================================================================================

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

        SweepOutcome outcome = service(oct(12)).sweepOne(id);

        assertThat(outcome.waiting()).isEqualTo(new Waiting(id, oct(11), WaitingReason.FIRST_DAY_PENDING));
        assertThat(outcome.daysProcessed()).isZero();
        verify(payroll, never()).ingestDay(any());
        verify(creditor, never()).creditPaidDayOff(any(), any());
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
        recorded(worked(oct(12)));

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
        markSettledThrough(oct(9));
        recorded(worked(oct(10)), worked(oct(12)), worked(oct(13)), worked(YESTERDAY));

        SweepOutcome outcome = service().sweepOne(id);

        List<PayrollIngestionRequest> requests = ingested(5);
        assertThat(requests.stream().map(r -> r.day().date()).toList())
                .containsExactly(oct(10), oct(11), oct(12), oct(13), YESTERDAY);
        assertThat(requests.get(1).day()).isEqualTo(Day.paidDayOff(oct(11)));
        assertThat(requests.get(1).vacancyType()).isEqualTo(PayStructureType.SALARY);
        assertThat(requests.get(0).day().kind()).isEqualTo(DayKind.WORKED);
        assertThat(outcome.daysProcessed()).isEqualTo(5);
        assertThat(outcome.creditsCreated()).isEqualTo(5);
        // The paid day off goes through the creditor, which takes the assignment's day lock first (plan §18 AP-6).
        verify(creditor).creditPaidDayOff(eq(oct(11)), any());
    }

    /**
     * The walk read Sunday the 11th with no row, but a manual entry created one before the creditor took the day lock:
     * the creditor reads the date again under that lock and credits the row for what it says (a worked week-off), never
     * a row-less paid day off next to it (plan §18 AP-6).
     */
    @Test
    void salaryWeekOffWithNoRowWhenRead_butWithOneUnderTheDayLock_isCreditedForWhatTheRowSays() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.SALARY;
        fixture.stub();
        markSettledThrough(oct(10));
        recorded(worked(oct(12)));
        Attendance enteredMeanwhile = worked(oct(11));
        doAnswer(invocation -> {
            recorded(enteredMeanwhile); // after the walk's read, before the creditor's lock
            return invocation.callRealMethod();
        }).when(creditor).creditPaidDayOff(eq(oct(11)), any());

        SweepOutcome outcome = service(oct(13)).sweepOne(id);

        Day sunday = ingested(2).get(0).day();
        assertThat(sunday.date()).isEqualTo(oct(11));
        assertThat(sunday.kind()).isEqualTo(DayKind.WORKED);
        assertThat(sunday.attendanceId()).isEqualTo(enteredMeanwhile.getId());
        assertThat(outcome.waiting()).isNull();
    }

    /**
     * A Salary week-off with no row, after a working day of the walk that has no row yet, isn't paid yet: it waits like
     * that day ({@code ATTENDANCE_MISSING}, reported from the first missing day), because the absences recorded there
     * later may end the assignment before the week-off (auto-exit, plan §18 AI-4), and a paid day off is never taken
     * back. The worked days after it are still credited, and once the missing days have their rows the week-off is
     * paid.
     */
    @Test
    void salaryWeekOffAfterAWorkingDayWithNoRowYet_waitsForIt_andIsPaidOnceThatDayIsRecorded() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.SALARY;
        fixture.stub();
        markSettledThrough(oct(8));
        // Fri 9th and Sat 10th have no row yet (the close-out failed for this assignment); Sun 11th is the week-off.
        recorded(worked(oct(12)), worked(oct(13)), worked(YESTERDAY));

        SweepOutcome first = service().sweepOne(id);

        assertThat(ingestedDates(3)).containsExactly(oct(12), oct(13), YESTERDAY);
        assertThat(first.waiting()).isEqualTo(new Waiting(id, oct(9), WaitingReason.ATTENDANCE_MISSING));
        verify(creditor, never()).creditPaidDayOff(any(), any());
        assertThat(marks.get(id)).isEqualTo(oct(8));

        recorded(absent(oct(9)), absent(oct(10)));

        SweepOutcome second = service().sweepOne(id);

        List<PayrollIngestionRequest> requests = ingested(7);
        assertThat(requests.get(3).day()).isEqualTo(Day.paidDayOff(oct(11)));
        assertThat(second.creditsCreated()).as("the 11th; the 12th to the 14th had theirs").isEqualTo(1);
        assertThat(second.waiting()).isNull();
        assertThat(marks.get(id)).isEqualTo(YESTERDAY);
    }

    /**
     * Plan §18 AP-3: a manual entry rejected on a Salary week-off leaves an unworked {@code WEEK_OFF} row, which the
     * walk pays as a paid day off with the row's id (the day-final event never does).
     */
    @Test
    void salaryWeekOffRow_isAPaidDayOffWithItsRow() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.SALARY;
        fixture.stub();
        markSettledThrough(oct(9));
        Attendance sunday = unworkedWeekOff(oct(11));
        recorded(worked(oct(10)), sunday, worked(oct(12)), worked(oct(13)), worked(YESTERDAY));

        SweepOutcome outcome = service().sweepOne(id);

        List<PayrollIngestionRequest> requests = ingested(5);
        assertThat(requests.get(1).day()).isEqualTo(Day.paidDayOff(oct(11), sunday.getId()));
        assertThat(outcome.waiting()).isNull();
        assertThat(outcome.daysProcessed()).isEqualTo(5);
        verify(creditor).creditDay(eq(sunday.getId()), any());
        verify(creditor, never()).creditPaidDayOff(any(), any());
    }

    /**
     * Plan §18 AP-3: an unworked {@code WEEK_OFF} row isn't attendance (the "has the worker come" query leaves it out),
     * so on a Salary vacancy starting on a week-off it waits for day 1 exactly like a week-off with no row.
     */
    @Test
    void salaryWeekOffRowBeforeTheWorkersFirstAttendance_waitsForDayOne_likeAWeekOffWithNoRow() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.SALARY;
        fixture.vacancyStart = oct(11); // a Sunday, the week-off
        fixture.stub();
        Attendance sunday = unworkedWeekOff(oct(11));
        recorded(sunday);
        when(attendances.findLatestAttendanceDate(id)).thenReturn(Optional.empty()); // the WEEK_OFF row is left out

        SweepOutcome outcome = service(oct(12)).sweepOne(id);

        assertThat(outcome.waiting()).isEqualTo(new Waiting(id, oct(11), WaitingReason.FIRST_DAY_PENDING));
        assertThat(outcome.daysProcessed()).isZero();
        verify(payroll, never()).ingestDay(any());
        verify(creditor, never()).creditDay(eq(sunday.getId()), any());
        assertThat(marks).doesNotContainKey(id);
    }

    /**
     * Plan §18 AP-3: after a working day of the walk with no row yet, an unworked {@code WEEK_OFF} row waits like a
     * week-off with no row (the absences recorded there later may end the assignment before it), and is paid once that
     * day is recorded.
     */
    @Test
    void salaryWeekOffRowAfterAWorkingDayWithNoRowYet_waitsForIt_likeAWeekOffWithNoRow() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.SALARY;
        fixture.stub();
        markSettledThrough(oct(8));
        // Fri 9th and Sat 10th have no row yet; Sun 11th has the rejected entry's WEEK_OFF row.
        Attendance sunday = unworkedWeekOff(oct(11));
        recorded(sunday, worked(oct(12)), worked(oct(13)), worked(YESTERDAY));

        SweepOutcome first = service().sweepOne(id);

        assertThat(ingestedDates(3)).containsExactly(oct(12), oct(13), YESTERDAY);
        assertThat(first.waiting()).isEqualTo(new Waiting(id, oct(9), WaitingReason.ATTENDANCE_MISSING));
        verify(creditor, never()).creditDay(eq(sunday.getId()), any());

        recorded(absent(oct(9)), absent(oct(10)));

        SweepOutcome second = service().sweepOne(id);

        List<PayrollIngestionRequest> requests = ingested(7);
        assertThat(requests.get(3).day()).isEqualTo(Day.paidDayOff(oct(11), sunday.getId()));
        assertThat(second.creditsCreated()).as("the 11th; the 12th to the 14th had theirs").isEqualTo(1);
        assertThat(second.waiting()).isNull();
    }

    /**
     * Review MONEY-1: a working day whose manual entry still waits for approval may yet turn into an absence (a rejected
     * entry, plan §18 AN-2) that ends the assignment before the week-off (auto-exit, AI-4), so a Salary week-off after it
     * waits like one after a day with no row: a paid day off is never taken back. The worked days after it are still
     * credited, and once the entry is approved the week-off is paid.
     */
    @Test
    void salaryWeekOffAfterAWorkingDayWhoseManualEntryWaits_waitsForIt_andIsPaidOnceTheEntryIsDecided() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.SALARY;
        fixture.stub();
        markSettledThrough(oct(8));
        // Sat 10th entered by hand and waiting for another admin; Sun 11th, the week-off, has no row.
        Attendance saturday = manual(id, oct(10));
        AttendanceApproval entry = pending(saturday, ApprovalSubject.MANUAL_ENTRY);
        recorded(worked(oct(9)), saturday, worked(oct(12)), worked(oct(13)), worked(YESTERDAY));

        SweepOutcome first = service().sweepOne(id);

        assertThat(ingestedDates(4)).containsExactly(oct(9), oct(12), oct(13), YESTERDAY);
        assertThat(first.waiting()).isEqualTo(new Waiting(id, oct(10), WaitingReason.APPROVAL_PENDING));
        verify(creditor, never()).creditPaidDayOff(any(), any());
        assertThat(marks.get(id)).isEqualTo(oct(9));

        entry.approve(approver, DECIDED_AT, null, null);

        SweepOutcome second = service().sweepOne(id);

        List<PayrollIngestionRequest> requests = ingested(9);
        assertThat(requests.get(4).day().date()).isEqualTo(oct(10));
        assertThat(requests.get(5).day()).isEqualTo(Day.paidDayOff(oct(11)));
        assertThat(second.creditsCreated()).as("the 10th and the 11th; the 12th to the 14th had theirs").isEqualTo(2);
        assertThat(second.waiting()).isNull();
        assertThat(marks.get(id)).isEqualTo(YESTERDAY);
    }

    /** Review MONEY-1, for a Salary {@code WEEK_OFF} row: it pays like a week-off with no row, so it waits alike. */
    @Test
    void salaryWeekOffRowAfterAWorkingDayWhoseManualEntryWaits_waitsForIt_likeAWeekOffWithNoRow() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.SALARY;
        fixture.stub();
        markSettledThrough(oct(8));
        Attendance sunday = unworkedWeekOff(oct(11));
        recorded(worked(oct(9)), awaitingApproval(oct(10)), sunday, worked(oct(12)), worked(oct(13)),
                worked(YESTERDAY));

        SweepOutcome outcome = service().sweepOne(id);

        assertThat(ingestedDates(4)).containsExactly(oct(9), oct(12), oct(13), YESTERDAY);
        assertThat(outcome.waiting()).isEqualTo(new Waiting(id, oct(10), WaitingReason.APPROVAL_PENDING));
        verify(creditor, never()).creditDay(eq(sunday.getId()), any());
    }

    /** Review MONEY-1: a working day still waiting for its check-out holds the Salary week-off after it too. */
    @Test
    void salaryWeekOffAfterAWorkingDayWithNoCheckOutYet_waitsForIt() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.SALARY;
        fixture.stub();
        markSettledThrough(oct(8));
        recorded(worked(oct(9)), checkedInOnly(oct(10)), worked(oct(12)), worked(oct(13)), worked(YESTERDAY));

        SweepOutcome outcome = service().sweepOne(id);

        assertThat(ingestedDates(4)).containsExactly(oct(9), oct(12), oct(13), YESTERDAY);
        assertThat(outcome.waiting()).isEqualTo(new Waiting(id, oct(10), WaitingReason.CHECKOUT_MISSING));
        verify(creditor, never()).creditPaidDayOff(any(), any());
    }

    /**
     * Review MONEY-1: a working day credited while only its overtime still waits for a decision is locked (plan §18
     * AP-6) and can't turn into an absence any more, so the Salary week-off after it is paid in the same walk.
     */
    @Test
    void salaryWeekOffAfterADayCreditedWhileOnlyItsOvertimeWaits_isPaid() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.SALARY;
        fixture.overtimeAllowed = true;
        fixture.stub();
        markSettledThrough(oct(8));
        Attendance saturday = worked(oct(10), LocalTime.of(9, 0), LocalTime.of(19, 0), 60);
        pending(saturday, ApprovalSubject.OVERTIME);
        recorded(worked(oct(9)), saturday, worked(oct(12)), worked(oct(13)), worked(YESTERDAY));

        SweepOutcome outcome = service().sweepOne(id);

        assertThat(ingestedDates(6)).containsExactly(oct(9), oct(10), oct(11), oct(12), oct(13), YESTERDAY);
        assertThat(ingested(6).get(2).day()).isEqualTo(Day.paidDayOff(oct(11)));
        assertThat(outcome.waiting()).isEqualTo(new Waiting(id, oct(10), WaitingReason.APPROVAL_PENDING));
    }

    /**
     * Review MONEY-1: the creditor's answer counts, not the snapshot's. A day the snapshot saw final but the creditor
     * finds held as a whole under its lock (a manual entry saved meanwhile) holds the Salary week-off after it.
     */
    @Test
    void salaryWeekOffAfterADayTheCreditorFindsHeldUnderItsLock_waitsForIt() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.SALARY;
        fixture.stub();
        markSettledThrough(oct(8));
        Attendance saturday = worked(oct(10));
        recorded(worked(oct(9)), saturday, worked(oct(12)), worked(oct(13)), worked(YESTERDAY));
        doReturn(new DayCredit(0, WaitingReason.APPROVAL_PENDING)).when(creditor).creditDay(eq(saturday.getId()), any());

        SweepOutcome outcome = service().sweepOne(id);

        assertThat(ingestedDates(4)).containsExactly(oct(9), oct(12), oct(13), YESTERDAY);
        assertThat(outcome.waiting()).isEqualTo(new Waiting(id, oct(10), WaitingReason.APPROVAL_PENDING));
        verify(creditor, never()).creditPaidDayOff(any(), any());
    }

    /**
     * A pending entry on a week-off date holds no later week-off: rejected, it makes an unworked week-off, never an
     * absence (plan §18 AP-3), so it can't end the assignment.
     */
    @Test
    void aPendingEntryOnAWeekOffDate_holdsOnlyItsOwnDay_notTheNextWeekOff() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.SALARY;
        fixture.weekOffDays = Set.of(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY);
        fixture.stub();
        markSettledThrough(oct(8));
        recorded(worked(oct(9)), awaitingApproval(oct(10)), worked(oct(12)), worked(oct(13)), worked(YESTERDAY));

        SweepOutcome outcome = service().sweepOne(id);

        assertThat(ingestedDates(5)).containsExactly(oct(9), oct(11), oct(12), oct(13), YESTERDAY);
        assertThat(ingested(5).get(1).day()).isEqualTo(Day.paidDayOff(oct(11)));
        assertThat(outcome.waiting()).isEqualTo(new Waiting(id, oct(10), WaitingReason.APPROVAL_PENDING));
    }

    @Test
    void dailyWeekOffWithoutARow_earnsNothing_andTheWalkGoesOn() {
        new Fixture().stub();
        markSettledThrough(oct(9));
        recorded(worked(oct(10)), worked(oct(12)), worked(oct(13)), worked(YESTERDAY));

        SweepOutcome outcome = service().sweepOne(id);

        assertThat(ingestedDates(4)).containsExactly(oct(10), oct(12), oct(13), YESTERDAY);
        assertThat(outcome.waiting()).isNull();
        verify(creditor, never()).creditPaidDayOff(any(), any());
    }

    // =================================================================================================
    // Decisions: what holds a day, and what holds only its extra pay (plan §18 AL-2, AP-4)
    // =================================================================================================

    /**
     * A pending decision about the day itself holds that day (plan §18 AL-2): it is reported, never reaches the
     * creditor, and the mark stops before it. The walk carries on: the final days after it are credited (AP-8).
     */
    @ParameterizedTest
    @EnumSource(value = ApprovalSubject.class, names = {"MANUAL_ENTRY", "FORGOTTEN_CHECKOUT", "LATE_ARRIVAL",
            "NORMAL_DAY"})
    void aPendingDecisionAboutTheDay_holdsThatDay_andTheDaysAfterItAreStillCredited(ApprovalSubject subject) {
        assertThat(subject.holdsDay()).as("a decision about the day itself").isTrue();
        Fixture fixture = new Fixture();
        fixture.overtimeAllowed = true;
        fixture.stub();
        markSettledThrough(oct(9));
        // Sunday the 11th, the week-off, worked 09:00-19:00 with 60 overtime minutes: it can need any decision.
        Attendance held = worked(oct(11), LocalTime.of(9, 0), LocalTime.of(19, 0), 60);
        recorded(worked(oct(10)), held, worked(oct(12)), worked(oct(13)), worked(YESTERDAY));
        pending(held, subject);

        SweepOutcome outcome = service().sweepOne(id);

        assertThat(ingestedDates(4)).containsExactly(oct(10), oct(12), oct(13), YESTERDAY);
        assertThat(outcome.waiting()).isEqualTo(new Waiting(id, oct(11), WaitingReason.APPROVAL_PENDING));
        assertThat(outcome.settled()).isFalse();
        verify(creditor, never()).creditDay(eq(held.getId()), any());
        assertThat(marks.get(id)).isEqualTo(oct(10));
    }

    /**
     * A pending overtime or week-off work decision holds only its own extra pay (plan §18 AP-4, AJ-16): the day goes to
     * the creditor, which credits it without that extra and answers that it still waits, so it is reported
     * APPROVAL_PENDING and the mark stops before it. The extra is credited once it is decided.
     */
    @ParameterizedTest
    @EnumSource(value = ApprovalSubject.class, names = {"OVERTIME", "WEEK_OFF_WORK"})
    void aPendingOvertimeOrWeekOffWorkDecision_letsTheDayBeCredited_butTheDayStillWaitsForIt(ApprovalSubject subject) {
        assertThat(subject.extraPayOnly()).as("a decision about extra pay only").isTrue();
        Fixture fixture = new Fixture();
        fixture.overtimeAllowed = true;
        fixture.stub();
        markSettledThrough(oct(9));
        Attendance held = worked(oct(11), LocalTime.of(9, 0), LocalTime.of(19, 0), 60);
        recorded(worked(oct(10)), held, worked(oct(12)), worked(oct(13)), worked(YESTERDAY));
        pending(held, subject);

        SweepOutcome outcome = service().sweepOne(id);

        assertThat(ingestedDates(5)).containsExactly(oct(10), oct(11), oct(12), oct(13), YESTERDAY);
        assertThat(outcome.waiting()).isEqualTo(new Waiting(id, oct(11), WaitingReason.APPROVAL_PENDING));
        assertThat(outcome.daysProcessed()).isEqualTo(5);
        assertThat(outcome.settled()).isFalse();
        verify(creditor).creditDay(eq(held.getId()), any());
        assertThat(marks.get(id)).isEqualTo(oct(10));
    }

    // =================================================================================================
    // Reading the days: a page at a time, each page from one snapshot finished before any day is credited
    // =================================================================================================

    /** A page's decisions are read with one query, never one per day (a credited day's are read again, locked). */
    @Test
    void theDecisionsOfTheWalkedDays_areReadOncePerPage() {
        new Fixture().stub();
        markSettledThrough(oct(11));
        Attendance monday = worked(oct(12));
        Attendance tuesday = worked(oct(13));
        Attendance wednesday = worked(YESTERDAY);
        approved(tuesday, ApprovalSubject.LATE_ARRIVAL);
        recorded(monday, tuesday, wednesday);

        service().sweepOne(id);

        assertThat(ingestedDates(3)).containsExactly(oct(12), oct(13), YESTERDAY);
        assertThat(decisionReads).hasSize(1);
        assertThat(decisionReads.get(0)).containsExactlyInAnyOrder(monday.getId(), tuesday.getId(), wednesday.getId());
    }

    /**
     * A walk longer than a page is read 31 days at a time ({@code PAGE_DAYS}), each page in its own snapshot, and it
     * carries on across the pages: 5 October to 13 November is 31 days, then 9.
     */
    @Test
    void aLongWalk_isRead31DaysAtATime_eachPageInItsOwnSnapshot() {
        Fixture fixture = new Fixture();
        fixture.vacancyEnd = nov(30);
        fixture.stub();
        Attendance first = worked(oct(5));
        Attendance last = worked(nov(13));
        recorded(first, last);

        SweepOutcome outcome = service(nov(14)).sweepOne(id);

        verify(attendances).findByVacancyApplicationIdInAndAttendanceDateBetweenOrderByAttendanceDateAsc(
                List.of(id), oct(5), nov(4));
        verify(attendances).findByVacancyApplicationIdInAndAttendanceDateBetweenOrderByAttendanceDateAsc(
                List.of(id), nov(5), nov(13));
        verify(transactionManager, times(2)).getTransaction(argThat(PayrollCreditSweepServiceTest::aSnapshot));
        assertThat(decisionReads).containsExactly(List.of(first.getId()), List.of(last.getId()));
        assertThat(ingestedDates(2)).containsExactly(oct(5), nov(13));
        assertThat(outcome.waiting()).isEqualTo(new Waiting(id, oct(6), WaitingReason.ATTENDANCE_MISSING));
        assertThat(marks.get(id)).isEqualTo(oct(5));
    }

    /**
     * A page's days and their decisions are read from ONE snapshot (plan §18 AO-19): a read-only REPEATABLE READ
     * transaction (default propagation) opened before the rows are read and committed after their decisions, so an
     * approve or reject committed in between can't pair a day with a decision from another moment. The creditor is
     * called only after that commit, so its days - each a new transaction of its own - never run inside the snapshot.
     */
    @Test
    void aPagesDaysAndTheirDecisions_areReadInOneReadOnlyRepeatableReadSnapshot_committedBeforeAnyDayIsCredited() {
        new Fixture().stub();
        markSettledThrough(oct(12));
        Attendance tuesday = worked(oct(13));
        Attendance wednesday = worked(YESTERDAY);
        approved(wednesday, ApprovalSubject.LATE_ARRIVAL);
        recorded(tuesday, wednesday);

        service().sweepOne(id);

        InOrder order = inOrder(transactionManager, attendances, approvalRepository, creditor);
        order.verify(transactionManager).getTransaction(argThat(PayrollCreditSweepServiceTest::aSnapshot));
        order.verify(attendances).findByVacancyApplicationIdInAndAttendanceDateBetweenOrderByAttendanceDateAsc(
                List.of(id), oct(13), YESTERDAY);
        order.verify(approvalRepository).findByAttendanceIdInAndSupersededAtIsNull(any());
        order.verify(transactionManager).commit(transactionStatus);
        order.verify(creditor).creditDay(eq(tuesday.getId()), any());
        order.verify(creditor).creditDay(eq(wednesday.getId()), any());
        // One snapshot for the page and a new transaction for each credited day, all committed, none rolled back.
        verify(transactionManager, times(1)).getTransaction(argThat(PayrollCreditSweepServiceTest::aSnapshot));
        verify(transactionManager, times(2)).getTransaction(argThat(PayrollCreditSweepServiceTest::aDayTransaction));
        verify(transactionManager, times(3)).commit(transactionStatus);
        verify(transactionManager, never()).rollback(any());
        assertThat(ingestedDates(2)).containsExactly(oct(13), YESTERDAY);
    }

    // =================================================================================================
    // The settled mark (plan §18 AP-5): where the walk resumes, how far it moves, and the check before settling
    // =================================================================================================

    @Test
    void theWalk_resumesTheDayAfterTheSettledMark() {
        new Fixture().stub();
        markSettledThrough(oct(12));
        recorded(worked(oct(13)), worked(YESTERDAY));

        service().sweepOne(id);

        verify(attendances).findByVacancyApplicationIdInAndAttendanceDateBetweenOrderByAttendanceDateAsc(
                List.of(id), oct(13), YESTERDAY);
        assertThat(ingestedDates(2)).containsExactly(oct(13), YESTERDAY);
        assertThat(marks.get(id)).isEqualTo(YESTERDAY);
    }

    @Test
    void aMarkBeforeDayOne_isIgnored_soTheWalkStartsOnDayOne() {
        new Fixture().stub();
        marks.put(id, oct(1)); // before day 1, the 5th
        recorded(worked(oct(5)));

        service().sweepOne(id);

        verify(attendances).findByVacancyApplicationIdInAndAttendanceDateBetweenOrderByAttendanceDateAsc(
                List.of(id), oct(5), YESTERDAY);
        assertThat(ingestedDates(1)).containsExactly(oct(5));
    }

    /**
     * A day payroll refuses stops that assignment, but only after the mark is moved over the settled days before it,
     * so the next walk starts at the failing day; the days after it aren't tried.
     */
    @Test
    void aFailingDay_movesTheMarkOverTheSettledDaysBeforeIt_thenTheFailureGoesOn() {
        new Fixture().stub();
        markSettledThrough(oct(11));
        recorded(worked(oct(12)), worked(oct(13)), worked(YESTERDAY));
        String refusal = "Payroll Settings are incomplete on 13 Oct 2026: set Monthly hours.";
        doAnswer(invocation -> {
            PayrollIngestionRequest request = invocation.getArgument(0);
            if (request.day().date().equals(oct(13))) {
                throw new BusinessRuleException(refusal);
            }
            return 1;
        }).when(payroll).ingestDay(any());

        assertThatThrownBy(() -> service().sweepOne(id)).isInstanceOf(BusinessRuleException.class).hasMessage(refusal);

        InOrder order = inOrder(payroll, payProgress);
        order.verify(payroll, times(2)).ingestDay(any());
        order.verify(payProgress).advance(id, oct(12));
        assertThat(marks.get(id)).isEqualTo(oct(12));
        assertThat(ingestedDates(2)).containsExactly(oct(12), oct(13)); // the 14th is not tried
        verify(transactionManager).rollback(transactionStatus); // the 13th's own transaction
    }

    /** When the mark can't be moved either, the day's failure is the one that goes on, the mark's attached to it. */
    @Test
    void aFailingDay_whoseMarkCantBeMovedEither_goesOnWithTheMarksFailureSuppressed() {
        new Fixture().stub();
        markSettledThrough(oct(11));
        recorded(worked(oct(12)), worked(oct(13)));
        BusinessRuleException refusal =
                new BusinessRuleException("Payroll Settings are incomplete on 13 Oct 2026: set Monthly hours.");
        doReturn(1).doThrow(refusal).when(payroll).ingestDay(any());
        IllegalStateException markFailure = new IllegalStateException("The connection was reset");
        doThrow(markFailure).when(payProgress).advance(any(), any());

        assertThatThrownBy(() -> service().sweepOne(id)).isSameAs(refusal).hasSuppressedException(markFailure);
    }

    /**
     * The check before settling (plan §18 AP-5): a walk that began after the mark walks the whole window again from
     * day 1 before the assignment is settled, with the same rules but counting no day. Here every day is settled, so
     * the assignment is; and the 7th, whose credit was never made (it changed after an earlier walk read it, the known
     * limit of the mark), is credited by the check.
     */
    @Test
    void aFinishedAssignmentWalkedFromItsMark_isCheckedFromDayOne_thenSettled() {
        Fixture fixture = new Fixture();
        fixture.vacancyEnd = oct(10);
        fixture.stub();
        markSettledThrough(oct(8));
        recordedEveryWorkingDay(oct(5), oct(10));
        creditedDays.remove(new CreditedDay(id, oct(7)));

        SweepOutcome outcome = service().sweepOne(id);

        assertThat(ingestedDates(8)).containsExactly(oct(9), oct(10), oct(5), oct(6), oct(7), oct(8), oct(9), oct(10));
        assertThat(outcome.daysProcessed()).as("the walk's two days; the check counts none").isEqualTo(2);
        assertThat(outcome.creditsCreated()).as("the 9th and 10th, and the 7th found by the check").isEqualTo(3);
        assertThat(outcome.waiting()).isNull();
        assertThat(outcome.settled()).isTrue();
        verify(attendances).findByVacancyApplicationIdInAndAttendanceDateBetweenOrderByAttendanceDateAsc(
                List.of(id), oct(9), oct(10));
        verify(attendances).findByVacancyApplicationIdInAndAttendanceDateBetweenOrderByAttendanceDateAsc(
                List.of(id), oct(5), oct(10));
        verify(payProgress, never()).moveBack(any(), any());
        verify(assignmentEnding).markPayrollSettled(id, oct(10));
    }

    /**
     * The check finds a day the mark passed while it wasn't settled (a manual entry on the 7th whose move of the mark a
     * running walk overtook): the day is reported, the mark goes back to the day before it, and nothing is settled.
     */
    @Test
    void theCheckBeforeSettling_findsAWaitingDayTheMarkPassed_movesTheMarkBackBeforeIt_andDoesntSettle() {
        Fixture fixture = new Fixture();
        fixture.vacancyEnd = oct(10);
        fixture.stub();
        markSettledThrough(oct(10));
        recorded(worked(oct(5)), worked(oct(6)), awaitingApproval(oct(7)), worked(oct(8)), worked(oct(9)),
                worked(oct(10)));

        SweepOutcome outcome = service().sweepOne(id);

        assertThat(outcome.waiting()).isEqualTo(new Waiting(id, oct(7), WaitingReason.APPROVAL_PENDING));
        assertThat(outcome.settled()).isFalse();
        assertThat(outcome.daysProcessed()).isZero();
        assertThat(outcome.creditsCreated()).isZero();
        verify(payProgress).moveBack(id, oct(6));
        assertThat(marks.get(id)).isEqualTo(oct(6));
        verify(payProgress, never()).advance(any(), any());
        verify(assignmentEnding, never()).markPayrollSettled(any(), any());
    }

    /** While the walk itself finds a day waiting the assignment isn't finished: no check, nothing settled. */
    @Test
    void aWindowThatHasEnded_withADayStillWaiting_isNeitherCheckedNorSettled() {
        Fixture fixture = new Fixture();
        fixture.vacancyEnd = oct(10);
        fixture.stub();
        markSettledThrough(oct(8));
        recorded(awaitingApproval(oct(9)), worked(oct(10)));

        SweepOutcome outcome = service().sweepOne(id);

        assertThat(outcome.waiting()).isEqualTo(new Waiting(id, oct(9), WaitingReason.APPROVAL_PENDING));
        assertThat(outcome.settled()).isFalse();
        assertThat(ingestedDates(1)).containsExactly(oct(10));
        verify(attendances, times(1)).findByVacancyApplicationIdInAndAttendanceDateBetweenOrderByAttendanceDateAsc(
                any(), any(), any());
        verify(payProgress, never()).moveBack(any(), any());
        verify(assignmentEnding, never()).markPayrollSettled(any(), any());
    }

    // =================================================================================================
    // Release at exit (payroll redesign step 1i, plan §18 AJ-21): a Salary worker who has left
    // =================================================================================================

    /**
     * An ended Salary assignment has all its Pending pay released at exit (no end date) before anything else: before
     * the held trial credits are released, so they start Released too, and before any day is credited.
     */
    @Test
    void anEndedSalaryAssignment_releasesItsPayAtExit_beforeTheHeldReleaseAndBeforeAnyDayIsCredited() {
        // Hired yesterday (day 1) with a 2-day unpaid trial, removed this morning before the shift: yesterday was the
        // last employed day.
        Fixture fixture = endedBy(AssignmentEndedReason.COMPANY_REMOVAL, ist(TODAY, LocalTime.of(8, 0)));
        fixture.type = VacancyType.SALARY;
        fixture.trialDays = 2;
        fixture.vacancyStart = YESTERDAY;
        fixture.assignedAt = ist(YESTERDAY, LocalTime.of(8, 0));
        fixture.stub();
        when(attendances.findLatestAttendanceDateOnOrBefore(id, TODAY)).thenReturn(Optional.of(YESTERDAY));
        when(attendanceService.isTrialPassed(id)).thenReturn(true);
        when(payroll.hasHeldCredits(id)).thenReturn(true, false);
        recorded(worked(YESTERDAY));

        service().sweepOne(id);

        InOrder order = inOrder(payroll);
        order.verify(payroll).releaseAtExit(id, null);
        order.verify(payroll).releaseHeldCredits(id);
        order.verify(payroll).ingestDay(any());
        verify(payroll).releaseAtExit(id, null);
        verify(payroll, never()).releaseAtExit(eq(id), any(LocalDate.class));
    }

    /**
     * A Salary assignment that hasn't ended but whose vacancy's end date has passed has its pay released up to that
     * date, before the walk credits the days left: the days the walk credits then start Released.
     */
    @Test
    void aRunningSalaryAssignmentWhoseVacancyEndDatePassed_releasesThePayUpToThatDate_beforeTheWalk() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.SALARY;
        fixture.vacancyEnd = oct(10); // a Saturday, before today
        fixture.stub();
        recordedEveryWorkingDay(oct(5), oct(10));

        SweepOutcome outcome = service().sweepOne(id);

        InOrder order = inOrder(payroll);
        order.verify(payroll).releaseAtExit(id, oct(10));
        order.verify(payroll, times(6)).ingestDay(any());
        verify(payroll).releaseAtExit(id, oct(10));
        verify(payroll, never()).releaseAtExit(id, null);
        assertThat(outcome.settled()).isTrue();
    }

    /** The end date is still today or later: the worker hasn't left, so nothing is released yet. */
    @ParameterizedTest
    @ValueSource(ints = {15, 16, 31})
    void aRunningSalaryAssignmentWhoseVacancyEndsTodayOrLater_releasesNothing(int endDay) {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.SALARY;
        fixture.vacancyEnd = oct(endDay);
        fixture.stub();
        markSettledThrough(oct(13));
        recorded(worked(YESTERDAY));

        service().sweepOne(id);

        verify(payroll, never()).releaseAtExit(any(), any());
        verify(payroll).ingestDay(any()); // the walk still credits yesterday
    }

    /**
     * Daily, Hourly and Piece Rate pay is Released as soon as it is credited: neither an ended assignment of those
     * types nor one whose vacancy's end date has passed asks payroll for a release at exit.
     */
    @ParameterizedTest
    @EnumSource(value = VacancyType.class, names = "SALARY", mode = EnumSource.Mode.EXCLUDE)
    void otherTypes_neverReleaseAtExit_endedOrPastTheirEndDate(VacancyType type) {
        Fixture ended = endedBy(AssignmentEndedReason.COMPANY_REMOVAL, ist(TODAY, LocalTime.of(8, 0)));
        ended.type = type;
        ended.stub();
        when(attendances.findLatestAttendanceDateOnOrBefore(id, TODAY)).thenReturn(Optional.of(YESTERDAY));
        markSettledThrough(YESTERDAY);
        Fixture finished = new Fixture();
        finished.applicationId = UUID.randomUUID();
        finished.type = type;
        finished.vacancyEnd = oct(10);
        finished.stub();
        markSettledThrough(finished.applicationId, oct(10));

        service().sweepOne(id);
        service().sweepOne(finished.applicationId);

        verify(payroll, never()).releaseAtExit(any(), any());
    }

    /**
     * A release at exit that fails fails the assignment's walk like a failing day: nothing is credited, the held
     * credits aren't touched, the assignment isn't settled (it would be settled without its exit release), and a
     * run reports it as a problem and goes on.
     */
    @Test
    void aFailingReleaseAtExit_failsTheWalk_beforeAnythingElse_andTheAssignmentIsNotSettled() {
        Fixture fixture = endedBy(AssignmentEndedReason.COMPANY_REMOVAL, ist(TODAY, LocalTime.of(8, 0)));
        fixture.type = VacancyType.SALARY;
        fixture.stub();
        when(attendances.findLatestAttendanceDateOnOrBefore(id, TODAY)).thenReturn(Optional.of(YESTERDAY));
        markSettledThrough(oct(13));
        recorded(worked(YESTERDAY));
        String refusal = "Payroll refused the release at exit.";
        BusinessRuleException failure = new BusinessRuleException(refusal);
        doThrow(failure).when(payroll).releaseAtExit(id, null);

        assertThatThrownBy(() -> service().sweepOne(id)).isSameAs(failure);

        verify(payroll, never()).ingestDay(any());
        verify(payroll, never()).releaseHeldCredits(any());
        verify(payroll, never()).forfeitHeldCredits(any());
        verify(assignmentEnding, never()).markPayrollSettled(any(), any());
        assertThat(marks.get(id)).as("the mark doesn't move").isEqualTo(oct(13));

        when(assignmentLookup.findAssignmentIdsToSweep()).thenReturn(List.of(id));

        PayrollSweepResult result = service().runSweep();

        assertThat(result.problems()).containsExactly(new Problem(id, refusal));
        assertThat(result.problemCount()).isEqualTo(1);
        assertThat(result.assignmentsSettled()).isZero();
        assertThat(result.creditsCreated()).isZero();
        verify(assignmentEnding, never()).markPayrollSettled(any(), any());
    }

    // =================================================================================================
    // Trial: release before the walk and after it, re-check and forfeit at the finish
    // =================================================================================================

    @Test
    void trialPassed_releasesHeldCreditsBeforeTheWalk() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.HOURLY;
        fixture.trialHours = 16;
        fixture.stub();
        when(attendanceService.isTrialPassed(id)).thenReturn(true);
        // Held before the walk; nothing held after it (the trial passed, the walk's credits aren't held).
        when(payroll.hasHeldCredits(id)).thenReturn(true, false);
        markSettledThrough(oct(13));
        recorded(worked(YESTERDAY));

        service().sweepOne(id);

        InOrder order = inOrder(payroll);
        order.verify(payroll).releaseHeldCredits(id);
        order.verify(payroll).ingestDay(any());
        assertThat(ingested(1).get(0).trial()).isEqualTo(new Trial(false, false, true));
        verify(payroll).releaseHeldCredits(id);
        verify(payroll, never()).forfeitHeldCredits(any());
    }

    @Test
    void trialPassed_nothingHeld_releasesNothing() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.HOURLY;
        fixture.trialHours = 16;
        fixture.stub();
        when(attendanceService.isTrialPassed(id)).thenReturn(true);
        markSettledThrough(YESTERDAY);

        service().sweepOne(id);

        verify(payroll, never()).releaseHeldCredits(any());
        verify(creditor, never()).releaseHeldCreditsIfTrialPassed(any()); // the walk made no credit
    }

    /**
     * An unpaid trial passed while the walk ran: the walk's credits were made from a context in which it wasn't passed
     * yet, so payroll held them, and the check after the walk releases them.
     */
    @Test
    void anUnpaidTrialPassedWhileTheWalkRan_hasTheCreditsTheWalkHeldReleasedAfterIt() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.HOURLY;
        fixture.trialHours = 16;
        fixture.stub();
        when(attendanceService.isTrialPassed(id)).thenReturn(false, true);
        when(payroll.hasHeldCredits(id)).thenReturn(true);
        markSettledThrough(oct(12));
        recorded(worked(oct(13)), worked(YESTERDAY));

        SweepOutcome outcome = service().sweepOne(id);

        assertThat(ingested(2).stream().map(r -> r.trial().passed()).toList()).containsExactly(false, false);
        InOrder order = inOrder(payroll);
        order.verify(payroll, times(2)).ingestDay(any());
        order.verify(payroll).releaseHeldCredits(id);
        verify(payroll, never()).forfeitHeldCredits(any());
        assertThat(outcome.settled()).isFalse();
    }

    @Test
    void finishedWithoutPassingTheTrial_forfeitsTheHeldCredits_thenSettles() {
        Fixture fixture = endedBy(AssignmentEndedReason.COMPANY_REMOVAL, ist(oct(12), LocalTime.of(8, 0)));
        fixture.type = VacancyType.HOURLY;
        fixture.trialHours = 16;
        fixture.stub();
        when(attendances.findLatestAttendanceDateOnOrBefore(id, oct(12))).thenReturn(Optional.of(oct(10)));
        markSettledThrough(oct(11));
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
        recordedEveryWorkingDay(oct(5), oct(12));
        when(attendanceService.isTrialPassed(id)).thenReturn(false, true);

        SweepOutcome outcome = service().sweepOne(id);

        verify(attendanceService, times(2)).isTrialPassed(id);
        verify(payroll).releaseHeldCredits(id);
        verify(payroll, never()).forfeitHeldCredits(any());
        // Every day was worked out before the re-check.
        assertThat(ingested(7).stream().map(r -> r.trial().passed()).toList()).containsOnly(false);
        assertThat(outcome.settled()).isTrue();
    }

    @Test
    void finished_heldCreditsStillLeft_isNotSettled() {
        Fixture fixture = new Fixture();
        fixture.type = VacancyType.HOURLY;
        fixture.trialHours = 16;
        fixture.vacancyEnd = oct(12);
        fixture.stub();
        markSettledThrough(oct(12));
        recordedEveryWorkingDay(oct(5), oct(12));
        when(attendanceService.isTrialPassed(id)).thenReturn(true);
        when(payroll.hasHeldCredits(id)).thenReturn(true);

        SweepOutcome outcome = service().sweepOne(id);

        assertThat(outcome.waiting()).isNull();
        assertThat(outcome.settled()).isFalse();
        verify(assignmentEnding, never()).markPayrollSettled(any(), any());
    }

    @Test
    void finished_noTrial_neverAsksForTheTrialOutcome_norReleasesOrForfeits() {
        Fixture fixture = new Fixture();
        fixture.vacancyEnd = oct(12);
        fixture.stub();
        markSettledThrough(oct(12));
        recordedEveryWorkingDay(oct(5), oct(12));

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
        creditsPerDay = 2;

        Fixture finished = new Fixture();
        finished.vacancyEnd = oct(10);
        finished.stub();
        markSettledThrough(oct(8));
        recordedEveryWorkingDay(oct(5), oct(10));

        Fixture active = new Fixture();
        active.applicationId = waitingId;
        active.stub();
        markSettledThrough(waitingId, oct(13));
        recorded(awaitingApproval(waitingId, YESTERDAY));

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
        markSettledThrough(oct(10));
        recordedEveryWorkingDay(oct(5), oct(10));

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
        markSettledThrough(oct(11));
        recorded(worked(oct(12)), worked(oct(13)), worked(YESTERDAY));
        String refusal = "Payroll Settings are incomplete on 13 Oct 2026: set Monthly hours.";
        doReturn(1).doThrow(new BusinessRuleException(refusal)).when(payroll).ingestDay(any());

        PayrollSweepResult result = service().runSweep();

        assertThat(result.problems()).containsExactly(new Problem(id, refusal));
        assertThat(result.daysProcessed()).isEqualTo(1);
        assertThat(result.creditsCreated()).isEqualTo(1);
        assertThat(ingestedDates(2)).containsExactly(oct(12), oct(13)); // the 14th is not tried
        // The mark was moved over the 12th before the failure went on: the next run starts at the 13th.
        assertThat(marks.get(id)).isEqualTo(oct(12));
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
        for (UUID applicationId : ids) {
            Fixture fixture = new Fixture();
            fixture.applicationId = applicationId;
            fixture.stub();
            markSettledThrough(applicationId, oct(13));
            recorded(awaitingApproval(applicationId, YESTERDAY));
        }

        PayrollSweepResult result = service().runSweep();

        assertThat(result.waitingCount()).isEqualTo(103);
        assertThat(result.waiting()).hasSize(PayrollSweepResult.MAX_LISTED);
        assertThat(result.waiting().get(0).vacancyApplicationId()).isEqualTo(ids.get(0));
        assertThat(result.waiting().stream().map(Waiting::reason).distinct().toList())
                .containsExactly(WaitingReason.APPROVAL_PENDING);
        assertThat(result.problemCount()).isZero();
    }

    /** One day payroll has credits for, as the in-memory payroll keeps them. */
    private record CreditedDay(UUID vacancyApplicationId, LocalDate date) {
    }
}
