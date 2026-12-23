package in.anytimework.atwbackend.vacancy.application.lookup;

import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.vacancy.application.VacancyRefillSignalService;
import in.anytimework.atwbackend.vacancy.domain.AssignmentEndedReason;
import in.anytimework.atwbackend.vacancy.domain.PayoutFrequency;
import in.anytimework.atwbackend.vacancy.domain.Vacancy;
import in.anytimework.atwbackend.vacancy.domain.VacancyApplication;
import in.anytimework.atwbackend.vacancy.domain.VacancyApplicationRepository;
import in.anytimework.atwbackend.vacancy.domain.VacancyApplicationStatus;
import in.anytimework.atwbackend.vacancy.domain.VacancyRepository;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * Pure unit tests (no Spring context, no DB) for {@link VacancyAssignmentLookupServiceImpl#endAssignment} -
 * specifically this phase's new wiring into {@link VacancyRefillSignalService#triggerIfEligible}, the
 * single entry point BOTH the attendance module's system-driven endings AND
 * {@code VacancyService.update}'s end-date-extension overlap check call through (see that method's own
 * Javadoc).
 *
 * <p>Payroll redesign step 1f: also {@link VacancyAssignmentLookupServiceImpl#markPayrollSettled} (finished = ended
 * or the vacancy's end date has passed; refuses an unfinished assignment; a repeat call is a no-op; the vacancy row is
 * locked before the application is read), the sweep's work list ({@code findAssignmentIdsToSweep}) and the summary
 * fields the sweep reads (vacancy start date, how and when the assignment ended, the lunch break).</p>
 *
 * <p>Plan §18 AO-Q3: {@code endAssignment} publishes {@link VacancyAssignmentEndedEvent} as its last step, with the
 * instant it recorded, and nothing when it is refused; {@code isActive} asks the database every time.</p>
 *
 * <p>Payroll redesign step 1h-3 (plan §18 AP-1): the summary carries when payroll settled the assignment
 * ({@code payrollSettledAt}), so attendance can refuse edits on a settled assignment.</p>
 */
class VacancyAssignmentLookupServiceImplTest {

    private final VacancyApplicationRepository applications = mock(VacancyApplicationRepository.class);
    private final VacancyRepository vacancies = mock(VacancyRepository.class);
    private final VacancyRefillSignalService refillSignalService = mock(VacancyRefillSignalService.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-11-27T06:00:00Z"), ZoneOffset.UTC);

    private final UUID vacancyId = UUID.randomUUID();
    private final UUID workerId = UUID.randomUUID();
    private final UUID applicationId = UUID.randomUUID();

    private VacancyAssignmentLookupServiceImpl service() {
        return new VacancyAssignmentLookupServiceImpl(applications, vacancies, refillSignalService, events, clock);
    }

    private Vacancy aPublishedVacancy() {
        Vacancy vacancy = new Vacancy("VAC0000001", UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), VacancyType.DAILY,
                5, new BigDecimal("600.00"), LocalDate.of(2026, 11, 1), LocalDate.of(2026, 12, 31),
                LocalTime.of(9, 0), LocalTime.of(17, 0), 30, true, false,
                new String[]{"SUNDAY"}, false, PayoutFrequency.DAILY, List.of(),
                false, null, null, false, true, null);
        vacancy.incrementHeadcountFilled();
        vacancy.publish(clock.instant());
        return vacancy;
    }

    @Test
    void endAssignment_happyPath_decrementsHeadcountAndTriggersRefillSignalWithTheGivenReason() {
        Vacancy vacancy = aPublishedVacancy();
        when(vacancies.findByIdForUpdate(vacancyId)).thenReturn(Optional.of(vacancy));
        when(vacancies.save(any())).thenAnswer(inv -> inv.getArgument(0));
        VacancyApplication application = new VacancyApplication(vacancyId, workerId, UUID.randomUUID(), clock.instant());
        when(applications.findByVacancyIdAndWorkerIdAndStatusAndAssignmentEndedAtIsNull(
                vacancyId, workerId, VacancyApplicationStatus.ACCEPTED)).thenReturn(Optional.of(application));
        when(applications.save(any())).thenAnswer(inv -> inv.getArgument(0));

        service().endAssignment(vacancyId, workerId, AssignmentEndedReason.AUTO_EXIT_ABSENCE);

        verify(refillSignalService).triggerIfEligible(vacancy, AssignmentEndedReason.AUTO_EXIT_ABSENCE);
    }

