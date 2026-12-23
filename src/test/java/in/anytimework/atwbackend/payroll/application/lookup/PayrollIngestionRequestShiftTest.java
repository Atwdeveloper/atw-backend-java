package in.anytimework.atwbackend.payroll.application.lookup;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The shift's paid minutes (plan §18 AJ-7) and a part day's share of it (AJ-8), on the plan's 9:00-18:00 example; and
 * how long after its end a shift still takes its check-out (AL-10, AO-Q1), the window AO-Q2's publish check uses.
 */
class PayrollIngestionRequestShiftTest {

    /** 9:00 to 18:00 with a 1-hour unpaid lunch: 540 minutes, 480 paid. */
    private static final PayrollIngestionRequest.Shift DAY_SHIFT =
            new PayrollIngestionRequest.Shift(LocalTime.of(9, 0), LocalTime.of(18, 0), 60, false);

    @Test
    void spanAndPaidMinutes() {
        assertThat(DAY_SHIFT.spanMinutes()).isEqualTo(540);
        assertThat(DAY_SHIFT.paidMinutes()).isEqualTo(480);
        assertThat(new PayrollIngestionRequest.Shift(LocalTime.of(9, 0), LocalTime.of(18, 0), 60, true).paidMinutes())
                .isEqualTo(540); // a paid lunch is paid time
        PayrollIngestionRequest.Shift night =
                new PayrollIngestionRequest.Shift(LocalTime.of(22, 0), LocalTime.of(6, 0), 30, false);
        assertThat(night.spanMinutes()).isEqualTo(480);
        assertThat(night.paidMinutes()).isEqualTo(450);
    }

    @Test
    void share_isTheMinutesPresentOverTheWholeSpan_soTheLunchComesOffInProportion() {
        // The plan's examples on ₹800 a day: 13:00-18:00 -> ₹444.44, 9:16-18:00 -> ₹776.30, 9:00-17:00 -> ₹711.11.
        assertThat(money(DAY_SHIFT.share(300))).isEqualByComparingTo("444.44");
        assertThat(money(DAY_SHIFT.share(524))).isEqualByComparingTo("776.30");
        assertThat(money(DAY_SHIFT.share(480))).isEqualByComparingTo("711.11");
        assertThat(DAY_SHIFT.share(540)).isEqualTo(BigDecimal.ONE);
        assertThat(DAY_SHIFT.share(600)).isEqualTo(BigDecimal.ONE); // never more than the whole day
        assertThat(DAY_SHIFT.share(0)).isEqualByComparingTo("0");
    }

    @Test
    void negativeMinutesAreRefused() {
        assertThatThrownBy(() -> DAY_SHIFT.share(-1)).isInstanceOf(IllegalArgumentException.class);
    }

    // ---- the check-out window (plan §18 AL-10, AO-Q1, AO-Q2) ------------------------------------------------------

    private static Duration window(int startHour, int startMinute, int endHour, int endMinute, int cutOffHours,
                                   int earliestCheckInHours) {
        return PayrollIngestionRequest.Shift.checkOutWindow(LocalTime.of(startHour, startMinute),
                LocalTime.of(endHour, endMinute), cutOffHours, earliestCheckInHours);
    }

    @Test
    void checkOutWindow_isTheCutOff_onOrdinaryShifts() {
        // The seeds (cut-off 4 h, earliest check-in 2 h): the next shift's check-in opens long after the cut-off.
        assertThat(window(9, 0, 18, 0, 4, 2)).isEqualTo(Duration.ofHours(4));
        assertThat(window(22, 0, 6, 0, 4, 2)).isEqualTo(Duration.ofHours(4)); // a night shift: 14 h until 20:00
        assertThat(window(9, 0, 18, 0, 12, 2)).isEqualTo(Duration.ofHours(12)); // 13 h until 07:00
    }

