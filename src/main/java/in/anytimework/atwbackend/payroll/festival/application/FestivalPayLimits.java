package in.anytimework.atwbackend.payroll.festival.application;

import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureSpec;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * The Festival Pay multipliers a vacancy's pay terms allow (payroll redesign step 2f, plan §18 AY-3): its version's
 * active Festival Pay company limits. A festival's multiplier must fit them: the festival screens refuse a festival
 * that doesn't, and crediting pays no Festival Pay for a day whose festival doesn't (and raises an anomaly). Nothing is
 * ever clamped.
 *
 * @param componentId the version's Festival Pay component (the value crediting replaces with the multiplier)
 * @param lower       the company's lower limit; the component's own value when it has no company limits
 * @param upper       the company's upper limit; the component's own value when it has no company limits
 */
public record FestivalPayLimits(UUID componentId, BigDecimal lower, BigDecimal upper) {

    public FestivalPayLimits {
        Objects.requireNonNull(componentId, "componentId");
        Objects.requireNonNull(lower, "lower");
        Objects.requireNonNull(upper, "upper");
    }

    /**
     * The version's Festival Pay limits; empty when it has no active Festival Pay with a value (such a vacancy pays no
     * Festival Pay: a Salary worker is still paid the day).
     */
    public static Optional<FestivalPayLimits> of(PayStructureSpec spec) {
        Objects.requireNonNull(spec, "spec");
        for (ComponentSpec c : spec.calculationOrder()) {
            if (c.kind() != ComponentKind.FESTIVAL_PAY || !c.active() || c.value() == null) {
                continue;
            }
            BigDecimal lower = c.companyMin() != null ? c.companyMin() : c.value();
            BigDecimal upper = c.companyMax() != null ? c.companyMax() : c.value();
            return Optional.of(new FestivalPayLimits(c.componentId(), lower, upper));
        }
        return Optional.empty();
    }

    /** Whether {@code multiplier} is inside the limits (both ends included). */
    public boolean allows(BigDecimal multiplier) {
        return multiplier.compareTo(lower) >= 0 && multiplier.compareTo(upper) <= 0;
    }

    /** The limits in words, e.g. {@code 1× to 3×}, or {@code 2×} when both ends are the same. */
    public String text() {
        return text(lower, upper);
    }

    /** Limits in words, e.g. {@code 1× to 3×}, or {@code 2×} when both ends are the same. */
    public static String text(BigDecimal lower, BigDecimal upper) {
        return lower.compareTo(upper) == 0 ? times(lower) : times(lower) + " to " + times(upper);
    }

    /** A multiplier in words, e.g. {@code 2.5×}. */
    public static String times(BigDecimal multiplier) {
        return multiplier.stripTrailingZeros().toPlainString() + "×";
    }
}
