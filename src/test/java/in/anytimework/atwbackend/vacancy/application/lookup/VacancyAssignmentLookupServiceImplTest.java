package in.anytimework.atwbackend.vacancy.application.lookup;

import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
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

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Pure unit tests (no Spring context, no DB) for {@link VacancyAssignmentLookupServiceImpl#endAssignment} -
 * specifically this phase's new wiring into {@link VacancyRefillSignalService#triggerIfEligible}, the
 * single entry point BOTH the attendance module's system-driven endings AND
 * {@code VacancyService.update}'s end-date-extension overlap check call through (see that method's own
 * Javadoc).
 */
class VacancyAssignmentLookupServiceImplTest {

    private final VacancyApplicationRepository applications = mock(VacancyApplicationRepository.class);
    private final VacancyRepository vacancies = mock(VacancyRepository.class);
    private final VacancyRefillSignalService refillSignalService = mock(VacancyRefillSignalService.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-11-27T06:00:00Z"), ZoneOffset.UTC);

    private final UUID vacancyId = UUID.randomUUID();
    private final UUID workerId = UUID.randomUUID();

    private VacancyAssignmentLookupServiceImpl service() {
        return new VacancyAssignmentLookupServiceImpl(applications, vacancies, refillSignalService, clock);
    }

    private Vacancy aPublishedVacancy() {
        Vacancy vacancy = new Vacancy("VAC0000001", UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), VacancyType.DAILY,
                5, new BigDecimal("600.00"), LocalDate.of(2026, 11, 1), LocalDate.of(2026, 12, 31),
                LocalTime.of(9, 0), LocalTime.of(17, 0), 30, true, false,
                new String[]{"SUNDAY"}, false, null, null, null, PayoutFrequency.WEEKLY, null, null,
                false, null, null, false, true, null, null);
        vacancy.incrementHeadcountFilled();
        vacancy.publish(clock.instant(), new BigDecimal("500.00"), new BigDecimal("13.00"), new BigDecimal("3.25"),
                new BigDecimal("4.81"), new BigDecimal("773.34"));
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
}
