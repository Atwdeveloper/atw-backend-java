package in.anytimework.atwbackend.payroll.settings.domain;

/**
 * The shape of a Payroll Setting's value (plan §9.4), and so which column holds it and what the API sends.
 */
public enum SettingType {
    /** A number in {@code value_number}; the API sends a JSON number, e.g. {@code 8}. */
    NUMBER,
    /** One token of the key's choices in {@code value_text}; the API sends a string, e.g. {@code "BLOCK"}. */
    CHOICE,
    /**
     * Month days: the mode in {@code value_text} and, for {@code FIXED} only, N in {@code value_number}. The API sends
     * {@code {"mode": "CALENDAR"}} or {@code {"mode": "FIXED", "days": 26}}.
     */
    MONTH_DAYS,
    /** A daily time window in {@code value_json}; the API sends {@code {"start": "22:00", "end": "06:00"}}. */
    TIME_WINDOW,
    /**
     * The Cancellation Compensation windows in {@code value_json}; the API sends a list such as
     * {@code [{"withinHours": null, "percent": 0}, {"withinHours": 24, "percent": 25}]}.
     */
    CANCELLATION_WINDOWS
}
