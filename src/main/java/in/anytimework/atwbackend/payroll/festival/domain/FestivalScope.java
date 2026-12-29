package in.anytimework.atwbackend.payroll.festival.domain;

/**
 * Which vacancies a company festival covers (payroll redesign step 2f, plan §18 AY-2; table {@code payroll_festival},
 * V97).
 *
 * <p><b>Stored contract.</b> The names are saved in {@code payroll_festival.scope} (its CHECK names them): never rename
 * a value without migrating the rows.</p>
 */
public enum FestivalScope {

    /** Every vacancy of the company. */
    ALL,

    /** The vacancies at some of the company's addresses ({@code payroll_festival_site}), published before or after it. */
    SITE,

    /** Chosen vacancies of the company ({@code payroll_festival_vacancy}). */
    VACANCY
}
