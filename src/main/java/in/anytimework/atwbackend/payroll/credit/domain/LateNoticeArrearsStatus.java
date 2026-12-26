package in.anytimework.atwbackend.payroll.credit.domain;

/**
 * Where payroll stands with one late government notice ({@link PayrollLateNoticeArrears}; plan §18 AS-22, AT-10).
 * Stored as text in {@code payroll_late_notice_arrears.status}, whose CHECK lists the same values.
 *
 * <ul>
 *   <li>{@link #PENDING} - being worked through: added the first time payroll looks at the notice, and kept while a
 *       pass had a day that failed, so the next night runs the notice again.</li>
 *   <li>{@link #DONE} - a full pass finished with no failed day: every credit already made for the notice's dates got
 *       its arrears, or was flagged for staff when they couldn't be worked out. Never run again.</li>
 *   <li>{@link #NOT_AUTOMATIC} - the notice changes more than rates against the version it replaced (a ceiling, who is
 *       eligible, Paid by, a row added or switched off ...), so payroll works out no arrears for it: staff settle what
 *       is owed by hand. The reasons are kept. Never run again.</li>
 * </ul>
 */
public enum LateNoticeArrearsStatus {
    PENDING,
    DONE,
    NOT_AUTOMATIC
}
