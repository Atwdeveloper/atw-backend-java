package in.anytimework.atwbackend.vacancy.application;

import in.anytimework.atwbackend.identity.application.lookup.AdminActorLookupService;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import in.anytimework.atwbackend.vacancy.domain.AssignmentEndedReason;
import in.anytimework.atwbackend.vacancy.domain.PayoutFrequency;
import in.anytimework.atwbackend.vacancy.domain.Vacancy;
import in.anytimework.atwbackend.vacancy.domain.VacancyApplication;
import in.anytimework.atwbackend.vacancy.domain.VacancyApplicationRepository;
import in.anytimework.atwbackend.vacancy.domain.VacancyApplicationStatus;
import in.anytimework.atwbackend.vacancy.domain.VacancyRepository;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import in.anytimework.atwbackend.vacancy.domain.WorkerRemovalReason;
import in.anytimework.atwbackend.worker.application.lookup.WorkerLookupService;
import in.anytimework.atwbackend.worker.application.lookup.WorkerSummary;
import in.anytimework.atwbackend.worker.domain.WorkerStatus;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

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
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Pure unit tests (no Spring context, no DB) for {@link VacancyApplicationService} - mirrors
 * {@code VacancyServiceTest}'s style and organization exactly. Covers {@link VacancyApplicationService#directAssign}'s
 * full validation chain (including the pessimistic-lock-backed overfill race, simulated at the unit
 * level the same way this codebase's other concurrency-sensitive services are unit-tested: two
 * sequential calls against the SAME shared, mocked-locked {@link Vacancy} instance - a real cross-thread/
 * cross-transaction race is instead covered by the DB-level pessimistic lock itself, proven by
 * {@code VacancyRepository.findByIdForUpdate} being the only finder this class ever calls, asserted
 * below), {@link VacancyApplicationService#removeWorker}'s validation (including the
 * exitRating/removalReason-required-unless-companyCaused rule), and
 * {@link VacancyApplicationService#listApplications}.
 */
class VacancyApplicationServiceTest {

    private final VacancyApplicationRepository applications = mock(VacancyApplicationRepository.class);
    private final VacancyRepository vacancies = mock(VacancyRepository.class);
    private final WorkerLookupService workerLookup = mock(WorkerLookupService.class);
    private final AdminActorLookupService adminActorLookup = mock(AdminActorLookupService.class);
    private final VacancyRefillSignalService refillSignalService = mock(VacancyRefillSignalService.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-11-27T06:00:00Z"), ZoneOffset.UTC);

    private final UUID vacancyId = UUID.randomUUID();
    private final UUID companyId = UUID.randomUUID();
    private final UUID companyAddressId = UUID.randomUUID();
    private final UUID designationId = UUID.randomUUID();
    private final UUID workerId = UUID.randomUUID();
    private final UUID adminActorId = UUID.randomUUID();

    private VacancyApplicationService service() {
        return new VacancyApplicationService(applications, vacancies, workerLookup, adminActorLookup, refillSignalService, clock);
    }

    // ---- fixtures ---------------------------------------------------------------------------------

    private Vacancy draftVacancy(int headcountRequired) {
        return new Vacancy("VAC0000001", companyId, companyAddressId, designationId, VacancyType.DAILY,
                headcountRequired, new BigDecimal("600.00"), LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31),
                LocalTime.of(9, 0), LocalTime.of(17, 0), 30, true, false,
                new String[]{"SUNDAY"}, false, null, null, null, PayoutFrequency.WEEKLY, new BigDecimal("8.33"), null,
                false, null, null, false, true, null, null);
    }

    private Vacancy publishedVacancy(int headcountRequired) {
        Vacancy vacancy = draftVacancy(headcountRequired);
        vacancy.publish(clock.instant(), new BigDecimal("500.00"), new BigDecimal("13.00"), new BigDecimal("3.25"),
                new BigDecimal("4.81"), new BigDecimal("773.34"));
        return vacancy;
    }

    private void stubVacancyForUpdate(Vacancy vacancy) {
        when(vacancies.findByIdForUpdate(any())).thenReturn(Optional.of(vacancy));
        when(vacancies.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    private void stubApplicationSaveEchoesArgument() {
        when(applications.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    private WorkerSummary activeWorker(UUID id) {
        return new WorkerSummary(id, "WRK0000001", "Jane Worker", WorkerStatus.ACTIVE);
    }

    // =================================================================================================
    // directAssign
    // =================================================================================================

    @Test
    void directAssign_whenVacancyNotFound_throwsResourceNotFound() {
        when(vacancies.findByIdForUpdate(vacancyId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service().directAssign(vacancyId, workerId, adminActorId))
                .isInstanceOf(ResourceNotFoundException.class);
        verifyNoInteractions(applications);
    }

    @Test
    void directAssign_whenVacancyNotPublished_throwsBusinessRuleException() {
        stubVacancyForUpdate(draftVacancy(5));

        assertThatThrownBy(() -> service().directAssign(vacancyId, workerId, adminActorId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("PUBLISHED");
        verify(applications, never()).save(any());
        verify(vacancies, never()).save(any());
    }

    @Test
    void directAssign_whenNoOpenSlots_throwsBusinessRuleException() {
        Vacancy vacancy = publishedVacancy(1);
        vacancy.incrementHeadcountFilled(); // headcountFilled == headcountRequired == 1
        stubVacancyForUpdate(vacancy);

        assertThatThrownBy(() -> service().directAssign(vacancyId, workerId, adminActorId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("no open slots");
        verify(applications, never()).save(any());
        verify(vacancies, never()).save(any());
    }

    @Test
    void directAssign_whenWorkerNotActive_throwsValidationException() {
        stubVacancyForUpdate(publishedVacancy(5));
        when(workerLookup.isActive(workerId)).thenReturn(false);

        assertThatThrownBy(() -> service().directAssign(vacancyId, workerId, adminActorId))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("inactive worker");
        verify(applications, never()).save(any());
        verify(vacancies, never()).save(any());
    }

    @Test
    void directAssign_whenWorkerAlreadyActivelyAssigned_throwsBusinessRuleException() {
        stubVacancyForUpdate(publishedVacancy(5));
        when(workerLookup.isActive(workerId)).thenReturn(true);
        when(applications.findByVacancyIdAndWorkerIdAndStatusAndAssignmentEndedAtIsNull(
                vacancyId, workerId, VacancyApplicationStatus.ACCEPTED))
                .thenReturn(Optional.of(new VacancyApplication(vacancyId, workerId, adminActorId, clock.instant())));

        assertThatThrownBy(() -> service().directAssign(vacancyId, workerId, adminActorId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("already actively assigned");
        verify(applications, never()).save(any());
        verify(vacancies, never()).save(any());
    }

    @Test
    void directAssign_happyPath_createsAcceptedAdminAssignedApplicationAndIncrementsHeadcount() {
        Vacancy vacancy = publishedVacancy(5);
        stubVacancyForUpdate(vacancy);
        stubApplicationSaveEchoesArgument();
        when(workerLookup.isActive(workerId)).thenReturn(true);
        when(workerLookup.getAll(any())).thenReturn(Map.of(workerId, activeWorker(workerId)));

        VacancyApplicationView view = service().directAssign(vacancyId, workerId, adminActorId);

        assertThat(view.vacancyId()).isEqualTo(vacancyId);
        assertThat(view.workerId()).isEqualTo(workerId);
        assertThat(view.status()).isEqualTo(VacancyApplicationStatus.ACCEPTED);
        assertThat(view.source().name()).isEqualTo("ADMIN_ASSIGNED");
        assertThat(view.assignedBy().id()).isEqualTo(adminActorId);
        assertThat(view.respondedAt()).isEqualTo(clock.instant());
        assertThat(view.assignmentEndedAt()).isNull();
        assertThat(vacancy.getHeadcountFilled()).isEqualTo(1);
        verify(vacancies).save(vacancy);
    }

    @Test
    void directAssign_firstEverAcceptedApplication_marksFirstApplicant() {
        Vacancy vacancy = publishedVacancy(5);
        assertThat(vacancy.getFirstApplicantAt()).isNull();
        stubVacancyForUpdate(vacancy);
        stubApplicationSaveEchoesArgument();
        when(workerLookup.isActive(workerId)).thenReturn(true);
        when(workerLookup.getAll(any())).thenReturn(Map.of(workerId, activeWorker(workerId)));

        service().directAssign(vacancyId, workerId, adminActorId);

        assertThat(vacancy.getFirstApplicantAt()).isEqualTo(clock.instant());
    }

    @Test
    void directAssign_notTheFirstAcceptedApplication_doesNotOverwriteFirstApplicantAt() {
        Vacancy vacancy = publishedVacancy(5);
        Instant original = Instant.parse("2026-01-01T00:00:00Z");
        vacancy.markFirstApplicant(original);
        stubVacancyForUpdate(vacancy);
        stubApplicationSaveEchoesArgument();
        when(workerLookup.isActive(any())).thenReturn(true);
        when(workerLookup.getAll(any())).thenReturn(Map.of(workerId, activeWorker(workerId)));

        service().directAssign(vacancyId, UUID.randomUUID(), adminActorId);

        assertThat(vacancy.getFirstApplicantAt()).isEqualTo(original);
    }

    @Test
    void directAssign_happyPath_closesAnyOpenRefillSignalForThisVacancy() {
        // "The slot was refilled" per the governing spec - see VacancyRefillSignalService's own class Javadoc.
        Vacancy vacancy = publishedVacancy(5);
        stubVacancyForUpdate(vacancy);
        stubApplicationSaveEchoesArgument();
        when(workerLookup.isActive(workerId)).thenReturn(true);
        when(workerLookup.getAll(any())).thenReturn(Map.of(workerId, activeWorker(workerId)));

        service().directAssign(vacancyId, workerId, adminActorId);

        verify(refillSignalService).closeOpenSignal(vacancyId);
    }

    @Test
    void directAssign_usesPessimisticLock_neverPlainFindById() {
        stubVacancyForUpdate(publishedVacancy(5));
        when(workerLookup.isActive(any())).thenReturn(true);
        when(workerLookup.getAll(any())).thenReturn(Map.of(workerId, activeWorker(workerId)));
        stubApplicationSaveEchoesArgument();

        service().directAssign(vacancyId, workerId, adminActorId);

        verify(vacancies).findByIdForUpdate(vacancyId);
        verify(vacancies, never()).findById(any());
    }

    /**
     * Simulates, at the unit level, exactly what the pessimistic lock on {@code vacancy} guarantees in
     * production: a second concurrent {@code directAssign} against the SAME vacancy row only ever
     * proceeds after the first has committed, so it always observes the freshly-incremented
     * {@code headcountFilled} rather than a stale read - two sequential calls against the one shared,
     * mocked-locked {@link Vacancy} instance reproduce that serialized ordering directly. A true
     * multi-threaded/cross-transaction race is out of scope for a Mockito unit test and is instead
     * exercised against the real database by this module's {@code @SpringBootTest} suite.
     */
    @Test
    void directAssign_secondCallAgainstSameLockedVacancyOnceFull_isRejected_neverOverfills() {
        Vacancy vacancy = publishedVacancy(1);
        stubVacancyForUpdate(vacancy);
        stubApplicationSaveEchoesArgument();
        when(workerLookup.isActive(any())).thenReturn(true);
        when(workerLookup.getAll(any())).thenReturn(Map.of(workerId, activeWorker(workerId)));
        UUID worker1 = UUID.randomUUID();
        UUID worker2 = UUID.randomUUID();

        service().directAssign(vacancyId, worker1, adminActorId);
        assertThat(vacancy.getHeadcountFilled()).isEqualTo(1);

        assertThatThrownBy(() -> service().directAssign(vacancyId, worker2, adminActorId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("no open slots");
        assertThat(vacancy.getHeadcountFilled()).isEqualTo(1);
    }

    // =================================================================================================
    // removeWorker
    // =================================================================================================

    @Test
    void removeWorker_whenVacancyNotFound_throwsResourceNotFound() {
        when(vacancies.findByIdForUpdate(vacancyId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service().removeWorker(vacancyId, workerId, WorkerRemovalReason.OTHER, 3, false, adminActorId))
                .isInstanceOf(ResourceNotFoundException.class);
        verifyNoInteractions(applications);
    }

    @Test
    void removeWorker_whenNoCurrentlyActiveAssignment_throwsBusinessRuleException() {
        stubVacancyForUpdate(publishedVacancy(5));
        // Default Mockito answer for an unstubbed Optional-returning method is Optional.empty().

        assertThatThrownBy(() -> service().removeWorker(vacancyId, workerId, WorkerRemovalReason.OTHER, 3, false, adminActorId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("no currently-active assignment");
        verify(applications, never()).save(any());
        verify(vacancies, never()).save(any());
    }

    @Test
    void removeWorker_notCompanyCausedAndRemovalReasonMissing_throwsValidationException() {
        Vacancy vacancy = publishedVacancy(5);
        vacancy.incrementHeadcountFilled();
        stubVacancyForUpdate(vacancy);
        when(applications.findByVacancyIdAndWorkerIdAndStatusAndAssignmentEndedAtIsNull(
                vacancyId, workerId, VacancyApplicationStatus.ACCEPTED))
                .thenReturn(Optional.of(new VacancyApplication(vacancyId, workerId, adminActorId, clock.instant())));

        assertThatThrownBy(() -> service().removeWorker(vacancyId, workerId, null, 3, false, adminActorId))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("removalReason");
        verify(applications, never()).save(any());
        verify(vacancies, never()).save(any());
    }

    @Test
    void removeWorker_notCompanyCausedAndExitRatingMissing_throwsValidationException() {
        Vacancy vacancy = publishedVacancy(5);
        vacancy.incrementHeadcountFilled();
        stubVacancyForUpdate(vacancy);
        when(applications.findByVacancyIdAndWorkerIdAndStatusAndAssignmentEndedAtIsNull(
                vacancyId, workerId, VacancyApplicationStatus.ACCEPTED))
                .thenReturn(Optional.of(new VacancyApplication(vacancyId, workerId, adminActorId, clock.instant())));

        assertThatThrownBy(() -> service().removeWorker(vacancyId, workerId, WorkerRemovalReason.PERFORMANCE, null, false, adminActorId))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("exitRating");
        verify(applications, never()).save(any());
        verify(vacancies, never()).save(any());
    }

    @Test
    void removeWorker_happyPath_recordsCompanyRemovalAndDecrementsHeadcount() {
        Vacancy vacancy = publishedVacancy(5);
        vacancy.incrementHeadcountFilled();
        vacancy.incrementHeadcountFilled();
        stubVacancyForUpdate(vacancy);
        stubApplicationSaveEchoesArgument();
        VacancyApplication application = new VacancyApplication(vacancyId, workerId, adminActorId, clock.instant());
        when(applications.findByVacancyIdAndWorkerIdAndStatusAndAssignmentEndedAtIsNull(
                vacancyId, workerId, VacancyApplicationStatus.ACCEPTED)).thenReturn(Optional.of(application));
        when(workerLookup.getAll(any())).thenReturn(Map.of(workerId, activeWorker(workerId)));

        VacancyApplicationView view = service().removeWorker(vacancyId, workerId, WorkerRemovalReason.MISCONDUCT, 2, false, adminActorId);

        assertThat(view.assignmentEndedAt()).isEqualTo(clock.instant());
        assertThat(view.assignmentEndedReason()).isEqualTo(AssignmentEndedReason.COMPANY_REMOVAL);
        assertThat(view.removalReason()).isEqualTo(WorkerRemovalReason.MISCONDUCT);
        assertThat(view.exitRating()).isEqualTo(2);
        assertThat(view.companyCaused()).isFalse();
        assertThat(view.assignmentEndedBy().id()).isEqualTo(adminActorId);
        assertThat(view.status()).isEqualTo(VacancyApplicationStatus.ACCEPTED); // never changes away - see class Javadoc
        assertThat(vacancy.getHeadcountFilled()).isEqualTo(1);
        verify(vacancies).save(vacancy);
    }

    @Test
    void removeWorker_companyCaused_allowsNullRemovalReasonAndExitRating() {
        Vacancy vacancy = publishedVacancy(5);
        vacancy.incrementHeadcountFilled();
        stubVacancyForUpdate(vacancy);
        stubApplicationSaveEchoesArgument();
        VacancyApplication application = new VacancyApplication(vacancyId, workerId, adminActorId, clock.instant());
        when(applications.findByVacancyIdAndWorkerIdAndStatusAndAssignmentEndedAtIsNull(
                vacancyId, workerId, VacancyApplicationStatus.ACCEPTED)).thenReturn(Optional.of(application));
        when(workerLookup.getAll(any())).thenReturn(Map.of(workerId, activeWorker(workerId)));

        VacancyApplicationView view = service().removeWorker(vacancyId, workerId, null, null, true, adminActorId);

        assertThat(view.removalReason()).isNull();
        assertThat(view.exitRating()).isNull();
        assertThat(view.companyCaused()).isTrue();
        assertThat(vacancy.getHeadcountFilled()).isEqualTo(0);
    }

    @Test
    void removeWorker_happyPath_callsRefillSignalTriggerWithCompanyRemovalReason() {
        Vacancy vacancy = publishedVacancy(5);
        vacancy.incrementHeadcountFilled();
        stubVacancyForUpdate(vacancy);
        stubApplicationSaveEchoesArgument();
        VacancyApplication application = new VacancyApplication(vacancyId, workerId, adminActorId, clock.instant());
        when(applications.findByVacancyIdAndWorkerIdAndStatusAndAssignmentEndedAtIsNull(
                vacancyId, workerId, VacancyApplicationStatus.ACCEPTED)).thenReturn(Optional.of(application));
        when(workerLookup.getAll(any())).thenReturn(Map.of(workerId, activeWorker(workerId)));

        service().removeWorker(vacancyId, workerId, WorkerRemovalReason.OTHER, 3, false, adminActorId);

        verify(refillSignalService).triggerIfEligible(vacancy, AssignmentEndedReason.COMPANY_REMOVAL);
    }

    @Test
    void removeWorker_usesPessimisticLock_neverPlainFindById() {
        Vacancy vacancy = publishedVacancy(5);
        vacancy.incrementHeadcountFilled();
        stubVacancyForUpdate(vacancy);
        stubApplicationSaveEchoesArgument();
        when(applications.findByVacancyIdAndWorkerIdAndStatusAndAssignmentEndedAtIsNull(
                vacancyId, workerId, VacancyApplicationStatus.ACCEPTED))
                .thenReturn(Optional.of(new VacancyApplication(vacancyId, workerId, adminActorId, clock.instant())));
        when(workerLookup.getAll(any())).thenReturn(Map.of(workerId, activeWorker(workerId)));

        service().removeWorker(vacancyId, workerId, WorkerRemovalReason.ROLE_ENDED, 4, false, adminActorId);

        verify(vacancies).findByIdForUpdate(vacancyId);
        verify(vacancies, never()).findById(any());
    }

    // =================================================================================================
    // listApplications
    // =================================================================================================

    @Test
    void listApplications_whenVacancyNotFound_throwsResourceNotFound() {
        when(vacancies.existsById(vacancyId)).thenReturn(false);

        assertThatThrownBy(() -> service().listApplications(vacancyId, PageRequest.of(0, 20)))
                .isInstanceOf(ResourceNotFoundException.class);
        verifyNoInteractions(applications);
    }

    @Test
    void listApplications_returnsPagedViewsWithBatchResolvedWorkerAndAdminNames() {
        UUID worker1 = UUID.randomUUID();
        UUID worker2 = UUID.randomUUID();
        VacancyApplication app1 = new VacancyApplication(vacancyId, worker1, adminActorId, clock.instant());
        VacancyApplication app2 = new VacancyApplication(vacancyId, worker2, adminActorId, clock.instant());
        Page<VacancyApplication> page = new PageImpl<>(List.of(app1, app2), PageRequest.of(0, 20), 2);
        when(vacancies.existsById(vacancyId)).thenReturn(true);
        when(applications.findByVacancyId(eq(vacancyId), any())).thenReturn(page);
        when(workerLookup.getAll(any())).thenReturn(Map.of(
                worker1, activeWorker(worker1),
                worker2, new WorkerSummary(worker2, "WRK0000002", "Second Worker", WorkerStatus.ACTIVE)));
        when(adminActorLookup.findNames(any())).thenReturn(Map.of(adminActorId, "Admin One"));

        var result = service().listApplications(vacancyId, PageRequest.of(0, 20));

        assertThat(result.totalElements()).isEqualTo(2);
        assertThat(result.content()).hasSize(2);
        assertThat(result.content().get(0).workerId()).isEqualTo(worker1);
        assertThat(result.content().get(0).workerName()).isEqualTo("Jane Worker");
        assertThat(result.content().get(0).assignedBy().name()).isEqualTo("Admin One");
        assertThat(result.content().get(1).workerId()).isEqualTo(worker2);
        assertThat(result.content().get(1).workerName()).isEqualTo("Second Worker");
    }

    @Test
    void listApplications_workerNoLongerResolvable_fallsBackToGenericLabel_doesNotFailThePage() {
        VacancyApplication app = new VacancyApplication(vacancyId, workerId, adminActorId, clock.instant());
        Page<VacancyApplication> page = new PageImpl<>(List.of(app), PageRequest.of(0, 20), 1);
        when(vacancies.existsById(vacancyId)).thenReturn(true);
        when(applications.findByVacancyId(eq(vacancyId), any())).thenReturn(page);
        when(workerLookup.getAll(any())).thenReturn(Map.of());

        var result = service().listApplications(vacancyId, PageRequest.of(0, 20));

        assertThat(result.content()).hasSize(1);
        assertThat(result.content().get(0).workerName()).isEqualTo("Unknown worker");
    }
}
