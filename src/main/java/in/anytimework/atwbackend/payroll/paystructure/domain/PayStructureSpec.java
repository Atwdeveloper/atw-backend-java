package in.anytimework.atwbackend.payroll.paystructure.domain;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * One Pay Structure version in memory, immutable (design §4.3): its type, its components and its statutory switch
 * row. The services load a version into this record once (four queries), and then the rule checker, the engine and
 * the texts read only this, so all of them see exactly the same thing. A proposed change is a new spec
 * ({@link #withComponent}, {@link #without}), which lets Save compare "before" and "after" without touching the
 * database.
 *
 * @param categorySwitches the switch row "Statutory that applies to this type", by statutory category id. A category
 *                         that is absent (or mapped to {@code null}) is OFF: one created after this version was
 *                         saved starts off everywhere. Use {@link #switchedOn(UUID)} rather than reading the map.
 */
public record PayStructureSpec(PayStructureType type, List<ComponentSpec> components,
                               Map<UUID, Boolean> categorySwitches) {

    private static final Comparator<ComponentSpec> BY_DISPLAY_ORDER = Comparator.comparingInt(ComponentSpec::displayOrder);

    public PayStructureSpec {
        Objects.requireNonNull(type, "type");
        components = components == null ? List.of() : List.copyOf(components);
        Set<UUID> seen = new HashSet<>();
        for (ComponentSpec component : components) {
            if (!seen.add(component.componentId())) {
                throw new IllegalArgumentException("Component " + component.componentId() + " appears twice in one version");
            }
        }
        categorySwitches = categorySwitches == null
                ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(categorySwitches));
    }

    /**
     * The Pay Rate Breakup in display and calculation order (mockup {@code orderBreakup}, rules §3.1): every Basic
     * Pay first, then the allowances by {@code displayOrder}, then the Balance of Pay Rate, whatever the stored order
     * numbers say. Inactive rows are included; callers filter on {@link ComponentSpec#active()} where they need to.
     */
    public List<ComponentSpec> breakupInOrder() {
        List<ComponentSpec> breakup = sorted(PaySection.PAY_RATE_BREAKUP);
        List<ComponentSpec> ordered = new ArrayList<>(breakup.size());
        breakup.stream().filter(c -> c.kind() == ComponentKind.BASIC_PAY).forEach(ordered::add);
        breakup.stream().filter(c -> c.kind() != ComponentKind.BASIC_PAY && c.kind() != ComponentKind.BALANCE_OF_PAY_RATE)
                .forEach(ordered::add);
        breakup.stream().filter(c -> c.kind() == ComponentKind.BALANCE_OF_PAY_RATE).forEach(ordered::add);
        return List.copyOf(ordered);
    }

    /**
     * One section in display order, inactive rows included. The Pay Rate Breakup comes back as
     * {@link #breakupInOrder()}, so Basic is always first and the balance always last.
     */
    public List<ComponentSpec> section(PaySection section) {
        Objects.requireNonNull(section, "section");
        return section == PaySection.PAY_RATE_BREAKUP ? breakupInOrder() : sorted(section);
    }

    /**
     * The order everything is worked out in, and the order base names are always listed in: the Pay Rate Breakup
     * ({@link #breakupInOrder()}), then Benefits, then Extra Pay, each by display order.
     */
    public List<ComponentSpec> calculationOrder() {
        List<ComponentSpec> all = new ArrayList<>(components.size());
        all.addAll(breakupInOrder());
        all.addAll(sorted(PaySection.BENEFITS));
        all.addAll(sorted(PaySection.EXTRA_PAY));
        return List.copyOf(all);
    }

    /** The component with this identity id, if this version has it. */
    public Optional<ComponentSpec> byId(UUID componentId) {
        return components.stream().filter(c -> c.componentId().equals(componentId)).findFirst();
    }

    /**
     * The row of a built-in kind, if this version has it (the database allows at most one identity per built-in
     * kind per structure). Only for built-in kinds: a plain kind can have many rows, so asking for "the" Allowance
     * is a programming error.
     */
    public Optional<ComponentSpec> builtIn(ComponentKind kind) {
        if (!kind.builtIn()) {
            throw new IllegalArgumentException(kind + " is not a built-in kind");
        }
        return calculationOrder().stream().filter(c -> c.kind() == kind).findFirst();
    }

    /** Whether the switch row turns this statutory category on in this version (absent = off). */
    public boolean switchedOn(UUID statutoryCategoryId) {
        return Boolean.TRUE.equals(categorySwitches.get(statutoryCategoryId));
    }

    /** A copy where {@code component} replaces the row with the same identity id, or is added at the end. */
    public PayStructureSpec withComponent(ComponentSpec component) {
        Objects.requireNonNull(component, "component");
        List<ComponentSpec> next = new ArrayList<>(components);
        boolean replaced = false;
        for (int i = 0; i < next.size(); i++) {
            if (next.get(i).componentId().equals(component.componentId())) {
                next.set(i, component);
                replaced = true;
                break;
            }
        }
        if (!replaced) {
            next.add(component);
        }
        return new PayStructureSpec(type, next, categorySwitches);
    }

    /** A copy without the row of this identity id (unchanged when there is none). */
    public PayStructureSpec without(UUID componentId) {
        List<ComponentSpec> next = components.stream().filter(c -> !c.componentId().equals(componentId)).toList();
        return new PayStructureSpec(type, next, categorySwitches);
    }

    /** A copy with another switch row (the whole map; absent = off). */
    public PayStructureSpec withCategorySwitches(Map<UUID, Boolean> newCategorySwitches) {
        return new PayStructureSpec(type, components, newCategorySwitches);
    }

    /** The rows of one section by display order; ties keep the list order (List.sort is stable). */
    private List<ComponentSpec> sorted(PaySection section) {
        List<ComponentSpec> rows = new ArrayList<>(components.stream().filter(c -> c.section() == section).toList());
        rows.sort(BY_DISPLAY_ORDER);
        return List.copyOf(rows);
    }
}
