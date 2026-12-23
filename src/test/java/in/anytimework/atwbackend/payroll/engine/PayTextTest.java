package in.anytimework.atwbackend.payroll.engine;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Unit tests (no Spring, no database) for {@link PayText}: every example in design §7.2, plus the traps it exists to
 * avoid (HALF_EVEN rounding and Western grouping, mockup-engine §3.4; pasted no-break spaces, which Java's plain
 * {@code \s} misses). Numbers are built from strings, never from doubles, so 2.405 really is 2.405.
 */
class PayTextTest {

    @ParameterizedTest(name = "inr({0}, 2) = {1}")
    @CsvSource(delimiter = '|', value = {
            // HALF_UP, not HALF_EVEN: DecimalFormat would print 2.40 and 7,407.52.
            "2.405       | ₹2.41",
            "7407.525    | ₹7,407.53",
            // Indian lakh grouping, not 123,456.70 / 1,234,567.89.
            "123456.7    | ₹1,23,456.70",
            "1234567.891 | ₹12,34,567.89",
            // The minus sign follows the ROUNDED value: -0.004 rounds to zero, so no sign.
            "-0.004      | ₹0.00",
            "-50         | −₹50.00",
    })
    void inr_roundsHalfUp_groupsInLakhs_andSignsOnlyARoundedNegative(String amount, String expected) {
        assertThat(PayText.inr(new BigDecimal(amount), 2)).isEqualTo(expected);
    }

    @Test
    void inr_minusIsTheUnicodeMinusSign_notAHyphen() {
        assertThat(PayText.inr(new BigDecimal("-50"), 2)).startsWith("−₹");
    }

    @Test
    void inr_withoutDecimalsArgument_usesTwoDecimals_andOtherDecimalCountsWork() {
        assertThat(PayText.inr(new BigDecimal("933.35"))).isEqualTo("₹933.35");
        assertThat(PayText.inr(new BigDecimal("93.625"), 3)).isEqualTo("₹93.625");
        assertThat(PayText.inr(new BigDecimal("7000"), 0)).isEqualTo("₹7,000");
        assertThat(PayText.inr(new BigDecimal("12345678.5"), 0)).isEqualTo("₹1,23,45,679");
        assertThat(PayText.inr(new BigDecimal("999.995"), 2)).isEqualTo("₹1,000.00");
        assertThat(PayText.inr(BigDecimal.ZERO, 2)).isEqualTo("₹0.00");
    }

    @Test
    void num_isInrWithoutTheRupeeSign() {
        assertThat(PayText.num(new BigDecimal("7000"), 0)).isEqualTo("7,000");
        assertThat(PayText.num(new BigDecimal("53.8455"), 1)).isEqualTo("53.8");
        assertThat(PayText.num(new BigDecimal("1234567.891"), 2)).isEqualTo("12,34,567.89");
        assertThat(PayText.num(new BigDecimal("-1234.56"), 1)).isEqualTo("−1,234.6");
        assertThat(PayText.num(new BigDecimal("-0.04"), 1)).isEqualTo("0.0");
    }