    @Test
    void checkOutWindow_endsWhenTheNextShiftsCheckInOpens_whenThatIsSooner() {
        assertThat(window(8, 0, 20, 0, 12, 2)).isEqualTo(Duration.ofHours(10)); // the cut-off raised: opens 06:00
        assertThat(window(9, 0, 18, 0, 4, 12)).isEqualTo(Duration.ofHours(3)); // a 12-hour earliest check-in: 21:00
        assertThat(window(6, 0, 0, 0, 4, 2)).isEqualTo(Duration.ofHours(4)); // 18 h: a tie, both at 04:00
        assertThat(window(6, 0, 1, 0, 4, 2)).isEqualTo(Duration.ofHours(3)); // 19 h
        assertThat(window(6, 0, 2, 0, 4, 2)).isEqualTo(Duration.ofHours(2)); // 20 h
        assertThat(window(6, 0, 2, 30, 4, 2)).isEqualTo(Duration.ofMinutes(90)); // 20 h 30 min: opens 04:00
        assertThat(window(6, 0, 2, 30, 4, 0)).isEqualTo(Duration.ofMinutes(210)); // opens at the 06:00 start
    }

    @Test
    void checkOutWindow_isNeverNegative_andAnEndEqualToTheStartIsA24HourShift() {
        assertThat(window(6, 0, 4, 0, 4, 2)).isZero(); // 22 h: the next check-in opens right at the end
        assertThat(window(6, 0, 5, 0, 4, 2)).isZero(); // 23 h: it opens at 04:00, an hour before the end
        assertThat(window(8, 0, 8, 0, 4, 0)).isZero(); // 24 h: the next shift starts as this one ends
        assertThat(window(8, 0, 8, 0, 12, 12)).isZero();
    }

    @Test
    void checkOutWindow_isExactToTheSecond() {
        assertThat(PayrollIngestionRequest.Shift.checkOutWindow(LocalTime.of(6, 0, 30), LocalTime.of(2, 30), 4, 2))
                .isEqualTo(Duration.ofHours(1).plusMinutes(30).plusSeconds(30));
        assertThat(PayrollIngestionRequest.Shift.checkOutWindow(LocalTime.of(6, 0), LocalTime.of(0, 59, 59), 4, 2))
                .isEqualTo(Duration.ofHours(3).plusSeconds(1));
    }

    @Test
    void checkOutWindow_negativeHoursAreRefused() {
        assertThatThrownBy(() -> window(9, 0, 18, 0, -1, 2)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> window(9, 0, 18, 0, 4, -1)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void checkOutWindow_isAoQ1sClosingTime_lessTheShiftEnd_onEveryHalfHourShift() {
        // AO-Q1 as approved: day D stops taking its check-out at max(end(D), min(end(D) + cut-off, start(D+1) - the
        // earliest check-in)). Worked out here on real date-times, for every start and end on the half hour.
        LocalDate day = LocalDate.of(2026, 12, 1);
        for (int s = 0; s < 48; s++) {
            for (int e = 0; e < 48; e++) {
                LocalTime start = LocalTime.MIDNIGHT.plusMinutes(30L * s);
                LocalTime end = LocalTime.MIDNIGHT.plusMinutes(30L * e);
                LocalDateTime endAt = (end.isAfter(start) ? day : day.plusDays(1)).atTime(end);
                for (int cutOff : new int[]{1, 4, 12}) {
                    for (int earliest : new int[]{0, 2, 12}) {
                        LocalDateTime byCutOff = endAt.plusHours(cutOff);
                        LocalDateTime nextOpens = day.plusDays(1).atTime(start).minusHours(earliest);
                        LocalDateTime closes = byCutOff.isBefore(nextOpens) ? byCutOff : nextOpens;
                        LocalDateTime closesAt = closes.isBefore(endAt) ? endAt : closes;
                        assertThat(PayrollIngestionRequest.Shift.checkOutWindow(start, end, cutOff, earliest))
                                .as("%s-%s, cut-off %d h, earliest check-in %d h", start, end, cutOff, earliest)
                                .isEqualTo(Duration.between(endAt, closesAt));
                    }
                }
            }
        }
    }

    private static BigDecimal money(BigDecimal share) {
        return new BigDecimal("800").multiply(share).setScale(2, RoundingMode.HALF_UP);
    }
}
