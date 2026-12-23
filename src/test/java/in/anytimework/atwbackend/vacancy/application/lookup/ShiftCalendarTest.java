package in.anytimework.atwbackend.vacancy.application.lookup;

import in.anytimework.atwbackend.vacancy.domain.PayoutFrequency;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/**
 * Pure unit tests for {@link ShiftCalendar}, the one shift calendar the attendance and vacancy modules share (payroll
 * redesign plan §18 AO-Q4): the shift-end formula (MS §7.8), day 1 of an assignment (the first shift whose check-in
 * window was still open when the worker was accepted, never dated before the acceptance date) and the first working
 * day; plus the two {@link VacancyAssignmentSummary} helpers built on them.
 *
 * <p>1 December 2026 is a Tuesday; 5 December is a Saturday and 6 December a Sunday. Times are India time unless a test
 * says otherwise.</p>
 */
class ShiftCalendarTest {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final LocalDate DEC_1 = LocalDate.of(2026, 12, 1);
    private static final LocalDate DEC_2 = LocalDate.of(2026, 12, 2);
    /** The vacancy started before any acceptance below, so the acceptance decides day 1. */
    private static final LocalDate STARTED_EARLIER = LocalDate.of(2026, 11, 1);
    private static final LocalTime NINE = LocalTime.of(9, 0);
    private static final LocalTime SIX_PM = LocalTime.of(18, 0);
    private static final LocalTime TEN_PM = LocalTime.of(22, 0);
    private static final LocalTime SIX_AM = LocalTime.of(6, 0);

    /** {@code time} ("HH:mm" or "HH:mm:ss") on {@code date}, India time. */
    private static Instant ist(LocalDate date, String time) {
        return date.atTime(LocalTime.parse(time)).atZone(IST).toInstant();
    }

    /** Day 1 of a 09:00-18:00 vacancy that started earlier, for a worker accepted at {@code acceptedAt}. */
    private static LocalDate dayShiftDayOne(Instant acceptedAt) {
        return ShiftCalendar.firstEmployedDay(acceptedAt, STARTED_EARLIER, NINE, SIX_PM, IST);
    }

    /** Day 1 of a 22:00-06:00 vacancy that started earlier, for a worker accepted at {@code acceptedAt}. */
    private static LocalDate nightShiftDayOne(Instant acceptedAt) {
        return ShiftCalendar.firstEmployedDay(acceptedAt, STARTED_EARLIER, TEN_PM, SIX_AM, IST);
    }

    // =================================================================================================
    // shiftEnd - MS §7.8: an end at or before the start is on the next day
    // =================================================================================================

    @Test
    void shiftEnd_aDayShift_endsTheSameDay() {
        assertThat(ShiftCalendar.shiftEnd(DEC_1, NINE, SIX_PM)).isEqualTo(LocalDateTime.of(2026, 12, 1, 18, 0));
    }

    @Test
    void shiftEnd_aNightShift_endsTheNextMorning() {
        assertThat(ShiftCalendar.shiftEnd(DEC_1, TEN_PM, SIX_AM)).isEqualTo(LocalDateTime.of(2026, 12, 2, 6, 0));
    }

    @Test
    void shiftEnd_aShiftEndingAtMidnight_endsAtTheStartOfTheNextDay() {
        assertThat(ShiftCalendar.shiftEnd(DEC_1, LocalTime.of(16, 0), LocalTime.MIDNIGHT))
                .isEqualTo(LocalDateTime.of(2026, 12, 2, 0, 0));
    }

    @Test
    void shiftEnd_anEndEqualToTheStart_isA24HourShift() {
        assertThat(ShiftCalendar.shiftEnd(DEC_1, LocalTime.of(8, 0), LocalTime.of(8, 0)))
                .isEqualTo(LocalDateTime.of(2026, 12, 2, 8, 0));
    }

    // =================================================================================================
    // firstEmployedDay - day 1: the first shift whose check-in window was still open at the acceptance
    // =================================================================================================