    @Test
    void endAssignment_extensionConflictReason_isPassedThroughVerbatim() {
        // VacancyService.update's own overlap check calls through this exact same entry point.
        Vacancy vacancy = aPublishedVacancy();
        when(vacancies.findByIdForUpdate(vacancyId)).thenReturn(Optional.of(vacancy));
        when(vacancies.save(any())).thenAnswer(inv -> inv.getArgument(0));
        VacancyApplication application = new VacancyApplication(vacancyId, workerId, UUID.randomUUID(), clock.instant());
        when(applications.findByVacancyIdAndWorkerIdAndStatusAndAssignmentEndedAtIsNull(
                vacancyId, workerId, VacancyApplicationStatus.ACCEPTED)).thenReturn(Optional.of(application));
        when(applications.save(any())).thenAnswer(inv -> inv.getArgument(0));

        service().endAssignment(vacancyId, workerId, AssignmentEndedReason.EXTENSION_CONFLICT);

        verify(refillSignalService).triggerIfEligible(vacancy, AssignmentEndedReason.EXTENSION_CONFLICT);
    }

    @Test
    void endAssignment_noCurrentlyActiveAssignment_throwsBusinessRuleException_neverTouchesRefillSignal() {
        Vacancy vacancy = aPublishedVacancy();
        when(vacancies.findByIdForUpdate(vacancyId)).thenReturn(Optional.of(vacancy));
        // Default Mockito answer for an unstubbed Optional-returning method is Optional.empty().

        assertThatThrownBy(() -> service().endAssignment(vacancyId, workerId, AssignmentEndedReason.DAY1_NO_SHOW))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("no currently-active assignment");
        verify(applications, never()).save(any());
        verifyNoInteractions(refillSignalService);
    }

    // ---- plan §18 AO-Q3: the ending event, and the fresh "still active?" read ----

    @Test
    void endAssignment_publishesTheEndedEvent_asItsLastStep_withTheInstantItRecorded() {
        Vacancy vacancy = aPublishedVacancy();
        when(vacancies.findByIdForUpdate(vacancyId)).thenReturn(Optional.of(vacancy));
        when(vacancies.save(any())).thenAnswer(inv -> inv.getArgument(0));
        VacancyApplication application = acceptedAssignment();
        when(applications.findByVacancyIdAndWorkerIdAndStatusAndAssignmentEndedAtIsNull(
                vacancyId, workerId, VacancyApplicationStatus.ACCEPTED)).thenReturn(Optional.of(application));
        when(applications.save(any())).thenAnswer(inv -> inv.getArgument(0));

        service().endAssignment(vacancyId, workerId, AssignmentEndedReason.EXTENSION_CONFLICT);

        assertThat(application.getAssignmentEndedAt()).isEqualTo(clock.instant());
        VacancyAssignmentEndedEvent expected = new VacancyAssignmentEndedEvent(applicationId,
                AssignmentEndedReason.EXTENSION_CONFLICT, clock.instant());
        InOrder order = inOrder(applications, vacancies, refillSignalService, events);
        order.verify(applications).save(application);
        order.verify(vacancies).save(vacancy);
        order.verify(refillSignalService).triggerIfEligible(vacancy, AssignmentEndedReason.EXTENSION_CONFLICT);
        order.verify(events).publishEvent(expected);
        verifyNoMoreInteractions(events);
    }

