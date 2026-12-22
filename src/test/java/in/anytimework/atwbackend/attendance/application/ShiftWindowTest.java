package in.anytimework.atwbackend.attendance.application;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.ToIntFunction;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pure unit tests for {@link ShiftWindow} (payroll redesign step 1h-2; plan §18 AM-12, AN-1, AL-10): when a shift
 * starts and ends, when its check-in opens, when its check-out stops being taken, and which shift a check-in belongs
 * to. Every time is in Asia/Kolkata, the clock's zone. 1 December 2026 is a Tuesday.
 */
class ShiftWindowTest {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final LocalDate NOV_30 = LocalDate.of(2026, 11, 30);
    private static final LocalDate DEC_1 = LocalDate.of(2026, 12, 1);
    private static final LocalDate DEC_2 = LocalDate.of(2026, 12, 2);
    private static final LocalDate DEC_3 = LocalDate.of(2026, 12, 3);

    private static final LocalTime DAY_START = LocalTime.of(9, 0);
    private static final LocalTime DAY_END = LocalTime.of(18, 0);
    private static final LocalTime NIGHT_START = LocalTime.of(22, 0);
    private static final LocalTime NIGHT_END = LocalTime.of(6, 0);
    /** A shift that starts just after midnight and doesn't cross it (the AM-12 example). */
    private static final LocalTime EARLY_START = LocalTime.of(0, 30);
    private static final LocalTime EARLY_END = LocalTime.of(8, 30);
    /** A 24-hour shift: its end equals its start. */
    private static final LocalTime ROUND_THE_CLOCK = LocalTime.of(8, 0);

    private static Instant ist(LocalDate date, int hour, int minute) {
        return date.atTime(hour, minute).atZone(IST).toInstant();
    }

    /** The earliest check-in setting, the same on every shift date. */
    private static ToIntFunction<LocalDate> earliest(int hours) {
        return date -> hours;
    }

    /** The 9:00-18:00 shift with the seeded 2-hour earliest check-in. */
    private static Optional<LocalDate> dayShiftDateFor(Instant at) {
        return ShiftWindow.shiftDateFor(at, DAY_START, DAY_END, IST, earliest(2));
    }

    /** The 22:00-06:00 shift with the seeded 2-hour earliest check-in. */
    private static Optional<LocalDate> nightShiftDateFor(Instant at) {
        return ShiftWindow.shiftDateFor(at, NIGHT_START, NIGHT_END, IST, earliest(2));
    }

    // =================================================================================================
    // startAt / endAt
    // =================================================================================================

    @Test
    void startAt_isTheShiftStartOnTheShiftsOwnDate() {
        assertThat(ShiftWindow.startAt(DEC_1, DAY_START, IST)).isEqualTo(ist(DEC_1, 9, 0));
        assertThat(ShiftWindow.startAt(DEC_1, NIGHT_START, IST)).isEqualTo(ist(DEC_1, 22, 0));
    }

    @Test
    void endAt_dayShift_endsOnTheSameDate() {
        assertThat(ShiftWindow.endAt(DEC_1, DAY_START, DAY_END, IST)).isEqualTo(ist(DEC_1, 18, 0));
    }

    @Test
    void endAt_nightShiftCrossingMidnight_endsOnTheNextDate() {
        assertThat(ShiftWindow.endAt(DEC_1, NIGHT_START, NIGHT_END, IST)).isEqualTo(ist(DEC_2, 6, 0));
        // An end of exactly midnight is before the start too: the shift ends as the next day begins.
        assertThat(ShiftWindow.endAt(DEC_1, LocalTime.of(16, 0), LocalTime.MIDNIGHT, IST)).isEqualTo(ist(DEC_2, 0, 0));
    }

    @Test
    void endAt_aShiftWhoseEndEqualsItsStart_isA24HourShift() {
        assertThat(ShiftWindow.endAt(DEC_1, ROUND_THE_CLOCK, ROUND_THE_CLOCK, IST)).isEqualTo(ist(DEC_2, 8, 0));
    }

    // =================================================================================================
    // opensAt / cutOffAt
    // =================================================================================================

    @Test
    void opensAt_isTheShiftStartLessTheEarliestCheckInHours() {
        assertThat(ShiftWindow.opensAt(DEC_1, DAY_START, IST, 2)).isEqualTo(ist(DEC_1, 7, 0));
        assertThat(ShiftWindow.opensAt(DEC_1, DAY_START, IST, 0)).isEqualTo(ist(DEC_1, 9, 0));
    }