    @Test
    void firstEmployedDay_acceptedBeforeTheShiftStarts_isThatDay() {
        assertThat(dayShiftDayOne(ist(DEC_1, "05:00"))).isEqualTo(DEC_1);
    }

    @Test
    void firstEmployedDay_acceptedWhileTheShiftRuns_isThatDay_upToTheLastSecond() {
        assertThat(dayShiftDayOne(ist(DEC_1, "10:00"))).isEqualTo(DEC_1);
        assertThat(dayShiftDayOne(ist(DEC_1, "17:59:59"))).isEqualTo(DEC_1);
    }

    /** AN-1: a shift takes its check-in up to its end, the end itself excluded. */
    @Test
    void firstEmployedDay_acceptedAtTheShiftEnd_isTheNextDay() {
        assertThat(dayShiftDayOne(ist(DEC_1, "18:00"))).isEqualTo(DEC_2);
    }

    @Test
    void firstEmployedDay_acceptedAfterTheShiftEnded_isTheNextDay() {
        assertThat(dayShiftDayOne(ist(DEC_1, "20:00"))).isEqualTo(DEC_2);
        assertThat(dayShiftDayOne(ist(DEC_1, "23:59"))).isEqualTo(DEC_2);
    }

    @Test
    void firstEmployedDay_aVacancyStartingLater_startsOnItsStartDate_whenEverTheWorkerWasAccepted() {
        LocalDate start = LocalDate.of(2026, 12, 15);

        assertThat(ShiftCalendar.firstEmployedDay(ist(DEC_1, "10:00"), start, NINE, SIX_PM, IST)).isEqualTo(start);
        assertThat(ShiftCalendar.firstEmployedDay(ist(DEC_1, "20:00"), start, NINE, SIX_PM, IST)).isEqualTo(start);
        // Accepted on the start date itself, after its shift ended: the day after.
        assertThat(ShiftCalendar.firstEmployedDay(ist(start, "20:00"), start, NINE, SIX_PM, IST))
                .isEqualTo(start.plusDays(1));
    }

    @Test
    void firstEmployedDay_withoutAVacancyStartDate_goesByTheAcceptanceAlone() {
        assertThat(ShiftCalendar.firstEmployedDay(ist(DEC_1, "10:00"), null, NINE, SIX_PM, IST)).isEqualTo(DEC_1);
        assertThat(ShiftCalendar.firstEmployedDay(ist(DEC_1, "20:00"), null, NINE, SIX_PM, IST)).isEqualTo(DEC_2);
    }

    /** A 22:00-06:00 shift belongs to the day it starts; accepted before midnight, the worker joins the running shift. */
    @Test
    void firstEmployedDay_aNightShift_acceptedThatEvening_isThatDay() {
        assertThat(nightShiftDayOne(ist(DEC_1, "21:00"))).isEqualTo(DEC_1);
        assertThat(nightShiftDayOne(ist(DEC_1, "23:00"))).isEqualTo(DEC_1);
        assertThat(nightShiftDayOne(ist(DEC_1, "23:59"))).isEqualTo(DEC_1);
    }

    /**
     * Never goes back (user decision, 22 Dec): accepted after midnight, while the shift of 1 Dec still runs to 06:00,
     * the worker's day 1 is the shift of 2 Dec (22:00 that evening), never the shift of 1 Dec.
     */
    @Test
    void firstEmployedDay_aNightShift_acceptedAfterMidnight_neverGoesBackToTheShiftStillRunning() {
        assertThat(nightShiftDayOne(ist(DEC_2, "00:01"))).isEqualTo(DEC_2);
        assertThat(nightShiftDayOne(ist(DEC_2, "01:00"))).isEqualTo(DEC_2);
        assertThat(nightShiftDayOne(ist(DEC_2, "07:00"))).isEqualTo(DEC_2);
    }

