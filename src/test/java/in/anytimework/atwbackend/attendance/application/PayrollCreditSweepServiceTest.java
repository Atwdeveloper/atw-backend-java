package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.attendance.domain.Attendance;
import in.anytimework.atwbackend.attendance.domain.AttendanceRepository;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCreditIngestionService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentLookupService;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentSummary;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Pure unit tests (no Spring context, no DB) for {@link PayrollCreditSweepService} - covers the PIECE_RATE
 * units-approval gate in the day-walk and the trial hold/release/forfeit orchestration this class adds (see
 * its own class Javadoc). The actual credit computation ({@code payroll.application.PayrollCreditService})
 * is mocked out entirely here via {@link PayrollCreditIngestionService} - this class's own job is ONLY to
 * resolve which day to process and when to release/forfeit, never the money arithmetic itself.
 */
class PayrollCreditSweepServiceTest {

    private final AttendanceRepository attendances = mock(AttendanceRepository.class);
    private final AttendanceService attendanceService = mock(AttendanceService.class);
    private final VacancyAssignmentLookupService assignmentLookup = mock(VacancyAssignmentLookupService.class);
    private final PayrollCreditIngestionService payrollCreditIngestion = mock(PayrollCreditIngestionService.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-01T06:00:00Z"), ZoneOffset.UTC);
    private final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);

    private final UUID vacancyApplicationId = UUID.randomUUID();
    private final UUID vacancyId = UUID.randomUUID();
    private final UUID workerId = UUID.randomUUID();
    private final UUID companyId = UUID.randomUUID();

