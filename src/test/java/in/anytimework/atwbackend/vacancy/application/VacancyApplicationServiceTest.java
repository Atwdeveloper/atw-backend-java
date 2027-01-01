package in.anytimework.atwbackend.vacancy.application;

import in.anytimework.atwbackend.identity.application.lookup.AdminActorLookupService;
import in.anytimework.atwbackend.payroll.application.lookup.FestivalLookup;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentEndedEvent;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentLookupService;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentSummary;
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
import org.mockito.InOrder;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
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
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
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
 * {@link VacancyApplicationService#listApplications}. Plan §18 AO-Q3: a removal publishes
 * {@link VacancyAssignmentEndedEvent} as its last step, with the instant it recorded, and a refused one publishes
 * nothing.
 */
class VacancyApplicationServiceTest {

    private final VacancyApplicationRepository applications = mock(VacancyApplicationRepository.class);
    private final VacancyRepository vacancies = mock(VacancyRepository.class);
    private final WorkerLookupService workerLookup = mock(WorkerLookupService.class);
    private final AdminActorLookupService adminActorLookup = mock(AdminActorLookupService.class);
    private final VacancyRefillSignalService refillSignalService = mock(VacancyRefillSignalService.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final FestivalLookup festivals = mock(FestivalLookup.class);
    private final VacancyAssignmentLookupService assignmentLookup = mock(VacancyAssignmentLookupService.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-11-27T06:00:00Z"), ZoneOffset.UTC);

    private final UUID vacancyId = UUID.randomUUID();
    private final UUID companyId = UUID.randomUUID();
    private final UUID companyAddressId = UUID.randomUUID();
    private final UUID designationId = UUID.randomUUID();
    private final UUID workerId = UUID.randomUUID();
    private final UUID adminActorId = UUID.randomUUID();

    private VacancyApplicationService service() {
        return service(clock);
    }

    /** The service with its clock at {@code at}: for the tests that depend on the time of day. */
    private VacancyApplicationService service(Clock at) {
        return new VacancyApplicationService(applications, vacancies, workerLookup, adminActorLookup, refillSignalService,
                new VacancyWorkingDays(festivals), new WorkerBookings(applications, vacancies, assignmentLookup, at),
                events, at);
    }

    // ---- fixtures ---------------------------------------------------------------------------------

    private Vacancy draftVacancy(int headcountRequired) {
        return new Vacancy("VAC0000001", companyId, companyAddressId, designationId, VacancyType.DAILY,
                headcountRequired, new BigDecimal("600.00"), LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31),
                LocalTime.of(9, 0), LocalTime.of(17, 0), 30, true, false,
                new String[]{"SUNDAY"}, false, PayoutFrequency.DAILY, List.of(),
                false, null, null, false, true, null);
    }

    private Vacancy publishedVacancy(int headcountRequired) {
        Vacancy vacancy = draftVacancy(headcountRequired);
        vacancy.publish(clock.instant());
        return vacancy;
    }

    /** A PUBLISHED 09:00-17:00 Daily vacancy with 5 open slots, running {@code start} to {@code end}. */
    private Vacancy publishedVacancyRunning(LocalDate start, LocalDate end, String... weekOffDays) {
        Vacancy vacancy = new Vacancy("VAC0000002", companyId, companyAddressId, designationId, VacancyType.DAILY,
                5, new BigDecimal("600.00"), start, end, LocalTime.of(9, 0), LocalTime.of(17, 0), 30, true, false,
                weekOffDays, false, PayoutFrequency.DAILY, List.of(), false, null, null, false, true, null);
        vacancy.publish(clock.instant());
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

    // ---- directAssign: one booking per worker per day (plan §18 BC-7) ------------------------------------------

    @Test
    void directAssign_aWorkerBookedOnAnotherVacancyOnSharedDays_isRefused_namingIt_andChangesNothing() {
        // Today 27 Nov; this vacancy runs 1-31 Dec. The worker's other booking runs 25 Nov to 5 Dec: 1-5 Dec are shared.
        Vacancy vacancy = publishedVacancyRunning(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31), "SUNDAY");
        stubVacancyForUpdate(vacancy);
        when(workerLookup.isActive(workerId)).thenReturn(true);
        UUID otherVacancyId = stubOtherBooking(LocalDate.of(2026, 11, 25), LocalDate.of(2026, 12, 5));

        assertThatThrownBy(() -> service().directAssign(vacancyId, workerId, adminActorId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("This worker is already booked on vacancy VAC0000001 from 2026-11-25 to 2026-12-05, which "
                        + "shares days with this vacancy (from 2026-12-01 to 2026-12-31). A worker can have only one "
                        + "booking on any day: end the other booking first, or choose another worker.");
        InOrder order = inOrder(vacancies, applications);
        order.verify(vacancies).findByIdForUpdate(vacancyId);
        order.verify(applications).lockWorkerBookings(WorkerBookings.lockKey(workerId));
        verify(vacancies).findById(otherVacancyId);
        verify(applications, never()).save(any());
        verify(vacancies, never()).save(any());
        assertThat(vacancy.getHeadcountFilled()).isZero();
    }

    @Test
    void directAssign_aWorkerWhoseOtherBookingEndsTheDayBefore_isAssigned_underTheWorkersLock() {
        Vacancy vacancy = publishedVacancyRunning(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31), "SUNDAY");
        stubVacancyForUpdate(vacancy);
        stubApplicationSaveEchoesArgument();
        when(workerLookup.isActive(workerId)).thenReturn(true);
        when(workerLookup.getAll(any())).thenReturn(Map.of(workerId, activeWorker(workerId)));
        stubOtherBooking(LocalDate.of(2026, 11, 25), LocalDate.of(2026, 11, 30));

        service().directAssign(vacancyId, workerId, adminActorId);

        verify(applications).lockWorkerBookings(WorkerBookings.lockKey(workerId));
        assertThat(vacancy.getHeadcountFilled()).isEqualTo(1);
    }

    @Test
    void directAssign_whenDayOneIsAWeekOff_thisBookingStartsOnTheFirstWorkingDay_soAnotherEndingThatDayIsNoClash() {
        // Today Fri 27 Nov; this vacancy starts on Sun 29 Nov, its week-off, so the worker first works Mon 30 Nov. The
        // other booking ends on Sun 29 Nov: no shared working day.
        Vacancy vacancy = publishedVacancyRunning(LocalDate.of(2026, 11, 29), LocalDate.of(2026, 12, 31), "SUNDAY");
        stubVacancyForUpdate(vacancy);
        stubApplicationSaveEchoesArgument();
        when(workerLookup.isActive(workerId)).thenReturn(true);
        when(workerLookup.getAll(any())).thenReturn(Map.of(workerId, activeWorker(workerId)));
        stubOtherBooking(LocalDate.of(2026, 11, 25), LocalDate.of(2026, 11, 29));

        service().directAssign(vacancyId, workerId, adminActorId);

        assertThat(vacancy.getHeadcountFilled()).isEqualTo(1);
    }

    @Test
    void directAssign_anOtherBookingReachingThisVacancysFirstWorkingDay_isAClash_namingThatDay() {
        Vacancy vacancy = publishedVacancyRunning(LocalDate.of(2026, 11, 29), LocalDate.of(2026, 12, 31), "SUNDAY");
        stubVacancyForUpdate(vacancy);
        when(workerLookup.isActive(workerId)).thenReturn(true);
        stubOtherBooking(LocalDate.of(2026, 11, 25), LocalDate.of(2026, 11, 30));

        assertThatThrownBy(() -> service().directAssign(vacancyId, workerId, adminActorId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("which shares days with this vacancy (from 2026-11-30 to 2026-12-31)");
        verify(applications, never()).save(any());
    }

    @Test
    void directAssign_anEndedBookingElsewhere_isNoClash() {
        Vacancy vacancy = publishedVacancyRunning(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31), "SUNDAY");
        stubVacancyForUpdate(vacancy);
        stubApplicationSaveEchoesArgument();
        when(workerLookup.isActive(workerId)).thenReturn(true);
        when(workerLookup.getAll(any())).thenReturn(Map.of(workerId, activeWorker(workerId)));
        UUID otherApplicationId = UUID.randomUUID();
        when(assignmentLookup.applicationIdsForWorker(workerId)).thenReturn(List.of(otherApplicationId));
        when(assignmentLookup.getAll(List.of(otherApplicationId))).thenReturn(Map.of(otherApplicationId,
                otherBooking(UUID.randomUUID(), LocalDate.of(2026, 11, 25), LocalDate.of(2026, 12, 20), false)));

        service().directAssign(vacancyId, workerId, adminActorId);

        assertThat(vacancy.getHeadcountFilled()).isEqualTo(1);
    }

    @Test
    void lockKeys_differPerWorker_andNeverEqualTheWalletsWorkerLock() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        assertThat(WorkerBookings.lockKey(a)).isNotEqualTo(WorkerBookings.lockKey(b));
        // The wallet folds the id the same way with its own salt ("WALLET"); the salts differ, so the keys do too.
        long walletKey = (a.getMostSignificantBits() ^ a.getLeastSignificantBits()) ^ 0x57414C4C4554L;
        assertThat(WorkerBookings.lockKey(a)).isNotEqualTo(walletKey);
    }

    // ---- directAssign: festivals are days off (plan §18 BC-8) ----------------------------------------------------

    @Test
    void directAssign_whenEveryWorkingDayLeftIsAFestival_isRefused() {
        // Today 27 Nov; the vacancy runs Mon 30 Nov to Tue 1 Dec, and both days are company festivals.
        Vacancy vacancy = publishedVacancyRunning(LocalDate.of(2026, 11, 30), LocalDate.of(2026, 12, 1), "SUNDAY");
        ReflectionTestUtils.setField(vacancy, "id", vacancyId);
        stubVacancyForUpdate(vacancy);
        when(workerLookup.isActive(workerId)).thenReturn(true);
        when(festivals.festivals(eq(companyId), eq(vacancyId), eq(companyAddressId), any(), any())).thenReturn(Map.of(
                LocalDate.of(2026, 11, 30), festival(LocalDate.of(2026, 11, 30)),
                LocalDate.of(2026, 12, 1), festival(LocalDate.of(2026, 12, 1))));

        assertThatThrownBy(() -> service().directAssign(vacancyId, workerId, adminActorId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("This vacancy has no working day left: every working day from 2026-11-30 to its end date "
                        + "(2026-12-01) is a festival. Extend the vacancy's end date first.");
        verify(applications, never()).save(any());
    }

    @Test
    void directAssign_whenOneWorkingDayLeftIsNotAFestival_isAssigned() {
        Vacancy vacancy = publishedVacancyRunning(LocalDate.of(2026, 11, 30), LocalDate.of(2026, 12, 1), "SUNDAY");
        ReflectionTestUtils.setField(vacancy, "id", vacancyId);
        stubVacancyForUpdate(vacancy);
        stubApplicationSaveEchoesArgument();
        when(workerLookup.isActive(workerId)).thenReturn(true);
        when(workerLookup.getAll(any())).thenReturn(Map.of(workerId, activeWorker(workerId)));
        when(festivals.festivals(eq(companyId), eq(vacancyId), eq(companyAddressId), any(), any())).thenReturn(Map.of(
                LocalDate.of(2026, 11, 30), festival(LocalDate.of(2026, 11, 30))));

        service().directAssign(vacancyId, workerId, adminActorId);

        assertThat(vacancy.getHeadcountFilled()).isEqualTo(1);
    }

    /** The worker's other active booking, on a vacancy coded VAC0000001 running {@code start} to {@code end}. */
    private UUID stubOtherBooking(LocalDate start, LocalDate end) {
        UUID otherApplicationId = UUID.randomUUID();
        UUID otherVacancyId = UUID.randomUUID();
        when(assignmentLookup.applicationIdsForWorker(workerId)).thenReturn(List.of(otherApplicationId));
        when(assignmentLookup.getAll(List.of(otherApplicationId))).thenReturn(Map.of(otherApplicationId,
                otherBooking(otherVacancyId, start, end, true)));
        when(vacancies.findById(otherVacancyId)).thenReturn(Optional.of(draftVacancy(1)));
        return otherVacancyId;
    }

    /** A 09:00-17:00 booking accepted on 20 Nov, before its vacancy starts on {@code start}. */
    private VacancyAssignmentSummary otherBooking(UUID otherVacancyId, LocalDate start, LocalDate end, boolean active) {
        return new VacancyAssignmentSummary(UUID.randomUUID(), otherVacancyId, workerId, UUID.randomUUID(), active,
                Instant.parse("2026-11-20T06:00:00Z"), VacancyType.DAILY, LocalTime.of(9, 0), LocalTime.of(17, 0),
                Set.of(), new BigDecimal("600.00"), false, PayoutFrequency.DAILY, null, null, false, true, end, null,
                null, start, active ? null : Instant.parse("2026-11-26T06:00:00Z"),
                active ? null : AssignmentEndedReason.COMPANY_REMOVAL, 30, true, null);
    }

    private FestivalLookup.FestivalDay festival(LocalDate date) {
        return new FestivalLookup.FestivalDay(UUID.randomUUID(), companyId, date, "Festival", BigDecimal.valueOf(2));
    }

    // ---- directAssign: a worker assigned now must have a working day left (plan §18 AO-Q4) -------------------

    @Test
    void directAssign_whenNoWorkingDayIsLeftBeforeTheEndDate_isRefused_andChangesNothing() {
        // 18:00 on Fri 27 Nov 2026, the vacancy's last day: its 09:00-17:00 shift has ended, so a worker assigned now
        // could first work on Sat 28 Nov, after the end date.
        Clock evening = Clock.fixed(Instant.parse("2026-11-27T18:00:00Z"), ZoneOffset.UTC);
        Vacancy vacancy = publishedVacancyRunning(LocalDate.of(2026, 11, 20), LocalDate.of(2026, 11, 27), "SUNDAY");
        stubVacancyForUpdate(vacancy);
        when(workerLookup.isActive(workerId)).thenReturn(true);

        assertThatThrownBy(() -> service(evening).directAssign(vacancyId, workerId, adminActorId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("This vacancy has no working day left: a worker assigned now could first work on 2026-11-28, "
                        + "after its end date (2026-11-27). Extend the vacancy's end date first.");
        verify(applications, never()).save(any());
        verify(vacancies, never()).save(any());
        verify(refillSignalService, never()).closeOpenSignal(any());
        assertThat(vacancy.getHeadcountFilled()).isZero();
        assertThat(vacancy.getFirstApplicantAt()).isNull();
    }

    @Test
    void directAssign_onTheEndDateWhileItsShiftStillRuns_isAllowed() {
        // 16:59 on the last day: that shift still takes a check-in, so it is the worker's day 1.
        Clock beforeTheShiftEnds = Clock.fixed(Instant.parse("2026-11-27T16:59:00Z"), ZoneOffset.UTC);
        Vacancy vacancy = publishedVacancyRunning(LocalDate.of(2026, 11, 20), LocalDate.of(2026, 11, 27), "SUNDAY");
        stubVacancyForUpdate(vacancy);
        stubApplicationSaveEchoesArgument();
        when(workerLookup.isActive(workerId)).thenReturn(true);
        when(workerLookup.getAll(any())).thenReturn(Map.of(workerId, activeWorker(workerId)));

        VacancyApplicationView view = service(beforeTheShiftEnds).directAssign(vacancyId, workerId, adminActorId);

        assertThat(view.respondedAt()).isEqualTo(beforeTheShiftEnds.instant());
        assertThat(vacancy.getHeadcountFilled()).isEqualTo(1);
    }

    @Test
    void directAssign_whenTheFirstWorkingDayAfterAWeekOffIsAfterTheEndDate_isRefused_namingThatWorkingDay() {
        // 18:00 on Sat 28 Nov, the vacancy ending on Sun 29 Nov, its week-off: day 1 would be that Sunday, and the
        // first day a worker assigned now could work is Mon 30 Nov.
        Clock saturdayEvening = Clock.fixed(Instant.parse("2026-11-28T18:00:00Z"), ZoneOffset.UTC);
        Vacancy vacancy = publishedVacancyRunning(LocalDate.of(2026, 11, 20), LocalDate.of(2026, 11, 29), "SUNDAY");
        stubVacancyForUpdate(vacancy);
        when(workerLookup.isActive(workerId)).thenReturn(true);

        assertThatThrownBy(() -> service(saturdayEvening).directAssign(vacancyId, workerId, adminActorId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("This vacancy has no working day left: a worker assigned now could first work on 2026-11-30, "
                        + "after its end date (2026-11-29). Extend the vacancy's end date first.");
        verify(applications, never()).save(any());
        verify(vacancies, never()).save(any());
    }

    @Test
    void directAssign_whenEveryDayOfTheWeekIsAWeekOff_isRefused() {
        Vacancy vacancy = publishedVacancyRunning(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31), "MONDAY",
                "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY", "SATURDAY", "SUNDAY");
        stubVacancyForUpdate(vacancy);
        when(workerLookup.isActive(workerId)).thenReturn(true);

        assertThatThrownBy(() -> service().directAssign(vacancyId, workerId, adminActorId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("This vacancy has no working day: every day of the week is a week-off.");
        verify(applications, never()).save(any());
        verify(vacancies, never()).save(any());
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

    @Test
    void removeWorker_publishesTheEndedEvent_asItsLastStep_withTheInstantItRecorded() {
        Vacancy vacancy = publishedVacancy(5);
        vacancy.incrementHeadcountFilled();
        stubVacancyForUpdate(vacancy);
        stubApplicationSaveEchoesArgument();
        VacancyApplication application = new VacancyApplication(vacancyId, workerId, adminActorId, clock.instant());
        UUID applicationId = UUID.randomUUID();
        ReflectionTestUtils.setField(application, "id", applicationId); // as loaded from the database
        when(applications.findByVacancyIdAndWorkerIdAndStatusAndAssignmentEndedAtIsNull(
                vacancyId, workerId, VacancyApplicationStatus.ACCEPTED)).thenReturn(Optional.of(application));
        when(workerLookup.getAll(any())).thenReturn(Map.of(workerId, activeWorker(workerId)));

        VacancyApplicationView view = service().removeWorker(vacancyId, workerId, WorkerRemovalReason.OTHER, 3, false,
                adminActorId);

        assertThat(view.assignmentEndedAt()).isEqualTo(clock.instant());
        VacancyAssignmentEndedEvent expected = new VacancyAssignmentEndedEvent(applicationId,
                AssignmentEndedReason.COMPANY_REMOVAL, clock.instant());
        InOrder order = inOrder(applications, vacancies, refillSignalService, events);
        order.verify(applications).save(application);
        order.verify(vacancies).save(vacancy);
        order.verify(refillSignalService).triggerIfEligible(vacancy, AssignmentEndedReason.COMPANY_REMOVAL);
        order.verify(events).publishEvent(expected);
        verifyNoMoreInteractions(events);
    }

    @Test
    void removeWorker_refused_publishesNoEvent() {
        // No currently-active assignment for the worker.
        stubVacancyForUpdate(publishedVacancy(5));
        assertThatThrownBy(() -> service().removeWorker(vacancyId, workerId, WorkerRemovalReason.OTHER, 3, false,
                adminActorId)).isInstanceOf(BusinessRuleException.class);
        // An active assignment, but the exit rating a removal that isn't company-caused needs is missing.
        when(applications.findByVacancyIdAndWorkerIdAndStatusAndAssignmentEndedAtIsNull(
                vacancyId, workerId, VacancyApplicationStatus.ACCEPTED))
                .thenReturn(Optional.of(new VacancyApplication(vacancyId, workerId, adminActorId, clock.instant())));
        assertThatThrownBy(() -> service().removeWorker(vacancyId, workerId, WorkerRemovalReason.OTHER, null, false,
                adminActorId)).isInstanceOf(ValidationException.class);

        verifyNoInteractions(events);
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
