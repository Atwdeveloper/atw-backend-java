package in.anytimework.atwbackend.attendance.leave.application;

import in.anytimework.atwbackend.payroll.application.lookup.FestivalLookup;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCreditIngestionService;
import in.anytimework.atwbackend.attendance.domain.Attendance;
import in.anytimework.atwbackend.attendance.domain.AttendanceRepository;
import in.anytimework.atwbackend.attendance.domain.AttendanceStatus;
import in.anytimework.atwbackend.attendance.leave.domain.LeaveApplication;
import in.anytimework.atwbackend.attendance.leave.domain.LeaveApplicationRepository;
import in.anytimework.atwbackend.attendance.leave.domain.LeaveApplicationStatus;
import in.anytimework.atwbackend.attendance.leave.domain.WorkerElBalance;
import in.anytimework.atwbackend.attendance.leave.domain.WorkerElBalanceRepository;
import in.anytimework.atwbackend.identity.application.lookup.AdminActorLookupService;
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
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import in.anytimework.atwbackend.attendance.application.FestivalCalendar;

/** Pure unit tests (no Spring context, no DB) for {@link LeaveApplicationService}. */
class LeaveApplicationServiceTest {

    private final LeaveApplicationRepository leaveApplications = mock(LeaveApplicationRepository.class);
    private final WorkerElBalanceRepository elBalances = mock(WorkerElBalanceRepository.class);
    /** Unstubbed: no attendance record on any date (Mockito answers an empty Optional). */
    private final AttendanceRepository attendances = mock(AttendanceRepository.class);
    private final VacancyAssignmentLookupService vacancyApplicationLookup = mock(VacancyAssignmentLookupService.class);
    private final WorkerLookupService workerLookup = mock(WorkerLookupService.class);
    private final AdminActorLookupService adminActorLookup = mock(AdminActorLookupService.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-01T06:00:00Z"), ZoneOffset.UTC);
    /** A mock: each REQUIRES_NEW transaction just runs its callback (commit and rollback do nothing). */
    private final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);

    private final UUID vacancyApplicationId = UUID.randomUUID();
    private final UUID vacancyId = UUID.randomUUID();
    private final UUID workerId = UUID.randomUUID();
    private final UUID companyId = UUID.randomUUID();
    private final UUID decidedByAdminId = UUID.randomUUID();

    /** The company festival calendar's lookup: no festival unless a test gives one ({@link #festivalOn}). */
    private final FestivalLookup festivalLookup = mock(FestivalLookup.class);

    private LeaveApplicationService service() {
        return new LeaveApplicationService(leaveApplications, elBalances, attendances, vacancyApplicationLookup, workerLookup,
                adminActorLookup, mock(ApplicationEventPublisher.class),
                new FestivalCalendar(festivalLookup, mock(PayrollCreditIngestionService.class), clock), clock,
                transactionManager);
    }

    private void festivalOn(LocalDate date) {
        when(festivalLookup.festivals(any(), any(), any(), any(), any())).thenReturn(Map.of(date,
                new FestivalLookup.FestivalDay(UUID.randomUUID(), companyId, date, "Diwali", new BigDecimal("2"))));
    }

    private VacancyAssignmentSummary summary(VacancyType vacancyType) {
        return new VacancyAssignmentSummary(vacancyApplicationId, vacancyId, workerId, companyId, true, Instant.EPOCH,
                vacancyType, LocalTime.of(9, 0), LocalTime.of(18, 0), Set.of(), new BigDecimal("100.00"),
                false, null, null, null, false, false, null, null, null, null, null, null, 0, false, null);
    }

    /** A Salary assignment that ended at {@code endedAt} for {@code reason} (no longer active). */
    private VacancyAssignmentSummary endedSalarySummary(Instant endedAt, AssignmentEndedReason reason) {
        return new VacancyAssignmentSummary(vacancyApplicationId, vacancyId, workerId, companyId, false, Instant.EPOCH,
                VacancyType.SALARY, LocalTime.of(9, 0), LocalTime.of(18, 0), Set.of(), new BigDecimal("100.00"),
                false, null, null, null, false, false, null, null, null, null, endedAt, reason, 0, false, null);
    }