    @Test
    void inrAndNum_printNullAsADash_andRefuseNegativeDecimals() {
        assertThat(PayText.inr(null, 2)).isEqualTo("—");
        assertThat(PayText.num(null, 0)).isEqualTo("—");
        assertThatThrownBy(() -> PayText.inr(BigDecimal.ONE, -1)).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest(name = "fmtv({0}) = {1}")
    @CsvSource(delimiter = '|', value = {
            "8.3300   | 8.33",
            "2.0000   | 2",
            "81.665   | 81.665",
            "83.7475  | 83.7475",
            "16.2525  | 16.2525",
            "2.0825   | 2.0825",
            // At most 4 decimals, HALF_UP.
            "16.25255 | 16.2526",
            // Never scientific notation: stripTrailingZeros alone would give 1E+2 here.
            "100.0000 | 100",
            "0        | 0",
            "1E+1     | 10",
    })
    void fmtv_upToFourDecimalsHalfUp_trailingZerosDropped_plainNotation(String value, String expected) {
        assertThat(PayText.fmtv(new BigDecimal(value))).isEqualTo(expected);
    }

    @Test
    void fmtv_printsNullAsEmpty() {
        assertThat(PayText.fmtv(null)).isEmpty();
    }

    @Test
    void date_isDayMonthYearInEnglish() {
        assertThat(PayText.date(LocalDate.of(2026, 1, 1))).isEqualTo("01-Jan-2026");
        assertThat(PayText.date(LocalDate.of(2026, 12, 19))).isEqualTo("19-Dec-2026");
        assertThat(PayText.date(null)).isEqualTo("—");
    }

    @Test
    void cleanName_trimsAndCollapsesWhitespaceRuns_keepingCapitals() {
        assertThat(PayText.cleanName("  Shift \t  Allowance  ")).isEqualTo("Shift Allowance");
        assertThat(PayText.cleanName("House\nRent   Allowance")).isEqualTo("House Rent Allowance");
        assertThat(PayText.cleanName("HRA")).isEqualTo("HRA");
        assertThat(PayText.cleanName("   ")).isEmpty();
        assertThat(PayText.cleanName(null)).isEmpty();
    }

    @Test
    void normalizeName_ignoresCaseAndEverySpace_soShiftAllowanceEqualsShiftAllowanceWithASpace() {
        assertThat(PayText.normalizeName("ShiftAllowance")).isEqualTo(PayText.normalizeName("Shift Allowance"));
        assertThat(PayText.normalizeName(" shift  ALLOWANCE ")).isEqualTo("shiftallowance");
        assertThat(PayText.normalizeName("Shift\tAllowance")).isEqualTo("shiftallowance");
        assertThat(PayText.normalizeName("Shift Allowance")).isNotEqualTo(PayText.normalizeName("Shift Allowances"));
        assertThat(PayText.normalizeName(null)).isEmpty();
    }

    @ParameterizedTest(name = "U+{0} counts as a space")
    @ValueSource(strings = {"00A0", "202F", "2007", "2003", "3000", "FEFF"})
    void nameHelpers_treatPastedUnicodeSpacesLikeAnOrdinarySpace(String codePoint) {
        // Word, Excel and web pages paste no-break spaces (U+00A0, U+202F, U+2007); an Asian keyboard types U+3000;
        // a byte-order mark (U+FEFF) can come along at the start of copied text. The mockup's JavaScript treats all
        // of them as spaces, so a look-alike name must still clash, and a name made only of them is missing.
        String space = Character.toString(Integer.parseInt(codePoint, 16));
        assertThat(PayText.normalizeName("Shift" + space + "Allowance")).isEqualTo("shiftallowance");
        assertThat(PayText.normalizeName(space + "Shift Allowance")).isEqualTo(PayText.normalizeName("Shift Allowance"));
        assertThat(PayText.cleanName("Shift" + space + "Allowance")).isEqualTo("Shift Allowance");
        assertThat(PayText.cleanName(space + "Shift" + space + " \t" + space + "Allowance" + space))
                .isEqualTo("Shift Allowance");
        assertThat(PayText.cleanName(space + space)).isEmpty();
    }

    @Test
    void nameHelpers_keepZeroWidthJoiners_becauseIndianScriptsUseThemInsideWords() {
        // U+200C / U+200D are not spaces (neither in Unicode's White_Space nor in JavaScript's \s): they decide how
        // Devanagari letters join, so removing them would change the name itself.
        assertThat(PayText.normalizeName("a‌b")).isEqualTo("a‌b");
        assertThat(PayText.cleanName("a‍b")).isEqualTo("a‍b");
    }

    @Test
    void join_usesTheNamedSeparators() {
        assertThat(PayText.join(List.of("Basic Pay", "House Rent Allowance", "Conveyance Allowance"), PayText.PLUS))
                .isEqualTo("Basic Pay + House Rent Allowance + Conveyance Allowance");
        assertThat(PayText.join(List.of("Overtime Pay", "Week-off Work Pay", "Festival Pay"), PayText.COMMA))
                .isEqualTo("Overtime Pay, Week-off Work Pay, Festival Pay");
        assertThat(PayText.join(List.of("EPF", "ESIC", "Gratuity"), PayText.DOT)).isEqualTo("EPF · ESIC · Gratuity");
        assertThat(PayText.join(List.of("Basic Pay"), PayText.PLUS)).isEqualTo("Basic Pay");
        assertThat(PayText.join(List.of(), PayText.COMMA)).isEmpty();
        assertThat(PayText.join(null, PayText.COMMA)).isEmpty();
    }
}
