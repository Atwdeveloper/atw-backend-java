package in.anytimework.atwbackend.payroll.changenotice.domain;

/**
 * What kind of change a payroll change notice is about (payroll redesign step 2d, table {@code payroll_change_notice},
 * V88): which table the notice's source id points into.
 *
 * <p><b>Stored contract.</b> The names are saved in {@code payroll_change_notice.source_kind} (its CHECK lists them) and
 * inside the change-notice events in the {@code event_publication} table: never rename a value without migrating
 * both.</p>
 */
public enum ChangeSourceKind {

    /** A statutory category version ({@code statutory_category_version}): a statutory change from a date. */
    STATUTORY_VERSION,

    /** A Payroll Settings row ({@code payroll_setting}): a setting's value from a date. */
    PAYROLL_SETTING,

    /** A minimum wage rate row ({@code minimum_wage_rate}): a state and skill category's minimum daily wage from a date. */
    MINIMUM_WAGE_RATE
}
