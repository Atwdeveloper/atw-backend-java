package in.anytimework.atwbackend.payroll.paystructure.domain;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * One component inside one Pay Structure version, in memory and immutable (design §4.3). The rule checker, the
 * engine and the services all work on this record (inside a {@link PayStructureSpec}) instead of on entities, so
 * they can be unit-tested without Spring or a database, and a proposed change can be checked before anything is
 * saved.
 *
 * <p>{@code componentId} is the IDENTITY id ({@code pay_component.id}), the same in every version; the version row's
 * own id never appears here. Base items and statutory ticks are identity ids too, so a rename never breaks them.</p>
 *
 * <p>What the constructor normalises, and what it deliberately does not:
 * <ul>
 *   <li>{@code insidePayRate} is fixed by section (design D17): always {@code true} in the Pay Rate Breakup, always
 *       {@code false} in Extra Pay; only Benefits keep the value given ("Included" or "Not included").</li>
 *   <li>The two id sets become unmodifiable copies that keep their order; {@code null} becomes an empty set.</li>
 *   <li>Nothing else is changed or checked: a spec may hold a wrong combination (say, a ceiling tick on Night
 *       Allowance after a bad Copy), and the rule checker must be able to see it to report it. Turning a request
 *       into a clean spec is the normaliser's job (design D17).</li>
 * </ul>
 *
 * @param method     {@code null} = no method (the Balance of Pay Rate, Cancellation Compensation)
 * @param value      {@code null} exactly when {@code method} is
 * @param companyMin the company's lower limit; {@code null} in the Pay Rate Breakup and on Cancellation Compensation
 * @param companyMax the company's upper limit; {@code null} together with {@code companyMin}
 * @param paidWhen   the event an Other Extra Pay is paid for; {@code null} for every other kind (see {@link #event()})
 * @param startsAfter Overtime Pay's "starts after" hours; {@code null} for every other kind
 */
public record ComponentSpec(
        UUID componentId,
        ComponentKind kind,
        String name,
        String payslipName,
        boolean active,
        int displayOrder,
        CalculationMethod method,
        BigDecimal value,
        boolean insidePayRate,
        BigDecimal companyMin,
        BigDecimal companyMax,
        boolean countsAsWages,
        Set<UUID> statutoryCategoryIds,
        Set<UUID> baseComponentIds,
        boolean applyBonusCeiling,
        PayEvent paidWhen,
        StartsAfter startsAfter) {

    public ComponentSpec {
        Objects.requireNonNull(componentId, "componentId");
        Objects.requireNonNull(kind, "kind");
        insidePayRate = switch (kind.section()) {
            case PAY_RATE_BREAKUP -> true;
            case BENEFITS -> insidePayRate;
            case EXTRA_PAY -> false;
        };
        statutoryCategoryIds = copyOf(statutoryCategoryIds);
        baseComponentIds = copyOf(baseComponentIds);
    }

    /** The section, which always follows from the kind. */
    public PaySection section() {
        return kind.section();
    }

    /**
     * The event this component is paid for: a built-in Extra Pay's fixed event, an Other Extra Pay's
     * {@code paidWhen}, and {@code null} for everything else (design §4.3). An Other Extra Pay with no
     * {@code paidWhen} gives {@code null}; the rule checker reports that, and nothing here assumes a default.
     */
    public PayEvent event() {
        return kind.fixedEvent() != null ? kind.fixedEvent() : paidWhen;
    }

    /**
     * Whether this is an "Included" benefit: a Benefits component inside the pay rate (design D17). Use this
     * everywhere the mockup reads {@code inside}, never {@code insidePayRate()} alone, because Pay Rate Breakup rows
     * are inside the rate too but are not "Included benefits".
     */
    public boolean included() {
        return section() == PaySection.BENEFITS && insidePayRate;
    }

    /** A copy with another active flag (status toggle). */
    public ComponentSpec withActive(boolean newActive) {
        return new ComponentSpec(componentId, kind, name, payslipName, newActive, displayOrder, method, value,
                insidePayRate, companyMin, companyMax, countsAsWages, statutoryCategoryIds, baseComponentIds,
                applyBonusCeiling, paidWhen, startsAfter);
    }

    /** A copy with another display order (reorder). */
    public ComponentSpec withDisplayOrder(int newDisplayOrder) {
        return new ComponentSpec(componentId, kind, name, payslipName, active, newDisplayOrder, method, value,
                insidePayRate, companyMin, companyMax, countsAsWages, statutoryCategoryIds, baseComponentIds,
                applyBonusCeiling, paidWhen, startsAfter);
    }

    /** A copy with other base items, e.g. after Copy drops the ones it can't map (design D7). */
    public ComponentSpec withBaseComponentIds(Set<UUID> newBaseComponentIds) {
        return new ComponentSpec(componentId, kind, name, payslipName, active, displayOrder, method, value,
                insidePayRate, companyMin, companyMax, countsAsWages, statutoryCategoryIds, newBaseComponentIds,
                applyBonusCeiling, paidWhen, startsAfter);
    }

    private static Set<UUID> copyOf(Set<UUID> ids) {
        if (ids == null || ids.isEmpty()) {
            return Set.of();
        }
        // Copy first: an immutable Set.of(...) throws on contains(null), a LinkedHashSet answers it.
        Set<UUID> copy = new LinkedHashSet<>(ids);
        if (copy.contains(null)) {
            throw new IllegalArgumentException("A component's id sets can't contain null");
        }
        return Collections.unmodifiableSet(copy);
    }
}
