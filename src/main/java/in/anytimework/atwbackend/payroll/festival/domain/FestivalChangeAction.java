package in.anytimework.atwbackend.payroll.festival.domain;

/**
 * What one {@link PayrollFestivalChange} did to a festival (payroll redesign step 2f; table
 * {@code payroll_festival_change}, V97).
 *
 * <p><b>Stored contract.</b> The names are saved in {@code payroll_festival_change.action} (its CHECK names them):
 * never rename a value without migrating the rows.</p>
 */
public enum FestivalChangeAction {

    /** The festival was added. */
    ADDED,

    /** Its date, name, multiplier or scope was changed. */
    CHANGED,

    /** It was deleted. */
    DELETED
}