    private PayrollCreditSweepService service() {
        when(transactionManager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        return new PayrollCreditSweepService(attendances, attendanceService, assignmentLookup, payrollCreditIngestion,
                clock, transactionManager);
    }

    // ---- fixtures -----------------------------------------------------------------------------------

    /** PIECE_RATE, 09:00-17:00 shift, started 2026-11-30 - "today" is clock's own 2026-12-01, so boundary = 2026-11-30. */
    private VacancyAssignmentSummary pieceRateAssignment(boolean active, Integer trialPeriodHours) {
        return new VacancyAssignmentSummary(vacancyApplicationId, vacancyId, workerId, companyId, active,
                Instant.parse("2026-11-30T00:00:00Z"), VacancyType.PIECE_RATE, LocalTime.of(9, 0), LocalTime.of(17, 0),
                Set.of(), new BigDecimal("50.00"), null, null, false, null, null, null, null,
                null, trialPeriodHours, false, true, null, null, null);
    }

    /** A PRESENT day, day-level APPROVED (passes the ordinary check-out/approval gate), checked out within the shift. */
    private Attendance dayApprovedFact(LocalDate date) {
        Attendance attendance = new Attendance(vacancyApplicationId, date, Instant.parse("2026-11-30T03:30:00Z"),
                Instant.parse("2026-11-30T11:30:00Z"), UUID.randomUUID(), false);
        attendance.approve(UUID.randomUUID(), clock.instant());
        return attendance;
    }

    private void stubNoCreditsYet() {
        when(payrollCreditIngestion.latestCreditDate(vacancyApplicationId)).thenReturn(Optional.empty());
    }

    // =================================================================================================
    // runSweep - basics
    // =================================================================================================

    @Test
    void runSweep_noActiveAssignments_processesNothing() {
        when(assignmentLookup.findActiveAssignmentIds()).thenReturn(List.of());

        int processed = service().runSweep();

        assertThat(processed).isZero();
        verify(payrollCreditIngestion, never()).ingestWorkingDay(any());
    }

    // =================================================================================================
    // PIECE_RATE units-approval gate - a PRESENT PIECE_RATE day with no approved units figure is treated
    // the same as "not final yet", exactly like a missing check-out.
    // =================================================================================================

    @Test
    void runSweep_pieceRateDay_unitsNotYetApproved_isNeverIngested() {
        when(assignmentLookup.findActiveAssignmentIds()).thenReturn(List.of(vacancyApplicationId));
        when(assignmentLookup.get(vacancyApplicationId)).thenReturn(pieceRateAssignment(true, 4));
        when(attendanceService.isTrialPassed(vacancyApplicationId)).thenReturn(true);
        stubNoCreditsYet();
        Attendance fact = dayApprovedFact(LocalDate.of(2026, 11, 30)); // day-level APPROVED, but unitsApprovalStatus stays null.
        when(attendances.findByVacancyApplicationIdInAndAttendanceDateBetweenOrderByAttendanceDateAsc(
                List.of(vacancyApplicationId), LocalDate.of(2026, 11, 30), LocalDate.of(2026, 11, 30)))
                .thenReturn(List.of(fact));

        int processed = service().runSweep();

        assertThat(processed).isZero();
        verify(payrollCreditIngestion, never()).ingestWorkingDay(any());
    }

    @Test
    void runSweep_pieceRateDay_unitsApproved_isIngested() {
        when(assignmentLookup.findActiveAssignmentIds()).thenReturn(List.of(vacancyApplicationId));
        when(assignmentLookup.get(vacancyApplicationId)).thenReturn(pieceRateAssignment(true, 4));
        when(attendanceService.isTrialPassed(vacancyApplicationId)).thenReturn(true);
        stubNoCreditsYet();
        Attendance fact = dayApprovedFact(LocalDate.of(2026, 11, 30));
        fact.recordUnitsCompleted(new BigDecimal("8"), UUID.randomUUID());
        fact.approveUnits(UUID.randomUUID(), clock.instant());
        when(attendances.findByVacancyApplicationIdInAndAttendanceDateBetweenOrderByAttendanceDateAsc(
                List.of(vacancyApplicationId), LocalDate.of(2026, 11, 30), LocalDate.of(2026, 11, 30)))
                .thenReturn(List.of(fact));

        int processed = service().runSweep();

        assertThat(processed).isEqualTo(1);
        org.mockito.ArgumentCaptor<PayrollIngestionRequest> captor = org.mockito.ArgumentCaptor.forClass(PayrollIngestionRequest.class);
        verify(payrollCreditIngestion, times(1)).ingestWorkingDay(captor.capture());
        assertThat(captor.getValue().unitsCompleted()).isEqualByComparingTo("8");
    }

    // =================================================================================================
    // Trial hold/release/forfeit orchestration (Sec 5.5) - evaluated once per assignment, before the
    // day-walk, independent of whether any day actually gets ingested this run.
    // =================================================================================================

    @Test
    void runSweep_trialConfiguredAndPassed_releasesHeldCredits_neverForfeits() {
        when(assignmentLookup.findActiveAssignmentIds()).thenReturn(List.of(vacancyApplicationId));
        when(assignmentLookup.get(vacancyApplicationId)).thenReturn(pieceRateAssignment(true, 4));
        when(attendanceService.isTrialPassed(vacancyApplicationId)).thenReturn(true);
        stubNoCreditsYet();
        when(attendances.findByVacancyApplicationIdInAndAttendanceDateBetweenOrderByAttendanceDateAsc(any(), any(), any()))
                .thenReturn(List.of());

        service().runSweep();

        verify(payrollCreditIngestion).releaseHeldCredits(vacancyApplicationId);
        verify(payrollCreditIngestion, never()).forfeitHeldCredits(any());
    }

    @Test
    void runSweep_trialConfiguredNotPassed_assignmentEnded_forfeitsHeldCredits_andNeverWalksDays() {
        when(assignmentLookup.findActiveAssignmentIds()).thenReturn(List.of(vacancyApplicationId));
        when(assignmentLookup.get(vacancyApplicationId)).thenReturn(pieceRateAssignment(false, 4));
        when(attendanceService.isTrialPassed(vacancyApplicationId)).thenReturn(false);

        int processed = service().runSweep();

        assertThat(processed).isZero();
        verify(payrollCreditIngestion).forfeitHeldCredits(vacancyApplicationId);
        verify(payrollCreditIngestion, never()).releaseHeldCredits(any());
        verify(payrollCreditIngestion, never()).ingestWorkingDay(any());
        verify(attendances, never()).findByVacancyApplicationIdInAndAttendanceDateBetweenOrderByAttendanceDateAsc(any(), any(), any());
    }

    @Test
    void runSweep_trialConfiguredNotPassed_assignmentStillActive_neitherReleasesNorForfeits() {
        when(assignmentLookup.findActiveAssignmentIds()).thenReturn(List.of(vacancyApplicationId));
        when(assignmentLookup.get(vacancyApplicationId)).thenReturn(pieceRateAssignment(true, 4));
        when(attendanceService.isTrialPassed(vacancyApplicationId)).thenReturn(false);
        stubNoCreditsYet();
        when(attendances.findByVacancyApplicationIdInAndAttendanceDateBetweenOrderByAttendanceDateAsc(any(), any(), any()))
                .thenReturn(List.of());

        service().runSweep();

        verify(payrollCreditIngestion, never()).releaseHeldCredits(any());
        verify(payrollCreditIngestion, never()).forfeitHeldCredits(any());
    }

    @Test
    void runSweep_noTrialConfigured_neverCallsIsTrialPassed_norReleaseOrForfeit() {
        when(assignmentLookup.findActiveAssignmentIds()).thenReturn(List.of(vacancyApplicationId));
        when(assignmentLookup.get(vacancyApplicationId)).thenReturn(pieceRateAssignment(true, null)); // no trial at all.
        stubNoCreditsYet();
        when(attendances.findByVacancyApplicationIdInAndAttendanceDateBetweenOrderByAttendanceDateAsc(any(), any(), any()))
                .thenReturn(List.of());

        service().runSweep();

        verify(attendanceService, never()).isTrialPassed(any());
        verify(payrollCreditIngestion, never()).releaseHeldCredits(any());
        verify(payrollCreditIngestion, never()).forfeitHeldCredits(any());
    }
}
