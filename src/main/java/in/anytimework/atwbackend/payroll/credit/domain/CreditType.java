package in.anytimework.atwbackend.payroll.credit.domain;

import in.anytimework.atwbackend.payroll.engine.CreditKind;

/**
 * The kind of earning one {@link PayrollCredit} is (plan §5, §18 AI-1). Together with the assignment and the date it
 * is an original credit's identity: the sweep never creates the same (assignment, date, type) twice. A
 * {@link #CORRECTION} is left out of that key (the partial unique index {@code uq_payroll_credit_app_date_type}): a day
 * may be corrected any number of times, once per approved correction (plan §18 AS).
 *
 * <ul>
 *   <li>{@link #DAY} - a worked day of a Daily, Hourly or Piece Rate assignment.</li>
 *   <li>{@link #SALARY_DAY} - one calendar day of a Salary month: every employed day gets one, worked days and
 *       week-offs alike, so a full month pays the whole salary (plan §5 "Salary month").</li>
 *   <li>{@link #OVERTIME} - approved overtime on a worked day (an Extra Pay credit).</li>
 *   <li>{@link #WEEK_OFF_WORK} - the extra pay for working on a week-off (an Extra Pay credit, on top of the day's own
 *       credit).</li>
 *   <li>{@link #FESTIVAL_WORK} - the extra pay for working on a festival; not produced until the festival calendar
 *       exists (Phase 2).</li>
 *   <li>{@link #CORRECTION} - the change an approved correction of a credited day makes to one of the day's original
 *       credits (step 2a, plan §18 AS): positive or negative, linked to the credit it corrects and to its
 *       {@link PayrollCorrection} header, made only by {@link PayrollCredit#correction}. It is paid in the original's
 *       payroll month while that isn't released, else in the first later month that isn't.</li>
 * </ul>
 * A trial is not a type: a trial day is a normal credit with {@link PayrollCredit#isTrial()} set (a correction keeps
 * its original's label).
 */
public enum CreditType {
    DAY(CreditKind.DAY),
    SALARY_DAY(CreditKind.SALARY_DAY),
    OVERTIME(CreditKind.OVERTIME),
    WEEK_OFF_WORK(CreditKind.WEEK_OFF_WORK),
    FESTIVAL_WORK(CreditKind.FESTIVAL_WORK),
    CORRECTION(null);

    private final CreditKind engineKind;

    CreditType(CreditKind engineKind) {
        this.engineKind = engineKind;
    }

    /**
     * The engine's credit kind for this type ({@code null} for a correction: the engine works out the original's kind
     * again for the corrected facts, and the correction carries the difference).
     */
    public CreditKind engineKind() {
        return engineKind;
    }

    /** Whether this is an Extra Pay credit (paid on top of the day's own credit). */
    public boolean extraPay() {
        return this == OVERTIME || this == WEEK_OFF_WORK || this == FESTIVAL_WORK;
    }
}
