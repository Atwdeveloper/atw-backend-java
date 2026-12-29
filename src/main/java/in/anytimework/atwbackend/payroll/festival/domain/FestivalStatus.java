package in.anytimework.atwbackend.payroll.festival.domain;

/**
 * Whether a company festival still stands (payroll redesign step 2f; table {@code payroll_festival}, V97).
 *
 * <p><b>Stored contract.</b> The names are saved in {@code payroll_festival.status} (its CHECKs name them): never rename
 * a value without migrating the rows.</p>
 */
public enum FestivalStatus {

    /** In the calendar: a worked festival pays Festival Pay, a Salary worker is paid it as a day off. */
    ACTIVE,

    /**
     * Deleted before its date (plan §18 AY-4), with who and when. The row stays: its history and its notices point at it.
     * Final.
     */
    DELETED
}