    @Test
    void endAssignment_refused_publishesNoEvent() {
        // No active assignment on the vacancy: refused before anything is recorded.
        when(vacancies.findByIdForUpdate(vacancyId)).thenReturn(Optional.of(aPublishedVacancy()));
        assertThatThrownBy(() -> service().endAssignment(vacancyId, workerId, AssignmentEndedReason.AUTO_EXIT_ABSENCE))
                .isInstanceOf(BusinessRuleException.class);
        // An unknown vacancy: refused at the lock.
        UUID unknownVacancyId = UUID.randomUUID();
        assertThatThrownBy(() -> service().endAssignment(unknownVacancyId, workerId, AssignmentEndedReason.AUTO_EXIT_ABSENCE))
                .isInstanceOf(ResourceNotFoundException.class);

        verifyNoInteractions(events);
    }

    @Test
    void isActive_asksTheDatabaseForAnAcceptedAssignmentThatHasNotEnded_neverAnEntityAlreadyLoaded() {
        when(applications.existsByIdAndStatusAndAssignmentEndedAtIsNull(applicationId, VacancyApplicationStatus.ACCEPTED))
                .thenReturn(true);
        UUID endedOrUnknownId = UUID.randomUUID(); // the query finds no such active row

        assertThat(service().isActive(applicationId)).isTrue();
        assertThat(service().isActive(endedOrUnknownId)).isFalse();
        verify(applications).existsByIdAndStatusAndAssignmentEndedAtIsNull(endedOrUnknownId,
                VacancyApplicationStatus.ACCEPTED);
        verify(applications, never()).findById(any());
    }

    // ---- payroll redesign step 1f: the payroll sweep's work list, its "settled" marker, and the summary fields ----

