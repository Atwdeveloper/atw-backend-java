package in.anytimework.atwbackend.payroll.application.lookup;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The shift's paid minutes (plan §18 AJ-7) and a part day's share of it (AJ-8), on the plan's 9:00-18:00 example. */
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

    private static BigDecimal money(BigDecimal share) {
        return new BigDecimal("800").multiply(share).setScale(2, RoundingMode.HALF_UP);
    }
}
