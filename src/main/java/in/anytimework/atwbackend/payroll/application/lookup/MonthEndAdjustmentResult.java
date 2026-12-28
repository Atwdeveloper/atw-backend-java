package in.anytimework.atwbackend.payroll.application.lookup;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;

/**
 * What {@link PayrollCreditIngestionService#postMonthEndAdjustment} did for one Salary assignment and work month.
 *
 * @param outcome    what happened
 * @param creditId   the MONTH_END_ADJUSTMENT credit posted now; {@code null} unless {@link Outcome#POSTED}
 * @param difference the amount the new credit carries (the new target minus what was already posted, either sign,
 *                   6 decimals); {@code null} unless {@link Outcome#POSTED}
 */
public record MonthEndAdjustmentResult(Outcome outcome, UUID creditId, BigDecimal difference) {

    /** What happened. */
    public enum Outcome {
        /** Nothing to adjust: payroll has no Salary day credit for the month (none, or all forfeited). */
        NOT_APPLICABLE,
        /** The month's figure is what is already posted (Calendar mode with nothing posted, or a repeat). */
        NO_CHANGE,
        /** A new adjustment credit was posted for the difference. */
        POSTED
    }

    /**
     * @throws NullPointerException     when the outcome is missing
     * @throws IllegalArgumentException when a credit id and a difference are given for an outcome other than POSTED,
     *                                  or missing for POSTED
     */
    public MonthEndAdjustmentResult {
        Objects.requireNonNull(outcome, "outcome");
        boolean posted = outcome == Outcome.POSTED;
        if (posted != (creditId != null) || posted != (difference != null)) {
            throw new IllegalArgumentException("A posted adjustment names its credit and difference; no other outcome"
                    + " does");
        }
    }

    /** Nothing to adjust: no Salary day credit for the month. */
    public static MonthEndAdjustmentResult notApplicable() {
        return new MonthEndAdjustmentResult(Outcome.NOT_APPLICABLE, null, null);
    }

    /** The month's figure is already posted. */
    public static MonthEndAdjustmentResult noChange() {
        return new MonthEndAdjustmentResult(Outcome.NO_CHANGE, null, null);
    }

    /** A new adjustment credit was posted. */
    public static MonthEndAdjustmentResult posted(UUID creditId, BigDecimal difference) {
        return new MonthEndAdjustmentResult(Outcome.POSTED, Objects.requireNonNull(creditId, "creditId"),
                Objects.requireNonNull(difference, "difference"));
    }
}