    /** A vacancy with the given dates and lunch; everything else as in {@link #aPublishedVacancy()}. */
    private static Vacancy vacancy(LocalDate startDate, LocalDate endDate, int lunchDurationMinutes, boolean lunchPaid) {
        return new Vacancy("VAC0000002", UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), VacancyType.DAILY,
                5, new BigDecimal("600.00"), startDate, endDate,
                LocalTime.of(9, 0), LocalTime.of(17, 0), lunchDurationMinutes, lunchPaid, false,
                new String[]{"SUNDAY"}, false, PayoutFrequency.DAILY, List.of(),
                false, null, null, false, true, null);
    }

    /** A vacancy (start 2026-10-01) ending on {@code endDate}. The test clock's today is 2026-11-27. */
    private static Vacancy vacancyEndingOn(LocalDate endDate) {
        return vacancy(LocalDate.of(2026, 10, 1), endDate, 30, true);
    }

    /** An admin's direct assignment (ACCEPTED, still active) with the id {@link #applicationId}. */
    private VacancyApplication acceptedAssignment() {
        VacancyApplication application = new VacancyApplication(vacancyId, workerId, UUID.randomUUID(),
                Instant.parse("2026-10-01T03:30:00Z"));
        ReflectionTestUtils.setField(application, "id", applicationId);
        return application;
    }

    private void stubSettleReads(VacancyApplication application, Vacancy vacancy) {
        when(applications.findVacancyIdById(applicationId)).thenReturn(Optional.of(vacancyId));
        when(vacancies.findByIdForUpdate(vacancyId)).thenReturn(Optional.of(vacancy));
        when(applications.findById(applicationId)).thenReturn(Optional.of(application));
        when(applications.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void markPayrollSettled_endedAssignment_setsTheMarkerToNow_afterLockingTheVacancyRow() {
        VacancyApplication application = acceptedAssignment();
        application.recordAttendanceDrivenEnd(Instant.parse("2026-11-20T10:00:00Z"), AssignmentEndedReason.AUTO_EXIT_ABSENCE);
        stubSettleReads(application, vacancyEndingOn(LocalDate.of(2026, 12, 31))); // the vacancy itself still runs

        assertThat(service().markPayrollSettled(applicationId, LocalDate.of(2026, 12, 31))).isTrue();

        assertThat(application.getPayrollSettledAt()).isEqualTo(clock.instant());
        InOrder order = inOrder(applications, vacancies);
        order.verify(applications).findVacancyIdById(applicationId);
        order.verify(vacancies).findByIdForUpdate(vacancyId);
        order.verify(applications).findById(applicationId); // loaded only once the lock is held
        order.verify(applications).save(application);
    }

    @Test
    void markPayrollSettled_vacancyEndDatePassed_setsTheMarker_thoughTheAssignmentNeverEnded() {
        // A vacancy reaching its end date finishes its assignments for payroll without ending them.
        VacancyApplication application = acceptedAssignment();
        stubSettleReads(application, vacancyEndingOn(LocalDate.of(2026, 11, 26))); // yesterday

        assertThat(service().markPayrollSettled(applicationId, LocalDate.of(2026, 11, 26))).isTrue();

        assertThat(application.getPayrollSettledAt()).isEqualTo(clock.instant());
        assertThat(application.getAssignmentEndedAt()).isNull();
        verify(applications).save(application);
    }

    @Test
    void markPayrollSettled_notEndedAndVacancyEndsToday_isNotFinished_throwsIllegalState_andSavesNothing() {
        // Today is still a working day of the vacancy, so the assignment is not finished yet.
        VacancyApplication application = acceptedAssignment();
        stubSettleReads(application, vacancyEndingOn(LocalDate.of(2026, 11, 27)));

        assertThatThrownBy(() -> service().markPayrollSettled(applicationId, LocalDate.of(2026, 11, 27)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not finished");
        assertThat(application.getPayrollSettledAt()).isNull();
        verify(applications, never()).save(any());
    }

    @Test
    void markPayrollSettled_alreadySettled_isANoOp() {
        VacancyApplication application = acceptedAssignment();
        Instant firstSettledAt = Instant.parse("2026-11-25T01:00:00Z");
        application.markPayrollSettled(firstSettledAt);
        stubSettleReads(application, vacancyEndingOn(LocalDate.of(2026, 11, 20)));

        assertThat(service().markPayrollSettled(applicationId, LocalDate.of(2026, 11, 20))).isTrue();

        assertThat(application.getPayrollSettledAt()).isEqualTo(firstSettledAt);
        verify(applications, never()).save(any());
    }

    @Test
    void markPayrollSettled_vacancyEndDateChangedSinceTheSweepReadIt_settlesNothing_andReturnsFalse() {
        // The sweep walked to 20 Nov, but an admin moved the end date to 24 Nov (still past) meanwhile: the days up to
        // 24 Nov aren't credited yet, so the assignment must stay on the work list for the next sweep.
        VacancyApplication application = acceptedAssignment();
        stubSettleReads(application, vacancyEndingOn(LocalDate.of(2026, 11, 24)));

        assertThat(service().markPayrollSettled(applicationId, LocalDate.of(2026, 11, 20))).isFalse();

        assertThat(application.getPayrollSettledAt()).isNull();
        verify(applications, never()).save(any());
    }

    @Test
    void markPayrollSettled_notAnAcceptedAssignment_throwsIllegalState_andSavesNothing() {
        VacancyApplication pending = new VacancyApplication(vacancyId, workerId); // a worker's own, still PENDING
        ReflectionTestUtils.setField(pending, "id", applicationId);
        stubSettleReads(pending, vacancyEndingOn(LocalDate.of(2026, 11, 20)));

        assertThatThrownBy(() -> service().markPayrollSettled(applicationId, LocalDate.of(2026, 11, 20)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not an accepted assignment");
        assertThat(pending.getPayrollSettledAt()).isNull();
        verify(applications, never()).save(any());
    }

    @Test
    void markPayrollSettled_unknownApplication_throwsResourceNotFound_andLocksNothing() {
        when(applications.findVacancyIdById(applicationId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service().markPayrollSettled(applicationId, LocalDate.of(2026, 11, 20)))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(vacancies, never()).findByIdForUpdate(any());
        verify(applications, never()).save(any());
    }

    @Test
    void findAssignmentIdsToSweep_returnsTheRepositorysWorkList_inItsOrder() {
        UUID first = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID second = UUID.fromString("00000000-0000-0000-0000-000000000002");
        when(applications.findIdsToSweep()).thenReturn(List.of(first, second));

        assertThat(service().findAssignmentIdsToSweep()).containsExactly(first, second);
        verify(applications, never()).findIdsByStatusAndAssignmentEndedAtIsNull(any());
    }

    @Test
    void get_fillsTheFieldsThePayrollSweepNeeds() {
        Vacancy vacancy = vacancy(LocalDate.of(2026, 10, 5), LocalDate.of(2026, 12, 31), 45, false);
        VacancyApplication application = acceptedAssignment();
        Instant endedAt = Instant.parse("2026-10-05T12:00:00Z");
        application.recordAttendanceDrivenEnd(endedAt, AssignmentEndedReason.DAY1_NO_SHOW);
        when(applications.findById(applicationId)).thenReturn(Optional.of(application));
        when(vacancies.findById(vacancyId)).thenReturn(Optional.of(vacancy));

        VacancyAssignmentSummary summary = service().get(applicationId);

        assertThat(summary.vacancyStartDate()).isEqualTo(LocalDate.of(2026, 10, 5));
        assertThat(summary.vacancyEndDate()).isEqualTo(LocalDate.of(2026, 12, 31));
        assertThat(summary.assignmentEndedAt()).isEqualTo(endedAt);
        assertThat(summary.assignmentEndedReason()).isEqualTo(AssignmentEndedReason.DAY1_NO_SHOW);
        assertThat(summary.lunchDurationMinutes()).isEqualTo(45);
        assertThat(summary.lunchPaid()).isFalse();
        assertThat(summary.active()).isFalse();
    }

    @Test
    void getAll_activeAssignment_hasNoEndFields_andCarriesTheLunch() {
        Vacancy vacancy = vacancy(LocalDate.of(2026, 10, 5), LocalDate.of(2026, 12, 31), 30, true);
        ReflectionTestUtils.setField(vacancy, "id", vacancyId);
        VacancyApplication application = acceptedAssignment();
        when(applications.findAllById(List.of(applicationId))).thenReturn(List.of(application));
        when(vacancies.findAllById(List.of(vacancyId))).thenReturn(List.of(vacancy));

        Map<UUID, VacancyAssignmentSummary> summaries = service().getAll(List.of(applicationId));

        VacancyAssignmentSummary summary = summaries.get(applicationId);
        assertThat(summary.active()).isTrue();
        assertThat(summary.vacancyStartDate()).isEqualTo(LocalDate.of(2026, 10, 5));
        assertThat(summary.assignmentEndedAt()).isNull();
        assertThat(summary.assignmentEndedReason()).isNull();
        assertThat(summary.lunchDurationMinutes()).isEqualTo(30);
        assertThat(summary.lunchPaid()).isTrue();
        assertThat(summary.payrollSettledAt()).isNull();
    }

    @Test
    void getAndGetAll_carryWhenPayrollSettledTheAssignment() {
        Vacancy vacancy = vacancy(LocalDate.of(2026, 10, 5), LocalDate.of(2026, 11, 20), 30, true);
        ReflectionTestUtils.setField(vacancy, "id", vacancyId);
        VacancyApplication application = acceptedAssignment();
        Instant settledAt = Instant.parse("2026-11-22T20:30:00Z");
        application.markPayrollSettled(settledAt);
        when(applications.findById(applicationId)).thenReturn(Optional.of(application));
        when(vacancies.findById(vacancyId)).thenReturn(Optional.of(vacancy));
        when(applications.findAllById(List.of(applicationId))).thenReturn(List.of(application));
        when(vacancies.findAllById(List.of(vacancyId))).thenReturn(List.of(vacancy));

        assertThat(service().get(applicationId).payrollSettledAt()).isEqualTo(settledAt);
        assertThat(service().getAll(List.of(applicationId)).get(applicationId).payrollSettledAt()).isEqualTo(settledAt);

        // An end-date extension clears the marker (VacancyService.update): the summary then says "not settled".
        application.clearPayrollSettled();
        assertThat(service().get(applicationId).payrollSettledAt()).isNull();
    }
}
