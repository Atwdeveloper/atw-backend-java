package in.anytimework.atwbackend.payroll.paystructure.application;

/**
 * Why a vacancy is left out of a pay terms change (payroll redesign step 2e). A Type move skips each running vacancy
 * that can't move and lists it with one of these and a sentence; a change of one vacancy, or a lock break, is refused
 * with that sentence instead. Saving runs every check again, so a vacancy the preview showed as changing can still be
 * skipped at save.
 *
 * <p><b>Stored contract.</b> The names are saved inside {@code vacancy_pay_change.details}
 * ({@link VacancyPayChangeDetails}) and returned by the API: never rename a value without migrating the stored
 * rows.</p>
 */
public enum PayChangeSkipReason {

    /** Not running on the change's date (no longer published, or it ends before then), or its facts can't be read. */
    NOT_RUNNING,

    /** It has no pay terms: it was never published. */
    NO_PAY_TERMS,

    /** Its pay terms are already on the target version, or on a newer one: a move only goes forward. */
    ALREADY_ON_VERSION,

    /** Its pay terms use another Pay Structure than the target version's. */
    OTHER_STRUCTURE,

    /**
     * Its pay terms (the period saved at publish) start on or after the change's date. Periods are only ever added
     * after the latest one, so the change must start later.
     */
    DATE_NOT_AFTER_CURRENT,

    /**
     * A change (a move or a lock break) from the change's date or later is already saved for it: pick a later date, or
     * cancel that change first.
     */
    CHANGE_ALREADY_SCHEDULED,

    /**
     * The new terms fail a check on the change's date: a legal limit, overtime with no Overtime Pay or out of reach, a
     * minimum wage the change itself breaks, or the gross-pay cap when it is enforced.
     */
    BLOCKED,

    /** The new terms couldn't be quoted: the values don't fit the version, or some setup is missing on that date. */
    QUOTE_REFUSED,

    /** Its pay terms changed between the preview and the save (another change was saved for it meanwhile). */
    CHANGED_WHILE_SAVING
}
