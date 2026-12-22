package in.anytimework.atwbackend.payroll.application.lookup;

import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest.Day;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest.DayKind;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The day the sweep hands to payroll, and the shapes it refuses: a worked day needs its attendance row, its times and
 * its minutes inside the shift (plan §18 AJ-8), and only a worked week-off can have its week-off pay rejected (AL-3).
 */
class PayrollIngestionRequestDayTest {

    /** Sunday 11 October 2026, a week-off. */
    private static final LocalDate DATE = LocalDate.of(2026, 10, 11);
    private static final UUID ATTENDANCE = UUID.randomUUID();
    /** 09:00 and 18:00 IST on {@link #DATE}: the whole shift. */
    private static final Instant CHECK_IN = Instant.parse("2026-10-11T03:30:00Z");
    private static final Instant CHECK_OUT = Instant.parse("2026-10-11T12:30:00Z");

    private static final String NEEDS_ROW_AND_TIMES = "A worked day needs its attendance row, check-in and check-out";
    private static final String NEEDS_MINUTES = "A worked day needs its minutes inside the shift (0 or more)";
    private static final String ONLY_A_WORKED_WEEK_OFF = "Only a worked week-off can have its week-off pay rejected";

    /** A worked day on {@link #DATE}, the whole 9:00-18:00 shift (540 minutes inside it). */
    private static Day worked(boolean weekOff, boolean weekOffWorkRejected) {
        return new Day(DATE, DayKind.WORKED, weekOff, ATTENDANCE, CHECK_IN, CHECK_OUT, null, null, 540,
                weekOffWorkRejected);
    }

    /** A worked working day (not a week-off) with these facts. */
    private static Day worked(UUID attendanceId, Instant checkIn, Instant checkOut, Integer minutesInShift) {
        return new Day(DATE, DayKind.WORKED, false, attendanceId, checkIn, checkOut, null, null, minutesInShift, false);
    }

    @Test
    void aWorkedWeekOff_mayHaveItsWeekOffPayRejected_andItsTimeStillCounts() {
        Day rejected = worked(true, true);

        assertThat(rejected.weekOffWorkRejected()).isTrue();
        assertThat(rejected.anyTimeInShift()).as("its hours are still paid").isTrue();
        assertThat(worked(true, false).weekOffWorkRejected()).isFalse();
    }

    @Test
    void onlyAWorkedWeekOff_canHaveItsWeekOffPayRejected() {
        assertThatThrownBy(() -> worked(false, true))
                .isInstanceOf(IllegalArgumentException.class).hasMessage(ONLY_A_WORKED_WEEK_OFF);
        assertThatThrownBy(() -> new Day(DATE, DayKind.PAID_DAY_OFF, true, null, null, null, null, null, null, true))
                .isInstanceOf(IllegalArgumentException.class).hasMessage(ONLY_A_WORKED_WEEK_OFF);
    }

    @Test
    void aWorkedDay_needsItsRow_itsTimes_andItsMinutesInTheShift() {
        assertThatThrownBy(() -> worked(null, CHECK_IN, CHECK_OUT, 540))
                .isInstanceOf(IllegalArgumentException.class).hasMessage(NEEDS_ROW_AND_TIMES);
        assertThatThrownBy(() -> worked(ATTENDANCE, null, CHECK_OUT, 540))
                .isInstanceOf(IllegalArgumentException.class).hasMessage(NEEDS_ROW_AND_TIMES);
        assertThatThrownBy(() -> worked(ATTENDANCE, CHECK_IN, null, 540))
                .isInstanceOf(IllegalArgumentException.class).hasMessage(NEEDS_ROW_AND_TIMES);
        assertThatThrownBy(() -> worked(ATTENDANCE, CHECK_IN, CHECK_OUT, null))
                .isInstanceOf(IllegalArgumentException.class).hasMessage(NEEDS_MINUTES);
        assertThatThrownBy(() -> worked(ATTENDANCE, CHECK_IN, CHECK_OUT, -1))
                .isInstanceOf(IllegalArgumentException.class).hasMessage(NEEDS_MINUTES);
        assertThat(worked(ATTENDANCE, CHECK_IN, CHECK_OUT, 0).minutesInShift()).isZero();
    }

    @Test
    void theDateAndTheKind_areRequired() {
        assertThatThrownBy(() -> new Day(null, DayKind.WORKED, false, ATTENDANCE, CHECK_IN, CHECK_OUT, null, null, 540,
                false)).isInstanceOf(NullPointerException.class).hasMessage("date");
        assertThatThrownBy(() -> new Day(DATE, null, false, ATTENDANCE, CHECK_IN, CHECK_OUT, null, null, 540, false))
                .isInstanceOf(NullPointerException.class).hasMessage("kind");
    }

    @Test
    void aPaidDayOff_isAWholeWeekOff_withNothingRejected() {
        Day dayOff = Day.paidDayOff(DATE);

        assertThat(dayOff.kind()).isEqualTo(DayKind.PAID_DAY_OFF);
        assertThat(dayOff.weekOff()).isTrue();
        assertThat(dayOff.weekOffWorkRejected()).isFalse();
        assertThat(dayOff.attendanceId()).isNull();
        assertThat(dayOff.anyTimeInShift()).isTrue();
    }

    @Test
    void anyTimeInShift_needsAtLeastOneMinuteOfTheShift() {
        // In at 19:00 and out at 21:00 IST, after the 18:00 shift end: no minute inside the shift.
        Day afterTheShift = new Day(DATE, DayKind.WORKED, true, ATTENDANCE, Instant.parse("2026-10-11T13:30:00Z"),
                Instant.parse("2026-10-11T15:30:00Z"), 120, null, 0, false);

        assertThat(afterTheShift.anyTimeInShift()).isFalse();
        assertThat(worked(ATTENDANCE, CHECK_IN, CHECK_OUT, 1).anyTimeInShift()).isTrue();
    }
}