    @Test
    void opensAt_aShiftStartingJustAfterMidnight_opensTheEveningBefore() {
        assertThat(ShiftWindow.opensAt(DEC_1, EARLY_START, IST, 2)).isEqualTo(ist(NOV_30, 22, 30));
    }

    @Test
    void cutOffAt_isTheShiftEndPlusTheCutOffHours() {
        assertThat(ShiftWindow.cutOffAt(DEC_1, DAY_START, DAY_END, IST, 4)).isEqualTo(ist(DEC_1, 22, 0));
        assertThat(ShiftWindow.cutOffAt(DEC_1, NIGHT_START, NIGHT_END, IST, 4)).isEqualTo(ist(DEC_2, 10, 0));
        assertThat(ShiftWindow.cutOffAt(DEC_1, ROUND_THE_CLOCK, ROUND_THE_CLOCK, IST, 4)).isEqualTo(ist(DEC_2, 12, 0));
        assertThat(ShiftWindow.cutOffAt(DEC_1, DAY_START, DAY_END, IST, 1)).isEqualTo(ist(DEC_1, 19, 0));
    }

    // =================================================================================================
    // shiftDateFor - which shift a check-in belongs to
    // =================================================================================================

    @Test
    void shiftDateFor_dayShift_theWindowRunsFromTheEarliestCheckInUpToTheShiftEnd_theEndExcluded() {
        assertThat(dayShiftDateFor(ist(DEC_1, 6, 59))).isEmpty();
        assertThat(dayShiftDateFor(ist(DEC_1, 7, 0))).contains(DEC_1); // the window's start is included
        assertThat(dayShiftDateFor(ist(DEC_1, 9, 31))).contains(DEC_1);
        assertThat(dayShiftDateFor(ist(DEC_1, 17, 59))).contains(DEC_1);
        assertThat(dayShiftDateFor(ist(DEC_1, 18, 0))).isEmpty(); // at the shift end it's closed (AN-1)
        assertThat(dayShiftDateFor(ist(DEC_1, 23, 59))).isEmpty();
    }

    @Test
    void shiftDateFor_withNoEarliestCheckIn_theWindowOpensAtTheShiftStart() {
        assertThat(ShiftWindow.shiftDateFor(ist(DEC_1, 8, 59), DAY_START, DAY_END, IST, earliest(0))).isEmpty();
        assertThat(ShiftWindow.shiftDateFor(ist(DEC_1, 9, 0), DAY_START, DAY_END, IST, earliest(0))).contains(DEC_1);
    }

    @Test
    void shiftDateFor_nightShift_aCheckInAfterMidnightBelongsToThePreviousDaysShift() {
        assertThat(nightShiftDateFor(ist(DEC_1, 19, 59))).isEmpty();
        assertThat(nightShiftDateFor(ist(DEC_1, 20, 0))).contains(DEC_1);
        assertThat(nightShiftDateFor(ist(DEC_1, 23, 0))).contains(DEC_1);
        assertThat(nightShiftDateFor(ist(DEC_2, 2, 0))).contains(DEC_1); // the day before the check-in's own date
        assertThat(nightShiftDateFor(ist(DEC_2, 5, 59))).contains(DEC_1);
        assertThat(nightShiftDateFor(ist(DEC_2, 6, 0))).isEmpty();
        assertThat(nightShiftDateFor(ist(DEC_2, 20, 0))).contains(DEC_2);
    }

    /** AM-12: a 23:50 check-in for a 00:30 shift belongs to the next day's shift, not to the day it was made on. */
    @Test
    void shiftDateFor_aShiftStartingJustAfterMidnight_aLateEveningCheckInBelongsToTheNextDaysShift() {
        assertThat(ShiftWindow.shiftDateFor(ist(DEC_1, 22, 29), EARLY_START, EARLY_END, IST, earliest(2))).isEmpty();
        assertThat(ShiftWindow.shiftDateFor(ist(DEC_1, 22, 30), EARLY_START, EARLY_END, IST, earliest(2)))
                .contains(DEC_2);
        assertThat(ShiftWindow.shiftDateFor(ist(DEC_1, 23, 50), EARLY_START, EARLY_END, IST, earliest(2)))
                .contains(DEC_2); // the day after the check-in's own date
        assertThat(ShiftWindow.shiftDateFor(ist(DEC_2, 8, 29), EARLY_START, EARLY_END, IST, earliest(2)))
                .contains(DEC_2);
        assertThat(ShiftWindow.shiftDateFor(ist(DEC_2, 8, 30), EARLY_START, EARLY_END, IST, earliest(2))).isEmpty();
    }

