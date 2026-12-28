package in.anytimework.atwbackend.payroll.changenotice.domain;

/**
 * Whether a {@link PayrollChangeNotice} has gone out (payroll redesign step 2d, V88).
 *
 * <p>Stored by name in {@code payroll_change_notice.status} (its CHECK lists them): never rename a value.</p>
 */
public enum ChangeNoticeStatus {

    /** Still going out: not every affected company was handled yet (a run that failed stays here and is retried). */
    PENDING,

    /** Every affected company was handled: final, the notice never goes out again. */
    DONE
}
