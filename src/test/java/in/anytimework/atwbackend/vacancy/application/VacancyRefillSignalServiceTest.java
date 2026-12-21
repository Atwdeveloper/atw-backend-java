package in.anytimework.atwbackend.vacancy.application;

import in.anytimework.atwbackend.payroll.application.lookup.PayrollSettingLookup;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
import in.anytimework.atwbackend.vacancy.domain.AssignmentEndedReason;
import in.anytimework.atwbackend.vacancy.domain.PayoutFrequency;
import in.anytimework.atwbackend.vacancy.domain.Vacancy;
import in.anytimework.atwbackend.vacancy.domain.VacancyRefillSignal;
import in.anytimework.atwbackend.vacancy.domain.VacancyRefillSignalRepository;
import in.anytimework.atwbackend.vacancy.domain.VacancyRefillSignalStatus;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Pure unit tests (no Spring context, no DB) for {@link VacancyRefillSignalService#triggerIfEligible}'s
 * eligibility logic (governing spec Sec 6.5 - "provided at least the admin minimum days remain before the
 * end date") and {@link VacancyRefillSignalService#closeOpenSignal}. Today is fixed at 2026-11-27; this
 * vacancy's {@code endDate} is 2026-12-31 (34 days remaining), and the seeded
 * {@code AUTO_REFILL_MIN_DAYS_REMAINING} is stubbed to 7 unless a test overrides it.
 */
class VacancyRefillSignalServiceTest {

    private final VacancyRefillSignalRepository signals = mock(VacancyRefillSignalRepository.class);
    private final VacancyRepository vacancies = mock(VacancyRepository.class);
    private final PayrollSettingLookup payrollSettingLookup = mock(PayrollSettingLookup.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-11-27T06:00:00Z"), ZoneOffset.UTC);

    private final UUID vacancyId = UUID.randomUUID();
    private final UUID companyId = UUID.randomUUID();

    private VacancyRefillSignalService service() {
        return new VacancyRefillSignalService(signals, vacancies, payrollSettingLookup, clock);
    }

    private Vacancy aVacancy(boolean autoRefillEnabled, int headcountRequired, int headcountFilled, LocalDate endDate) {
        Vacancy vacancy = new Vacancy("VAC0000001", companyId, UUID.randomUUID(), UUID.randomUUID(), VacancyType.DAILY,
                headcountRequired, new BigDecimal("600.00"), LocalDate.of(2026, 11, 1), endDate,
                LocalTime.of(9, 0), LocalTime.of(17, 0), 30, true, false,
                new String[]{"SUNDAY"}, false, null, null, null, PayoutFrequency.WEEKLY, null, null,
                false, null, null, false, autoRefillEnabled, null, null);
        org.springframework.test.util.ReflectionTestUtils.setField(vacancy, "id", vacancyId);
        for (int i = 0; i < headcountFilled; i++) {
            vacancy.incrementHeadcountFilled();
        }
        return vacancy;
    }

    private void stubMinDaysRemaining(String days) {
        when(payrollSettingLookup.getNumber(eq(PayrollSettingKey.AUTO_REFILL_MIN_DAYS_REMAINING), any()))
                .thenReturn(new BigDecimal(days));
    }

    // ---- triggerIfEligible: the three ALL-must-hold conditions, each tested in isolation ---------------

    @Test
    void triggerIfEligible_everyConditionHolds_raisesAnOpenSignal() {
        Vacancy vacancy = aVacancy(true, 5, 2, LocalDate.of(2026, 12, 31)); // 34 days remaining
        stubMinDaysRemaining("7");
        when(signals.existsByVacancyIdAndStatus(vacancyId, VacancyRefillSignalStatus.OPEN)).thenReturn(false);

        service().triggerIfEligible(vacancy, AssignmentEndedReason.COMPANY_REMOVAL);

        verify(signals).save(org.mockito.ArgumentMatchers.argThat(signal ->
                signal.getVacancyId().equals(vacancyId)
                        && signal.getStatus() == VacancyRefillSignalStatus.OPEN
                        && signal.getTriggeredReason() == AssignmentEndedReason.COMPANY_REMOVAL
                        && signal.getTriggeredAt().equals(clock.instant())));
    }

    @Test
    void triggerIfEligible_autoRefillDisabled_doesNotRaiseASignal() {
        Vacancy vacancy = aVacancy(false, 5, 2, LocalDate.of(2026, 12, 31));

        service().triggerIfEligible(vacancy, AssignmentEndedReason.COMPANY_REMOVAL);

        verify(signals, never()).save(any());
        verify(payrollSettingLookup, never()).getNumber(any(), any());
    }

    @Test
    void triggerIfEligible_headcountAlreadyFull_doesNotRaiseASignal() {
        Vacancy vacancy = aVacancy(true, 5, 5, LocalDate.of(2026, 12, 31)); // filled == required

        service().triggerIfEligible(vacancy, AssignmentEndedReason.COMPANY_REMOVAL);

        verify(signals, never()).save(any());
    }

    @Test
    void triggerIfEligible_tooFewDaysRemaining_doesNotRaiseASignal() {
        Vacancy vacancy = aVacancy(true, 5, 2, LocalDate.of(2026, 12, 2)); // 5 days remaining
        stubMinDaysRemaining("7");

        service().triggerIfEligible(vacancy, AssignmentEndedReason.COMPANY_REMOVAL);

        verify(signals, never()).save(any());
    }

    @Test
    void triggerIfEligible_exactlyTheMinimumDaysRemaining_raisesASignal() {
        // Boundary: ">=" the minimum, not "> " - 7 days remaining against a 7-day minimum must still fire.
        Vacancy vacancy = aVacancy(true, 5, 2, LocalDate.of(2026, 12, 4)); // exactly 7 days remaining
        stubMinDaysRemaining("7");
        when(signals.existsByVacancyIdAndStatus(vacancyId, VacancyRefillSignalStatus.OPEN)).thenReturn(false);

        service().triggerIfEligible(vacancy, AssignmentEndedReason.DAY1_NO_SHOW);

        verify(signals).save(any());
    }

    @Test
    void triggerIfEligible_anOpenSignalAlreadyExists_doesNotRaiseADuplicate() {
        Vacancy vacancy = aVacancy(true, 5, 2, LocalDate.of(2026, 12, 31));
        stubMinDaysRemaining("7");
        when(signals.existsByVacancyIdAndStatus(vacancyId, VacancyRefillSignalStatus.OPEN)).thenReturn(true);

        service().triggerIfEligible(vacancy, AssignmentEndedReason.AUTO_EXIT_ABSENCE);

        verify(signals, never()).save(any());
    }

    // ---- closeOpenSignal --------------------------------------------------------------------------

    @Test
    void closeOpenSignal_anOpenSignalExists_closesIt() {
        VacancyRefillSignal signal = new VacancyRefillSignal(vacancyId, Instant.parse("2026-11-20T00:00:00Z"),
                AssignmentEndedReason.COMPANY_REMOVAL);
        when(signals.findByVacancyIdAndStatus(vacancyId, VacancyRefillSignalStatus.OPEN)).thenReturn(Optional.of(signal));

        service().closeOpenSignal(vacancyId);

        assertThat(signal.getStatus()).isEqualTo(VacancyRefillSignalStatus.CLOSED);
        assertThat(signal.getClosedAt()).isEqualTo(clock.instant());
        verify(signals).save(signal);
    }

    @Test
    void closeOpenSignal_noOpenSignal_isANoOp() {
        when(signals.findByVacancyIdAndStatus(vacancyId, VacancyRefillSignalStatus.OPEN)).thenReturn(Optional.empty());

        service().closeOpenSignal(vacancyId);

        verify(signals, never()).save(any());
    }
}