    /** A 24-hour shift (end equal to start) dated 2 Dec runs to 08:00 on 3 Dec, so it is day 1 all through 2 Dec. */
    @Test
    void firstEmployedDay_a24HourShift_isTheAcceptanceDate_neverTheShiftStillRunningFromTheDayBefore() {
        LocalTime eight = LocalTime.of(8, 0);

        // 07:00 on 2 Dec: the shift of 1 Dec still runs to 08:00, but day 1 is never before the acceptance date.
        assertThat(ShiftCalendar.firstEmployedDay(ist(DEC_2, "07:00"), STARTED_EARLIER, eight, eight, IST))
                .isEqualTo(DEC_2);
        assertThat(ShiftCalendar.firstEmployedDay(ist(DEC_2, "23:00"), STARTED_EARLIER, eight, eight, IST))
                .isEqualTo(DEC_2);
    }

    /** A shift starting just after midnight: accepted late in the evening, the next date's shift (40 minutes away) is day 1. */
    @Test
    void firstEmployedDay_aShiftStartingAfterMidnight_acceptedLateInTheEvening_isTheNextDay() {
        LocalTime start = LocalTime.of(0, 30);
        LocalTime end = LocalTime.of(8, 30);

        assertThat(ShiftCalendar.firstEmployedDay(ist(DEC_1, "07:00"), STARTED_EARLIER, start, end, IST)).isEqualTo(DEC_1);
        assertThat(ShiftCalendar.firstEmployedDay(ist(DEC_1, "23:50"), STARTED_EARLIER, start, end, IST)).isEqualTo(DEC_2);
    }

    /** Dates and shift times are read in the zone the caller passes (the application clock's). */
    @Test
    void firstEmployedDay_readsTheAcceptanceInTheGivenZone() {
        Instant acceptedAt = Instant.parse("2026-12-01T14:00:00Z"); // 19:30 in India, 14:00 in UTC

        assertThat(ShiftCalendar.firstEmployedDay(acceptedAt, STARTED_EARLIER, NINE, SIX_PM, IST)).isEqualTo(DEC_2);
        assertThat(ShiftCalendar.firstEmployedDay(acceptedAt, STARTED_EARLIER, NINE, SIX_PM, ZoneOffset.UTC))
                .isEqualTo(DEC_1);
    }

    // =================================================================================================
    // firstWorkingDayOnOrAfter - week-off days skipped, at most one week looked at
    // =================================================================================================

    @Test
    void firstWorkingDayOnOrAfter_aWorkingDay_isThatDay() {
        assertThat(ShiftCalendar.firstWorkingDayOnOrAfter(DEC_1, Set.of(DayOfWeek.SUNDAY))).isEqualTo(DEC_1);
        assertThat(ShiftCalendar.firstWorkingDayOnOrAfter(DEC_1, Set.of())).isEqualTo(DEC_1);
    }

    @Test
    void firstWorkingDayOnOrAfter_skipsTheWeekOffDays() {
        LocalDate saturday = LocalDate.of(2026, 12, 5);
        LocalDate sunday = LocalDate.of(2026, 12, 6);
        LocalDate monday = LocalDate.of(2026, 12, 7);

        assertThat(ShiftCalendar.firstWorkingDayOnOrAfter(sunday, Set.of(DayOfWeek.SUNDAY))).isEqualTo(monday);
        assertThat(ShiftCalendar.firstWorkingDayOnOrAfter(saturday, Set.of(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)))
                .isEqualTo(monday);
    }

    /** Every day a week-off: no working day at all, and the search stops after one week instead of looping. */
    @Test
    void firstWorkingDayOnOrAfter_everyDayAWeekOff_isNull() {
        assertThat(assertTimeoutPreemptively(Duration.ofSeconds(5),
                () -> ShiftCalendar.firstWorkingDayOnOrAfter(DEC_1, EnumSet.allOf(DayOfWeek.class)))).isNull();
    }

    // =================================================================================================
    // VacancyAssignmentSummary.firstEmployedDay / firstWorkingDay
    // =================================================================================================

