package in.anytimework.atwbackend.payroll.paystructure.domain;

/**
 * Why a period of a vacancy's pay terms starts (plan §9.3): the first period comes from publishing; a Super Admin's
 * "move to a newer version" and "break a lock" add later periods. Payroll redesign step 2e writes those two, each
 * period naming the {@link VacancyPayChange} that added it.
 *
 * <p>Stored as text in {@code vacancy_pay_structure.change_kind} and {@code vacancy_pay_change.change_kind} (which
 * never holds PUBLISH); their CHECKs list the names: never rename a value.</p>
 */
public enum VacancyPayChangeKind {

    /** The first period, created when the vacancy is published (or backfilled by V73). It names no change. */
    PUBLISH,

    /** A move to a newer ACTIVE version of the same Pay Structure, from a later date. */
    MOVE,

    /** Some company values changed on the same version, inside its limits, from a later date. */
    LOCK_BREAK
}
