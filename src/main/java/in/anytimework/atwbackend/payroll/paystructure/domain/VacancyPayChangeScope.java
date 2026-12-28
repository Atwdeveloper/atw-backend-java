package in.anytimework.atwbackend.payroll.paystructure.domain;

/**
 * Which running vacancies a {@link VacancyPayChange} is for (payroll redesign step 2e, table
 * {@code vacancy_pay_change}, V89).
 *
 * <p><b>Stored contract.</b> The names are saved in {@code vacancy_pay_change.scope} (its CHECKs name them): never
 * rename a value without migrating the rows.</p>
 */
public enum VacancyPayChangeScope {

    /** One vacancy ({@code vacancy_pay_change.vacancy_id}). A lock break is always for one vacancy. */
    VACANCY,

    /**
     * Every running vacancy of one type on the change's date (published, ending on or after it), with or without
     * workers; a vacancy that can't move is skipped and listed with its reason. Moves only.
     */
    TYPE
}
