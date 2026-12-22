package in.anytimework.atwbackend.attendance.application;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The minutes present inside the shift (plan §18 AJ-8, spec §7.2's grace table), on the plan's 9:00-18:00 example shift
 * with a 15-minute grace.
 */
class ShiftPresenceTest {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final LocalDate DAY = LocalDate.of(2026, 12, 1);
    private static final LocalTime NINE = LocalTime.of(9, 0);
    private static final LocalTime SIX_PM = LocalTime.of(18, 0);

    private static Instant at(LocalDate date, String time) {
        return date.atTime(LocalTime.parse(time)).atZone(IST).toInstant();
    }

    private static long dayShift(String in, String out, int grace) {
        return ShiftPresence.minutesInShift(at(DAY, in), at(DAY, out), DAY, NINE, SIX_PM, grace, IST);
    }

    @Test
    void thePlansExamples() {
        assertThat(dayShift("13:00", "18:00", 15)).isEqualTo(300); // 5/9 of the day
        assertThat(dayShift("09:16", "18:00", 15)).isEqualTo(524); // one minute past the grace: from 9:16
        assertThat(dayShift("09:00", "17:00", 15)).isEqualTo(480); // leaving early: to the actual time
    }

    @Test
    void aCheckInBeforeTheShiftOrWithinTheGrace_countsFromTheShiftStart() {
        assertThat(dayShift("08:30", "18:00", 15)).isEqualTo(540);
        assertThat(dayShift("09:10", "18:00", 15)).isEqualTo(540);
        assertThat(dayShift("09:15", "18:00", 15)).isEqualTo(540); // exactly at the grace end is still within it
    }

    @Test
    void aCheckInPastTheGrace_byEvenSeconds_countsFromItsOwnMinute() {
        // 9:15:30 is after the grace (the same test that routes a late arrival); read to the minute: 9:15.
        long minutes = ShiftPresence.minutesInShift(at(DAY, "09:15:30"), at(DAY, "18:00"), DAY, NINE, SIX_PM, 15, IST);
        assertThat(minutes).isEqualTo(525);
    }

    @Test
    void timeAfterTheShiftEndNeverCounts_andAnEarlyLeavingIsReadToTheMinute() {
        assertThat(dayShift("09:00", "20:30", 15)).isEqualTo(540);
        assertThat(ShiftPresence.minutesInShift(at(DAY, "09:00"), at(DAY, "17:59:50"), DAY, NINE, SIX_PM, 15, IST))
                .isEqualTo(539);
    }

    @Test
    void noMinuteInsideTheShift_isZero() {
        assertThat(dayShift("19:00", "21:00", 15)).isZero(); // came after the shift ended
        assertThat(dayShift("06:00", "08:30", 15)).isZero(); // left before it started
        assertThat(dayShift("09:30", "09:30", 15)).isZero();
    }

    @Test
    void aNightShiftBelongsToTheDateItStarts_andEndsOnTheNextDay() {
        LocalTime ten = LocalTime.of(22, 0);
        LocalTime six = LocalTime.of(6, 0);
        LocalDate next = DAY.plusDays(1);
        assertThat(ShiftPresence.minutesInShift(at(DAY, "22:05"), at(next, "06:30"), DAY, ten, six, 15, IST))
                .isEqualTo(480);
        assertThat(ShiftPresence.minutesInShift(at(DAY, "23:00"), at(next, "03:00"), DAY, ten, six, 15, IST))
                .isEqualTo(240);
    }
}
