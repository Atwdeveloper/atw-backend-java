package in.anytimework.atwbackend.payroll.changenotice.application;

import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;

import java.util.Objects;

/**
 * Which running vacancies a Payroll Setting change reaches (payroll redesign step 2d): the settings preview counts
 * them, and saving or cancelling the change emails their companies, unless the setting reaches none.
 *
 * <p>{@link #of} maps every key with an exhaustive switch (no default), so a key added to
 * {@link PayrollSettingKey} doesn't compile until someone decides who it reaches.</p>
 *
 * <p>NONE is for the settings that only new Pay Structures, new vacancies or internal checks read (legal minimums
 * checked at save or publish, trial limits, the gross pay cap's enforcement, auto-refill): changing one changes no
 * running vacancy's pay or cost, so nothing is counted and no company is emailed.</p>
 */
public enum SettingImpactScope {

    /** Every running vacancy. */
    ALL("Every running vacancy",
            "Every running vacancy is counted: the setting applies to all of them from its date, and changes a day's"
                    + " pay or cost only where its rule comes into play."),
    /** The running Salary vacancies. */
    SALARY("Running Salary vacancies", "Only Salary vacancies use this setting, so only they are counted."),
    /** The running Daily, Hourly and Piece Rate vacancies. */
    NON_SALARY("Running Daily, Hourly and Piece Rate vacancies",
            "Only Daily, Hourly and Piece Rate vacancies use this setting, so only they are counted."),
    /** The running Piece Rate vacancies. */
    PIECE_RATE("Running Piece Rate vacancies",
            "Only Piece Rate vacancies use this setting, so only they are counted."),
    /** The running vacancies whose shift touches the night shift window, the old one or the new one. */
    NIGHT_OVERLAP("Running vacancies whose shift overlaps the night shift window, before or after the change",
            "A vacancy is counted when any part of its shift falls in the old or the new night shift window."),
    /** No running vacancy. */
    NONE("This setting is used only for new Pay Structures, new vacancies or internal checks: no running vacancy"
            + " changes, and no notice is sent.",
            "No running vacancy is counted, and saving the change emails no company.");

    /** The scope text of the bonus base ceiling, the one key whose reach is narrower than its scope's. */
    static final String BONUS_BASE_CEILING_TEXT = "Every running vacancy (the bonus base ceiling counts only where"
            + " Statutory Bonus uses the government ceiling)";

    private final String text;
    private final String caveat;

    SettingImpactScope(String text, String caveat) {
        this.text = text;
        this.caveat = caveat;
    }

    /** Who a change of {@code key} reaches. */
    public static SettingImpactScope of(PayrollSettingKey key) {
        Objects.requireNonNull(key, "key");
        return switch (key) {
            case NORMAL_WORKING_DAY_HOURS, BONUS_BASE_CEILING, MAX_TOTAL_DEDUCTION_PERCENT, MIN_WAGE_WALL,
                 CANCELLATION_WINDOWS, GRACE_PERIOD_DEFAULT_MINUTES, GRACE_PERIOD_MIN_MINUTES,
                 GRACE_PERIOD_MAX_MINUTES, EARLIEST_CHECK_IN_HOURS, FORGOTTEN_CHECKOUT_CUTOFF_HOURS,
                 AUTO_EXIT_ABSENCE_DAYS, GST_PERCENT, BILLING_DAY, MONTH_END_NET_ROUNDING -> ALL;
            case MONTH_DAYS, BONUS_EL_PAYOUT_SALARY -> SALARY;
            case BONUS_EL_PAYOUT_OTHER -> NON_SALARY;
            case PIECE_RATE_MIN_WAGE_TOP_UP, CANCELLATION_PIECE_RATE_DAY_WAGE -> PIECE_RATE;
            case NIGHT_SHIFT_WINDOW -> NIGHT_OVERLAP;
            case STATUTORY_MIN_BONUS_PERCENT, STATUTORY_MIN_OVERTIME_MULTIPLIER, STATUTORY_MIN_EL_DAYS_SALARY,
                 SALARY_MIN_WAGE_CHECK_DAYS, GROSS_PAY_CAP_ENFORCEMENT, AUTO_REFILL_MIN_DAYS_REMAINING,
                 TRIAL_MAX_DAYS_SALARY, TRIAL_MAX_HOURS_OTHER -> NONE;
        };
    }

    /**
     * Which running vacancies a change of {@code key} reaches, in plain words (the preview's {@code scope}): the
     * scope's text, except for the bonus base ceiling, which says where it counts.
     */
    public static String scopeText(PayrollSettingKey key) {
        return key == PayrollSettingKey.BONUS_BASE_CEILING ? BONUS_BASE_CEILING_TEXT : of(key).text;
    }

    /** Whether saving or cancelling a change of this scope emails the companies it reaches: every scope but NONE. */
    public boolean notifiesCompanies() {
        return this != NONE;
    }

    /** The scope in plain words. */
    public String text() {
        return text;
    }

    /** What the counts of this scope mean, in plain words (one of the preview's notes). */
    public String caveat() {
        return caveat;
    }
}
