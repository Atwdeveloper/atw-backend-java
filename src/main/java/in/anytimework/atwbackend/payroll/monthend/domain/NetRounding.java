package in.anytimework.atwbackend.payroll.monthend.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * How a worker's month net is rounded at month end (step 2c, plan §18 AZ-4): the Payroll Setting "Month-end net
 * rounding" ({@code MONTH_END_NET_ROUNDING}), whose choice tokens are these names.
 */
public enum NetRounding {
    /** Up to the next whole rupee; a negative net moves toward zero (the starting value). */
    UP_TO_RUPEE,
    /** Kept to the paisa: the net before rounding is the net. */
    PAISA;

    /**
     * Rounds a net before rounding (already to the paisa).
     *
     * @param netBeforeRounding the month's net before rounding, 2 decimals
     * @return the net, 2 decimals
     */
    public BigDecimal apply(BigDecimal netBeforeRounding) {
        return switch (this) {
            case UP_TO_RUPEE -> netBeforeRounding.setScale(0, RoundingMode.CEILING).setScale(2, RoundingMode.UNNECESSARY);
            case PAISA -> netBeforeRounding.setScale(2, RoundingMode.HALF_UP);
        };
    }

    /** The setting's choice token for this value, or {@code null} for an unknown token. */
    public static NetRounding fromToken(String token) {
        for (NetRounding value : values()) {
            if (value.name().equals(token)) {
                return value;
            }
        }
        return null;
    }
}
