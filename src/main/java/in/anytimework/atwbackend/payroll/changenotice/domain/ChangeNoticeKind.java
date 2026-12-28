package in.anytimework.atwbackend.payroll.changenotice.domain;

/**
 * Which notice about a change a {@link PayrollChangeNotice} is (payroll redesign step 2d, V88). A change gets at most
 * one notice of each kind.
 *
 * <p>Stored by name in {@code payroll_change_notice.notice_kind} (its CHECK lists them): never rename a value.</p>
 */
public enum ChangeNoticeKind {

    /** Sent when the change is saved (for a late government notice: after the fact). */
    CHANGE,

    /** Sent a few days before the change starts; never for a late government notice, whose date has passed. */
    REMINDER,

    /** Sent when a change the companies were told about is cancelled (switched off) before its date. */
    WITHDRAWN
}
