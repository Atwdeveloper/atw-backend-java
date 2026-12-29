package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayValue;
import in.anytimework.atwbackend.payroll.engine.PayUnits;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.PaySection;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.paystructure.domain.StartsAfter;
import in.anytimework.atwbackend.shared.api.ApiError;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * The company values a pay terms change leaves in force (payroll redesign step 2e, plan §18 AW-1 and the lock break
 * rules), as plain Java with no database: the planner hands it the Pay Structure versions and the values of the
 * vacancy's latest period, and gets back the picks to quote the new terms with and the values that change. The unit
 * tests call it directly.
 *
 * <p><strong>Move: "keep real choices" (AW-1).</strong> A period's stored values don't say whether the company chose
 * them, so a value counts as the company's real choice when it differs from the OLD version's default. It is kept only
 * when the new version still lets the company set it (lower limit below upper), in the same unit (the same calculation
 * method and, for an Other Extra Pay, the same event) and inside the new company limits; otherwise the new version's
 * default (or fixed value) applies. A value is never carried across a unit change: ₹15 a shift is not 15%. Overtime
 * Pay's "starts after" hours follow the same rule on their own. Only what is kept becomes a pick: everything else is
 * left to the quote, which then shows it as not chosen, exactly like a value the company left alone at publish.</p>
 *
 * <p><strong>Lock break.</strong> A Super Admin sets company-choice values of the vacancy's current version, inside its
 * company limits: going outside them means activating a new version and moving the vacancy. Festival Pay is never set
 * per vacancy: each company festival sets its own multiplier (step 2f, plan §18 AY-3). A break must change something. Every other value stays as it
 * is: each current real choice stays a pick, and the requested values replace theirs.</p>
 *
 * <p>Only the latest period's values are read, never the vacancy's draft picks ({@code vacancy_pay_value}): the period
 * holds the complete values in force, so a missing row can only mean the version's default. The quote checks the picks
 * against the version once more ({@link VacancyPayQuoter#valueProblems}) before anything is saved.</p>
 */
final class VacancyPayValueCarry {

    private VacancyPayValueCarry() {
    }

    /** One value in force in the vacancy's latest period: a {@code vacancy_pay_component_value} row. */
    record Current(UUID componentId, BigDecimal value, Integer startsAfterHours) {
    }

    /**
     * One value a Super Admin sets in a lock break ({@code values[i]} of the request).
     *
     * @param startsAfterHours only for Overtime Pay; {@code null} keeps the current hours
     */
    record Requested(UUID componentId, BigDecimal value, Integer startsAfterHours) {
    }

    /**
     * What a change leaves in force.
     *
     * @param picks   the values to quote the new terms with, in calculation order; every other component with a value
     *                takes the version's default or fixed value in the quote
     * @param changes the values that change, for the preview, the save and the notice
     */
    record Result(List<VacancyPayValue> picks, List<PayValueChange> changes) {

        Result {
            picks = List.copyOf(picks);
            changes = List.copyOf(changes);
        }
    }

    /** What the vacancy has for one component today: its value and, for Overtime Pay, its "starts after" hours. */
    private record Held(BigDecimal value, Integer startsAfterHours) {
    }

    // =================================================================================================================
    // Move to a newer version
    // =================================================================================================================

    /**
     * The values a vacancy keeps when it moves from version {@code from} to version {@code to} of the same Pay
     * Structure (AW-1): one {@link PayValueChange} for each value of {@code to} that differs from what the vacancy has
     * now (in {@code to}'s calculation order), then one for each component {@code to} drops (in {@code from}'s).
     *
     * @param current the values of the vacancy's latest period, which is on {@code from}
     * @throws IllegalArgumentException when the two versions are of different types: a move stays inside one structure
     */
    static Result move(PayStructureSpec from, PayStructureSpec to, List<Current> current) {
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        if (from.type() != to.type()) {
            throw new IllegalArgumentException("A move stays inside one Pay Structure: " + from.type() + " to "
                    + to.type());
        }
        Map<UUID, Current> rows = byComponent(current);
        List<VacancyPayValue> picks = new ArrayList<>();
        List<PayValueChange> changes = new ArrayList<>();
        for (ComponentSpec c : to.calculationOrder()) {
            if (!valued(c) || c.kind() == ComponentKind.FESTIVAL_PAY) {
                continue; // Festival Pay is set per festival (AY-3): a vacancy's value of it means nothing to carry
            }
            ComponentSpec old = from.byId(c.componentId()).filter(VacancyPayValueCarry::valued).orElse(null);
            if (old == null) {
                changes.add(change(c, null, to.type(), null, c.value(), defaultHours(c),
                        PayValueChangeReason.NEW_COMPONENT));
                continue;
            }
            Held held = held(old, rows.get(c.componentId()));
            if (!VacancyPayQuoter.companyChoice(c)) {
                // Fixed by the new version: its value (and hours) apply, whatever the vacancy had. A new unit is
                // always listed, even with the same number: the number alone says nothing across units.
                Integer hours = defaultHours(c);
                boolean unitChanged = !sameUnit(old, c);
                if (unitChanged || c.value().compareTo(held.value()) != 0
                        || !Objects.equals(hours, held.startsAfterHours())) {
                    PayValueChangeReason reason = unitChanged ? PayValueChangeReason.UNIT_CHANGED
                            : VacancyPayQuoter.companyChoice(old) ? PayValueChangeReason.NOW_FIXED
                            : PayValueChangeReason.FIXED_VALUE_CHANGED;
                    changes.add(change(c, old, to.type(), held, c.value(), hours, reason));
                }
                continue;
            }
            moveChoice(c, old, held, to.type(), picks, changes);
        }
        for (ComponentSpec old : from.calculationOrder()) {
            if (valued(old) && to.byId(old.componentId()).filter(VacancyPayValueCarry::valued).isEmpty()) {
                Held held = held(old, rows.get(old.componentId()));
                changes.add(change(old, null, from.type(), held, null, null, PayValueChangeReason.DROPPED));
            }
        }
        return new Result(picks, changes);
    }

    /**
     * A component the company may still set in the new version ({@code c}, the same component as {@code old}): its
     * value and its "starts after" hours are each kept when they are a real choice that still fits, else the new
     * default.
     */
    private static void moveChoice(ComponentSpec c, ComponentSpec old, Held held, PayStructureType type,
                                   List<VacancyPayValue> picks, List<PayValueChange> changes) {
        boolean sameUnit = sameUnit(old, c);
        boolean realChoice = VacancyPayQuoter.valueEditable(old) && held.value().compareTo(old.value()) != 0;
        boolean keepValue = VacancyPayQuoter.valueEditable(c) && sameUnit && realChoice
                && within(held.value(), c.companyMin(), c.companyMax());
        BigDecimal value = keepValue ? held.value() : c.value();

        // held() fills missing hours with the old default, which is never a real choice.
        boolean realHours = VacancyPayQuoter.startsAfterEditable(old) && held.startsAfterHours() != null
                && held.startsAfterHours() != old.startsAfter().defaultHours();
        boolean keepHours = false;
        Integer hours = null;
        if (hasHours(c)) {
            StartsAfter s = c.startsAfter();
            keepHours = VacancyPayQuoter.startsAfterEditable(c) && realHours
                    && held.startsAfterHours() >= s.minHours() && held.startsAfterHours() <= s.maxHours();
            hours = keepHours ? held.startsAfterHours() : s.defaultHours();
        }

        if (keepValue || keepHours) {
            picks.add(new VacancyPayValue(c.componentId(), value, keepHours ? hours : null));
        }
        boolean valueChanged = value.compareTo(held.value()) != 0;
        boolean hoursChanged = !Objects.equals(hours, held.startsAfterHours());
        // A new unit is always listed, even with the same number: the number alone says nothing across units.
        if (sameUnit && !valueChanged && !hoursChanged) {
            return;
        }
        PayValueChangeReason reason;
        if (!sameUnit) {
            reason = PayValueChangeReason.UNIT_CHANGED;
        } else if (valueChanged) {
            if (!VacancyPayQuoter.valueEditable(c) && VacancyPayQuoter.valueEditable(old)) {
                reason = PayValueChangeReason.NOW_FIXED;
            } else {
                reason = realChoice ? PayValueChangeReason.OUT_OF_LIMITS : PayValueChangeReason.NEW_DEFAULT;
            }
        } else if (!VacancyPayQuoter.startsAfterEditable(c) && VacancyPayQuoter.startsAfterEditable(old)) {
            reason = PayValueChangeReason.NOW_FIXED;
        } else {
            reason = realHours ? PayValueChangeReason.OUT_OF_LIMITS : PayValueChangeReason.NEW_DEFAULT;
        }
        changes.add(change(c, old, type, held, value, hours, reason));
    }

    // =================================================================================================================
    // Break a lock
    // =================================================================================================================

    /**
     * The values in force after a Super Admin sets {@code requested} on a vacancy whose latest period is on version
     * {@code spec}: one {@link PayValueChangeReason#BROKEN} change per requested value, in calculation order. Every
     * problem is reported at once (fields {@code values[i].componentId}, {@code values[i].value},
     * {@code values[i].startsAfterHours}).
     *
     * @param current the values of the vacancy's latest period
     * @throws in.anytimework.atwbackend.shared.exception.BusinessRuleException (422) when a requested value is refused,
     *         or nothing is requested
     */
    static Result breakLock(PayStructureSpec spec, List<Current> current, List<Requested> requested) {
        Objects.requireNonNull(spec, "spec");
        List<Requested> sent = requested == null ? List.of() : requested;
        Map<UUID, ComponentSpec> valuedById = new HashMap<>();
        spec.calculationOrder().stream().filter(VacancyPayValueCarry::valued)
                .forEach(c -> valuedById.put(c.componentId(), c));
        Map<UUID, Current> rows = byComponent(current);

        List<ApiError.FieldError> problems = new ArrayList<>();
        if (sent.isEmpty()) {
            problems.add(new ApiError.FieldError("values", "Choose at least one value to change."));
        }
        Map<UUID, Requested> accepted = new HashMap<>();
        Set<UUID> seen = new HashSet<>();
        for (int i = 0; i < sent.size(); i++) {
            Requested r = sent.get(i);
            String field = "values[" + i + "]";
            if (r == null || r.componentId() == null) {
                problems.add(new ApiError.FieldError(field + ".componentId", "Choose a component."));
                continue;
            }
            ComponentSpec c = valuedById.get(r.componentId());
            if (c == null) {
                problems.add(new ApiError.FieldError(field + ".componentId", notValuedText(spec, r.componentId())));
                continue;
            }
            if (!seen.add(c.componentId())) {
                problems.add(new ApiError.FieldError(field + ".componentId", c.name() + " is sent twice."));
                continue;
            }
            if (c.kind() == ComponentKind.FESTIVAL_PAY) {
                problems.add(new ApiError.FieldError(field + ".componentId", VacancyPayQuoter.FESTIVAL_PAY_PER_FESTIVAL));
                continue;
            }
            if (!VacancyPayQuoter.companyChoice(c)) {
                problems.add(new ApiError.FieldError(field + ".componentId",
                        c.name() + " is fixed by the Pay Structure, so it can't be changed for one vacancy."));
                continue;
            }
            String valueProblem = valueProblem(c, r.value());
            String hoursProblem = hoursProblem(c, r.startsAfterHours());
            if (valueProblem != null) {
                problems.add(new ApiError.FieldError(field + ".value", valueProblem));
            }
            if (hoursProblem != null) {
                problems.add(new ApiError.FieldError(field + ".startsAfterHours", hoursProblem));
            }
            if (valueProblem != null || hoursProblem != null) {
                continue;
            }
            Held held = held(c, rows.get(c.componentId()));
            if (r.value().compareTo(held.value()) == 0
                    && (r.startsAfterHours() == null || r.startsAfterHours().equals(held.startsAfterHours()))) {
                problems.add(new ApiError.FieldError(field + ".value", "That is the current value."));
                continue;
            }
            accepted.put(c.componentId(), r);
        }
        PayStructureRefusals.throwIfAny(problems,
                n -> "The lock break has " + n + " problems. Fix them and try again.");

        List<VacancyPayValue> picks = new ArrayList<>();
        List<PayValueChange> changes = new ArrayList<>();
        for (ComponentSpec c : spec.calculationOrder()) {
            if (!valued(c) || !VacancyPayQuoter.companyChoice(c)) {
                continue;
            }
            Held held = held(c, rows.get(c.componentId()));
            Requested r = accepted.get(c.componentId());
            if (r != null) {
                Integer hours = hasHours(c) && r.startsAfterHours() != null
                        ? r.startsAfterHours() : held.startsAfterHours();
                picks.add(new VacancyPayValue(c.componentId(), r.value(), hours));
                changes.add(change(c, null, spec.type(), held, r.value(), hours, PayValueChangeReason.BROKEN));
            } else if (held.value().compareTo(c.value()) != 0
                    || !Objects.equals(held.startsAfterHours(), defaultHours(c))) {
                // A value the company chose earlier stays its choice.
                picks.add(new VacancyPayValue(c.componentId(), held.value(), held.startsAfterHours()));
            }
        }
        return new Result(picks, changes);
    }

    /**
     * Why a requested component has no value a lock break could set: switched off in the vacancy's version, part of
     * the Pay Rate Breakup or without a value (both set by the Pay Structure, never per vacancy), or not on the
     * vacancy's Pay Structure at all.
     */
    private static String notValuedText(PayStructureSpec spec, UUID componentId) {
        return spec.byId(componentId)
                .map(c -> c.active()
                        ? c.name() + " can't be set for one vacancy: only company choices outside the Pay Rate Breakup"
                                + " can (see \"breakable\" in the vacancy's pay terms)."
                        : c.name() + " is switched off in this vacancy's Pay Structure version, so it can't be set.")
                .orElse(componentId + " is not on this vacancy's Pay Structure.");
    }

    /**
     * The problem with a requested value of {@code c}, or {@code null}: the vacancy form's checks
     * ({@link VacancyPayQuoter#valueProblems}), where the limits text also names the way past them.
     */
    private static String valueProblem(ComponentSpec c, BigDecimal value) {
        PayUnits.Unit unit = PayUnits.unitOf(c.method());
        if (value == null) {
            return "Enter a value for " + c.name() + ".";
        }
        if (decimals(value) > VacancyPayQuoter.MAX_DECIMALS) {
            return c.name() + " can have at most " + VacancyPayQuoter.MAX_DECIMALS + " decimals.";
        }
        if (!VacancyPayQuoter.valueEditable(c)) {
            // A company choice only for its "starts after" hours: the value may only be sent as it is.
            return value.compareTo(c.value()) == 0 ? null
                    : c.name() + " is fixed at " + PayUnits.fmtu(c.value(), unit) + ".";
        }
        if (value.compareTo(c.companyMin()) < 0 || value.compareTo(c.companyMax()) > 0) {
            return c.name() + " must be between " + PayUnits.fmtu(c.companyMin(), unit) + " and "
                    + PayUnits.fmtu(c.companyMax(), unit) + ". To go outside them, activate a new Pay Structure version"
                    + " and move the vacancy.";
        }
        return null;
    }

    /** The problem with requested "starts after" hours, or {@code null}: the same texts as the vacancy form's. */
    private static String hoursProblem(ComponentSpec c, Integer hours) {
        if (hours == null) {
            return null;
        }
        StartsAfter s = c.startsAfter();
        if (c.kind() != ComponentKind.OVERTIME_PAY || s == null) {
            return "Only Overtime Pay has “starts after” hours.";
        }
        if (hours < s.minHours() || hours > s.maxHours()) {
            return s.minHours() == s.maxHours()
                    ? "Overtime starts after " + s.minHours() + " h, fixed by the Pay Structure."
                    : "Overtime must start after " + s.minHours() + " to " + s.maxHours() + " hours.";
        }
        return null;
    }

    // =================================================================================================================
    // Helpers
    // =================================================================================================================

    /**
     * A component with a value in force on a vacancy: active, outside the Pay Rate Breakup, with a value. Exactly the
     * set {@link VacancyPayQuoter#valuesInForce} returns, so exactly the rows a period holds.
     */
    private static boolean valued(ComponentSpec c) {
        return c.active() && c.section() != PaySection.PAY_RATE_BREAKUP && c.value() != null;
    }

    /** Only Overtime Pay has "starts after" hours (the database CHECK requires them on it). */
    private static boolean hasHours(ComponentSpec c) {
        return c.kind() == ComponentKind.OVERTIME_PAY && c.startsAfter() != null;
    }

    private static Integer defaultHours(ComponentSpec c) {
        return hasHours(c) ? c.startsAfter().defaultHours() : null;
    }

    /**
     * What the vacancy has for {@code c} (a component of its period's version): the period's row, or {@code c}'s
     * default when the row is missing; hours only when {@code c} has them.
     */
    private static Held held(ComponentSpec c, Current row) {
        BigDecimal value = row != null && row.value() != null ? row.value() : c.value();
        Integer hours = null;
        if (hasHours(c)) {
            hours = row != null && row.startsAfterHours() != null
                    ? row.startsAfterHours() : c.startsAfter().defaultHours();
        }
        return new Held(value, hours);
    }

    /** The period's rows by component (the database allows one per component; the first wins). */
    private static Map<UUID, Current> byComponent(List<Current> current) {
        Map<UUID, Current> rows = new HashMap<>();
        if (current != null) {
            for (Current row : current) {
                if (row != null && row.componentId() != null) {
                    rows.putIfAbsent(row.componentId(), row);
                }
            }
        }
        return rows;
    }

    /**
     * One value change of {@code c}. {@code old} is the same component in the version before, given only for a move;
     * when its unit differs, the change carries the old unit too ({@code unitLabelBefore}), and when the two units
     * read alike (the two "%" methods) both name their method, so the change shows what really changed.
     */
    private static PayValueChange change(ComponentSpec c, ComponentSpec old, PayStructureType type, Held before,
                                         BigDecimal after, Integer startsAfterAfter, PayValueChangeReason reason) {
        String unit = unitLabel(c, type);
        String unitBefore = null;
        if (old != null && !sameUnit(old, c)) {
            unitBefore = unitLabel(old, type);
            if (unitBefore.equals(unit)) {
                unit = methodLabel(c);
                unitBefore = methodLabel(old);
            }
        }
        return new PayValueChange(c.componentId(), c.name(), unit, unitBefore, before == null ? null : before.value(),
                after, before == null ? null : before.startsAfterHours(), startsAfterAfter, reason);
    }

    /** Whether a component's value means the same in two versions: the same calculation method, paid for the same. */
    private static boolean sameUnit(ComponentSpec old, ComponentSpec c) {
        return old.method() == c.method() && Objects.equals(old.paidWhen(), c.paidWhen());
    }

    private static String unitLabel(ComponentSpec c, PayStructureType type) {
        return PayUnits.unitLabel(c.kind(), c.paidWhen(), c.method(), type);
    }

    private static String methodLabel(ComponentSpec c) {
        return c.method() == null ? "" : "(" + c.method().label() + ")";
    }

    private static boolean within(BigDecimal value, BigDecimal min, BigDecimal max) {
        return min != null && max != null && value.compareTo(min) >= 0 && value.compareTo(max) <= 0;
    }

    private static int decimals(BigDecimal value) {
        return Math.max(0, value.stripTrailingZeros().scale());
    }
}
