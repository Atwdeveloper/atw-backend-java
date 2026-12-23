package in.anytimework.atwbackend.payroll.statutory.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** How a statutory row's month total is rounded (plan §4.2; default: up to the rupee). */
public enum StatutoryRounding {
    /** Up to the next whole rupee. */
    UP,
    /** To the nearest whole rupee (half goes up). */
    NEAREST,
    /** No rounding to the rupee: kept to the paisa. */
    NONE;

    /** Applies this rounding to a month amount. */
    public BigDecimal apply(BigDecimal amount) {
        return switch (this) {
            case UP -> amount.setScale(0, RoundingMode.CEILING).setScale(2, RoundingMode.UNNECESSARY);
            case NEAREST -> amount.setScale(0, RoundingMode.HALF_UP).setScale(2, RoundingMode.UNNECESSARY);
            case NONE -> amount.setScale(2, RoundingMode.HALF_UP);
        };
    }
}
