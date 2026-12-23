package in.anytimework.atwbackend.payroll.settings.application;

import in.anytimework.atwbackend.payroll.application.lookup.NightShiftWindow;
import in.anytimework.atwbackend.payroll.engine.PayText;
import in.anytimework.atwbackend.payroll.settings.domain.CancellationWindow;
import in.anytimework.atwbackend.payroll.settings.domain.MonthDays;
import in.anytimework.atwbackend.payroll.settings.domain.MonthDaysMode;
import in.anytimework.atwbackend.payroll.settings.domain.NumberRule;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSetting;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
import in.anytimework.atwbackend.payroll.settings.domain.SettingChoice;
import in.anytimework.atwbackend.payroll.settings.domain.SettingValue;
import in.anytimework.atwbackend.payroll.settings.domain.SettingValue.CancellationWindowsValue;
import in.anytimework.atwbackend.payroll.settings.domain.SettingValue.ChoiceValue;
import in.anytimework.atwbackend.payroll.settings.domain.SettingValue.MonthDaysValue;
import in.anytimework.atwbackend.payroll.settings.domain.SettingValue.NumberValue;
import in.anytimework.atwbackend.payroll.settings.domain.SettingValue.TimeWindowValue;
import in.anytimework.atwbackend.shared.api.ApiError;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Turns a Payroll Setting's value into each of its forms and back (plan §9.4):
 * <ul>
 *   <li>the table's columns ({@link #decode}, {@link #encode});</li>
 *   <li>the API's JSON ({@link #parse} for requests with the mockup's texts for every problem, {@link #apiValue}
 *       for responses);</li>
 *   <li>the screen's text ({@link #display}, the mockup's {@code fmtSetting}), and equality ({@link #same}).</li>
 * </ul>
 *
 * <p>Every number is first checked to fit the column ({@code NUMERIC(14,4)}: at most 10 digits before the point
 * and 4 after). Besides matching the table, this keeps an absurd number such as {@code 1E+1000000} from ever
 * reaching the formatting code.</p>
 */
@Component
public class PayrollSettingValues {

    private static final Logger log = LoggerFactory.getLogger(PayrollSettingValues.class);

    static final int MAX_WINDOWS = 10;
    private static final int MAX_INTEGER_DIGITS = 10;
    private static final int MAX_DECIMALS = 4;
    private static final BigDecimal HUNDRED = new BigDecimal("100");
    private static final Pattern HH_MM = Pattern.compile("^([01]\\d|2[0-3]):[0-5]\\d$");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");

    static final String ENTER_A_VALID_NUMBER = "Enter a valid number.";
    static final String EACH_PERCENT = "Each % must be between 0 and 100.";
    static final String EVERY_WINDOW_HOURS = "Every window needs its hours (above 0).";
    static final String HOURS_GO_DOWN = "Hours must go down from window to window (for example 24 → 12 → 3).";
    static final String PERCENT_NEVER_DOWN =
            "The % must never go down from one window to the next: a later cancel never costs less.";
    static final String N_BETWEEN = "N must be between 20 and 31.";

    private final ObjectMapper json;

    public PayrollSettingValues(ObjectMapper json) {
        this.json = json;
    }

    /** What {@link #parse} found: the value, or the problems (field paths start at {@code value}). */
    public record Parsed(SettingValue value, List<ApiError.FieldError> problems) {

        public Parsed {
            problems = problems == null ? List.of() : List.copyOf(problems);
        }

        public boolean ok() {
            return problems.isEmpty();
        }
    }

    /** The table columns of a value: exactly one is filled, except Month days Fixed (text + number). */
    public record Columns(BigDecimal number, String text, String json) {
    }

    // ============================================================================================ table columns

    /**
     * The typed value of a stored row; empty when the row doesn't fit its key's type (only possible through a bad
     * hand-written migration), so readers report "no value" instead of throwing. Logged, because it's a data bug.
     */
    public Optional<SettingValue> decode(PayrollSetting row) {
        PayrollSettingKey key = row.getSettingKey();
        try {
            SettingValue value = switch (key.type()) {
                case NUMBER -> row.getValueNumber() == null ? null : new NumberValue(row.getValueNumber());
                case CHOICE -> key.choice(row.getValueText()) == null ? null : new ChoiceValue(row.getValueText());
                case MONTH_DAYS -> decodeMonthDays(row);
                case TIME_WINDOW -> decodeWindow(json.readTree(row.getValueJson()));
                case CANCELLATION_WINDOWS -> decodeWindows(json.readTree(row.getValueJson()));
            };
            if (value == null) {
                log.warn("Payroll setting row {} ({}) does not fit its type {}", row.getId(), key, key.type());
            }
            return Optional.ofNullable(value);
        } catch (RuntimeException e) {
            log.warn("Payroll setting row {} ({}) can't be read: {}", row.getId(), key, e.getMessage());
            return Optional.empty();
        }
    }

    public Columns encode(SettingValue value) {
        return switch (value) {
            case NumberValue n -> new Columns(n.number(), null, null);
            case ChoiceValue c -> new Columns(null, c.token(), null);
            case MonthDaysValue m -> new Columns(
                    m.monthDays().days() == null ? null : BigDecimal.valueOf(m.monthDays().days()),
                    m.monthDays().mode().name(), null);
            case TimeWindowValue t -> new Columns(null, null, json.writeValueAsString(apiValue(t)));
            case CancellationWindowsValue w -> new Columns(null, null, json.writeValueAsString(apiValue(w)));
        };
    }

    private static SettingValue decodeMonthDays(PayrollSetting row) {
        MonthDaysMode mode = MonthDaysMode.valueOf(row.getValueText());
        if (mode == MonthDaysMode.CALENDAR) {
            return new MonthDaysValue(MonthDays.CALENDAR);
        }
        return row.getValueNumber() == null ? null
                : new MonthDaysValue(new MonthDays(MonthDaysMode.FIXED, row.getValueNumber().intValueExact()));
    }

    private static SettingValue decodeWindow(JsonNode node) {
        return new TimeWindowValue(new NightShiftWindow(LocalTime.parse(node.get("start").stringValue()),
                LocalTime.parse(node.get("end").stringValue())));
    }

    private static SettingValue decodeWindows(JsonNode node) {
        List<CancellationWindow> windows = new ArrayList<>();
        for (JsonNode window : node.values()) {
            JsonNode hours = window.get("withinHours");
            windows.add(new CancellationWindow(hours == null || hours.isNull() ? null : hours.decimalValue(),
                    window.get("percent").decimalValue()));
        }
        return new CancellationWindowsValue(windows);
    }

    // ============================================================================================ API requests

    /**
     * Reads a request's {@code value} for {@code key}, checking its type and limits (plan §11 Settings rules 1 and 4)
     * with the mockup's texts. All problems are collected, each on its own field path.
     */
    public Parsed parse(PayrollSettingKey key, JsonNode node) {
        List<ApiError.FieldError> problems = new ArrayList<>();
        SettingValue value = switch (key.type()) {
            case NUMBER -> parseNumber(key, node, problems);
            case CHOICE -> parseChoice(key, node, problems);
            case MONTH_DAYS -> parseMonthDays(node, problems);
            case TIME_WINDOW -> parseTimeWindow(node, problems);
            case CANCELLATION_WINDOWS -> parseWindows(node, problems);
        };
        return problems.isEmpty() ? new Parsed(value, List.of()) : new Parsed(null, problems);
    }

    private static SettingValue parseNumber(PayrollSettingKey key, JsonNode node, List<ApiError.FieldError> problems) {
        BigDecimal number = fittingNumber(node);
        if (number == null) {
            problems.add(problem("value", ENTER_A_VALID_NUMBER));
            return null;
        }
        NumberRule rule = key.numberRule();
        if (rule.wholeNumber() && number.stripTrailingZeros().scale() > 0) {
            problems.add(problem("value", key.label() + " must be a whole number."));
            return null;
        }
        boolean tooLow = rule.minExclusive() ? number.compareTo(rule.min()) <= 0 : number.compareTo(rule.min()) < 0;
        boolean tooHigh = rule.max() != null && number.compareTo(rule.max()) > 0;
        if (tooLow || tooHigh) {
            problems.add(problem("value", rangeText(key, rule)));
            return null;
        }
        return new NumberValue(number);
    }

    /**
     * {@code GST must be between 0% and 100%.}, {@code Normal working-day hours must be between 1 and 24 hours.},
     * {@code Bonus base ceiling must be above ₹0.}: symbols (₹ % ×) go on both numbers, a word unit only at the end.
     */
    private static String rangeText(PayrollSettingKey key, NumberRule rule) {
        if (rule.max() != null) {
            String unit = key.unit();
            boolean symbol = unit != null && ("₹".equals(unit) || "×".equals(unit) || unit.startsWith("%"));
            String low = symbol ? symbolText(key, rule.min()) : PayText.fmtv(rule.min());
            String high = symbol ? symbolText(key, rule.max())
                    : PayText.fmtv(rule.max()) + (unit == null ? "" : " " + unit);
            return key.label() + " must be between " + low + " and " + high + ".";
        }
        return key.label() + (rule.minExclusive() ? " must be above " : " can't be below ")
                + withUnit(key, rule.min()) + ".";
    }

    private static SettingValue parseChoice(PayrollSettingKey key, JsonNode node, List<ApiError.FieldError> problems) {
        String token = node != null && node.isString() ? node.stringValue() : null;
        if (token == null || key.choice(token) == null) {
            problems.add(problem("value", "Pick one of: " + key.choices().stream()
                    .map(c -> c.label() + " (" + c.token() + ")").collect(Collectors.joining(", ")) + "."));
            return null;
        }
        return new ChoiceValue(token);
    }

    private static SettingValue parseMonthDays(JsonNode node, List<ApiError.FieldError> problems) {
        JsonNode modeNode = node != null && node.isObject() ? node.get("mode") : null;
        String mode = modeNode != null && modeNode.isString() ? modeNode.stringValue() : null;
        if (MonthDaysMode.CALENDAR.name().equals(mode)) {
            return new MonthDaysValue(MonthDays.CALENDAR);
        }
        if (!MonthDaysMode.FIXED.name().equals(mode)) {
            problems.add(problem("value.mode", "Pick Calendar (CALENDAR) or Fixed (FIXED)."));
            return null;
        }
        BigDecimal days = fittingNumber(node.get("days"));
        if (days == null || days.stripTrailingZeros().scale() > 0
                || days.compareTo(BigDecimal.valueOf(20)) < 0 || days.compareTo(BigDecimal.valueOf(31)) > 0) {
            problems.add(problem("value.days", N_BETWEEN));
            return null;
        }
        return new MonthDaysValue(new MonthDays(MonthDaysMode.FIXED, days.intValueExact()));
    }

    private static SettingValue parseTimeWindow(JsonNode node, List<ApiError.FieldError> problems) {
        LocalTime start = time(node, "start", problems);
        LocalTime end = time(node, "end", problems);
        if (start == null || end == null) {
            return null;
        }
        if (start.equals(end)) {
            problems.add(problem("value", "The start and end can't be the same time."));
            return null;
        }
        return new TimeWindowValue(new NightShiftWindow(start, end));
    }

    private static LocalTime time(JsonNode node, String field, List<ApiError.FieldError> problems) {
        JsonNode value = node != null && node.isObject() ? node.get(field) : null;
        String text = value != null && value.isString() ? value.stringValue() : null;
        if (text == null || !HH_MM.matcher(text).matches()) {
            problems.add(problem("value." + field, "Enter the time as HH:mm (24-hour), for example 22:00."));
            return null;
        }
        try {
            return LocalTime.parse(text, TIME);
        } catch (DateTimeParseException e) {
            problems.add(problem("value." + field, "Enter the time as HH:mm (24-hour), for example 22:00."));
            return null;
        }
    }

    private static SettingValue parseWindows(JsonNode node, List<ApiError.FieldError> problems) {
        if (node == null || !node.isArray()) {
            problems.add(problem("value", "Send the windows as a list, the first one without hours."));
            return null;
        }
        if (node.size() < 2) {
            problems.add(problem("value", "Add at least one window after the first."));
            return null;
        }
        if (node.size() > MAX_WINDOWS) {
            problems.add(problem("value", "Use at most " + MAX_WINDOWS + " windows."));
            return null;
        }
        List<BigDecimal> hours = new ArrayList<>();
        List<BigDecimal> percents = new ArrayList<>();
        for (int i = 0; i < node.size(); i++) {
            JsonNode window = node.get(i);
            JsonNode hoursNode = window != null && window.isObject() ? window.get("withinHours") : null;
            JsonNode percentNode = window != null && window.isObject() ? window.get("percent") : null;

            BigDecimal percent = fittingNumber(percentNode);
            if (percent == null || percent.signum() < 0 || percent.compareTo(HUNDRED) > 0) {
                problems.add(problem("value[" + i + "].percent", EACH_PERCENT));
                percent = null;
            }
            percents.add(percent);

            if (i == 0) {
                if (hoursNode != null && !hoursNode.isNull()) {
                    problems.add(problem("value[0].withinHours", "The first window has no hours: it covers no "
                            + "applicant and everything longer than the next window."));
                }
                hours.add(null);
                continue;
            }
            BigDecimal within = fittingNumber(hoursNode);
            if (within == null || within.signum() <= 0) {
                problems.add(problem("value[" + i + "].withinHours", EVERY_WINDOW_HOURS));
                within = null;
            }
            hours.add(within);
        }
        for (int i = 1; i < node.size(); i++) {
            if (i >= 2 && hours.get(i) != null && hours.get(i - 1) != null
                    && hours.get(i).compareTo(hours.get(i - 1)) >= 0) {
                problems.add(problem("value[" + i + "].withinHours", HOURS_GO_DOWN));
            }
            if (percents.get(i) != null && percents.get(i - 1) != null
                    && percents.get(i).compareTo(percents.get(i - 1)) < 0) {
                problems.add(problem("value[" + i + "].percent", PERCENT_NEVER_DOWN));
            }
        }
        if (!problems.isEmpty()) {
            return null;
        }
        List<CancellationWindow> windows = new ArrayList<>();
        for (int i = 0; i < hours.size(); i++) {
            windows.add(new CancellationWindow(hours.get(i), percents.get(i)));
        }
        return new CancellationWindowsValue(windows);
    }

    /** A JSON number that fits {@code NUMERIC(14,4)}, or {@code null} for anything else. */
    private static BigDecimal fittingNumber(JsonNode node) {
        if (node == null || !node.isNumber()) {
            return null;
        }
        BigDecimal number;
        try {
            number = node.decimalValue();
        } catch (JacksonException | ArithmeticException | NumberFormatException e) {
            return null;
        }
        BigDecimal stripped = number.stripTrailingZeros();
        int decimals = Math.max(stripped.scale(), 0);
        int integerDigits = stripped.precision() - stripped.scale();
        if (decimals > MAX_DECIMALS || integerDigits > MAX_INTEGER_DIGITS) {
            return null;
        }
        return stripped.setScale(decimals);
    }

    private static ApiError.FieldError problem(String field, String message) {
        return new ApiError.FieldError(field, message);
    }

    // ============================================================================================ API responses

    /** Month days as the API shows it: {@code {"mode": "FIXED", "days": 26}} (no {@code days} for Calendar). */
    public record MonthDaysJson(String mode, Integer days) {
    }

    /** A time window as the API shows it: {@code {"start": "22:00", "end": "06:00"}}. */
    public record TimeWindowJson(String start, String end) {
    }

    /** One cancellation window as the API shows it; the first has no {@code withinHours}. */
    public record CancellationWindowJson(BigDecimal withinHours, BigDecimal percent) {
    }

    /** The value in the same shape a request sends: a number, a token, or one of the records above. */
    public Object apiValue(SettingValue value) {
        return switch (value) {
            case NumberValue n -> plain(n.number());
            case ChoiceValue c -> c.token();
            case MonthDaysValue m -> new MonthDaysJson(m.monthDays().mode().name(), m.monthDays().days());
            case TimeWindowValue t -> new TimeWindowJson(TIME.format(t.window().start()), TIME.format(t.window().end()));
            case CancellationWindowsValue w -> w.windows().stream()
                    .map(window -> new CancellationWindowJson(plain(window.withinHours()), plain(window.percent())))
                    .toList();
        };
    }

    private static BigDecimal plain(BigDecimal number) {
        return number == null ? null : new BigDecimal(number.stripTrailingZeros().toPlainString());
    }

    // ============================================================================================ screen text

    /**
     * The value as the screen prints it (mockup {@code fmtSetting}): {@code ₹7,000}, {@code 8.33%},
     * {@code 50% of gross}, {@code 2×}, {@code 8 hours}, {@code Warn}, {@code Calendar (28–31)},
     * {@code Fixed: 26 days}, {@code 22:00–06:00}, or the windows as one line.
     */
    public static String display(PayrollSettingKey key, SettingValue value) {
        if (value == null) {
            return "—";
        }
        return switch (value) {
            case NumberValue n -> withUnit(key, n.number());
            case ChoiceValue c -> {
                SettingChoice choice = key.choice(c.token());
                yield choice == null ? c.token() : choice.label();
            }
            case MonthDaysValue m -> m.monthDays().mode() == MonthDaysMode.CALENDAR ? "Calendar (28–31)"
                    : "Fixed: " + m.monthDays().days() + " days";
            case TimeWindowValue t -> TIME.format(t.window().start()) + "–" + TIME.format(t.window().end());
            case CancellationWindowsValue w -> windowsText(w.windows());
        };
    }

    /** Mockup {@code windowsText}: {@code No applicant or more than 24 h: 0% · within 24 h: 25% · …}. */
    static String windowsText(List<CancellationWindow> windows) {
        List<String> parts = new ArrayList<>();
        for (int i = 0; i < windows.size(); i++) {
            CancellationWindow window = windows.get(i);
            if (i == 0) {
                String next = windows.size() > 1 ? PayText.fmtv(windows.get(1).withinHours()) : "?";
                parts.add("No applicant or more than " + next + " h: " + PayText.fmtv(window.percent()) + "%");
            } else {
                parts.add("within " + PayText.fmtv(window.withinHours()) + " h: " + PayText.fmtv(window.percent()) + "%");
            }
        }
        return PayText.join(parts, PayText.DOT);
    }

    /** A limit with its symbol only: {@code ₹7,000}, {@code 100%} (also for "% of gross"), {@code 10×}. */
    private static String symbolText(PayrollSettingKey key, BigDecimal number) {
        String unit = key.unit();
        if ("₹".equals(unit)) {
            return withUnit(key, number);
        }
        return PayText.fmtv(number) + (unit.startsWith("%") ? "%" : unit);
    }

    private static String withUnit(PayrollSettingKey key, BigDecimal number) {
        String unit = key.unit();
        if ("₹".equals(unit)) {
            return PayText.inr(number, number.stripTrailingZeros().scale() > 0 ? 2 : 0);
        }
        String text = PayText.fmtv(number);
        if (unit == null) {
            return text;
        }
        return unit.startsWith("%") || "×".equals(unit) ? text + unit : text + " " + unit;
    }

    // ============================================================================================ equality

    /** Whether two values are the same setting value (numbers compared by value, so 8 equals 8.0000). */
    public static boolean same(SettingValue a, SettingValue b) {
        if (a == null || b == null) {
            return a == b;
        }
        return switch (a) {
            case NumberValue n -> b instanceof NumberValue m && n.number().compareTo(m.number()) == 0;
            case CancellationWindowsValue w -> b instanceof CancellationWindowsValue v && sameWindows(w, v);
            default -> a.equals(b);
        };
    }

    private static boolean sameWindows(CancellationWindowsValue a, CancellationWindowsValue b) {
        if (a.windows().size() != b.windows().size()) {
            return false;
        }
        for (int i = 0; i < a.windows().size(); i++) {
            CancellationWindow x = a.windows().get(i);
            CancellationWindow y = b.windows().get(i);
            if (!sameNumber(x.withinHours(), y.withinHours()) || !sameNumber(x.percent(), y.percent())) {
                return false;
            }
        }
        return true;
    }

    private static boolean sameNumber(BigDecimal a, BigDecimal b) {
        return a == null ? b == null : b != null && a.compareTo(b) == 0;
    }
}
