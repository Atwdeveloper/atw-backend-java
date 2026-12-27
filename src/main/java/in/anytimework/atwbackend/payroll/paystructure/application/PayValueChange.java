package in.anytimework.atwbackend.payroll.paystructure.application;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;

/**
 * One value that a pay terms change changes (payroll redesign step 2e): a Benefit or Extra Pay component's value, and
 * for Overtime Pay its "starts after" hours, before and after the change, with the reason. A move lists only the
 * values that really differ, plus the components the new version adds or drops; a lock break lists the values the
 * Super Admin set. Built by {@code VacancyPayValueCarry}; the preview and the save return it, and the saved change
 * keeps it in its details ({@link VacancyPayChangeDetails}).
 *
 * <p><b>Stored contract.</b> Saved as JSON inside {@code vacancy_pay_change.details}: never rename or remove a
 * component without migrating the stored rows.</p>
 *
 * @param componentId       the component's identity id ({@code pay_component.id}), the same in every version
 * @param name              the component's name in the version from the change's date (for a dropped component: in the
 *                          version before)
 * @param unitLabel         the value's unit as the vacancy form shows it, e.g. {@code (×)} or
 *                          {@code (₹ per night shift)}, from the same version as {@code name}
 * @param unitLabelBefore   the unit of {@code before} when it differs from {@code unitLabel} (reason
 *                          {@link PayValueChangeReason#UNIT_CHANGED}: the new version changed the component's
 *                          calculation method or what it is paid for); {@code null} otherwise. When two methods read
 *                          alike (the two "%" methods), both labels name their method, e.g. {@code (% of Pay Rate)}
 * @param before            the value in force before the change; {@code null} when the component is new
 * @param after             the value in force from the change's date; {@code null} when the component is dropped
 * @param startsAfterBefore Overtime Pay's "starts after" hours before the change; {@code null} for every other
 *                          component, and when Overtime Pay is new
 * @param startsAfterAfter  Overtime Pay's "starts after" hours from the change's date; {@code null} for every other
 *                          component, and when Overtime Pay is dropped
 * @param reason            why it changes
 */
public record PayValueChange(UUID componentId, String name, String unitLabel, String unitLabelBefore,
                             BigDecimal before, BigDecimal after, Integer startsAfterBefore, Integer startsAfterAfter,
                             PayValueChangeReason reason) {

    public PayValueChange {
        Objects.requireNonNull(componentId, "componentId");
        Objects.requireNonNull(reason, "reason");
    }

    /** A change whose unit stays the same ({@code unitLabelBefore} {@code null}). */
    public PayValueChange(UUID componentId, String name, String unitLabel, BigDecimal before, BigDecimal after,
                          Integer startsAfterBefore, Integer startsAfterAfter, PayValueChangeReason reason) {
        this(componentId, name, unitLabel, null, before, after, startsAfterBefore, startsAfterAfter, reason);
    }

    /**
     * Whether the change may lower pay for the vacancy's current workers: a value that goes down, a component with a
     * value other than 0 dropped, Overtime "starts after" hours that go up (overtime then starts later, so fewer hours
     * are paid as overtime), or a unit change (numbers in two units can't be compared, so it always deserves a look).
     * The preview and the save add a warning for each one; nothing is refused (plan §17: lowering pay for current
     * workers is a question for the lawyer). The values are compared as numbers ({@code compareTo}, so
     * {@code 30.0000} and {@code 30} are equal).
     */
    public boolean lowersPay() {
        if (reason == PayValueChangeReason.UNIT_CHANGED) {
            return true;
        }
        if (reason == PayValueChangeReason.DROPPED || (before != null && after == null)) {
            return before == null || before.signum() != 0;
        }
        if (before != null && after != null && after.compareTo(before) < 0) {
            return true;
        }
        return startsAfterBefore != null && startsAfterAfter != null && startsAfterAfter > startsAfterBefore;
    }
}