    private void stubCommonLookups() {
        when(workerLookup.getAll(any())).thenReturn(Map.of(workerId, new WorkerSummary(workerId, "WRK0000001", "Jane Worker", WorkerStatus.ACTIVE)));
        when(adminActorLookup.findNames(any())).thenReturn(Map.of());
        when(leaveApplications.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    // =================================================================================================
    // apply
    // =================================================================================================

    @Test
    void apply_whenLeaveDateNull_throwsValidationException() {
        assertThatThrownBy(() -> service().apply(vacancyApplicationId, null)).isInstanceOf(ValidationException.class);
    }

    @Test
    void apply_whenLeaveDateIsToday_throwsValidationException() {
        assertThatThrownBy(() -> service().apply(vacancyApplicationId, LocalDate.of(2026, 12, 1)))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("future");
    }

    @Test
    void apply_whenLeaveDateInPast_throwsValidationException() {
        assertThatThrownBy(() -> service().apply(vacancyApplicationId, LocalDate.of(2026, 11, 1)))
                .isInstanceOf(ValidationException.class);
    }

    @Test
    void apply_whenVacancyApplicationNotFound_throwsResourceNotFound() {
        when(vacancyApplicationLookup.exists(vacancyApplicationId)).thenReturn(false);

        assertThatThrownBy(() -> service().apply(vacancyApplicationId, LocalDate.of(2026, 12, 10)))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(leaveApplications, never()).save(any());
    }

    @Test
    void apply_whenDuplicateExists_throwsBusinessRuleException_regardlessOfExistingStatus() {
        when(vacancyApplicationLookup.exists(vacancyApplicationId)).thenReturn(true);
        LeaveApplication rejectedExisting = new LeaveApplication(vacancyApplicationId, LocalDate.of(2026, 12, 10), clock.instant());
        rejectedExisting.reject(decidedByAdminId, clock.instant());
        when(leaveApplications.findByVacancyApplicationIdAndLeaveDate(vacancyApplicationId, LocalDate.of(2026, 12, 10)))
                .thenReturn(Optional.of(rejectedExisting));

        assertThatThrownBy(() -> service().apply(vacancyApplicationId, LocalDate.of(2026, 12, 10)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("already exists");
        verify(leaveApplications, never()).save(any());
    }

    @Test
    void apply_happyPath_createsApplication() {
        stubCommonLookups();
        when(vacancyApplicationLookup.exists(vacancyApplicationId)).thenReturn(true);
        when(vacancyApplicationLookup.get(vacancyApplicationId)).thenReturn(summary(VacancyType.SALARY));
        when(leaveApplications.findByVacancyApplicationIdAndLeaveDate(any(), any())).thenReturn(Optional.empty());

        LeaveApplicationView result = service().apply(vacancyApplicationId, LocalDate.of(2026, 12, 10));

        assertThat(result.status()).isEqualTo(LeaveApplicationStatus.PENDING);
        assertThat(result.elApplied()).isFalse();
    }

    // =================================================================================================
    // decide
    // =================================================================================================

    @Test
    void decide_whenNotFound_throwsResourceNotFound() {
        when(leaveApplications.findByIdForUpdate(any())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service().decide(UUID.randomUUID(), true, decidedByAdminId))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void decide_whenNotPending_throwsBusinessRuleException() {
        LeaveApplication application = new LeaveApplication(vacancyApplicationId, LocalDate.of(2026, 12, 10), clock.instant());
        application.reject(decidedByAdminId, clock.instant());
        when(leaveApplications.findByIdForUpdate(any())).thenReturn(Optional.of(application));

        assertThatThrownBy(() -> service().decide(UUID.randomUUID(), true, decidedByAdminId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("already been resolved");
    }

    @Test
    void decide_approved_salaryVacancyWithBalance_consumesOneDayAndMarksElApplied() {
        stubCommonLookups();
        LeaveApplication application = new LeaveApplication(vacancyApplicationId, LocalDate.of(2026, 12, 10), clock.instant());
        when(leaveApplications.findByIdForUpdate(any())).thenReturn(Optional.of(application));
        when(vacancyApplicationLookup.get(vacancyApplicationId)).thenReturn(summary(VacancyType.SALARY));
        WorkerElBalance balance = new WorkerElBalance(workerId, companyId);
        balance.setAccruedDays(new BigDecimal("5"));
        when(elBalances.findByWorkerIdAndCompanyIdForUpdate(workerId, companyId)).thenReturn(Optional.of(balance));
        when(elBalances.save(any())).thenAnswer(inv -> inv.getArgument(0));

        LeaveApplicationView result = service().decide(UUID.randomUUID(), true, decidedByAdminId);

        assertThat(result.status()).isEqualTo(LeaveApplicationStatus.APPROVED);
        assertThat(result.elApplied()).isTrue();
        assertThat(balance.getElDaysUsed()).isEqualByComparingTo("1");
        verify(elBalances).save(balance);
    }

    @Test
    void decide_approved_salaryVacancyNoBalanceRow_doesNotConsumeButStillApproved() {
        stubCommonLookups();
        LeaveApplication application = new LeaveApplication(vacancyApplicationId, LocalDate.of(2026, 12, 10), clock.instant());
        when(leaveApplications.findByIdForUpdate(any())).thenReturn(Optional.of(application));
        when(vacancyApplicationLookup.get(vacancyApplicationId)).thenReturn(summary(VacancyType.SALARY));
        when(elBalances.findByWorkerIdAndCompanyIdForUpdate(workerId, companyId)).thenReturn(Optional.empty());

        LeaveApplicationView result = service().decide(UUID.randomUUID(), true, decidedByAdminId);

        assertThat(result.status()).isEqualTo(LeaveApplicationStatus.APPROVED);
        assertThat(result.elApplied()).isFalse();
        verify(elBalances, never()).save(any());
    }

    @Test
    void decide_approved_salaryVacancyZeroBalance_doesNotConsume() {
        stubCommonLookups();
        LeaveApplication application = new LeaveApplication(vacancyApplicationId, LocalDate.of(2026, 12, 10), clock.instant());
        when(leaveApplications.findByIdForUpdate(any())).thenReturn(Optional.of(application));
        when(vacancyApplicationLookup.get(vacancyApplicationId)).thenReturn(summary(VacancyType.SALARY));
        when(elBalances.findByWorkerIdAndCompanyIdForUpdate(workerId, companyId)).thenReturn(Optional.of(new WorkerElBalance(workerId, companyId)));

        LeaveApplicationView result = service().decide(UUID.randomUUID(), true, decidedByAdminId);

        assertThat(result.elApplied()).isFalse();
        verify(elBalances, never()).save(any());
    }

    @Test
    void decide_approved_nonSalaryVacancy_doesNotConsumeEvenWithBalance() {
        stubCommonLookups();
        LeaveApplication application = new LeaveApplication(vacancyApplicationId, LocalDate.of(2026, 12, 10), clock.instant());
        when(leaveApplications.findByIdForUpdate(any())).thenReturn(Optional.of(application));
        when(vacancyApplicationLookup.get(vacancyApplicationId)).thenReturn(summary(VacancyType.DAILY));

        LeaveApplicationView result = service().decide(UUID.randomUUID(), true, decidedByAdminId);

        assertThat(result.status()).isEqualTo(LeaveApplicationStatus.APPROVED);
        assertThat(result.elApplied()).isFalse();
        verify(elBalances, never()).findByWorkerIdAndCompanyIdForUpdate(any(), any());
    }

    @Test
    void decide_rejected_doesNotConsumeEvenIfBalanceAvailable() {
        stubCommonLookups();
        LeaveApplication application = new LeaveApplication(vacancyApplicationId, LocalDate.of(2026, 12, 10), clock.instant());
        when(leaveApplications.findByIdForUpdate(any())).thenReturn(Optional.of(application));
        // toView always resolves the owning assignment to render the result (workerCode/workerName), even
        // on a rejection - this is the one real lookup call rejecting still makes; what rejecting must NOT
        // do is the SECOND lookup applyElIfEligible would make, asserted below via elBalances directly.
        when(vacancyApplicationLookup.get(vacancyApplicationId)).thenReturn(summary(VacancyType.SALARY));

        LeaveApplicationView result = service().decide(UUID.randomUUID(), false, decidedByAdminId);

        assertThat(result.status()).isEqualTo(LeaveApplicationStatus.REJECTED);
        assertThat(result.elApplied()).isFalse();
        verify(vacancyApplicationLookup, times(1)).get(vacancyApplicationId);
        verify(elBalances, never()).findByWorkerIdAndCompanyIdForUpdate(any(), any());
    }

    // =================================================================================================
    // resolveSilentApprovals
    // =================================================================================================

    @Test
    void resolveSilentApprovals_flipsPendingDueApplications_andAppliesElIfEligible() {
        stubCommonLookups();
        // The work list holds ids only (an unsaved entity has none yet, so the test picks one).
        UUID dueId = UUID.randomUUID();
        LeaveApplication due = new LeaveApplication(vacancyApplicationId, LocalDate.of(2026, 11, 30), clock.instant());
        when(leaveApplications.findPendingIdsDatedOnOrBefore(LocalDate.of(2026, 11, 30))).thenReturn(List.of(dueId));
        when(leaveApplications.findByIdForUpdate(dueId)).thenReturn(Optional.of(due));
        when(vacancyApplicationLookup.get(vacancyApplicationId)).thenReturn(summary(VacancyType.DAILY));

        int resolved = service().resolveSilentApprovals(LocalDate.of(2026, 11, 30));

        assertThat(resolved).isEqualTo(1);
        assertThat(due.getStatus()).isEqualTo(LeaveApplicationStatus.SILENTLY_APPROVED);
        verify(leaveApplications).save(due);
    }

    /**
     * The spec's "applied leave (unanswered) and EL balance at this company: auto-filled from EL, paid" (§7.6): a Salary
     * worker's silently approved day draws one EL day (review of step 1h-4: no test drew EL on a silent approval).
     */
    @Test
    void resolveSilentApprovals_salaryWithBalance_drawsOneElDay_andMarksTheApplicationElApplied() {
        stubCommonLookups();
        UUID dueId = UUID.randomUUID();
        LeaveApplication due = new LeaveApplication(vacancyApplicationId, LocalDate.of(2026, 11, 30), clock.instant());
        when(leaveApplications.findPendingIdsDatedOnOrBefore(LocalDate.of(2026, 11, 30))).thenReturn(List.of(dueId));
        when(leaveApplications.findByIdForUpdate(dueId)).thenReturn(Optional.of(due));
        when(vacancyApplicationLookup.get(vacancyApplicationId)).thenReturn(summary(VacancyType.SALARY));
        WorkerElBalance balance = new WorkerElBalance(workerId, companyId);
        balance.setAccruedDays(new BigDecimal("2"));
        when(elBalances.findByWorkerIdAndCompanyIdForUpdate(workerId, companyId)).thenReturn(Optional.of(balance));

        assertThat(service().resolveSilentApprovals(LocalDate.of(2026, 11, 30))).isEqualTo(1);

        assertThat(due.getStatus()).isEqualTo(LeaveApplicationStatus.SILENTLY_APPROVED);
        assertThat(due.isElApplied()).isTrue();
        assertThat(balance.availableDays()).isEqualByComparingTo("1");
        verify(elBalances).save(balance);
    }

    /** Less than one whole EL day left: nothing is drawn and the approval still goes through (it used to throw). */
    @Test
    void resolveSilentApprovals_salaryWithLessThanAWholeElDay_drawsNothing_andStillApproves() {
        stubCommonLookups();
        UUID dueId = UUID.randomUUID();
        LeaveApplication due = new LeaveApplication(vacancyApplicationId, LocalDate.of(2026, 11, 30), clock.instant());
        when(leaveApplications.findPendingIdsDatedOnOrBefore(LocalDate.of(2026, 11, 30))).thenReturn(List.of(dueId));
        when(leaveApplications.findByIdForUpdate(dueId)).thenReturn(Optional.of(due));
        when(vacancyApplicationLookup.get(vacancyApplicationId)).thenReturn(summary(VacancyType.SALARY));
        WorkerElBalance balance = new WorkerElBalance(workerId, companyId);
        balance.setAccruedDays(new BigDecimal("0.50"));
        when(elBalances.findByWorkerIdAndCompanyIdForUpdate(workerId, companyId)).thenReturn(Optional.of(balance));

        assertThat(service().resolveSilentApprovals(LocalDate.of(2026, 11, 30))).isEqualTo(1);

        assertThat(due.getStatus()).isEqualTo(LeaveApplicationStatus.SILENTLY_APPROVED);
        assertThat(due.isElApplied()).isFalse();
        assertThat(balance.availableDays()).isEqualByComparingTo("0.50");
        verify(elBalances, never()).save(any());
    }

    /** The worker came to work on the leave day after all: the day isn't an absence, so no EL is drawn. */
    @Test
    void resolveSilentApprovals_salary_onADayTheWorkerWorked_drawsNoEl() {
        stubCommonLookups();
        UUID dueId = UUID.randomUUID();
        LeaveApplication due = new LeaveApplication(vacancyApplicationId, LocalDate.of(2026, 11, 30), clock.instant());
        when(leaveApplications.findPendingIdsDatedOnOrBefore(LocalDate.of(2026, 11, 30))).thenReturn(List.of(dueId));
        when(leaveApplications.findByIdForUpdate(dueId)).thenReturn(Optional.of(due));
        when(vacancyApplicationLookup.get(vacancyApplicationId)).thenReturn(summary(VacancyType.SALARY));
        Attendance worked = mock(Attendance.class);
        when(worked.getStatus()).thenReturn(AttendanceStatus.PRESENT);
        when(attendances.findByVacancyApplicationIdAndAttendanceDate(vacancyApplicationId, LocalDate.of(2026, 11, 30)))
                .thenReturn(Optional.of(worked));

        assertThat(service().resolveSilentApprovals(LocalDate.of(2026, 11, 30))).isEqualTo(1);

        assertThat(due.getStatus()).isEqualTo(LeaveApplicationStatus.SILENTLY_APPROVED);
        assertThat(due.isElApplied()).isFalse();
        verify(elBalances, never()).findByWorkerIdAndCompanyIdForUpdate(any(), any());
    }

    /**
     * A week-off is no working day: Salary already pays it as a day off, so a leave on it is approved but draws no EL
     * (else the worker would lose an EL day for a day paid anyway).
     */
    @Test
    void resolveSilentApprovals_salary_onAWeekOff_drawsNoEl() {
        stubCommonLookups();
        UUID dueId = UUID.randomUUID();
        LocalDate weekOff = LocalDate.of(2026, 11, 30);
        LeaveApplication due = new LeaveApplication(vacancyApplicationId, weekOff, clock.instant());
        when(leaveApplications.findPendingIdsDatedOnOrBefore(weekOff)).thenReturn(List.of(dueId));
        when(leaveApplications.findByIdForUpdate(dueId)).thenReturn(Optional.of(due));
        when(vacancyApplicationLookup.get(vacancyApplicationId)).thenReturn(new VacancyAssignmentSummary(
                vacancyApplicationId, vacancyId, workerId, companyId, true, Instant.EPOCH, VacancyType.SALARY,
                LocalTime.of(9, 0), LocalTime.of(18, 0), Set.of(weekOff.getDayOfWeek()), new BigDecimal("100.00"),
                false, null, null, null, false, false, null, null, null, null, null, null, 0, false, null));

        assertThat(service().resolveSilentApprovals(weekOff)).isEqualTo(1);

        assertThat(due.getStatus()).isEqualTo(LeaveApplicationStatus.SILENTLY_APPROVED);
        assertThat(due.isElApplied()).isFalse();
        verify(elBalances, never()).findByWorkerIdAndCompanyIdForUpdate(any(), any());
    }

    /** A leave date after the assignment ended is no working day: approved, but no EL is drawn for it. */
    @Test
    void resolveSilentApprovals_salary_forADateAfterTheAssignmentEnded_drawsNoEl() {
        stubCommonLookups();
        UUID dueId = UUID.randomUUID();
        LeaveApplication due = new LeaveApplication(vacancyApplicationId, LocalDate.of(2026, 11, 30), clock.instant());
        when(leaveApplications.findPendingIdsDatedOnOrBefore(LocalDate.of(2026, 11, 30))).thenReturn(List.of(dueId));
        when(leaveApplications.findByIdForUpdate(dueId)).thenReturn(Optional.of(due));
        when(vacancyApplicationLookup.get(vacancyApplicationId)).thenReturn(
                endedSalarySummary(Instant.parse("2026-11-25T12:00:00Z"), AssignmentEndedReason.COMPANY_REMOVAL));

        assertThat(service().resolveSilentApprovals(LocalDate.of(2026, 11, 30))).isEqualTo(1);

        assertThat(due.getStatus()).isEqualTo(LeaveApplicationStatus.SILENTLY_APPROVED);
        assertThat(due.isElApplied()).isFalse();
        verify(elBalances, never()).findByWorkerIdAndCompanyIdForUpdate(any(), any());
    }

    @Test
    void resolveSilentApprovals_skipsAlreadyDecidedConcurrently() {
        UUID dueId = UUID.randomUUID();
        when(leaveApplications.findPendingIdsDatedOnOrBefore(any())).thenReturn(List.of(dueId));
        // Re-read under lock shows it was already decided (e.g. an admin's explicit decide() won the race).
        LeaveApplication alreadyApproved = new LeaveApplication(vacancyApplicationId, LocalDate.of(2026, 11, 30), clock.instant());
        alreadyApproved.approve(decidedByAdminId, clock.instant());
        when(leaveApplications.findByIdForUpdate(dueId)).thenReturn(Optional.of(alreadyApproved));

        int resolved = service().resolveSilentApprovals(LocalDate.of(2026, 11, 30));

        assertThat(resolved).isZero();
        verify(leaveApplications, never()).save(any());
    }

    @Test
    void resolveSilentApprovals_oneFailingApplication_isLogged_andTheOthersStillGoThrough() {
        stubCommonLookups();
        UUID broken = UUID.randomUUID();
        UUID dueId = UUID.randomUUID();
        LeaveApplication due = new LeaveApplication(vacancyApplicationId, LocalDate.of(2026, 11, 29), clock.instant());
        when(leaveApplications.findPendingIdsDatedOnOrBefore(LocalDate.of(2026, 11, 30)))
                .thenReturn(List.of(broken, dueId));
        when(leaveApplications.findByIdForUpdate(broken)).thenThrow(new IllegalStateException("database hiccup"));
        when(leaveApplications.findByIdForUpdate(dueId)).thenReturn(Optional.of(due));
        when(vacancyApplicationLookup.get(vacancyApplicationId)).thenReturn(summary(VacancyType.DAILY));

        int resolved = service().resolveSilentApprovals(LocalDate.of(2026, 11, 30));

        assertThat(resolved).isEqualTo(1);
        assertThat(due.getStatus()).isEqualTo(LeaveApplicationStatus.SILENTLY_APPROVED);
    }

    // =================================================================================================
    // hasApprovedOrPendingLeave / isElCovered
    // =================================================================================================

    @Test
    void hasApprovedOrPendingLeave_delegatesToRepositoryStatusNotRejected() {
        when(leaveApplications.existsByVacancyApplicationIdAndLeaveDateAndStatusNot(
                vacancyApplicationId, LocalDate.of(2026, 12, 10), LeaveApplicationStatus.REJECTED)).thenReturn(true);

        assertThat(service().hasApprovedOrPendingLeave(vacancyApplicationId, LocalDate.of(2026, 12, 10))).isTrue();
    }

    @Test
    void isElCovered_trueOnlyWhenElApplied() {
        LeaveApplication application = new LeaveApplication(vacancyApplicationId, LocalDate.of(2026, 12, 10), clock.instant());
        application.approve(decidedByAdminId, clock.instant());
        application.markElApplied();
        when(leaveApplications.findByVacancyApplicationIdAndLeaveDate(vacancyApplicationId, LocalDate.of(2026, 12, 10)))
                .thenReturn(Optional.of(application));

        assertThat(service().isElCovered(vacancyApplicationId, LocalDate.of(2026, 12, 10))).isTrue();
    }

    @Test
    void isElCovered_falseWhenNoApplicationExists() {
        when(leaveApplications.findByVacancyApplicationIdAndLeaveDate(any(), any())).thenReturn(Optional.empty());

        assertThat(service().isElCovered(vacancyApplicationId, LocalDate.of(2026, 12, 10))).isFalse();
    }

    // =================================================================================================
    // Festivals (payroll redesign step 2f, plan §18 AY-6)
    // =================================================================================================

    /** An approved Salary leave application on {@code date}, its Earned Leave drawn or not. */
    private LeaveApplication approvedLeave(UUID id, LocalDate date, boolean elApplied) {
        LeaveApplication application = new LeaveApplication(vacancyApplicationId, date, clock.instant());
        application.approve(decidedByAdminId, clock.instant());
        if (elApplied) {
            application.markElApplied();
        }
        when(leaveApplications.findByIdForUpdate(id)).thenReturn(Optional.of(application));
        return application;
    }

    @Test
    void applyEl_onAFestival_drawsNoEl_becauseTheFestivalPaysTheDay() {
        stubCommonLookups();
        UUID dueId = UUID.randomUUID();
        LocalDate diwali = LocalDate.of(2026, 11, 30);
        festivalOn(diwali);
        LeaveApplication due = new LeaveApplication(vacancyApplicationId, diwali, clock.instant());
        when(leaveApplications.findPendingIdsDatedOnOrBefore(diwali)).thenReturn(List.of(dueId));
        when(leaveApplications.findByIdForUpdate(dueId)).thenReturn(Optional.of(due));
        when(vacancyApplicationLookup.get(vacancyApplicationId)).thenReturn(summary(VacancyType.SALARY));

        assertThat(service().resolveSilentApprovals(diwali)).isEqualTo(1);

        assertThat(due.isElApplied()).isFalse();
        assertThat(due.isElWithheldForFestival()).as("drawn if the day stops being a festival").isTrue();
        verify(elBalances, never()).findByWorkerIdAndCompanyIdForUpdate(any(), any());
    }

    @Test
    void recheck_aLeaveDayThatBecameAFestival_givesItsEarnedLeaveBack() {
        stubCommonLookups();
        LocalDate diwali = LocalDate.of(2026, 12, 10);
        festivalOn(diwali);
        UUID id = UUID.randomUUID();
        LeaveApplication application = approvedLeave(id, diwali, true);
        when(leaveApplications.findIdsOnDatesForFestivalCheck(Set.of(diwali))).thenReturn(List.of(id));
        when(vacancyApplicationLookup.get(vacancyApplicationId)).thenReturn(summary(VacancyType.SALARY));
        WorkerElBalance balance = new WorkerElBalance(workerId, companyId);
        balance.setAccruedDays(new BigDecimal("2"));
        balance.consume(BigDecimal.ONE);
        when(elBalances.findByWorkerIdAndCompanyIdForUpdate(workerId, companyId)).thenReturn(Optional.of(balance));

        assertThat(service().recheckEarnedLeaveOnFestivalDates(companyId, Set.of(diwali))).isEqualTo(1);

        assertThat(application.isElApplied()).isFalse();
        assertThat(application.isElWithheldForFestival()).isTrue();
        assertThat(balance.availableDays()).isEqualByComparingTo("2");
        verify(elBalances).save(balance);
        verify(leaveApplications).save(application);

        // Run again: nothing left to give back.
        assertThat(service().recheckEarnedLeaveOnFestivalDates(companyId, Set.of(diwali))).isZero();
        assertThat(balance.availableDays()).isEqualByComparingTo("2");
    }

    @Test
    void recheck_aLeaveDayWhoseFestivalWasDeleted_drawsItsEarnedLeaveAgain_whenTheBalanceAllows() {
        stubCommonLookups();
        LocalDate formerFestival = LocalDate.of(2026, 12, 10);
        UUID id = UUID.randomUUID();
        LeaveApplication application = approvedLeave(id, formerFestival, false);
        application.withholdElForFestival();
        when(leaveApplications.findIdsOnDatesForFestivalCheck(Set.of(formerFestival))).thenReturn(List.of(id));
        when(vacancyApplicationLookup.get(vacancyApplicationId)).thenReturn(summary(VacancyType.SALARY));
        WorkerElBalance balance = new WorkerElBalance(workerId, companyId);
        balance.setAccruedDays(new BigDecimal("1"));
        when(elBalances.findByWorkerIdAndCompanyIdForUpdate(workerId, companyId)).thenReturn(Optional.of(balance));

        assertThat(service().recheckEarnedLeaveOnFestivalDates(companyId, Set.of(formerFestival))).isEqualTo(1);

        assertThat(application.isElApplied()).isTrue();
        assertThat(application.isElWithheldForFestival()).isFalse();
        assertThat(balance.availableDays()).isEqualByComparingTo("0");
    }

    @Test
    void recheck_withNoBalance_leavesTheDayUnpaidLeave_andSettlesTheHold() {
        stubCommonLookups();
        LocalDate formerFestival = LocalDate.of(2026, 12, 10);
        UUID id = UUID.randomUUID();
        LeaveApplication application = approvedLeave(id, formerFestival, false);
        application.withholdElForFestival();
        when(leaveApplications.findIdsOnDatesForFestivalCheck(Set.of(formerFestival))).thenReturn(List.of(id));
        when(vacancyApplicationLookup.get(vacancyApplicationId)).thenReturn(summary(VacancyType.SALARY));

        assertThat(service().recheckEarnedLeaveOnFestivalDates(companyId, Set.of(formerFestival))).isEqualTo(1);
        assertThat(application.isElApplied()).isFalse();
        assertThat(application.isElWithheldForFestival()).as("stays unpaid (excused) leave, AY-6").isFalse();

        // Run again, now with balance: the hold was settled, so nothing is drawn.
        WorkerElBalance balance = new WorkerElBalance(workerId, companyId);
        balance.setAccruedDays(new BigDecimal("3"));
        when(elBalances.findByWorkerIdAndCompanyIdForUpdate(workerId, companyId)).thenReturn(Optional.of(balance));
        assertThat(service().recheckEarnedLeaveOnFestivalDates(companyId, Set.of(formerFestival))).isZero();
        assertThat(application.isElApplied()).isFalse();
    }

    @Test
    void recheck_neverDrawsForLeaveLeftUnpaidForWantOfBalance_thatNoFestivalHeldBack() {
        // Review finding M2/D1 (AY-26): a festival change on the date must not draw EL for leave it never touched.
        stubCommonLookups();
        LocalDate date = LocalDate.of(2026, 12, 10);
        UUID id = UUID.randomUUID();
        LeaveApplication application = approvedLeave(id, date, false);
        when(leaveApplications.findIdsOnDatesForFestivalCheck(Set.of(date))).thenReturn(List.of(id));
        when(vacancyApplicationLookup.get(vacancyApplicationId)).thenReturn(summary(VacancyType.SALARY));
        WorkerElBalance balance = new WorkerElBalance(workerId, companyId);
        balance.setAccruedDays(new BigDecimal("3"));
        when(elBalances.findByWorkerIdAndCompanyIdForUpdate(workerId, companyId)).thenReturn(Optional.of(balance));

        assertThat(service().recheckEarnedLeaveOnFestivalDates(companyId, Set.of(date))).isZero();

        assertThat(application.isElApplied()).isFalse();
        assertThat(balance.availableDays()).isEqualByComparingTo("3");
        verify(leaveApplications, never()).save(application);
    }

    @Test
    void recheck_locksAPendingApplicationToo_andLeavesItAloneWhileItIsStillPending() {
        // Review finding D2 (AY-26): pending ones are listed and locked, so a decision being made while the festival was
        // saved is waited for; one still pending once locked has drawn nothing and is left alone.
        stubCommonLookups();
        LocalDate diwali = LocalDate.of(2026, 12, 10);
        festivalOn(diwali);
        UUID id = UUID.randomUUID();
        LeaveApplication pending = new LeaveApplication(vacancyApplicationId, diwali, clock.instant());
        when(leaveApplications.findByIdForUpdate(id)).thenReturn(Optional.of(pending));
        when(leaveApplications.findIdsOnDatesForFestivalCheck(Set.of(diwali))).thenReturn(List.of(id));

        assertThat(service().recheckEarnedLeaveOnFestivalDates(companyId, Set.of(diwali))).isZero();

        verify(leaveApplications).findByIdForUpdate(id);
        assertThat(pending.isElApplied()).isFalse();
        verify(leaveApplications, never()).save(pending);
    }

    @Test
    void recheck_leavesOtherCompaniesAndNonSalaryLeaveAlone() {
        stubCommonLookups();
        LocalDate diwali = LocalDate.of(2026, 12, 10);
        festivalOn(diwali);
        UUID id = UUID.randomUUID();
        LeaveApplication application = approvedLeave(id, diwali, true);
        when(leaveApplications.findIdsOnDatesForFestivalCheck(Set.of(diwali))).thenReturn(List.of(id));
        when(vacancyApplicationLookup.get(vacancyApplicationId)).thenReturn(summary(VacancyType.SALARY));

        assertThat(service().recheckEarnedLeaveOnFestivalDates(UUID.randomUUID(), Set.of(diwali))).isZero();
        when(vacancyApplicationLookup.get(vacancyApplicationId)).thenReturn(summary(VacancyType.DAILY));
        assertThat(service().recheckEarnedLeaveOnFestivalDates(companyId, Set.of(diwali))).isZero();

        assertThat(application.isElApplied()).isTrue();
        verify(elBalances, never()).findByWorkerIdAndCompanyIdForUpdate(any(), any());
    }
}
