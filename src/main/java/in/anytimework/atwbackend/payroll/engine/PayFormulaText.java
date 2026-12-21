package in.anytimework.atwbackend.payroll.engine;

import in.anytimework.atwbackend.payroll.paystructure.domain.CalculationMethod;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayEvent;
import in.anytimework.atwbackend.payroll.paystructure.domain.PaySection;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.StartsAfter;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * The formula of a component in plain words (mockup {@code formulaText} 393-424 = rules §8.2 = engine §4.2), plus the
 * engine's other formula words: the Extra Pay part of decision F, the {@code × 26 shifts} count, and the "how" of the
 * Overtime, Festival and Cancellation rows of the "Paid per event" table (engine §4.5).
 *
 * <p>The version screen, the dialog and Try it all show these texts, so they live in one place and match the mockup
 * character for character (curly ’, −, ×, ÷, →). Numbers come from {@link PayText} and units from {@link PayUnits};
 * nothing here formats a number or a unit on its own.</p>
 *
 * <p>Base names are listed in calculation order ({@link PayStructureSpec#calculationOrder()}): the database does
 * not store a base order (design §4.2), and the dialog saves base items in that same order, so this is what the
 * mockup shows for every saved structure. A base id that is not in the version prints {@value #MISSING_COMPONENT},
 * after the known names. Inactive components are still named.</p>
 */
public final class PayFormulaText {

    /** What a base id that is not in the version prints as (rules §8.2). */
    public static final String MISSING_COMPONENT = "(missing component)";
    /** What a text prints where it needs a setting that has no value on the date (design D3). */
    public static final String NOT_SET = "(not set)";
    /** An empty base, and an unknown method. */
    public static final String NONE = "—";
    /** The Balance of Pay Rate's formula. */
    public static final String BALANCE_TEXT = "Whatever is left of the Pay Rate (always last)";
    /** Cancellation Compensation's formula (it has no method: the windows are in Payroll Settings). */
    public static final String CANCELLATION_TEXT =
            "% of each booked worker’s one-day wage, by notice window (Payroll Settings → Cancellation)";
    /** Cancellation Compensation's "how" in the "Paid per event" table. */
    public static final String CANCELLATION_HOW = "from Payroll Settings → Cancellation";

    private static final String PERCENT_OF = "% of ";

    private PayFormulaText() {
    }

    /**
     * The formula in words (rules §8.2).
     *
     * @param component    the component to describe
     * @param value        the value to print: the company's choice, or {@code null} for the component's own value
     * @param spec         the version, for base names and the structure type (the "per" of a Flat Amount)
     * @param bonusCeiling {@code BONUS_BASE_CEILING} on the date, for the ceiling text (design D22: never typed in);
     *                     {@code null} prints {@value #NOT_SET} in its place (design D3)
     */
    public static String formulaText(ComponentSpec component, BigDecimal value, PayStructureSpec spec,
                                     BigDecimal bonusCeiling) {
        Objects.requireNonNull(component, "component");
        Objects.requireNonNull(spec, "spec");
        if (component.kind() == ComponentKind.BALANCE_OF_PAY_RATE) {
            return BALANCE_TEXT;
        }
        if (component.kind() == ComponentKind.CANCELLATION_COMPENSATION) {
            return CANCELLATION_TEXT;
        }
        String v = PayText.fmtv(value != null ? value : component.value());
        String base = baseText(component.baseComponentIds(), spec);
        String left = component.kind() == ComponentKind.ALLOWANCE ? ", limited to what is left" : "";
        String text;
        if (component.method() == null) {
            text = NONE;
        } else {
            text = switch (component.method()) {
                case PCT_OF_PAY_RATE -> v + "% of Pay Rate"
                        + (component.kind() == ComponentKind.BASIC_PAY ? ", never below minimum wage" : left);
                case PCT_OF_COMPONENTS -> percentOfComponents(component, v, base, left, spec)
                        + (component.applyBonusCeiling() ? ceilingText(bonusCeiling) : "");
                case FLAT_AMOUNT -> "₹" + v + " per " + PayUnits.perText(component, spec.type());
                case DAYS_OF_PAY -> v + " days of pay a month (pay ÷ days in month)";
                case MULTIPLE_OF_RATE -> multipleOfRate(component, v, base);
            };
        }
        // Extra Pay is paid per event, so the text says per what; a Flat Amount already says it ("₹30 per night
        // shift"), and Overtime says "per overtime hour" itself.
        boolean extraPay = PayUnits.eventOf(component) != null;
        if (extraPay && component.method() != CalculationMethod.FLAT_AMOUNT
                && component.kind() != ComponentKind.OVERTIME_PAY) {
            text += ", per " + PayUnits.perText(component, spec.type());
        }
        return text;
    }

    /**
     * The on-top line of decision F (mockup L687): {@code 8.33% of Night Allowance (the Extra Pay part, added on top:
     * plan §18 F)}.
     *
     * @param extraIds the Extra Pay ids of the benefit's base that were paid in this credit
     */
    public static String extraPayPartText(BigDecimal value, Collection<UUID> extraIds, PayStructureSpec spec) {
        return PayText.fmtv(value) + PERCENT_OF + PayText.join(names(extraIds, spec), PayText.PLUS)
                + " (the Extra Pay part, added on top: plan §18 F)";
    }

    /**
     * An Extra Pay line paid more than once in the sample (mockup L678): the formula plus
     * {@code " × 26 night shifts"}. The plural is the event's unit plus {@code s}, as in the mockup.
     */
    public static String withEventCount(String formula, int count, PayEvent event) {
        Objects.requireNonNull(event, "event");
        return formula + " × " + count + " " + event.unit() + "s";
    }

    /**
     * Overtime's "how" in the "Paid per event" table (mockup L782): {@code 2 × hourly rate of Basic Pay, after 1 h}.
     *
     * @param baseText the base names as {@link #baseText} gives them
     */
    public static String overtimeHow(BigDecimal multiplier, String baseText, int startsAfterHours) {
        return PayText.fmtv(multiplier) + " × hourly rate of " + baseText + ", after "
                + PayText.fmtv(BigDecimal.valueOf(startsAfterHours)) + " h";
    }

    /**
     * An overtime credit's line: {@code 2 × hourly rate of Basic Pay (₹125.00 an hour) × 1.5 h}.
     *
     * @param baseText the base names as {@link #baseText} gives them
     */
    public static String overtimeCreditText(BigDecimal multiplier, String baseText, BigDecimal perHour,
                                            BigDecimal overtimeHours) {
        return PayText.fmtv(multiplier) + " × hourly rate of " + baseText + " (" + PayText.inr(perHour)
                + " an hour) × " + PayText.fmtv(overtimeHours) + " h";
    }

    /**
     * Festival Pay's "how" (mockup L784): {@code (multiplier 2 − 1) × day pay, on top of that day’s pay}: the worker
     * already gets the day's own pay, so the event pays the multiplier minus one.
     */
    public static String festivalHow(BigDecimal multiplier) {
        return "(multiplier " + PayText.fmtv(multiplier) + " − 1) × day pay, on top of that day’s pay";
    }

    /** The base names joined with {@code " + "} in calculation order, or {@value #NONE} for an empty base. */
    public static String baseText(Collection<UUID> ids, PayStructureSpec spec) {
        List<String> names = names(ids, spec);
        return names.isEmpty() ? NONE : PayText.join(names, PayText.PLUS);
    }

    /**
     * The names of these ids in calculation order, then {@value #MISSING_COMPONENT} for each id the version does not
     * have, in the order given.
     */
    public static List<String> names(Collection<UUID> ids, PayStructureSpec spec) {
        List<String> names = new ArrayList<>();
        for (UUID id : inCalculationOrder(ids, spec)) {
            names.add(spec.byId(id).map(ComponentSpec::name).orElse(MISSING_COMPONENT));
        }
        return names;
    }

    /** These ids in calculation order, then the ids the version does not have, in the order given. */
    static List<UUID> inCalculationOrder(Collection<UUID> ids, PayStructureSpec spec) {
        List<UUID> ordered = new ArrayList<>();
        if (ids == null || ids.isEmpty()) {
            return ordered;
        }
        for (ComponentSpec c : spec.calculationOrder()) {
            if (ids.contains(c.componentId())) {
                ordered.add(c.componentId());
            }
        }
        for (UUID id : ids) {
            if (spec.byId(id).isEmpty() && !ordered.contains(id)) {
                ordered.add(id);
            }
        }
        return ordered;
    }

    /**
     * "% of Other Components". An Included benefit whose base holds Extra Pay is worked out in two parts (decision
     * F): the part on the Pay Rate Breakup is inside the rate, the part on Extra Pay is added on top when that Extra
     * Pay is paid, so the text names both (rules §8.2).
     */
    private static String percentOfComponents(ComponentSpec component, String v, String base, String left,
                                              PayStructureSpec spec) {
        List<UUID> ordered = inCalculationOrder(component.baseComponentIds(), spec);
        List<UUID> extraIds = component.included()
                ? ordered.stream().filter(id -> isExtraPay(id, spec)).toList()
                : List.of();
        if (extraIds.isEmpty()) {
            return v + PERCENT_OF + base + left;
        }
        List<UUID> insideIds = ordered.stream().filter(id -> !extraIds.contains(id)).toList();
        return v + PERCENT_OF + baseText(insideIds, spec) + " (inside the rate) + "
                + v + PERCENT_OF + PayText.join(names(extraIds, spec), PayText.PLUS) + " (on top, when paid)";
    }

    private static String multipleOfRate(ComponentSpec component, String v, String base) {
        if (component.kind() == ComponentKind.OVERTIME_PAY) {
            StartsAfter startsAfter = component.startsAfter();
            int after = startsAfter != null ? startsAfter.defaultHours() : 1;
            return v + " × hourly rate of " + base + ", per overtime hour, starts after " + after + " h";
        }
        if (component.kind() == ComponentKind.FESTIVAL_PAY) {
            return "(multiplier − 1) × day pay (" + base + "); multiplier from the company’s festival";
        }
        return v + " × day pay (" + base + ")";
    }

    /** The ceiling tick's words (mockup L403), with the ₹ amount from the setting (D22) or {@value #NOT_SET} (D3). */
    private static String ceilingText(BigDecimal bonusCeiling) {
        String amount = bonusCeiling == null ? NOT_SET : PayText.inr(bonusCeiling, 0);
        return ", base capped at max(" + amount + ", minimum wage × days in month)";
    }

    /** Whether this id is an Extra Pay component of the version, active or not (mockup {@code data.extra.some}). */
    private static boolean isExtraPay(UUID id, PayStructureSpec spec) {
        return spec.byId(id).map(c -> c.section() == PaySection.EXTRA_PAY).orElse(false);
    }
}
