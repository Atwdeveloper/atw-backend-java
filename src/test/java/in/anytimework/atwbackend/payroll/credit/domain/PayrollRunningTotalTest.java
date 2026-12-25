package in.anytimework.atwbackend.payroll.credit.domain;

import org.junit.jupiter.api.Test;
import org.springframework.beans.BeanUtils;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The rules a worker's monthly {@link PayrollRunningTotal} keeps by itself (plan §9.5, §18 AS): a new credit only adds
 * to it; a correction may add or take off, but a total never goes below zero (its CHECK holds the same), and what could
 * not be taken off is returned so the caller can record it. Pure Java: no Spring context, no database.
 */
class PayrollRunningTotalTest {

    /** A row as the database holds it (6 decimals); the entity has no public constructor, JPA creates it. */
    private static PayrollRunningTotal total(String baseUsed, String amountUsed) {
        PayrollRunningTotal total = BeanUtils.instantiateClass(PayrollRunningTotal.class);
        ReflectionTestUtils.setField(total, "id", UUID.randomUUID());
        ReflectionTestUtils.setField(total, "workerId", UUID.randomUUID());
        ReflectionTestUtils.setField(total, "periodMonth", LocalDate.of(2026, 11, 1));
        ReflectionTestUtils.setField(total, "statutoryComponentId", UUID.randomUUID());
        ReflectionTestUtils.setField(total, "baseUsed", new BigDecimal(baseUsed).setScale(6));
        ReflectionTestUtils.setField(total, "amountUsed", new BigDecimal(amountUsed).setScale(6));
        return total;
    }

    @Test
    void applyCorrection_addsAnIncreaseInFull() {
        PayrollRunningTotal pf = total("12000", "1440");

        PayrollRunningTotal.Shortfall shortfall = pf.applyCorrection(new BigDecimal("125.5"), new BigDecimal("15.06"));

        assertThat(pf.getBaseUsed().toPlainString()).isEqualTo("12125.500000");
        assertThat(pf.getAmountUsed().toPlainString()).isEqualTo("1455.060000");
        assertThat(shortfall.base()).isZero();
        assertThat(shortfall.amount()).isZero();
    }

    @Test
    void applyCorrection_takesOffADecreaseThatFits() {
        PayrollRunningTotal pf = total("12000", "1440");

        PayrollRunningTotal.Shortfall shortfall = pf.applyCorrection(new BigDecimal("-700"), new BigDecimal("-84"));

        assertThat(pf.getBaseUsed().toPlainString()).isEqualTo("11300.000000");
        assertThat(pf.getAmountUsed().toPlainString()).isEqualTo("1356.000000");
        assertThat(shortfall.base()).isZero();
        assertThat(shortfall.amount()).isZero();
    }

    @Test
    void applyCorrection_takingOffExactlyEverything_leavesZero_withNoShortfall() {
        PayrollRunningTotal pf = total("700", "84");

        PayrollRunningTotal.Shortfall shortfall = pf.applyCorrection(new BigDecimal("-700"), new BigDecimal("-84"));

        assertThat(pf.getBaseUsed()).isZero();
        assertThat(pf.getAmountUsed()).isZero();
        assertThat(shortfall.base()).isZero();
        assertThat(shortfall.amount()).isZero();
    }

    @Test
    void applyCorrection_stopsAtZero_andReturnsWhatCouldNotBeTakenOff() {
        // The month holds less than the correction takes back (that day counted in another month's total).
        PayrollRunningTotal pf = total("500", "60");

        PayrollRunningTotal.Shortfall shortfall = pf.applyCorrection(new BigDecimal("-700"), new BigDecimal("-84"));

        assertThat(pf.getBaseUsed().toPlainString()).isEqualTo("0.000000");
        assertThat(pf.getAmountUsed().toPlainString()).isEqualTo("0.000000");
        assertThat(shortfall.base()).isEqualByComparingTo("200");
        assertThat(shortfall.amount()).isEqualByComparingTo("24");
    }

    @Test
    void applyCorrection_treatsTheBaseAndTheAmountApart() {
        // The base still holds the decrease, the amount doesn't: only the amount stops at zero.
        PayrollRunningTotal pf = total("1000", "10");

        PayrollRunningTotal.Shortfall shortfall = pf.applyCorrection(new BigDecimal("-100"), new BigDecimal("-12"));

        assertThat(pf.getBaseUsed()).isEqualByComparingTo("900");
        assertThat(pf.getAmountUsed()).isZero();
        assertThat(shortfall.base()).isZero();
        assertThat(shortfall.amount()).isEqualByComparingTo("2");
    }

    @Test
    void applyCorrection_needsBothChanges() {
        PayrollRunningTotal pf = total("12000", "1440");

        assertThatThrownBy(() -> pf.applyCorrection(null, BigDecimal.ONE)).isInstanceOf(NullPointerException.class)
                .hasMessage("baseDelta");
        assertThatThrownBy(() -> pf.applyCorrection(BigDecimal.ONE, null)).isInstanceOf(NullPointerException.class)
                .hasMessage("amountDelta");
        assertThat(pf.getBaseUsed()).isEqualByComparingTo("12000");
        assertThat(pf.getAmountUsed()).isEqualByComparingTo("1440");
    }

    @Test
    void add_stillOnlyGrows() {
        PayrollRunningTotal pf = total("12000", "1440");

        pf.add(new BigDecimal("700"), new BigDecimal("84"));

        assertThat(pf.getBaseUsed()).isEqualByComparingTo("12700");
        assertThat(pf.getAmountUsed()).isEqualByComparingTo("1524");
        assertThatThrownBy(() -> pf.add(new BigDecimal("-1"), BigDecimal.ZERO))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("A running total only grows");
        assertThatThrownBy(() -> pf.add(BigDecimal.ZERO, new BigDecimal("-1")))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("A running total only grows");
        assertThat(pf.getBaseUsed()).isEqualByComparingTo("12700");
    }

    @Test
    void aShortfall_isNeverNegativeOrMissing() {
        assertThatThrownBy(() -> new PayrollRunningTotal.Shortfall(new BigDecimal("-1"), BigDecimal.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PayrollRunningTotal.Shortfall(BigDecimal.ZERO, new BigDecimal("-0.000001")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PayrollRunningTotal.Shortfall(null, BigDecimal.ZERO))
                .isInstanceOf(NullPointerException.class).hasMessage("base");
        assertThatThrownBy(() -> new PayrollRunningTotal.Shortfall(BigDecimal.ZERO, null))
                .isInstanceOf(NullPointerException.class).hasMessage("amount");
    }
}
