package in.anytimework.atwbackend.payroll.settings.domain;

import org.springframework.modulith.NamedInterface;

import java.util.List;

/**
 * Every Payroll Setting (plan §4.4, §9.4): its group, label, value type, unit, limits and change rule. This enum is
 * the ONE list of allowed keys and values; the table has no CHECK listing them. Screen order = declaration order.
 *
 * <p>Every key follows the date: a change is a row from a future date with a reason, and readers use the value in
 * force on the date they work for. Month days changes only from the 1st of a month.</p>
 *
 * <p>{@code @NamedInterface("api")}: attendance and vacancy pass these keys to
 * {@code payroll.application.lookup.PayrollSettingLookup}.</p>
 */
@NamedInterface("api")
public enum PayrollSettingKey {

    // ------------------------------------------------------------------------------------------------ Month & time
    MONTH_DAYS(SettingGroup.MONTH_AND_TIME, "Month days", SettingType.MONTH_DAYS, null, null, List.of(), true,
            "One choice: Calendar (the real days in each month) or Fixed N days. It changes only the salary cut for "
                    + "one unpaid absence (salary ÷ M). Everything else always uses the real days in the month."),
    NORMAL_WORKING_DAY_HOURS(SettingGroup.MONTH_AND_TIME, "Normal working-day hours", SettingType.NUMBER, "hours",
            NumberRule.between("1", "24"), List.of(), false,
            "The hourly minimum wage and the salary hourly rate"),
    NIGHT_SHIFT_WINDOW(SettingGroup.MONTH_AND_TIME, "Night shift window", SettingType.TIME_WINDOW, null, null,
            List.of(), false, "Night Allowance and the transport-safety check at vacancy publish"),

    // ------------------------------------------------------------------------------------------------ Legal limits
    STATUTORY_MIN_BONUS_PERCENT(SettingGroup.LEGAL_LIMITS, "Bonus legal minimum", SettingType.NUMBER, "%",
            NumberRule.between("0", "100"), List.of(), false, "Blocks a company bonus below it"),
    BONUS_BASE_CEILING(SettingGroup.LEGAL_LIMITS, "Bonus base ceiling", SettingType.NUMBER, "₹",
            NumberRule.aboveZero(), List.of(), false,
            "The “Apply the government ceiling” tick on Statutory Bonus: the base is capped at the higher of this and "
                    + "minimum wage × days in the month"),
    STATUTORY_MIN_OVERTIME_MULTIPLIER(SettingGroup.LEGAL_LIMITS, "Overtime legal minimum multiplier",
            SettingType.NUMBER, "×", NumberRule.between("1", "10"), List.of(), false, "A warning below it"),
    STATUTORY_MIN_EL_DAYS_SALARY(SettingGroup.LEGAL_LIMITS, "EL floor (Salary)", SettingType.NUMBER, "days / month",
            NumberRule.between("0", "31"), List.of(), false, "Blocks Salary EL below it (CA to confirm)"),
    SALARY_MIN_WAGE_CHECK_DAYS(SettingGroup.LEGAL_LIMITS, "Salary minimum-wage check: days", SettingType.NUMBER,
            "days", NumberRule.wholeBetween("20", "31"), List.of(), false,
            "At vacancy publish a monthly salary must be at least the daily minimum wage × this number. The vacancy "
                    + "cost box also uses it to work out a Salary vacancy's daily gross pay for the gross pay cap "
                    + "check."),

    // -------------------------------------------------------------------------------------------------- Deductions
    MAX_TOTAL_DEDUCTION_PERCENT(SettingGroup.DEDUCTIONS, "Maximum total deductions", SettingType.NUMBER,
            "% of gross", NumberRule.between("0", "100"), List.of(), false,
            "Deduction wall: deductions never take more than this share of a credit's gross"),
    MIN_WAGE_WALL(SettingGroup.DEDUCTIONS, "Minimum-wage wall", SettingType.CHOICE, null, null, Choices.ON_OFF,
            false, "Deductions never take pay below minimum wage"),

    // -------------------------------------------------------------------------------------------------- Piece rate
    PIECE_RATE_MIN_WAGE_TOP_UP(SettingGroup.PIECE_RATE, "Minimum-wage top-up for Piece Rate", SettingType.CHOICE,
            null, null, Choices.ON_OFF, false,
            "Tops a Piece Rate day up to minimum wage (on the lawyer list). Read by Try it, the vacancy cost box and "
                    + "payroll credits."),

