package in.anytimework.atwbackend.payroll.engine;

import in.anytimework.atwbackend.payroll.paystructure.domain.CalculationMethod;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayEvent;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * The units Pay Structure values are written in, and what a rupee amount is paid "per" (design §3, mockup L381-392
 * {@code unitOf}, {@code unitWords}, {@code fmtu}, {@code RATE_UNIT}, {@code perText}, plus {@code eventOf} L205 and
 * the dialog's unit label L1184). The formula texts, the limits texts, the rule checker's messages, the dialog and
 * Try it all use this one class, so a unit never reads differently in two places. Pure Java: no Spring, no database.
 *
 * <p>A rupee unit is never typed by the admin: it follows from where the component sits. An Extra Pay item is paid per
 * its event ({@code ₹30 per night shift}); a Not-included Other Benefit on "Flat Amount" is paid per the pay rate's own
 * unit ({@code ₹16 per hour} on Hourly).</p>
 */
public final class PayUnits {

    /** The unit a calculation method's value is in (mockup {@code unitOf}). */
    public enum Unit {
        PERCENT("%"),
        RUPEES("₹"),
        DAYS("days"),
        TIMES("×"),
        /** No method (the Balance of Pay Rate, Cancellation Compensation): the bare number. */
        NONE("");

        private final String symbol;

        Unit(String symbol) {
            this.symbol = symbol;
        }

        /** The mockup's unit text: {@code %}, {@code ₹}, {@code days}, {@code ×}, or empty for {@link #NONE}. */
        public String symbol() {
            return symbol;
        }
    }

    private static final String NONE_TEXT = "—";
    /** What a component that is neither Extra Pay nor an Other Benefit is paid per (mockup {@code perText} fallback). */
    private static final String DEFAULT_PER = "day";

    private PayUnits() {
    }

    /** Mockup {@code unitOf}: both % methods → %, Flat Amount → ₹, Days of Pay → days, Multiple of Rate → ×; no method → none. */
    public static Unit unitOf(CalculationMethod method) {
        if (method == null) {
            return Unit.NONE;
        }
        return switch (method) {
            case PCT_OF_PAY_RATE, PCT_OF_COMPONENTS -> Unit.PERCENT;
            case FLAT_AMOUNT -> Unit.RUPEES;
            case DAYS_OF_PAY -> Unit.DAYS;
            case MULTIPLE_OF_RATE -> Unit.TIMES;
        };
    }

    /**
     * Mockup {@code unitWords}: the unit as the dialog words it, the same as {@link #unitOf} except that Days of Pay
     * reads {@code days a month}. Empty for no method.
     */
    public static String unitWords(CalculationMethod method) {
        Unit unit = unitOf(method);
        return unit == Unit.DAYS ? "days a month" : unit.symbol();
    }

    /**
     * Mockup {@code fmtu}: a value with its unit, {@code ₹30}, {@code 8.33%}, {@code 2×}, {@code 1.25 days}, or the
     * bare number for {@link Unit#NONE} (a {@code null} unit counts as none). The number is {@link PayText#fmtv}, so
     * at most 4 decimals and no digit grouping: {@code ₹7000}, never {@code ₹7,000}. A {@code null} value prints as
     * {@code —}, whatever the unit.
     */
    public static String fmtu(BigDecimal value, Unit unit) {
        if (value == null) {
            return NONE_TEXT;
        }
        String number = PayText.fmtv(value);
        return switch (unit == null ? Unit.NONE : unit) {
            case RUPEES -> "₹" + number;
            case PERCENT -> number + "%";
            case TIMES -> number + "×";
            case DAYS -> number + " days";
            case NONE -> number;
        };
    }

    /**
     * Mockup {@code eventOf}: what an Extra Pay item is paid for. A built-in Extra Pay has its fixed event (any
     * {@code paidWhen} is ignored); an Other Extra Pay has its {@code paidWhen}, or {@link PayEvent#EVERY_SHIFT} when
     * none is chosen yet (the dialog's starting value); every other kind has none ({@code null}).
     *
     * <p>Not the same as {@link ComponentSpec#event()}, which gives {@code null} for an Other Extra Pay without a
     * {@code paidWhen} so the rule checker can report it. Use this one wherever the mockup calls {@code eventOf}: units,
     * formula texts and the engine's event rows.</p>
     */
    public static PayEvent eventOf(ComponentKind kind, PayEvent paidWhen) {
        Objects.requireNonNull(kind, "kind");
        if (kind == ComponentKind.OTHER_EXTRA_PAY) {
            return paidWhen != null ? paidWhen : PayEvent.EVERY_SHIFT;
        }
        return kind.fixedEvent();
    }

    /** {@link #eventOf(ComponentKind, PayEvent)} for a saved or proposed component. */
    public static PayEvent eventOf(ComponentSpec component) {
        return eventOf(component.kind(), component.paidWhen());
    }

    /**
     * Mockup {@code perText}: what one rupee amount is paid per. Extra Pay → its event's unit ({@code night shift},
     * {@code overtime hour}, {@code shift} …); an Other Benefit → the pay rate's unit for this structure type
     * ({@code month} / {@code day} / {@code hour} / {@code piece}); anything else → {@code day}. The mockup falls back
     * to the screen's current type when none is passed; here there is no screen, so a {@code null} type gives
     * {@code day}, as the mockup's last fallback does.
     */
    public static String perText(ComponentKind kind, PayEvent paidWhen, PayStructureType type) {
        PayEvent event = eventOf(kind, paidWhen);
        if (event != null) {
            return event.unit();
        }
        if (kind == ComponentKind.OTHER_BENEFIT && type != null) {
            return type.rateUnit();
        }
        return DEFAULT_PER;
    }

    /** {@link #perText(ComponentKind, PayEvent, PayStructureType)} for a saved or proposed component. */
    public static String perText(ComponentSpec component, PayStructureType type) {
        return perText(component.kind(), component.paidWhen(), type);
    }

    /**
     * The unit shown after the dialog's value and limit boxes (mockup L1184), returned by validate as
     * {@code unitLabel}: Flat Amount → {@code (₹ per night shift)} / {@code (₹ per hour)} …; any other method →
     * {@code (%)}, {@code (days a month)} or {@code (×)}; no method → empty.
     */
    public static String unitLabel(ComponentKind kind, PayEvent paidWhen, CalculationMethod method,
                                   PayStructureType type) {
        if (method == CalculationMethod.FLAT_AMOUNT) {
            return "(₹ per " + perText(kind, paidWhen, type) + ")";
        }
        String words = unitWords(method);
        return words.isEmpty() ? "" : "(" + words + ")";
    }
}
