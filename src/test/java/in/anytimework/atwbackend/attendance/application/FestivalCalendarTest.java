package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.payroll.application.lookup.FestivalLookup;
import in.anytimework.atwbackend.payroll.application.lookup.FestivalLookup.FestivalDay;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCreditIngestionService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.vacancy.application.lookup.ShiftCalendar;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentSummary;
import in.anytimework.atwbackend.vacancy.domain.PayoutFrequency;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link FestivalCalendar}: the company festival calendar as attendance reads it (payroll redesign step 2f, plan §18
 * AY). The festival lookup and payroll are Mockito mocks; the assignment is a real record. No Spring, no database.
 */
class FestivalCalendarTest {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    /** Today: Tuesday 10 November 2026, 09:00 IST. */
    private static final LocalDate TODAY = LocalDate.of(2026, 11, 10);
    private static final UUID ADDRESS = UUID.randomUUID();
    private static final UUID FESTIVAL = UUID.randomUUID();

    private final FestivalLookup lookup = mock(FestivalLookup.class);
    private final PayrollCreditIngestionService payroll = mock(PayrollCreditIngestionService.class);
    private final FestivalCalendar calendar = new FestivalCalendar(lookup, payroll,
            Clock.fixed(TODAY.atTime(9, 0).atZone(IST).toInstant(), IST));

    /** A Daily vacancy from Monday 2 November 2026 to 31 December, 09:00-18:00 with an unpaid hour of lunch, Sunday off. */
    private final VacancyAssignmentSummary assignment = assignment(LocalDate.of(2026, 12, 31));

    private VacancyAssignmentSummary assignment(LocalDate vacancyEnd) {
        return new VacancyAssignmentSummary(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                true, LocalDate.of(2026, 10, 30).atTime(10, 0).atZone(IST).toInstant(), VacancyType.DAILY,
                LocalTime.of(9, 0), LocalTime.of(18, 0), Set.of(DayOfWeek.SUNDAY), new BigDecimal("800.00"), true,
                PayoutFrequency.DAILY, null, null, false, false, vacancyEnd, UUID.randomUUID(), ADDRESS,
                LocalDate.of(2026, 11, 2), null, null, 60, false, null);
    }

    private static FestivalDay festival(LocalDate date) {
        return new FestivalDay(FESTIVAL, UUID.randomUUID(), date, "Diwali", new BigDecimal("2"));
    }

    /** The lookup answers these festival dates for any range (the calendar only asks about dates in its range). */
    private void festivalsOn(LocalDate... dates) {
        Map<LocalDate, FestivalDay> days = new HashMap<>();
        for (LocalDate date : dates) {
            days.put(date, festival(date));
        }
        when(lookup.festivals(any(), any(), any(), any(), any())).thenReturn(Map.copyOf(days));
    }

    @Test
    void firstWorkingDay_isTheAssignmentsOwn_whenNoFestivalFallsOnIt() {
        LocalDate first = assignment.firstWorkingDay(IST);
        festivalsOn(first.plusDays(1));

        assertThat(calendar.firstWorkingDay(assignment)).isEqualTo(first);
    }

    @Test
    void firstWorkingDay_skipsFestivalsAndWeekOffs_toTheNextWorkingDay() {
        // AY-7: when day 1 is a festival, the day-1 check waits for the next day that is neither a festival nor a week-off.
        LocalDate first = assignment.firstWorkingDay(IST);
        festivalsOn(first, first.plusDays(1));

        assertThat(calendar.firstWorkingDay(assignment))
                .isEqualTo(ShiftCalendar.firstWorkingDayOnOrAfter(first.plusDays(2), Set.of(DayOfWeek.SUNDAY)));
    }

    @Test
    void firstWorkingDay_isNone_whenFestivalsFillEveryWorkingDayToTheVacancysEnd() {
        VacancyAssignmentSummary shortVacancy = assignment(LocalDate.of(2026, 11, 3));
        LocalDate first = shortVacancy.firstWorkingDay(IST);
        festivalsOn(first, first.plusDays(1), first.plusDays(2));

        assertThat(calendar.firstWorkingDay(shortVacancy)).isNull();
    }

