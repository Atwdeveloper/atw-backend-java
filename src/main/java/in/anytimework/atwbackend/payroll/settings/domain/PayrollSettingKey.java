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
            "At vacancy publish a monthly salary must be at least the daily minimum wage × this number. Today's "
                    + "vacancy cost preview also uses it (until step 1e)."),

    // -------------------------------------------------------------------------------------------------- Deductions
    MAX_TOTAL_DEDUCTION_PERCENT(SettingGroup.DEDUCTIONS, "Maximum total deductions", SettingType.NUMBER,
            "% of gross", NumberRule.between("0", "100"), List.of(), false,
            "Deduction wall: deductions never take more than this share of a credit's gross"),
    MIN_WAGE_WALL(SettingGroup.DEDUCTIONS, "Minimum-wage wall", SettingType.CHOICE, null, null, Choices.ON_OFF,
            false, "Deductions never take pay below minimum wage"),

    // -------------------------------------------------------------------------------------------------- Piece rate
    PIECE_RATE_MIN_WAGE_TOP_UP(SettingGroup.PIECE_RATE, "Minimum-wage top-up for Piece Rate", SettingType.CHOICE,
            null, null, Choices.ON_OFF, false,
            "Tops a Piece Rate day up to minimum wage (on the lawyer list). Read by Try it now and by the new engine "
                    + "from step 1f; today's engine always tops up."),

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

    // ------------------------------------------------------------------------------- Today's engine (until step 1f)
    /**
     * The Bonus % (Sec 3.5 government-ceiling method, e.g. 8.33) the old engine uses for DAILY, HOURLY and PIECE_RATE
     * credits. The spec draws the line the schema doesn't: "Daily/hourly/piece: method and percentage set by ADMIN"
     * vs "Salary: company enters only the percentage in the vacancy" (Sec 3.5). The vacancy's own Bonus and EL columns
     * that SALARY credits read were dropped by V73 (step 1e), so SALARY credits carry no Bonus or EL until the step 1f
     * engine wiring. Copied from the old {@code payroll_rate} row by V70.
     */
    DEFAULT_BONUS_PERCENT(SettingGroup.OLD_ENGINE, "Bonus % (Daily / Hourly / Piece)", SettingType.NUMBER, "%",
            NumberRule.between("0", "100"), List.of(), false,
            "Today's engine only: the Bonus share of Daily, Hourly and Piece Rate credits. Pay Structures replace "
                    + "it in step 1f."),
    /**
     * The EL % (of Basic) the old engine uses for DAILY, HOURLY and PIECE_RATE credits: the non-SALARY counterpart of
     * the vacancy's former EL amount (a flat monthly rupee figure for SALARY, Sec 2.3; dropped by V73). Same
     * reasoning as {@link #DEFAULT_BONUS_PERCENT}.
     */
    DEFAULT_EL_PERCENT(SettingGroup.OLD_ENGINE, "EL % (Daily / Hourly / Piece)", SettingType.NUMBER, "%",
            NumberRule.between("0", "100"), List.of(), false,
            "Today's engine only: the EL share of Daily, Hourly and Piece Rate credits. Pay Structures replace it in "
                    + "step 1f.");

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

    /** {@code true} only for Month days, which changes only from the 1st of a month (plan §11 Settings rule 2). */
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

        private Choices() {
        }
    }
}