    /** A 09:00-18:00 assignment of a vacancy running {@code start} to {@code end}, accepted at {@code acceptedAt}. */
    private static VacancyAssignmentSummary assignment(Instant acceptedAt, LocalDate start, LocalDate end,
                                                       Set<DayOfWeek> weekOffDays) {
        return new VacancyAssignmentSummary(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                true, acceptedAt, VacancyType.DAILY, NINE, SIX_PM, weekOffDays, new BigDecimal("800.00"), false,
                PayoutFrequency.DAILY, null, null, false, false, end, UUID.randomUUID(), UUID.randomUUID(), start, null,
                null, 60, false, null);
    }

    @Test
    void summary_firstEmployedDay_isTheSharedDayOne() {
        VacancyAssignmentSummary acceptedInTheEvening = assignment(ist(DEC_1, "20:00"), STARTED_EARLIER,
                LocalDate.of(2026, 12, 31), Set.of(DayOfWeek.SUNDAY));

        assertThat(acceptedInTheEvening.firstEmployedDay(IST)).isEqualTo(DEC_2);
    }

    @Test
    void summary_firstWorkingDay_skipsAWeekOffDayOne() {
        // Accepted on Sat 5 Dec at 19:00: day 1 is Sun 6 Dec, a week-off, so the first working day is Mon 7 Dec.
        VacancyAssignmentSummary acceptedSaturdayEvening = assignment(ist(LocalDate.of(2026, 12, 5), "19:00"),
                STARTED_EARLIER, LocalDate.of(2026, 12, 31), Set.of(DayOfWeek.SUNDAY));

        assertThat(acceptedSaturdayEvening.firstEmployedDay(IST)).isEqualTo(LocalDate.of(2026, 12, 6));
        assertThat(acceptedSaturdayEvening.firstWorkingDay(IST)).isEqualTo(LocalDate.of(2026, 12, 7));
    }

    @Test
    void summary_firstWorkingDay_isNull_whenItWouldFallAfterTheVacancysEndDate() {
        // Same Saturday-evening acceptance, but the vacancy ends on Sun 6 Dec: no working day is left.
        VacancyAssignmentSummary endsOnTheWeekOff = assignment(ist(LocalDate.of(2026, 12, 5), "19:00"),
                STARTED_EARLIER, LocalDate.of(2026, 12, 6), Set.of(DayOfWeek.SUNDAY));

        assertThat(endsOnTheWeekOff.firstWorkingDay(IST)).isNull();
    }

    /** Not limited to the end date: accepted after the last shift ended, day 1 is after it and nothing is workable. */
    @Test
    void summary_acceptedAfterTheVacancysLastShift_hasADayOneAfterTheEndDate_andNoWorkingDay() {
        LocalDate lastDay = LocalDate.of(2026, 12, 4);
        VacancyAssignmentSummary tooLate = assignment(ist(lastDay, "19:00"), STARTED_EARLIER, lastDay,
                Set.of(DayOfWeek.SUNDAY));

        assertThat(tooLate.firstEmployedDay(IST)).isEqualTo(LocalDate.of(2026, 12, 5));
        assertThat(tooLate.firstWorkingDay(IST)).isNull();
    }

    @Test
    void summary_firstWorkingDay_isNull_whenEveryDayIsAWeekOff() {
        VacancyAssignmentSummary noWorkingDay = assignment(ist(DEC_1, "10:00"), STARTED_EARLIER,
                LocalDate.of(2026, 12, 31), EnumSet.allOf(DayOfWeek.class));

        assertThat(noWorkingDay.firstWorkingDay(IST)).isNull();
    }

    @Test
    void summary_firstWorkingDay_withoutAnEndDate_isNeverCutOff() {
        VacancyAssignmentSummary openEnded = assignment(ist(DEC_1, "20:00"), STARTED_EARLIER, null,
                Set.of(DayOfWeek.SUNDAY));

        assertThat(openEnded.firstWorkingDay(IST)).isEqualTo(DEC_2);
    }
}
