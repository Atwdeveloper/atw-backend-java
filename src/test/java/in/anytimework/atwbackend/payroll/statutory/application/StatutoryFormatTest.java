package in.anytimework.atwbackend.payroll.statutory.application;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link StatutoryFormat#ratePercent}: how a late-notice text writes a rate (step 2a-3, plan §18 AT-3, AT-9). The save
 * warning and the arrears lines' notes both use it, so a rate reads the same in both: at least 2 decimals, more only
 * when the rate has them, whatever scale it was stored or typed with. Plain Java.
 */
class StatutoryFormatTest {

    /** 1 → 1.00%, 0.7500 → 0.75%, 0.1250 → 0.125%: the examples of the build brief, and the scales a rate comes in. */
    @Test
    void ratePercent_showsAtLeastTwoDecimals_andMoreOnlyWhenTheRateHasThem() {
        assertThat(StatutoryFormat.ratePercent(new BigDecimal("1"))).isEqualTo("1.00%");
        assertThat(StatutoryFormat.ratePercent(new BigDecimal("0.7500"))).isEqualTo("0.75%");
        assertThat(StatutoryFormat.ratePercent(new BigDecimal("0.1250"))).isEqualTo("0.125%");
        assertThat(StatutoryFormat.ratePercent(new BigDecimal("3.67"))).isEqualTo("3.67%");
        assertThat(StatutoryFormat.ratePercent(new BigDecimal("0.0001"))).isEqualTo("0.0001%");
        assertThat(StatutoryFormat.ratePercent(new BigDecimal("0.0000"))).isEqualTo("0.00%");
    }

    /**
     * A whole rate whose zeros strip to a negative scale (12, 10, 100) is still written in full, never as "1E+1%":
     * the stripped value is set back to 2 decimals and written plainly.
     */
    @Test
    void ratePercent_writesAWholeRateInFull_neverInScientificNotation() {
        assertThat(StatutoryFormat.ratePercent(new BigDecimal("12"))).isEqualTo("12.00%");
        assertThat(StatutoryFormat.ratePercent(new BigDecimal("10.0000"))).isEqualTo("10.00%");
        assertThat(StatutoryFormat.ratePercent(new BigDecimal("1E+1"))).isEqualTo("10.00%");
        assertThat(StatutoryFormat.ratePercent(new BigDecimal("100"))).isEqualTo("100.00%");
    }

    /** No rate (a row a proposal left without one) is a dash, as every other statutory text writes "none". */
    @Test
    void ratePercent_ofNoRate_isADash() {
        assertThat(StatutoryFormat.ratePercent(null)).isEqualTo("-");
    }

    /** The change list's plain percent is unchanged: it strips every trailing zero ("12%", "0.5%"). */
    @Test
    void percent_stillStripsEveryTrailingZero() {
        assertThat(StatutoryFormat.percent(new BigDecimal("12.0000"))).isEqualTo("12%");
        assertThat(StatutoryFormat.percent(new BigDecimal("0.5000"))).isEqualTo("0.5%");
        assertThat(StatutoryFormat.percent(new BigDecimal("1E+1"))).isEqualTo("10%");
    }
}