    @Test
    void dayOff_isAWeekOffDayOrAFestival() {
        LocalDate monday = LocalDate.of(2026, 11, 9);
        festivalsOn(monday);

        assertThat(calendar.dayOff(assignment, monday)).isTrue();
        assertThat(calendar.dayOff(assignment, LocalDate.of(2026, 11, 8))).as("a Sunday").isTrue();
        assertThat(calendar.dayOff(assignment, LocalDate.of(2026, 11, 10))).isFalse();
    }

    @Test
    void forCrediting_readsFromDayOneToTheLastEmployedDay_orToTomorrowWhenThatIsLaterOrUnknown() {
        LocalDate first = LocalDate.of(2026, 11, 2);

        calendar.forCrediting(assignment, first, null);
        verify(lookup).festivals(assignment.companyId(), assignment.vacancyId(), ADDRESS, first, TODAY.plusDays(1));

        calendar.forCrediting(assignment, first, LocalDate.of(2026, 12, 31));
        verify(lookup, org.mockito.Mockito.times(2)).festivals(assignment.companyId(), assignment.vacancyId(), ADDRESS,
                first, TODAY.plusDays(1));

        calendar.forCrediting(assignment, first, LocalDate.of(2026, 11, 5));
        verify(lookup).festivals(assignment.companyId(), assignment.vacancyId(), ADDRESS, first,
                LocalDate.of(2026, 11, 5));
    }

    @Test
    void weekOffWorkNeedsApproval_alwaysOnAWeekOffThatIsNoFestival() {
        festivalsOn();

        assertThat(calendar.weekOffWorkNeedsApproval(assignment, LocalDate.of(2026, 11, 8), UUID.randomUUID(),
                Instant.now())).isTrue();
        verifyNoInteractions(payroll);
    }

    @Test
    void weekOffWorkNeedsApproval_onAFestival_isPayrollsAnswer_onOneWholeShiftWithBothExtrasPayable() {
        LocalDate sunday = LocalDate.of(2026, 11, 8);
        festivalsOn(sunday);
        UUID attendanceId = UUID.randomUUID();
        Instant checkIn = sunday.atTime(9, 5).atZone(IST).toInstant();
        when(payroll.weekOffWorkPaysMoreThanFestival(any())).thenReturn(false);

        assertThat(calendar.weekOffWorkNeedsApproval(assignment, sunday, attendanceId, checkIn)).isFalse();

        ArgumentCaptor<PayrollIngestionRequest> asked = ArgumentCaptor.forClass(PayrollIngestionRequest.class);
        verify(payroll).weekOffWorkPaysMoreThanFestival(asked.capture());
        PayrollIngestionRequest request = asked.getValue();
        assertThat(request.vacancyType()).isEqualTo(PayStructureType.DAILY);
        assertThat(request.trial()).isEqualTo(PayrollIngestionRequest.Trial.NONE);
        PayrollIngestionRequest.Day day = request.day();
        assertThat(day.date()).isEqualTo(sunday);
        assertThat(day.weekOff()).isTrue();
        assertThat(day.festivalId()).isEqualTo(FESTIVAL);
        assertThat(day.weekOffWorkPayable()).isTrue();
        assertThat(day.festivalWorkPayable()).isTrue();
        assertThat(day.minutesInShift()).isEqualTo(540);
        assertThat(day.attendanceId()).isEqualTo(attendanceId);
    }

    @Test
    void weekOffWorkNeedsApproval_isAsked_whenPayrollCantCompare() {
        LocalDate sunday = LocalDate.of(2026, 11, 8);
        festivalsOn(sunday);
        when(payroll.weekOffWorkPaysMoreThanFestival(any())).thenThrow(new IllegalStateException("rollback-only"));

        assertThat(calendar.weekOffWorkNeedsApproval(assignment, sunday, UUID.randomUUID(),
                sunday.atTime(9, 0).atZone(IST).toInstant())).isTrue();
    }
}
