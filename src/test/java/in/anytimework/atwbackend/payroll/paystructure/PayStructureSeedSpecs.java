package in.anytimework.atwbackend.payroll.paystructure;

import in.anytimework.atwbackend.payroll.paystructure.domain.CalculationMethod;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.paystructure.domain.StartsAfter;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Test fixture: the four seeded Pay Structures (V69 section 3, plan §4.1 "Starting data") as in-memory
 * {@link PayStructureSpec}s, so pure tests (engine, rule checker, texts) start from exactly what the database holds
 * without Spring or a database.
 *
 * <p>Everything matches V69 field for field, numbers included at the database's scale of 4 ({@code 50.0000}), so a
 * spec loaded from the database and this fixture compare equal apart from the ids. The ids here are made up but
 * stable: the same type and kind always give the same UUID, so a test can name a component with
 * {@link #id(PayStructureType, ComponentKind)} instead of searching by name. The three statutory categories use the
 * fixed ids {@link #EPF}, {@link #ESIC} and {@link #GRATUITY}.</p>
 *
 * <p>To change a seed for one test, derive a copy: {@code daily().withComponent(...)} or
 * {@code spec.byId(id).orElseThrow().withActive(false)}; the specs are immutable, so tests can't disturb each other.</p>
 */
public final class PayStructureSeedSpecs {

    public static final UUID EPF = uuid("category:EPF");
    public static final UUID ESIC = uuid("category:ESIC");
    public static final UUID GRATUITY = uuid("category:GRATUITY");

    private static final Set<UUID> ALL_CATEGORIES = orderedSet(EPF, ESIC, GRATUITY);

    private PayStructureSeedSpecs() {
    }

    public static PayStructureSpec salary() {
        return of(PayStructureType.SALARY);
    }

    public static PayStructureSpec daily() {
        return of(PayStructureType.DAILY);
    }

    public static PayStructureSpec hourly() {
        return of(PayStructureType.HOURLY);
    }

    public static PayStructureSpec pieceRate() {
        return of(PayStructureType.PIECE_RATE);
    }

    /**
     * The id of a seeded component: a built-in kind, or {@link ComponentKind#ALLOWANCE} for House Rent Allowance (the
     * only seeded allowance). Throws for Overtime Pay on Piece Rate (not seeded there) and for the other plain kinds.
     */
    public static UUID id(PayStructureType type, ComponentKind kind) {
        if (kind == ComponentKind.OVERTIME_PAY && type == PayStructureType.PIECE_RATE) {
            throw new IllegalArgumentException("Piece Rate has no Overtime Pay");
        }
        if (kind == ComponentKind.OTHER_BENEFIT || kind == ComponentKind.OTHER_EXTRA_PAY) {
            throw new IllegalArgumentException(kind + " is not seeded");
        }
        return uuid(type + ":" + kind);
    }

    /** The seeded spec of one type, ids from {@link #id(PayStructureType, ComponentKind)}. */
    public static PayStructureSpec of(PayStructureType type) {
        boolean salary = type == PayStructureType.SALARY;
        boolean hasOvertime = type != PayStructureType.PIECE_RATE;
        int x = hasOvertime ? 1 : 0;

        UUID basic = id(type, ComponentKind.BASIC_PAY);
        UUID hra = id(type, ComponentKind.ALLOWANCE);
        UUID balance = id(type, ComponentKind.BALANCE_OF_PAY_RATE);
        UUID weekOff = id(type, ComponentKind.WEEK_OFF_WORK_PAY);
        UUID festival = id(type, ComponentKind.FESTIVAL_PAY);

        List<ComponentSpec> components = new ArrayList<>();
        // Pay Rate Breakup: inside the rate, no company limits.
        components.add(new ComponentSpec(basic, ComponentKind.BASIC_PAY, "Basic Pay", "Basic", true, 1,
                CalculationMethod.PCT_OF_PAY_RATE, dec("50.0000"), true, null, null, true,
                ALL_CATEGORIES, Set.of(), false, null, null));
        components.add(new ComponentSpec(hra, ComponentKind.ALLOWANCE, "House Rent Allowance", "HRA", true, 2,
                CalculationMethod.PCT_OF_COMPONENTS, dec("50.0000"), true, null, null, false,
                Set.of(), orderedSet(basic), false, null, null));
        components.add(new ComponentSpec(balance, ComponentKind.BALANCE_OF_PAY_RATE, "Conveyance Allowance",
                "Conveyance", true, 3, null, null, true, null, null, false,
                Set.of(), Set.of(), false, null, null));

        // Benefits: Salary has both on top with wider limits; the other types have both Included and fixed.
        UUID bonus = id(type, ComponentKind.STATUTORY_BONUS);
        UUID earnedLeave = id(type, ComponentKind.EARNED_LEAVE);
        if (salary) {
            components.add(new ComponentSpec(bonus, ComponentKind.STATUTORY_BONUS, "Bonus", "Bonus", true, 1,
                    CalculationMethod.PCT_OF_COMPONENTS, dec("8.3300"), false, dec("8.3300"), dec("20.0000"), false,
                    Set.of(), orderedSet(basic, weekOff, festival), false, null, null));
            components.add(new ComponentSpec(earnedLeave, ComponentKind.EARNED_LEAVE, "Earned Leave", "EL", true, 2,
                    CalculationMethod.DAYS_OF_PAY, dec("1.2500"), false, dec("1.2500"), dec("3.0000"), false,
                    Set.of(), Set.of(), false, null, null));
        } else {
            components.add(new ComponentSpec(bonus, ComponentKind.STATUTORY_BONUS, "Bonus", "Advance bonus", true, 1,
                    CalculationMethod.PCT_OF_COMPONENTS, dec("8.3300"), true, dec("8.3300"), dec("8.3300"), false,
                    Set.of(), orderedSet(basic, weekOff, festival), false, null, null));
            components.add(new ComponentSpec(earnedLeave, ComponentKind.EARNED_LEAVE, "Earned Leave", "EL", true, 2,
                    CalculationMethod.PCT_OF_COMPONENTS, dec("5.0000"), true, dec("5.0000"), dec("5.0000"), false,
                    Set.of(), orderedSet(basic), false, null, null));
        }

        // Extra Pay: on top, paid per event. Piece Rate has no Overtime Pay, so its display orders start at 1.
        if (hasOvertime) {
            components.add(new ComponentSpec(id(type, ComponentKind.OVERTIME_PAY), ComponentKind.OVERTIME_PAY,
                    "Overtime Pay", "Overtime", true, 1, CalculationMethod.MULTIPLE_OF_RATE, dec("2.0000"), false,
                    dec("1.0000"), dec("3.0000"), false, Set.of(), orderedSet(basic), false, null,
                    new StartsAfter(1, 0, 4)));
        }
        components.add(new ComponentSpec(id(type, ComponentKind.NIGHT_ALLOWANCE), ComponentKind.NIGHT_ALLOWANCE,
                "Night Allowance", "Night allowance", true, 1 + x, CalculationMethod.FLAT_AMOUNT, dec("0.0000"), false,
                dec("0.0000"), dec("0.0000"), false, Set.of(), Set.of(), false, null, null));
        components.add(new ComponentSpec(weekOff, ComponentKind.WEEK_OFF_WORK_PAY, "Week-off Work Pay",
                "Week-off work", true, 2 + x, CalculationMethod.MULTIPLE_OF_RATE, dec("1.0000"), false,
                dec("1.0000"), dec("1.0000"), true, ALL_CATEGORIES, orderedSet(basic, hra, balance), false, null,
                null));
        components.add(new ComponentSpec(festival, ComponentKind.FESTIVAL_PAY, "Festival Pay", "Festival pay", true,
                3 + x, CalculationMethod.MULTIPLE_OF_RATE, dec("2.0000"), false, dec("1.0000"), dec("3.0000"), true,
                ALL_CATEGORIES, orderedSet(basic, hra, balance), false, null, null));
        components.add(new ComponentSpec(id(type, ComponentKind.CANCELLATION_COMPENSATION),
                ComponentKind.CANCELLATION_COMPENSATION, "Cancellation Compensation", "Cancellation compensation",
                true, 4 + x, null, null, false, null, null, false, Set.of(), Set.of(), false, null, null));

        Map<UUID, Boolean> switches = new LinkedHashMap<>();
        switches.put(EPF, true);
        switches.put(ESIC, true);
        switches.put(GRATUITY, true);
        return new PayStructureSpec(type, components, switches);
    }

    /** A new plain component id that no seed uses, stable per label, for tests that add components. */
    public static UUID newId(String label) {
        return uuid("new:" + label);
    }

    private static UUID uuid(String key) {
        return UUID.nameUUIDFromBytes(("pay-structure-seed:" + key).getBytes(StandardCharsets.UTF_8));
    }

    private static BigDecimal dec(String value) {
        return new BigDecimal(value);
    }

    private static Set<UUID> orderedSet(UUID... ids) {
        return new LinkedHashSet<>(List.of(ids));
    }
}