    // ------------------------------------------------------------------------------------------------ Cancellation
    CANCELLATION_WINDOWS(SettingGroup.CANCELLATION, "Cancellation Compensation windows",
            SettingType.CANCELLATION_WINDOWS, null, null, List.of(), false,
            "Cancellation Compensation: % of each booked worker’s one-day wage, by the hours left before the first "
                    + "removed day’s shift start (only that day is charged). A cancel uses the windows in force when "
                    + "the company confirms it."),
    CANCELLATION_PIECE_RATE_DAY_WAGE(SettingGroup.CANCELLATION, "Piece Rate one-day wage (for cancellation)",
            SettingType.NUMBER, "₹", NumberRule.atLeastZero(), List.of(), false,
            "Cancellation Compensation for Piece Rate: ₹ per worker per day (a placeholder, the PO sets it). Other "
                    + "types need no setting: Daily = day rate, Hourly = rate × the shift’s paid hours, Salary = "
                    + "salary ÷ days in month."),

    // ------------------------------------------------------------------------------------------------------- Funds
    BONUS_EL_PAYOUT_OTHER(SettingGroup.FUNDS, "Bonus & EL payout: Daily / Hourly / Piece", SettingType.CHOICE, null,
            null, Choices.PAYOUT, false, "When Daily, Hourly and Piece Rate workers receive Bonus and EL"),
    BONUS_EL_PAYOUT_SALARY(SettingGroup.FUNDS, "Bonus & EL payout: Salary", SettingType.CHOICE, null, null,
            Choices.PAYOUT, false, "When Salary workers receive Bonus and EL"),

    // ------------------------------------------------------------------------------------------------------ Alerts
    GROSS_PAY_CAP_ENFORCEMENT(SettingGroup.ALERTS, "Gross pay cap enforcement", SettingType.CHOICE, null, null,
            Choices.WARN_BLOCK, false,
            "A vacancy whose daily gross is over its designation's daily cap: warn, or block publishing"),

    // ---------------------------------------------------------------------------------------- Attendance & vacancy
    GRACE_PERIOD_DEFAULT_MINUTES(SettingGroup.ATTENDANCE_AND_VACANCY, "Grace period: default", SettingType.NUMBER,
            "minutes", NumberRule.wholeBetween("0", "240"), List.of(), false,
            "Check-in grace for a company that set none (between the minimum and the maximum)"),
    GRACE_PERIOD_MIN_MINUTES(SettingGroup.ATTENDANCE_AND_VACANCY, "Grace period: minimum", SettingType.NUMBER,
            "minutes", NumberRule.wholeBetween("0", "240"), List.of(), false, "The lowest grace a company may set"),
    GRACE_PERIOD_MAX_MINUTES(SettingGroup.ATTENDANCE_AND_VACANCY, "Grace period: maximum", SettingType.NUMBER,
            "minutes", NumberRule.wholeBetween("0", "240"), List.of(), false, "The highest grace a company may set"),
    EARLIEST_CHECK_IN_HOURS(SettingGroup.ATTENDANCE_AND_VACANCY, "Earliest check-in", SettingType.NUMBER, "hours",
            NumberRule.wholeBetween("0", "12"), List.of(), false,
            "How long before a shift starts its check-in opens. A check-in outside every shift's window is refused, "
                    + "and the day before stops taking its check-out then (never before its own shift ends); vacancy "
                    + "publish refuses overtime that could never be recorded before that"),
    FORGOTTEN_CHECKOUT_CUTOFF_HOURS(SettingGroup.ATTENDANCE_AND_VACANCY, "Forgotten check-out cut-off",
            SettingType.NUMBER, "hours", NumberRule.wholeBetween("1", "12"), List.of(), false,
            "How long after a shift ends a check-out is still taken (less when the next day's check-in opens "
                    + "sooner); after that the day is flagged as a forgotten check-out, and vacancy publish refuses "
                    + "overtime that could never be recorded before it"),
    AUTO_EXIT_ABSENCE_DAYS(SettingGroup.ATTENDANCE_AND_VACANCY, "Auto-exit absence days", SettingType.NUMBER, "days",
            NumberRule.wholeBetween("1", "31"), List.of(), false,
            "Attendance auto-exit after this many absences in a row"),
    AUTO_REFILL_MIN_DAYS_REMAINING(SettingGroup.ATTENDANCE_AND_VACANCY, "Auto-refill minimum days remaining",
            SettingType.NUMBER, "days", NumberRule.wholeBetween("1", "365"), List.of(), false,
            "Vacancy auto-refill: only when at least this many days remain"),
    TRIAL_MAX_DAYS_SALARY(SettingGroup.ATTENDANCE_AND_VACANCY, "Trial max days (Salary)", SettingType.NUMBER, "days",
            NumberRule.wholeBetween("1", "31"), List.of(), false, "Vacancy trial limit"),
    TRIAL_MAX_HOURS_OTHER(SettingGroup.ATTENDANCE_AND_VACANCY, "Trial max hours (others)", SettingType.NUMBER,
            "hours", NumberRule.between("1", "24"), List.of(), false, "Vacancy trial limit"),

