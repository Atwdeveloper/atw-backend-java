package in.anytimework.atwbackend.payroll.engine;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * Arrears after a late government notice (plan Example 9, CA list item 16): saved credits are <b>never recomputed</b>.
 * A rate that changes from an earlier date gives a correction in the current month, worked out on the base each saved
 * statutory row already used: base × (new rate − old rate) ÷ 100.
 *
 * <p>Example 9: Employee ESIC goes from 0.75% to 1% from 1 April, notified on 20 May. An April ESIC base of ₹10,000
 * gives a correction of ₹25.00 (deducted in May).</p>
 *
 * <p>Pure. The correction credits themselves (which credits, the May credit, its lines) are Phase 2; how a correction
 * meets a row's wage ceiling is part of CA item 16 and is decided there.</p>
 */
public final class StatutoryArrears {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private StatutoryArrears() {
    }

    /**
     * The correction for one saved statutory row: positive when the new rate is higher.
     *
     * @param savedBase        the base the saved row used
     * @param savedRatePercent the rate the saved row used
     * @param newRatePercent   the rate now in force for the row's date
     */
    public static BigDecimal correction(BigDecimal savedBase, BigDecimal savedRatePercent, BigDecimal newRatePercent) {
        Objects.requireNonNull(savedBase, "savedBase");
        Objects.requireNonNull(savedRatePercent, "savedRatePercent");
        Objects.requireNonNull(newRatePercent, "newRatePercent");
        return savedBase.multiply(newRatePercent.subtract(savedRatePercent, PayCalculator.MC), PayCalculator.MC)
                .divide(HUNDRED, PayCalculator.MC);
    }
}
