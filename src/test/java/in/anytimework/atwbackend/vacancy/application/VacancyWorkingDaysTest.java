package in.anytimework.atwbackend.vacancy.application;

import in.anytimework.atwbackend.payroll.application.lookup.FestivalLookup;
import in.anytimework.atwbackend.vacancy.domain.PayoutFrequency;
import in.anytimework.atwbackend.vacancy.domain.Vacancy;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Week-offs and festivals are both days off in the vacancy's working-day checks (plan §18 BC-8). */
class VacancyWorkingDaysTest {

    // Mon 30 Nov 2026 to Sun 6 Dec 2026; Sunday is the week-off.
    private static final LocalDate MON = LocalDate.of(2026, 11, 30);
    private static final LocalDate SUN = LocalDate.of(2026, 12, 6);

    private final FestivalLookup festivals = mock(FestivalLookup.class);
    private final VacancyWorkingDays workingDays = new VacancyWorkingDays(festivals);

    @Test
    void firstWorkingDay_skipsFestivalsAndWeekOffs() {
        Vacancy vacancy = vacancyWithId();
        when(festivals.festivals(any(), any(), any(), any(), any())).thenReturn(Map.of(
                MON, festival(MON), MON.plusDays(1), festival(MON.plusDays(1))));

        assertThat(workingDays.firstWorkingDay(vacancy, MON, SUN)).isEqualTo(MON.plusDays(2));
        assertThat(workingDays.firstWorkingDay(vacancy, SUN, SUN)).as("a Sunday alone: no working day").isNull();
    }

    @Test
    void countWorkingDays_leavesOutFestivalsAndWeekOffs_andStopsAtEnough() {
        Vacancy vacancy = vacancyWithId();
        when(festivals.festivals(any(), any(), any(), any(), any())).thenReturn(Map.of(MON, festival(MON)));

        assertThat(workingDays.countWorkingDays(vacancy, MON, SUN, 100)).as("Tue to Sat").isEqualTo(5);
        assertThat(workingDays.countWorkingDays(vacancy, MON, SUN, 2)).isEqualTo(2);
    }

    @Test
    void aVacancyNotSavedYet_hasNoFestivals_andTheLookupIsNotAsked() {
        Vacancy vacancy = vacancy();

        assertThat(workingDays.countWorkingDays(vacancy, MON, SUN, 100)).isEqualTo(6);
        verifyNoInteractions(festivals);
    }

    private static Vacancy vacancyWithId() {
        Vacancy vacancy = vacancy();
        ReflectionTestUtils.setField(vacancy, "id", UUID.randomUUID());
        return vacancy;
    }

    private static Vacancy vacancy() {
        return new Vacancy("VAC0000003", UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), VacancyType.DAILY, 1,
                new BigDecimal("600.00"), MON, SUN, LocalTime.of(9, 0), LocalTime.of(17, 0), 30, true, false,
                new String[] {"SUNDAY"}, false, PayoutFrequency.DAILY, List.of(), false, null, null, false, true, null);
    }

    private static FestivalLookup.FestivalDay festival(LocalDate date) {
        return new FestivalLookup.FestivalDay(UUID.randomUUID(), UUID.randomUUID(), date, "Festival",
                BigDecimal.valueOf(2));
    }
}