    /**
     * A 24-hour 8:00 shift with a 2-hour earliest check-in: 1 Dec's window runs from 6:00 on 1 Dec to 8:00 on 2 Dec and
     * 2 Dec's from 6:00 on 2 Dec, so both hold 6:00-7:59 on 2 Dec. The next shift wins (AN-1).
     */
    @Test
    void shiftDateFor_a24HourShift_whereTwoWindowsOverlap_theNextShiftWins() {
        assertThat(ShiftWindow.shiftDateFor(ist(DEC_2, 5, 59), ROUND_THE_CLOCK, ROUND_THE_CLOCK, IST, earliest(2)))
                .contains(DEC_1); // only 1 Dec's window holds it
        assertThat(ShiftWindow.shiftDateFor(ist(DEC_2, 6, 0), ROUND_THE_CLOCK, ROUND_THE_CLOCK, IST, earliest(2)))
                .contains(DEC_2);
        assertThat(ShiftWindow.shiftDateFor(ist(DEC_2, 7, 0), ROUND_THE_CLOCK, ROUND_THE_CLOCK, IST, earliest(2)))
                .contains(DEC_2);
        assertThat(ShiftWindow.shiftDateFor(ist(DEC_3, 7, 59), ROUND_THE_CLOCK, ROUND_THE_CLOCK, IST, earliest(2)))
                .contains(DEC_3);
    }

    @Test
    void shiftDateFor_triesTheDayAfter_thenTheDay_thenTheDayBefore_withTheSettingInForceOnEachShiftDate() {
        List<LocalDate> asked = new ArrayList<>();
        ToIntFunction<LocalDate> earliestOnDate = date -> {
            asked.add(date);
            return date.equals(DEC_2) ? 3 : 0;
        };

        // 8:00 on 1 Dec: 2 Dec's window opens at 6:00 on 2 Dec, 1 Dec's (no earliest check-in that day) at 9:00, and
        // 30 Nov's closed at 18:00 on 30 Nov. None holds it.
        assertThat(ShiftWindow.shiftDateFor(ist(DEC_1, 8, 0), DAY_START, DAY_END, IST, earliestOnDate)).isEmpty();
        assertThat(asked).containsExactly(DEC_2, DEC_1, NOV_30);

        // 6:00 on 2 Dec: 2 Dec's 3-hour earliest check-in opens its window right then.
        assertThat(ShiftWindow.shiftDateFor(ist(DEC_2, 6, 0), DAY_START, DAY_END, IST, earliestOnDate)).contains(DEC_2);
    }

    // =================================================================================================
    // nextOpening - for the "check-in is closed" message
    // =================================================================================================

    @Test
    void nextOpening_dayShift_isTheNextWindowOpeningStrictlyAfterTheTime() {
        assertThat(ShiftWindow.nextOpening(ist(DEC_1, 6, 0), DAY_START, IST, earliest(2))).isEqualTo(ist(DEC_1, 7, 0));
        // At the very moment a window opens, the next opening is the following day's.
        assertThat(ShiftWindow.nextOpening(ist(DEC_1, 7, 0), DAY_START, IST, earliest(2))).isEqualTo(ist(DEC_2, 7, 0));
        assertThat(ShiftWindow.nextOpening(ist(DEC_1, 18, 0), DAY_START, IST, earliest(2))).isEqualTo(ist(DEC_2, 7, 0));
    }

    @Test
    void nextOpening_nightShift_afterTheMorningsShiftEnd_isThatEvening() {
        assertThat(ShiftWindow.nextOpening(ist(DEC_2, 6, 0), NIGHT_START, IST, earliest(2)))
                .isEqualTo(ist(DEC_2, 20, 0));
    }

    @Test
    void nextOpening_aShiftStartingJustAfterMidnight_opensTheEveningBefore() {
        assertThat(ShiftWindow.nextOpening(ist(DEC_1, 21, 0), EARLY_START, IST, earliest(2)))
                .isEqualTo(ist(DEC_1, 22, 30));
    }

    @Test
    void nextOpening_withNoEarliestCheckIn_isTheNextShiftStart() {
        assertThat(ShiftWindow.nextOpening(ist(DEC_1, 8, 0), DAY_START, IST, earliest(0))).isEqualTo(ist(DEC_1, 9, 0));
    }
}
