package in.anytimework.atwbackend.payroll.changenotice.domain;

/**
 * What kind of change a payroll change notice is about (table {@code payroll_change_notice}, V88): which table the
 * notice's source id points into. Payroll redesign step 2d added the first three; step 2e added
 * {@link #VACANCY_PAY_CHANGE} (V89 widened the table's CHECK); step 2f added {@link #FESTIVAL} (V97).
 *
 * <p><b>Stored contract.</b> The names are saved in {@code payroll_change_notice.source_kind} (its CHECK lists them) and
 * inside the change-notice events in the {@code event_publication} table: never rename a value without migrating
 * both. An app image older than a value can't read the notices or events that carry it.</p>
 */
public enum ChangeSourceKind {

    /** A statutory category version ({@code statutory_category_version}): a statutory change from a date. */
    STATUTORY_VERSION,

    /** A Payroll Settings row ({@code payroll_setting}): a setting's value from a date. */
    PAYROLL_SETTING,

    /** A minimum wage rate row ({@code minimum_wage_rate}): a state and skill category's minimum daily wage from a date. */
    MINIMUM_WAGE_RATE,

    /**
     * A pay terms change of running vacancies ({@code vacancy_pay_change}, step 2e): a Super Admin's move to a newer
     * Pay Structure version, or lock break, from a date.
     */
    VACANCY_PAY_CHANGE,

    /**
     * An add, change or delete of a company festival ({@code payroll_festival_change}, step 2f, V97): told to the
     * festival's company only, never reminded.
     */
    FESTIVAL
}