    // ----------------------------------------------------------------------------------------------------- Billing
    GST_PERCENT(SettingGroup.BILLING, "GST", SettingType.NUMBER, "%", NumberRule.between("0", "100"), List.of(),
            false, "Cost preview, later invoices"),
    /**
     * Plan §18 AJ-20 (a Payroll Setting, default the 5th; the spec's §9.4 says the 3rd), seeded by V81. From 2 (the
     * month's release window opens on the 1st) to 7: the owner capped it at the 7th on 24 Dec 2026 (step 1i), because
     * billing day ends the Salary release window and the Code on Wages wants monthly wages paid by the 7th (the lawyer
     * list, plan §17 item 32); widening it later is a one-line change. Step 1h-4's nightly approvals and step 1i's
     * Salary release read it, and a month can be fully closed only from its billing day.
     */
    BILLING_DAY(SettingGroup.BILLING, "Billing day", SettingType.NUMBER, "of the month",
            NumberRule.wholeBetween("2", "7"), List.of(), false,
            "On this day of each month (at 01:00) the system approves the attendance requests still pending from "
                    + "earlier months and releases last month's Salary pay if nobody did. A month can be fully "
                    + "closed from its billing day."),
    /**
     * Plan §18 AZ-4 (step 2c, the owner's answer C4 of 29 Dec 2026), seeded by V98: how each worker's month net is
     * rounded at month end, as its own Round off line. A month uses the value in force on its last day, and the value
     * changes only from a month's 1st, so a month has one value; "Close fully" freezes the month with it.
     */
    MONTH_END_NET_ROUNDING(SettingGroup.BILLING, "Month-end net rounding", SettingType.CHOICE, null, null,
            Choices.NET_ROUNDING, true,
            "How each worker's month net is rounded at month end, as its own Round off line on the pay slip: up to the "
                    + "next rupee, or kept to the paisa. A month uses the value in force on its last day; \"Close "
                    + "fully\" freezes the month's figures and pays the round off.");

    private final SettingGroup group;
    private final String label;
    private final SettingType type;
    private final String unit;
    private final NumberRule numberRule;
    private final List<SettingChoice> choices;
    private final boolean firstOfMonthOnly;
    private final String usedFor;

    PayrollSettingKey(SettingGroup group, String label, SettingType type, String unit, NumberRule numberRule,
                      List<SettingChoice> choices, boolean firstOfMonthOnly, String usedFor) {
        this.group = group;
        this.label = label;
        this.type = type;
        this.unit = unit;
        this.numberRule = numberRule;
        this.choices = choices;
        this.firstOfMonthOnly = firstOfMonthOnly;
        this.usedFor = usedFor;
    }

    public SettingGroup group() {
        return group;
    }

    /** Plan §4.4's label, e.g. {@code Normal working-day hours}. */
    public String label() {
        return label;
    }

    public SettingType type() {
        return type;
    }

    /** {@code hours}, {@code %}, {@code ₹}, {@code ×}, ...; {@code null} for non-number keys. */
    public String unit() {
        return unit;
    }

    /** The limits of a {@link SettingType#NUMBER} key; {@code null} for every other type. */
    public NumberRule numberRule() {
        return numberRule;
    }

    /** The allowed values of a {@link SettingType#CHOICE} key in screen order; empty for every other type. */
    public List<SettingChoice> choices() {
        return choices;
    }

    /**
     * {@code true} for Month days (plan §11 Settings rule 2) and Month-end net rounding (plan §18 AZ-4), which change
     * only from the 1st of a month.
     */
    public boolean firstOfMonthOnly() {
        return firstOfMonthOnly;
    }

    public String usedFor() {
        return usedFor;
    }

    /** The choice with this token, or {@code null} when the key has none such. */
    public SettingChoice choice(String token) {
        return choices.stream().filter(c -> c.token().equals(token)).findFirst().orElse(null);
    }

    /** The allowed choice lists, shared by several keys. */
    private static final class Choices {
        static final List<SettingChoice> ON_OFF = List.of(new SettingChoice("ON", "On"), new SettingChoice("OFF", "Off"));
        static final List<SettingChoice> WARN_BLOCK =
                List.of(new SettingChoice("WARN", "Warn"), new SettingChoice("BLOCK", "Block"));
        static final List<SettingChoice> PAYOUT = List.of(new SettingChoice("WITH_EACH_CREDIT", "With each credit"),
                new SettingChoice("INTO_FUND", "Into the fund"));
        static final List<SettingChoice> NET_ROUNDING = List.of(new SettingChoice("UP_TO_RUPEE", "Up to the rupee"),
                new SettingChoice("PAISA", "Paisa"));

        private Choices() {
        }
    }
}
